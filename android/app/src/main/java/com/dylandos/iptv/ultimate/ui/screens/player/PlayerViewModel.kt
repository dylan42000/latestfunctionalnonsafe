package com.dylandos.iptv.ultimate.ui.screens.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dylandos.iptv.ultimate.data.db.dao.VodResumeDao
import com.dylandos.iptv.ultimate.data.db.dao.WatchHistoryDao
import com.dylandos.iptv.ultimate.data.db.entity.VodResumeEntity
import com.dylandos.iptv.ultimate.data.db.entity.WatchHistoryEntity
import com.dylandos.iptv.ultimate.data.network.XtreamRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

/**
 * DYLANDOS IPTV - Player ViewModel
 */
@HiltViewModel
class PlayerViewModel @Inject constructor(
    private val xtreamRepository: XtreamRepository,
    private val watchHistoryDao: WatchHistoryDao,
    private val vodResumeDao: VodResumeDao
) : ViewModel() {

    private val _uiState = MutableStateFlow(PlayerUiState())
    val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

    // Series episode context — set when a series episode is loaded
    private var seriesContext: SeriesEpisodeContext? = null
    // VOD context — set when a movie is loaded
    private var vodContext: VodContext? = null
    // Periodic watch-position save job
    private var watchSaveJob: Job? = null
    // Live zapping: debounce + coalesce many ups/downs so LibVLC is not torn down faster than it can init
    private var zapJob: Job? = null
    private var zapAccum: Int = 0
    private val zapDebounceMs = 360L

    /**
     * @param streamId  String — live/VOD use numeric IDs; series episodes can be non-numeric (#6 fix)
     * @param extension Container extension — use the actual file format, not always "mp4" (#7 fix)
     */
    fun loadStream(streamType: String, streamId: String, extension: String) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, error = null)

            try {
                val streamUrl = when (streamType) {
                    "live"   -> xtreamRepository.getLiveStreamUrl(
                                    streamId.toIntOrNull() ?: 0,
                                    extension.ifEmpty { "ts" }
                                )
                    "vod"    -> xtreamRepository.getVodStreamUrl(
                                    streamId.toIntOrNull() ?: 0,
                                    extension.ifEmpty { "mp4" }
                                )
                    // Series: episode.id stays as a String — no silent Int cast (#6 fix)
                    "series" -> xtreamRepository.getSeriesStreamUrl(
                                    streamId,
                                    extension.ifEmpty { "mp4" }
                                )
                    // DVR: streamId IS the file URI (content:// or absolute path) — use directly
                    "dvr"    -> streamId
                    else -> {
                        _uiState.value = _uiState.value.copy(
                            error = "Unknown stream type: $streamType",
                            isLoading = false
                        )
                        return@launch
                    }
                }

                // Resolve a human-readable title and icon from the channel/VOD list when possible
                val channel = xtreamRepository.liveChannelList
                                  .find { it.streamId == (streamId.toIntOrNull() ?: 0) }
                val streamTitle = when (streamType) {
                    "live" -> channel?.name ?: "Channel $streamId"
                    "vod" -> {
                        // Use title set by MoviesViewModel before navigating, or fall back to
                        // the in-memory VOD cache lookup, or a simple non-numeric label.
                        val t = xtreamRepository.pendingStreamTitle
                            ?: xtreamRepository.getCachedVodTitle(streamId.toIntOrNull() ?: 0)
                            ?: "Movie"
                        xtreamRepository.pendingStreamTitle = null
                        t
                    }
                    "series" -> {
                        val t = xtreamRepository.pendingStreamTitle ?: "Episode $streamId"
                        xtreamRepository.pendingStreamTitle = null
                        t
                    }
                    "dvr"    -> "DVR Recording"
                    else     -> "Stream $streamId"
                }
                val streamIconUrl = if (streamType == "live") channel?.streamIcon ?: "" else ""

                // For series: store context so PlayerScreen can auto-save position
                if (streamType == "series") {
                    seriesContext = null  // will be populated via setSeriesContext()
                    vodContext = null
                    watchSaveJob?.cancel()
                } else if (streamType == "vod") {
                    seriesContext = null
                    watchSaveJob?.cancel()
                    // VOD context: populate immediately from the resolved title
                    val id = streamId.toIntOrNull() ?: 0
                    vodContext = VodContext(streamId = id, title = streamTitle)
                    // Pre-load any saved resume position so PlayerScreen can seek on first play
                    if (id > 0) {
                        val saved = vodResumeDao.getForMovie(id)
                        if (saved != null && saved.positionMs > 0L) {
                            _uiState.value = _uiState.value.copy(resumePositionMs = saved.positionMs)
                        }
                    }
                    startVodSaveLoop()
                } else {
                    seriesContext = null
                    vodContext = null
                    watchSaveJob?.cancel()
                }

                Timber.d("Stream URL: $streamUrl  title: $streamTitle")

                _uiState.value = _uiState.value.copy(
                    streamUrl = streamUrl,
                    streamTitle = streamTitle,
                    streamIconUrl = streamIconUrl,
                    isLoading = false
                )
                if (streamType == "live") {
                    val sid = streamId.toIntOrNull() ?: 0
                    if (sid > 0) refreshLiveEpg(sid)
                } else {
                    _uiState.value = _uiState.value.copy(liveEpgTitle = null, liveEpgTime = null)
                }
            } catch (e: Exception) {
                Timber.e(e, "Failed to load stream")
                _uiState.value = _uiState.value.copy(
                    error = e.message ?: "Unknown error",
                    isLoading = false
                )
            }
        }
    }

    /**
     * Zap to the next (+1) or previous (-1) channel in the live channel list.
     * Uses [XtreamRepository.liveChannelList] set by LiveTvViewModel.setActiveChannel().
     * Coalesces rapid zaps and applies after a short debounce to avoid LibVLC attach/detach races.
     */
    fun zapChannel(direction: Int): Boolean {
        val channels = xtreamRepository.liveChannelList
        if (channels.isEmpty()) return false
        val n = channels.size
        zapAccum += direction
        zapJob?.cancel()
        zapJob = viewModelScope.launch {
            delay(zapDebounceMs)
            val delta = zapAccum
            zapAccum = 0
            if (delta == 0) return@launch
            val newIdx = ((xtreamRepository.liveChannelIndex + delta) % n + n) % n
            xtreamRepository.liveChannelIndex = newIdx
            val channel = channels[newIdx]
            val url = xtreamRepository.getLiveStreamUrl(channel.streamId, "ts")
            _uiState.value = _uiState.value.copy(
                streamUrl = url,
                streamTitle = channel.name,
                streamIconUrl = channel.streamIcon ?: "",
                isLoading = false,
                error = null
            )
            refreshLiveEpg(channel.streamId)
        }
        return true
    }

    private fun refreshLiveEpg(streamId: Int) {
        viewModelScope.launch {
            val epg = runCatching {
                xtreamRepository.getShortEpg(streamId, 4).getOrNull()
            }.getOrNull()
            val now = epg?.firstOrNull { it.nowPlaying == 1 } ?: epg?.firstOrNull()
            if (now == null) {
                _uiState.value = _uiState.value.copy(
                    liveEpgTitle = null,
                    liveEpgTime = null
                )
                return@launch
            }
            val time = withContext(Dispatchers.Default) {
                formatEpgWindow(now.startTimestamp, now.stopTimestamp)
            }
            _uiState.value = _uiState.value.copy(
                liveEpgTitle = now.title,
                liveEpgTime = time
            )
        }
    }

    /**
     * Retry: re-trigger the stream URL update so PlayerScreen's LaunchedEffect
     * re-runs and attempts to play the stream again.
     */
    fun retryStream() {
        val current = _uiState.value
        _uiState.value = current.copy(streamUrl = "", error = null)
        viewModelScope.launch {
            delay(50)
            _uiState.value = current.copy(error = null)
        }
    }

    /**
     * Called by PlayerScreen once the series episode metadata is known.
     * Starts a periodic 30-second save loop that writes resume position to Room.
     */
    fun setSeriesContext(
        episodeId: String,
        seriesId: Int,
        seriesName: String,
        seasonNumber: Int,
        episodeNumber: Int,
        episodeTitle: String
    ) {
        seriesContext = SeriesEpisodeContext(
            episodeId, seriesId, seriesName, seasonNumber, episodeNumber, episodeTitle
        )
        // Kick off periodic save every 30 seconds
        watchSaveJob?.cancel()
        watchSaveJob = viewModelScope.launch {
            while (true) {
                delay(30_000L)
                val pos  = _uiState.value.currentPositionMs
                val dur  = _uiState.value.durationMs
                val ctx  = seriesContext ?: break
                if (pos > 0L) {
                    watchHistoryDao.upsert(
                        WatchHistoryEntity(
                            episodeId     = ctx.episodeId,
                            seriesId      = ctx.seriesId,
                            seriesName    = ctx.seriesName,
                            seasonNumber  = ctx.seasonNumber,
                            episodeNumber = ctx.episodeNumber,
                            episodeTitle  = ctx.episodeTitle,
                            positionMs    = pos,
                            durationMs    = dur,
                            lastWatchedAt = System.currentTimeMillis()
                        )
                    )
                    Timber.d("WatchHistory saved: ep=${ctx.episodeId} pos=${pos}ms")
                }
            }
        }
    }

    /** Called by PlayerScreen on every time-changed event from the player. */
    fun updatePlaybackPosition(positionMs: Long, durationMs: Long) {
        _uiState.value = _uiState.value.copy(
            currentPositionMs = positionMs,
            durationMs = durationMs
        )
    }

    /** Final save on stop/destroy — captures the exact last position. */
    fun savePositionNow() {
        val pos = _uiState.value.currentPositionMs
        val dur = _uiState.value.durationMs
        // Save series
        val ctx = seriesContext
        if (ctx != null && pos > 0L) {
            viewModelScope.launch {
                watchHistoryDao.upsert(
                    WatchHistoryEntity(
                        episodeId     = ctx.episodeId,
                        seriesId      = ctx.seriesId,
                        seriesName    = ctx.seriesName,
                        seasonNumber  = ctx.seasonNumber,
                        episodeNumber = ctx.episodeNumber,
                        episodeTitle  = ctx.episodeTitle,
                        positionMs    = pos,
                        durationMs    = dur,
                        lastWatchedAt = System.currentTimeMillis()
                    )
                )
            }
        }
        // Save VOD
        val vCtx = vodContext
        if (vCtx != null && pos > 0L && vCtx.streamId > 0) {
            viewModelScope.launch {
                vodResumeDao.upsert(
                    VodResumeEntity(
                        streamId      = vCtx.streamId,
                        title         = vCtx.title,
                        positionMs    = pos,
                        durationMs    = dur,
                        lastWatchedAt = System.currentTimeMillis()
                    )
                )
            }
        }
    }

    private fun startVodSaveLoop() {
        watchSaveJob?.cancel()
        watchSaveJob = viewModelScope.launch {
            while (true) {
                delay(30_000L)
                val pos  = _uiState.value.currentPositionMs
                val dur  = _uiState.value.durationMs
                val vCtx = vodContext ?: break
                if (pos > 0L && vCtx.streamId > 0) {
                    vodResumeDao.upsert(
                        VodResumeEntity(
                            streamId      = vCtx.streamId,
                            title         = vCtx.title,
                            positionMs    = pos,
                            durationMs    = dur,
                            lastWatchedAt = System.currentTimeMillis()
                        )
                    )
                    Timber.d("VodResume saved: id=${vCtx.streamId} pos=${pos}ms")
                }
            }
        }
    }

    override fun onCleared() {
        zapJob?.cancel()
        savePositionNow()
        watchSaveJob?.cancel()
        super.onCleared()
    }
}

private fun formatEpgWindow(startMs: Long, endMs: Long): String {
    if (startMs <= 0L || endMs <= 0L) return ""
    return try {
        val fmt = java.text.SimpleDateFormat("EEE h:mm a", java.util.Locale.getDefault())
        val t0 = java.util.Date(startMs * 1000L)
        val t1 = java.util.Date(endMs * 1000L)
        "${fmt.format(t0)} · ${java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault()).format(t1)}"
    } catch (_: Exception) { "" }
}

private data class SeriesEpisodeContext(
    val episodeId: String,
    val seriesId: Int,
    val seriesName: String,
    val seasonNumber: Int,
    val episodeNumber: Int,
    val episodeTitle: String
)

private data class VodContext(
    val streamId: Int,
    val title: String
)

data class PlayerUiState(
    val streamUrl: String = "",
    val streamTitle: String = "",
    val streamIconUrl: String = "",   // channel logo URL for OSD display
    /** Current / next program from short EPG for live zapping overlay. */
    val liveEpgTitle: String? = null,
    val liveEpgTime: String? = null,
    val currentPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    /** For VOD: saved resume position to seek to after playback starts (0 = no resume). */
    val resumePositionMs: Long = 0L,
    val isLoading: Boolean = false,
    val error: String? = null
)
