package com.dylandos.iptv.ultimate.ui.screens.player

/**
 * Deferred Media3 ExoPlayer — constructed only when USB timeshift or LibVLC fallback
 * actually needs it. Avoids always-on dual engines on Firestick.
 */

import android.content.Context
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import timber.log.Timber
import java.io.File

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class LazyExoPlayerHost(
    private val context: Context
) {
    companion object {
        /** Media3 timeshift ring — 512 MB max (NOT 2 GB). */
        const val TIMESHIFT_CACHE_BYTES = 512L * 1024L * 1024L
    }

    @Volatile private var player: ExoPlayer? = null
    @Volatile private var timeshiftCache: SimpleCache? = null
    private val lock = Any()

    fun orNull(): ExoPlayer? = player

    fun isCreated(): Boolean = player != null

    fun getOrCreate(
        timeshiftEnabled: Boolean,
        timeshiftPath: String?
    ): ExoPlayer = synchronized(lock) {
        player?.let { return it }

        val cache = if (timeshiftEnabled && !timeshiftPath.isNullOrBlank()) {
            timeshiftCache ?: runCatching {
                val cacheDir = File(timeshiftPath, "media3_cache").also { it.mkdirs() }
                SimpleCache(
                    cacheDir,
                    LeastRecentlyUsedCacheEvictor(TIMESHIFT_CACHE_BYTES),
                    StandaloneDatabaseProvider(context)
                )
            }.onFailure { Timber.e(it, "Unable to create USB timeshift cache") }
                .getOrNull()
                .also { timeshiftCache = it }
        } else null

        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("VLC/3.0.18 LibVLC/3.0.18")
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(30_000)
        val dataSourceFactory = DefaultDataSource.Factory(context, httpFactory)
        val playbackDataSourceFactory = cache?.let { c ->
            CacheDataSource.Factory()
                .setCache(c)
                .setUpstreamDataSourceFactory(dataSourceFactory)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        } ?: dataSourceFactory
        val loadControl = DefaultLoadControl.Builder()
            .setBackBuffer(
                if (timeshiftEnabled) 15 * 60_000 else 0,
                true
            )
            .build()
        ExoPlayer.Builder(context)
            .setLoadControl(loadControl)
            .setMediaSourceFactory(DefaultMediaSourceFactory(playbackDataSourceFactory))
            .build()
            .apply { playWhenReady = true }
            .also {
                player = it
                Timber.i(
                    "Media3 ExoPlayer created (timeshift=$timeshiftEnabled, cacheCapMb=${TIMESHIFT_CACHE_BYTES / (1024 * 1024)})"
                )
            }
    }

    fun release() = synchronized(lock) {
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        runCatching { timeshiftCache?.release() }
        timeshiftCache = null
    }
}
