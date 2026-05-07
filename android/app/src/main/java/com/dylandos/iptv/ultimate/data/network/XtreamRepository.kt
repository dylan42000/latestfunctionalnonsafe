package com.dylandos.iptv.ultimate.data.network

import android.util.Base64
import com.dylandos.iptv.ultimate.data.db.entity.EpgProgramEntity
import com.dylandos.iptv.ultimate.data.model.*
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * DYLANDOS IPTV - Xtream Repository
 *
 * Uses OkHttp directly so the server URL is fully dynamic.
 * Retrofit cannot change base URL at runtime; OkHttp has no such restriction.
 */
@Singleton
class XtreamRepository @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val gson: Gson
) {
    var serverUrl: String = ""
        private set
    var username: String = ""
        private set
    var password: String = ""
        private set
    var isConnected: Boolean = false
        private set

    // ── Channel zapping state (set by LiveTvScreen/GuideScreen on channel play) ──
    var liveChannelList: List<XtreamChannel> = emptyList()
    var liveChannelIndex: Int = 0

    // ── Pending stream title — set by ViewModels/Routes just before navigating ──
    // PlayerViewModel reads + clears this in loadStream() to display the correct
    // human-readable title instead of the numeric stream ID.
    @Volatile var pendingStreamTitle: String? = null

    /** Fast lookup of a VOD movie title from the in-memory 5-min cache. */
    fun getCachedVodTitle(streamId: Int): String? =
        vodStreamsCache?.data?.find { it.streamId == streamId }?.name

    /** Returns the full cached VOD stream list (null if not yet loaded or stale). */
    fun getCachedVodStreams(): List<XtreamMovie>? =
        vodStreamsCache?.takeUnless { it.isStale(VOD_CACHE_TTL_MS) }?.data

    // ── In-memory cache ────────────────────────────────────────────────────────
    // Live categories/streams: 5-min TTL (changes more frequently)
    // VOD/Series: 15-min TTL — large lists that rarely change between browsing sessions
    //   Previously 5 min, which caused full reload + focus reset while browsing movies.
    // VodInfo: 15-min TTL — avoids re-fetching detail on every back/forward navigation
    //   and prevents Xtream server rate-limiting when user browses multiple movies quickly.
    private companion object {
        const val LIVE_CACHE_TTL_MS  = 5  * 60 * 1_000L   // 5 minutes for live data
        const val VOD_CACHE_TTL_MS   = 15 * 60 * 1_000L   // 15 minutes for VOD lists
        const val INFO_CACHE_TTL_MS  = 15 * 60 * 1_000L   // 15 minutes for movie/series detail
    }

    private data class CacheEntry<T>(val data: T, val timestamp: Long = System.currentTimeMillis()) {
        fun isStale(ttlMs: Long) = System.currentTimeMillis() - timestamp > ttlMs
    }

    private var liveCategCache: CacheEntry<List<XtreamCategory>>? = null
    private var liveStreamsCache: CacheEntry<List<XtreamChannel>>? = null
    private var vodCategCache: CacheEntry<List<XtreamCategory>>? = null
    private var vodStreamsCache: CacheEntry<List<XtreamMovie>>? = null
    private var seriesCategCache: CacheEntry<List<XtreamCategory>>? = null
    private var seriesCache: CacheEntry<List<XtreamSeries>>? = null
    // VodInfo cache: keyed by streamId, prevents rate-limiting on rapid movie opens
    private val vodInfoCache = mutableMapOf<Int, CacheEntry<XtreamMovieInfo>>()

    fun invalidateCache() {
        liveCategCache = null; liveStreamsCache = null
        vodCategCache = null; vodStreamsCache = null
        seriesCategCache = null; seriesCache = null
        vodInfoCache.clear()
    }

    // ── Credentials ────────────────────────────────────────────────────

    fun connect(profile: XtreamProfile) {
        this.serverUrl = profile.serverUrl.trimEnd('/')
        this.username = profile.username
        this.password = profile.password
        this.isConnected = true
        invalidateCache()   // fresh login = stale cache
        Timber.d("Connected to Xtream server: $serverUrl")
    }

    fun disconnect() {
        serverUrl = ""; username = ""; password = ""
        isConnected = false
        invalidateCache()
    }

    // ── Internal helpers ───────────────────────────────────────────────

    /** Build a player_api.php URL with a given action and optional extra params. */
    private fun apiUrl(action: String, vararg extras: Pair<String, String>): String {
        val base = "$serverUrl/player_api.php?username=$username&password=$password&action=$action"
        return if (extras.isEmpty()) base
        else base + extras.joinToString("") { "&${it.first}=${it.second}" }
    }

    /** Execute a GET request and return the response body string, or throw. */
    private fun get(url: String): String {
        val request = Request.Builder().url(url).build()
        val response = okHttpClient.newCall(request).execute()
        if (!response.isSuccessful) throw Exception("HTTP ${response.code}: ${response.message}")
        return response.body?.string() ?: throw Exception("Empty response body")
    }

    // ── Authentication ─────────────────────────────────────────────────

    /** Validate credentials against the server. Returns XtreamAuth on success. */
    suspend fun authenticate(): Result<XtreamAuth> = withContext(Dispatchers.IO) {
        try {
            val url = "$serverUrl/player_api.php?username=$username&password=$password"
            val body = get(url)
            val auth = gson.fromJson(body, XtreamAuth::class.java)
            if (auth.userInfo.auth == 0) {
                Result.failure(Exception("Invalid username or password"))
            } else {
                Result.success(auth)
            }
        } catch (e: Exception) {
            Timber.e(e, "Authentication failed")
            Result.failure(e)
        }
    }

    /** Test-only: try connecting and return true/false + error message. */
    suspend fun testConnection(serverUrl: String, username: String, password: String): Pair<Boolean, String> =
        withContext(Dispatchers.IO) {
            try {
                val url = "${serverUrl.trimEnd('/')}/player_api.php?username=$username&password=$password"
                val body = get(url)
                val auth = gson.fromJson(body, XtreamAuth::class.java)
                if (auth.userInfo.auth == 0) Pair(false, "Invalid username or password")
                else Pair(true, "Connected successfully")
            } catch (e: Exception) {
                Pair(false, e.message ?: "Connection failed")
            }
        }

    // ── Live TV ────────────────────────────────────────────────────────

    suspend fun getLiveCategories(): Result<List<XtreamCategory>> = withContext(Dispatchers.IO) {
        liveCategCache?.takeUnless { it.isStale(LIVE_CACHE_TTL_MS) }?.let { return@withContext Result.success(it.data) }
        try {
            val body = get(apiUrl("get_live_categories"))
            val list = gson.fromJson(body, Array<XtreamCategory>::class.java).toList()
            liveCategCache = CacheEntry(list)
            Result.success(list)
        } catch (e: Exception) {
            Timber.e(e, "Failed to fetch live categories")
            Result.failure(e)
        }
    }

    suspend fun getLiveStreams(categoryId: String? = null): Result<List<XtreamChannel>> =
        withContext(Dispatchers.IO) {
            // Only cache the "all streams" fetch (categoryId == null)
            if (categoryId == null) {
                liveStreamsCache?.takeUnless { it.isStale(LIVE_CACHE_TTL_MS) }?.let { return@withContext Result.success(it.data) }
            }
            try {
                val url = if (categoryId != null) apiUrl("get_live_streams", "category_id" to categoryId)
                          else apiUrl("get_live_streams")
                val body = get(url)
                val list = gson.fromJson(body, Array<XtreamChannel>::class.java).toList()
                if (categoryId == null) liveStreamsCache = CacheEntry(list)
                Result.success(list)
            } catch (e: Exception) {
                Timber.e(e, "Failed to fetch live streams")
                Result.failure(e)
            }
        }

    fun getLiveStreamUrl(streamId: Int, format: String = "ts"): String =
        "$serverUrl/live/$username/$password/$streamId.$format"

    // ── VOD / Movies ───────────────────────────────────────────────────

    suspend fun getVodCategories(): Result<List<XtreamCategory>> = withContext(Dispatchers.IO) {
        vodCategCache?.takeUnless { it.isStale(VOD_CACHE_TTL_MS) }?.let { return@withContext Result.success(it.data) }
        try {
            val body = get(apiUrl("get_vod_categories"))
            val list = gson.fromJson(body, Array<XtreamCategory>::class.java).toList()
            vodCategCache = CacheEntry(list)
            Result.success(list)
        } catch (e: Exception) {
            Timber.e(e, "Failed to fetch VOD categories")
            Result.failure(e)
        }
    }

    suspend fun getVodStreams(categoryId: String? = null): Result<List<XtreamMovie>> =
        withContext(Dispatchers.IO) {
            if (categoryId == null) {
                vodStreamsCache?.takeUnless { it.isStale(VOD_CACHE_TTL_MS) }?.let { return@withContext Result.success(it.data) }
            }
            try {
                val url = if (categoryId != null) apiUrl("get_vod_streams", "category_id" to categoryId)
                          else apiUrl("get_vod_streams")
                val body = get(url)
                val list = gson.fromJson(body, Array<XtreamMovie>::class.java).toList()
                if (categoryId == null) vodStreamsCache = CacheEntry(list)
                Result.success(list)
            } catch (e: Exception) {
                Timber.e(e, "Failed to fetch VOD streams")
                Result.failure(e)
            }
        }

    suspend fun getVodInfo(vodId: Int): Result<XtreamMovieInfo> = withContext(Dispatchers.IO) {
        // Check in-memory cache first — prevents Xtream server rate-limiting when the
        // user browses multiple movies quickly (back → next movie → back → next movie).
        vodInfoCache[vodId]?.takeUnless { it.isStale(INFO_CACHE_TTL_MS) }?.let {
            return@withContext Result.success(it.data)
        }
        // Retry up to 2 times with 1s backoff for transient network failures.
        // Without retry, a single dropped packet causes "no info" for the entire session.
        var lastException: Exception? = null
        repeat(3) { attempt ->
            try {
                if (attempt > 0) delay(1000L * attempt)  // 1s, 2s backoff
                val body = get(apiUrl("get_vod_info", "vod_id" to vodId.toString()))
                val info = gson.fromJson(body, XtreamMovieInfo::class.java)
                vodInfoCache[vodId] = CacheEntry(info)
                return@withContext Result.success(info)
            } catch (e: Exception) {
                lastException = e
                Timber.w("getVodInfo attempt ${attempt + 1} failed for vodId=$vodId: ${e.message}")
            }
        }
        Timber.e(lastException, "Failed to fetch VOD info after 3 attempts for vodId=$vodId")
        Result.failure(lastException ?: Exception("Unknown error"))
    }

    fun getVodStreamUrl(streamId: Int, extension: String): String =
        "$serverUrl/movie/$username/$password/$streamId.$extension"

    // ── Series ─────────────────────────────────────────────────────────

    suspend fun getSeriesCategories(): Result<List<XtreamCategory>> = withContext(Dispatchers.IO) {
        seriesCategCache?.takeUnless { it.isStale(VOD_CACHE_TTL_MS) }?.let { return@withContext Result.success(it.data) }
        try {
            val body = get(apiUrl("get_series_categories"))
            val list = gson.fromJson(body, Array<XtreamCategory>::class.java).toList()
            seriesCategCache = CacheEntry(list)
            Result.success(list)
        } catch (e: Exception) {
            Timber.e(e, "Failed to fetch series categories")
            Result.failure(e)
        }
    }

    suspend fun getSeries(categoryId: String? = null): Result<List<XtreamSeries>> =
        withContext(Dispatchers.IO) {
            if (categoryId == null) {
                seriesCache?.takeUnless { it.isStale(VOD_CACHE_TTL_MS) }?.let { return@withContext Result.success(it.data) }
            }
            try {
                val url = if (categoryId != null) apiUrl("get_series", "category_id" to categoryId)
                          else apiUrl("get_series")
                val body = get(url)
                val list = gson.fromJson(body, Array<XtreamSeries>::class.java).toList()
                if (categoryId == null) seriesCache = CacheEntry(list)
                Result.success(list)
            } catch (e: Exception) {
                Timber.e(e, "Failed to fetch series")
                Result.failure(e)
            }
        }

    suspend fun getSeriesInfo(seriesId: Int): Result<XtreamSeriesInfo> = withContext(Dispatchers.IO) {
        try {
            val body = get(apiUrl("get_series_info", "series_id" to seriesId.toString()))
            Result.success(gson.fromJson(body, XtreamSeriesInfo::class.java))
        } catch (e: Exception) {
            Timber.e(e, "Failed to fetch series info")
            Result.failure(e)
        }
    }

    fun getSeriesStreamUrl(episodeId: String, extension: String): String =
        "$serverUrl/series/$username/$password/$episodeId.$extension"

    // ── EPG ────────────────────────────────────────────────────────────

    /**
     * Xtream API encodes all EPG title and description fields in Base64.
     * This helper safely decodes them, falling back to the raw value on error.
     */
    private fun decodeEpgString(raw: String): String =
        try { String(Base64.decode(raw, Base64.DEFAULT)).trim() }
        catch (_: Exception) { raw }

    /** Apply Base64 decoding to every program's title and description. */
    private fun decodeEpgPrograms(programs: List<XtreamEpgProgram>): List<XtreamEpgProgram> =
        programs.map { p ->
            p.copy(
                title       = decodeEpgString(p.title),
                description = p.description?.let { decodeEpgString(it) }
            )
        }

    /**
     * Get short EPG (current + next N programs) for a single live stream.
     * Used in Live TV channel list to show "now playing" info.
     */
    suspend fun getShortEpg(streamId: Int, limit: Int = 4): Result<List<XtreamEpgProgram>> =
        withContext(Dispatchers.IO) {
            try {
                val body = get(apiUrl("get_short_epg",
                    "stream_id" to streamId.toString(),
                    "limit" to limit.toString()))
                val listing = gson.fromJson(body, XtreamEpgListing::class.java)
                Result.success(decodeEpgPrograms(listing.epgListings))  // Base64 decode
            } catch (e: Exception) {
                Timber.e(e, "Failed to fetch short EPG for stream $streamId")
                Result.failure(e)
            }
        }

    /**
     * Get full simple data table EPG for a single live stream.
     * Used in the cable-style Guide to populate a 4-hour window.
     * FIX: Base64-decode all titles/descriptions before returning.
     */
    suspend fun getSimpleDataTable(streamId: Int): Result<List<XtreamEpgProgram>> =
        withContext(Dispatchers.IO) {
            try {
                val body = get(apiUrl("get_simple_data_table", "stream_id" to streamId.toString()))
                val listing = gson.fromJson(body, XtreamEpgListing::class.java)
                Result.success(decodeEpgPrograms(listing.epgListings))  // Base64 decode
            } catch (e: Exception) {
                Timber.e(e, "Failed to fetch EPG table for stream $streamId")
                Result.failure(e)
            }
        }

    /**
     * Batch load short EPG for a list of channels.
     * Returns a map of streamId -> list of decoded programs.
     *
     * FIX: All titles/descriptions are Base64-decoded before returning.
     * FIX: Requests are chunked in batches of 10 with a 200ms pause between
     *      chunks to avoid overwhelming the IPTV server. Previously 20-per-chunk
     *      with 100ms delays caused connection pool saturation and UI freezing.
     */
    suspend fun batchShortEpg(
        streamIds: List<Int>,
        limit: Int = 4
    ): Map<Int, List<XtreamEpgProgram>> = withContext(Dispatchers.IO) {
        val result = mutableMapOf<Int, List<XtreamEpgProgram>>()
        streamIds.chunked(10).forEach { chunk ->   // reduced from 20 → 10 per batch
            coroutineScope {
                chunk.map { id ->
                    async {
                        id to try {
                            val body = get(apiUrl("get_short_epg",
                                "stream_id" to id.toString(),
                                "limit" to limit.toString()))
                            val programs = gson.fromJson(body, XtreamEpgListing::class.java).epgListings
                            decodeEpgPrograms(programs)   // Base64 decode titles/descriptions
                        } catch (e: Exception) {
                            Timber.w("EPG fetch failed for $id: ${e.message}")
                            emptyList<XtreamEpgProgram>()
                        }
                    }
                }.awaitAll().forEach { (id, programs) -> result[id] = programs }
            }
            // Increased pause between chunks: 200ms (was 100ms) reduces server rate-limiting
            kotlinx.coroutines.delay(200L)
        }
        result
    }

    // ── Connection warm-up ──────────────────────────────────────────────

    /**
     * Pre-warm OkHttp connection pool with a HEAD request.
     * Called by SplashViewModel on cold start so the first real API call is near-instant.
     * No-op if not connected (fresh install / not logged in yet).
     */
    fun prewarm() {
        if (!isConnected || serverUrl.isEmpty()) return
        try {
            val request = Request.Builder()
                .url("$serverUrl/player_api.php?username=$username&password=$password")
                .head()
                .build()
            okHttpClient.newCall(request).execute().close()
            Timber.d("OkHttp connection pool pre-warmed")
        } catch (e: Exception) {
            Timber.w("Prewarm failed (non-critical): ${e.message}")
        }
    }

    // ── XMLTV EPG ────────────────────────────────────────────────────────

    /**
     * Fetch the full 7-day XMLTV EPG file from /xmltv.php and parse it.
     * Returns a list of [EpgProgramEntity] ready to store in Room.
     * Falls back to empty list on any error — short EPG API is the fallback.
     */
    suspend fun fetchXmltvEpg(): List<EpgProgramEntity> = withContext(Dispatchers.IO) {
        if (!isConnected || serverUrl.isEmpty()) return@withContext emptyList()
        try {
            val url = "$serverUrl/xmltv.php?username=$username&password=$password"
            val request = Request.Builder().url(url).build()
            val response = okHttpClient.newCall(request).execute()
            if (!response.isSuccessful) {
                Timber.w("XMLTV fetch failed: HTTP ${response.code}")
                response.close()
                return@withContext emptyList()
            }
            val stream = response.body?.byteStream()
                ?: run { response.close(); return@withContext emptyList() }
            val programs = XmltvParser.parse(stream)
            response.close()
            Timber.i("XMLTV: fetched ${programs.size} programs")
            programs
        } catch (e: Exception) {
            Timber.e(e, "Failed to fetch XMLTV EPG")
            emptyList()
        }
    }
}
