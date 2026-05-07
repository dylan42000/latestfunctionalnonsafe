package com.dylandos.iptv.ultimate.player

import android.content.Context
import android.view.SurfaceView
import dagger.hilt.android.qualifiers.ApplicationContext
import `is`.xyz.mpv.MPVLib
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.*
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * MpvPlayerWrapper — Wraps the mpv-android native library in a Kotlin-friendly API.
 *
 * This class manages the MPV player lifecycle, exposes playback state as Kotlin Flows,
 * and handles the SurfaceView attachment/detachment required by the GPU video output.
 *
 * IMPORTANT: MPV commands must be called from the thread that created the MPV context,
 * or from a thread registered with mpv_wait_async_requests. In practice, we route
 * ALL commands through a single-threaded dispatcher ([mpvDispatcher]) to guarantee
 * thread safety.
 *
 * Data flow:
 *   MPV native events → MPVLib.EventObserver → MpvPlayerWrapper → StateFlow → UI
 *
 * Thread model:
 *   [mpvDispatcher] — single-threaded, owns all MPV API calls
 *   [stateScope]    — Main.immediate, safe for StateFlow/UI updates
 */
@Singleton
class MpvPlayerWrapper @Inject constructor(
    @ApplicationContext private val context: Context,
    private val engineFactory: MpvEngineFactory
) : MPVLib.EventObserver {

    // Single-threaded dispatcher — ALL mpv_command calls go through here
    private val mpvDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val stateScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val commandScope = CoroutineScope(SupervisorJob() + mpvDispatcher)

    // ─── Playback State ───────────────────────────────────────────────────────

    data class MpvPlaybackState(
        val isPlaying: Boolean = false,
        val isPaused: Boolean = false,
        val isBuffering: Boolean = false,
        val position: Long = 0L,         // milliseconds
        val duration: Long = 0L,         // milliseconds
        val bufferPercent: Int = 0,
        val currentAudioTrack: Int = -1,
        val currentSubtitleTrack: Int = -1,
        val videoWidth: Int = 0,
        val videoHeight: Int = 0,
        val videoCodec: String = "",
        val audioCodec: String = "",
        val hwDecoder: String = "",
        val fps: Double = 0.0,
        val bitrate: Long = 0L,
        val droppedFrames: Int = 0,
        val error: String? = null,
    )

    data class TrackInfo(
        val id: Int,
        val type: String,          // "video", "audio", "sub"
        val title: String?,
        val language: String?,
        val codec: String?,
        val isDefault: Boolean,
        val isForced: Boolean,
        val isExternal: Boolean,
    )

    private val _playbackState = MutableStateFlow(MpvPlaybackState())
    val playbackState: StateFlow<MpvPlaybackState> = _playbackState.asStateFlow()

    private val _tracks = MutableStateFlow<List<TrackInfo>>(emptyList())
    val tracks: StateFlow<List<TrackInfo>> = _tracks.asStateFlow()

    private val _eventChannel = MutableSharedFlow<MpvEvent>(
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val events: SharedFlow<MpvEvent> = _eventChannel.asSharedFlow()

    private var isInitialized = false
    private var currentProfile: MpvEngineFactory.PlaybackProfile? = null
    private var surfaceAttached = false

    // ─── Lifecycle ───────────────────────────────────────────────────────────

    /**
     * Initialize the MPV library.
     * Must be called before any playback. Subsequent calls with the same profile
     * are no-ops; a different profile triggers reconfiguration.
     */
    suspend fun initialize(profile: MpvEngineFactory.PlaybackProfile) {
        withContext(mpvDispatcher) {
            if (isInitialized) {
                if (currentProfile != profile) {
                    applyProfile(profile)
                }
                return@withContext
            }

            try {
                Timber.d("Initializing MPV with profile: $profile")

                MPVLib.create(context)

                // Apply profile-specific options
                applyProfile(profile)

                // Register this wrapper as the event observer
                MPVLib.addObserver(this@MpvPlayerWrapper)

                // Observe properties for reactive state updates
                MPVLib.observeProperty("time-pos", MPVLib.mpvFormat.MPV_FORMAT_DOUBLE)
                MPVLib.observeProperty("duration", MPVLib.mpvFormat.MPV_FORMAT_DOUBLE)
                MPVLib.observeProperty("pause", MPVLib.mpvFormat.MPV_FORMAT_FLAG)
                MPVLib.observeProperty("paused-for-cache", MPVLib.mpvFormat.MPV_FORMAT_FLAG)
                MPVLib.observeProperty("cache-buffering-state", MPVLib.mpvFormat.MPV_FORMAT_INT64)
                MPVLib.observeProperty("track-list/count", MPVLib.mpvFormat.MPV_FORMAT_INT64)
                MPVLib.observeProperty("video-params/w", MPVLib.mpvFormat.MPV_FORMAT_INT64)
                MPVLib.observeProperty("video-params/h", MPVLib.mpvFormat.MPV_FORMAT_INT64)
                MPVLib.observeProperty("video-codec", MPVLib.mpvFormat.MPV_FORMAT_STRING)
                MPVLib.observeProperty("audio-codec-name", MPVLib.mpvFormat.MPV_FORMAT_STRING)
                MPVLib.observeProperty("hwdec-current", MPVLib.mpvFormat.MPV_FORMAT_STRING)
                MPVLib.observeProperty("estimated-vf-fps", MPVLib.mpvFormat.MPV_FORMAT_DOUBLE)
                MPVLib.observeProperty("video-bitrate", MPVLib.mpvFormat.MPV_FORMAT_INT64)
                MPVLib.observeProperty("decoder-frame-drop-count", MPVLib.mpvFormat.MPV_FORMAT_INT64)

                isInitialized = true
                Timber.d("MPV initialized successfully")
            } catch (e: Exception) {
                Timber.e(e, "Failed to initialize MPV")
                _playbackState.update { it.copy(error = "MPV init failed: ${e.message}") }
            }
        }
    }

    /**
     * Apply a playback profile by setting all its options on the MPV instance.
     * Must be called from [mpvDispatcher].
     */
    private fun applyProfile(profile: MpvEngineFactory.PlaybackProfile) {
        val options = engineFactory.getProfileOptions(profile)
        for ((key, value) in options) {
            try {
                MPVLib.setOptionString(key, value)
            } catch (e: Exception) {
                Timber.w("Failed to set MPV option $key=$value: ${e.message}")
            }
        }
        currentProfile = profile
        Timber.d("Applied MPV profile: $profile (${options.size} options)")
    }

    /**
     * Attach a SurfaceView for video rendering.
     * Must be called after [initialize] and before [loadUrl].
     */
    fun attachSurface(surfaceView: SurfaceView) {
        commandScope.launch {
            if (!isInitialized) {
                Timber.w("Cannot attach surface — MPV not initialized")
                return@launch
            }
            MPVLib.attachSurface(
                surfaceView.holder.surface,
                surfaceView.width,
                surfaceView.height
            )
            surfaceAttached = true
            Timber.d("MPV surface attached: ${surfaceView.width}x${surfaceView.height}")
        }
    }

    /**
     * Detach the rendering surface.
     * Call in onSurfaceDestroyed or when switching engines.
     */
    fun detachSurface() {
        commandScope.launch {
            if (surfaceAttached) {
                MPVLib.detachSurface()
                surfaceAttached = false
                Timber.d("MPV surface detached")
            }
        }
    }

    // ─── Playback Controls ───────────────────────────────────────────────────

    /**
     * Load and start playing a URL.
     *
     * @param url          The stream URL (http, rtsp, rtmp, etc.)
     * @param headers      Optional HTTP headers (User-Agent, Referrer, etc.)
     * @param startPosition Start position in milliseconds (for resume playback)
     */
    fun loadUrl(
        url: String,
        headers: Map<String, String> = emptyMap(),
        startPosition: Long = 0L
    ) {
        commandScope.launch {
            if (!isInitialized) {
                Timber.e("Cannot load URL — MPV not initialized")
                return@launch
            }

            // Reset state
            _playbackState.update { MpvPlaybackState() }

            // Inject HTTP headers if provided
            if (headers.isNotEmpty()) {
                val headerStr = headers.entries.joinToString("\r\n") { "${it.key}: ${it.value}" }
                MPVLib.setOptionString("http-header-fields", headerStr)
            }

            // Set start position if resuming
            if (startPosition > 0) {
                val startSeconds = startPosition / 1000.0
                MPVLib.setOptionString("start", startSeconds.toString())
            }

            Timber.d("MPV loading URL: $url (start: ${startPosition}ms)")
            MPVLib.command(arrayOf("loadfile", url, "replace"))
        }
    }

    fun play() {
        commandScope.launch {
            MPVLib.setPropertyBoolean("pause", false)
        }
    }

    fun pause() {
        commandScope.launch {
            MPVLib.setPropertyBoolean("pause", true)
        }
    }

    fun togglePlayPause() {
        commandScope.launch {
            val currentPause = _playbackState.value.isPaused
            MPVLib.setPropertyBoolean("pause", !currentPause)
        }
    }

    fun seekTo(positionMs: Long) {
        commandScope.launch {
            val positionSec = positionMs / 1000.0
            MPVLib.command(arrayOf("seek", positionSec.toString(), "absolute"))
        }
    }

    fun seekRelative(deltaMs: Long) {
        commandScope.launch {
            val deltaSec = deltaMs / 1000.0
            MPVLib.command(arrayOf("seek", deltaSec.toString(), "relative"))
        }
    }

    fun setSpeed(speed: Float) {
        commandScope.launch {
            MPVLib.setPropertyDouble("speed", speed.toDouble())
        }
    }

    fun setVolume(volume: Int) {
        commandScope.launch {
            MPVLib.setPropertyInt("volume", volume)
        }
    }

    /**
     * Select an audio track by ID.
     * @param trackId The track ID from [TrackInfo], or -1 to disable audio
     */
    fun selectAudioTrack(trackId: Int) {
        commandScope.launch {
            if (trackId < 0) {
                MPVLib.setPropertyString("aid", "no")
            } else {
                MPVLib.setPropertyInt("aid", trackId)
            }
        }
    }

    /**
     * Select a subtitle track by ID.
     * @param trackId The track ID from [TrackInfo], or -1 to disable subtitles
     */
    fun selectSubtitleTrack(trackId: Int) {
        commandScope.launch {
            if (trackId < 0) {
                MPVLib.setPropertyString("sid", "no")
            } else {
                MPVLib.setPropertyInt("sid", trackId)
            }
        }
    }

    /**
     * Load an external subtitle file (SRT, ASS, etc.).
     */
    fun addSubtitleFile(path: String) {
        commandScope.launch {
            MPVLib.command(arrayOf("sub-add", path, "auto"))
        }
    }

    /**
     * Stop playback and reset state.
     */
    fun stop() {
        commandScope.launch {
            MPVLib.command(arrayOf("stop"))
            _playbackState.update { MpvPlaybackState() }
        }
    }

    /**
     * Destroy the MPV instance completely. Call on final cleanup (Activity/Service destroy).
     */
    fun destroy() {
        commandScope.launch {
            try {
                if (surfaceAttached) {
                    MPVLib.detachSurface()
                    surfaceAttached = false
                }
                MPVLib.removeObserver(this@MpvPlayerWrapper)
                MPVLib.destroy()
                isInitialized = false
                currentProfile = null
                Timber.d("MPV destroyed")
            } catch (e: Exception) {
                Timber.e(e, "Error destroying MPV")
            }
        }
    }

    // ─── MPVLib.EventObserver implementation ─────────────────────────────────

    /**
     * Called by MPV native library when a watched property value changes.
     * This callback arrives on the MPV event thread — do NOT block here.
     */
    override fun eventProperty(property: String, value: Any?) {
        stateScope.launch {
            when (property) {
                "time-pos" -> {
                    val posMs = ((value as? Double) ?: 0.0) * 1000.0
                    _playbackState.update { it.copy(position = posMs.toLong()) }
                }
                "duration" -> {
                    val durMs = ((value as? Double) ?: 0.0) * 1000.0
                    _playbackState.update { it.copy(duration = durMs.toLong()) }
                }
                "pause" -> {
                    val paused = value as? Boolean ?: false
                    _playbackState.update { it.copy(isPaused = paused, isPlaying = !paused) }
                }
                "paused-for-cache" -> {
                    val buffering = value as? Boolean ?: false
                    _playbackState.update { it.copy(isBuffering = buffering) }
                }
                "cache-buffering-state" -> {
                    val percent = (value as? Long)?.toInt() ?: 0
                    _playbackState.update { it.copy(bufferPercent = percent) }
                }
                "video-params/w" -> {
                    _playbackState.update { it.copy(videoWidth = (value as? Long)?.toInt() ?: 0) }
                }
                "video-params/h" -> {
                    _playbackState.update { it.copy(videoHeight = (value as? Long)?.toInt() ?: 0) }
                }
                "video-codec" -> {
                    _playbackState.update { it.copy(videoCodec = value as? String ?: "") }
                }
                "audio-codec-name" -> {
                    _playbackState.update { it.copy(audioCodec = value as? String ?: "") }
                }
                "hwdec-current" -> {
                    _playbackState.update { it.copy(hwDecoder = value as? String ?: "none") }
                }
                "estimated-vf-fps" -> {
                    _playbackState.update { it.copy(fps = value as? Double ?: 0.0) }
                }
                "video-bitrate" -> {
                    _playbackState.update { it.copy(bitrate = value as? Long ?: 0L) }
                }
                "decoder-frame-drop-count" -> {
                    _playbackState.update { it.copy(droppedFrames = (value as? Long)?.toInt() ?: 0) }
                }
                "track-list/count" -> {
                    // Track list changed — trigger async refresh
                    refreshTrackList()
                }
            }
        }
    }

    /** String-only property changes — not needed for our observed set. */
    override fun eventProperty(property: String) {
        // no-op
    }

    /**
     * Called by MPV for lifecycle events (start, file loaded, end, etc.).
     * Translate into [MpvEvent] and emit to [events].
     */
    override fun event(eventId: Int) {
        stateScope.launch {
            val event = when (eventId) {
                MPVLib.mpvEventId.MPV_EVENT_START_FILE -> MpvEvent.StartFile
                MPVLib.mpvEventId.MPV_EVENT_FILE_LOADED -> {
                    refreshTrackList()
                    MpvEvent.FileLoaded
                }
                MPVLib.mpvEventId.MPV_EVENT_PLAYBACK_RESTART -> {
                    _playbackState.update { it.copy(isPlaying = true, isBuffering = false) }
                    MpvEvent.PlaybackRestart
                }
                MPVLib.mpvEventId.MPV_EVENT_END_FILE -> {
                    _playbackState.update { it.copy(isPlaying = false) }
                    MpvEvent.EndFile
                }
                MPVLib.mpvEventId.MPV_EVENT_SHUTDOWN -> MpvEvent.Shutdown
                MPVLib.mpvEventId.MPV_EVENT_IDLE -> MpvEvent.Idle
                else -> MpvEvent.Unknown(eventId)
            }
            _eventChannel.emit(event)
        }
    }

    // ─── Private helpers ─────────────────────────────────────────────────────

    /**
     * Refresh the track list from MPV's track-list property.
     * Called asynchronously whenever MPV signals a track-list change.
     */
    private fun refreshTrackList() {
        commandScope.launch {
            try {
                val count = MPVLib.getPropertyInt("track-list/count")
                val trackList = mutableListOf<TrackInfo>()

                for (i in 0 until count) {
                    val prefix = "track-list/$i"
                    trackList.add(
                        TrackInfo(
                            id = MPVLib.getPropertyInt("$prefix/id"),
                            type = MPVLib.getPropertyString("$prefix/type") ?: "unknown",
                            title = MPVLib.getPropertyString("$prefix/title"),
                            language = MPVLib.getPropertyString("$prefix/lang"),
                            codec = MPVLib.getPropertyString("$prefix/codec"),
                            isDefault = MPVLib.getPropertyBoolean("$prefix/default"),
                            isForced = MPVLib.getPropertyBoolean("$prefix/forced"),
                            isExternal = MPVLib.getPropertyBoolean("$prefix/external"),
                        )
                    )
                }

                stateScope.launch {
                    _tracks.value = trackList
                    Timber.d("MPV track list refreshed: ${trackList.size} tracks")
                }
            } catch (e: Exception) {
                Timber.w(e, "Failed to refresh MPV track list")
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// MPV Event sealed class
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Sealed class representing discrete MPV lifecycle events.
 * Collected via [MpvPlayerWrapper.events] SharedFlow.
 */
sealed class MpvEvent {
    data object StartFile : MpvEvent()
    data object FileLoaded : MpvEvent()
    data object PlaybackRestart : MpvEvent()
    data object EndFile : MpvEvent()
    data object Shutdown : MpvEvent()
    data object Idle : MpvEvent()
    data class Unknown(val eventId: Int) : MpvEvent()
}
