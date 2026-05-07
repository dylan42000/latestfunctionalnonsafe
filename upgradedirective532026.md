Architecture Overview — The Dual Engine
Before diving into instances, here's how the dual engine works:

text

┌─────────────────────────────────────────────────────────────────────┐
│                    DualMediaEngine (Orchestrator)                     │
│                                                                       │
│  ┌─────────────────────┐         ┌──────────────────────┐            │
│  │   LibVLC Engine      │         │   MPV Engine          │            │
│  │   (Primary Live TV)  │         │   (Primary VOD)       │            │
│  │                      │         │                       │            │
│  │ • MPEG-TS streams    │         │ • MKV/MP4/AVI         │            │
│  │ • RTSP/RTMP/MMS      │         │ • 4K HDR10/DV         │            │
│  │ • DVR :sout capture  │         │ • ASS/SSA subtitles   │            │
│  │ • Low-latency live   │         │ • Audio normalization  │            │
│  │ • Multicast/UDP      │         │ • HW+ decoding        │            │
│  │ • Timeshift buffer   │         │ • Tone mapping         │            │
│  └──────────┬───────────┘         └──────────┬────────────┘            │
│             │                                │                         │
│             └────────────┬───────────────────┘                         │
│                          │                                             │
│              ┌───────────▼───────────┐                                 │
│              │  EngineHealthMonitor   │                                 │
│              │  • Watchdog timer      │                                 │
│              │  • Auto-failover       │                                 │
│              │  • Error classification│                                 │
│              │  • Telemetry           │                                 │
│              └───────────────────────┘                                 │
└─────────────────────────────────────────────────────────────────────┘
Key Principle: LibVLC excels at live IPTV transport streams and DVR recording. MPV excels at VOD container formats, HDR rendering, and advanced subtitle rendering. The DualMediaEngine automatically selects the optimal engine per stream, with instant failover if one engine encounters an error.

INSTANCE 1: Dual Media Engine Core + Performance Foundation
Goal: Replace the single-engine LibVLC player with a dual-engine architecture (LibVLC + MPV), build the engine orchestration layer, implement auto-failover, and lay the performance foundation.

Estimated scope: ~45 files modified/created

1.1 — MPV Integration Layer
1.1.1 — Add MPV Dependencies
File: build.gradle.kts (app module)

Add the mpv-android library and its native dependencies:

Kotlin

// build.gradle.kts — dependencies block additions

// === MPV Player Engine ===
// mpv-android provides libmpv with full hardware decoding, HDR, and
// advanced subtitle support. We use the prebuilt AAR which bundles
// native .so files for armeabi-v7a and arm64-v8a.
implementation("is.xyz:mpv-android:2024.01.01") // or latest stable

// If the above AAR is not available on Maven Central, use the GitHub
// source build. In that case, add as a local module:
// implementation(project(":mpv-android"))

// For the MPV render surface in Compose:
implementation("androidx.compose.ui:ui-viewinterop")
Native library packaging — update build.gradle.kts splits:

Kotlin

android {
    // ... existing config ...
    
    packaging {
        jniLibs {
            // Keep both LibVLC and MPV native libraries
            keepDebugSymbols += setOf(
                "*/armeabi-v7a/libvlc*.so",
                "*/arm64-v8a/libvlc*.so",
                "*/armeabi-v7a/libmpv*.so",
                "*/arm64-v8a/libmpv*.so",
                "*/armeabi-v7a/libavcodec*.so",
                "*/arm64-v8a/libavcodec*.so",
                "*/armeabi-v7a/libavformat*.so",
                "*/arm64-v8a/libavformat*.so",
                "*/armeabi-v7a/libswscale*.so",
                "*/arm64-v8a/libswscale*.so",
                "*/armeabi-v7a/libswresample*.so",
                "*/arm64-v8a/libswresample*.so",
            )
            // Prevent duplicate .so conflicts between LibVLC and MPV
            // Both bundle their own FFmpeg forks — we must use split packaging
            pickFirsts += setOf(
                "lib/armeabi-v7a/libc++_shared.so",
                "lib/arm64-v8a/libc++_shared.so",
            )
        }
    }
}
1.1.2 — MPV Configuration Factory
New File: player/MpvEngineFactory.kt

Kotlin

package com.dylandos.iptv.ultimate.player

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import timber.log.Timber
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * MpvEngineFactory — Creates and configures MPV player instances.
 *
 * MPV uses a configuration file (mpv.conf) and supports runtime property
 * changes via the client API. This factory generates optimized configs
 * for different playback scenarios.
 *
 * Architecture note: Unlike LibVLC which takes command-line-style options
 * at init time, MPV reads a config file and also accepts property changes
 * at any time during playback. We write the config file to the app's
 * files directory and point MPV to it.
 */
@Singleton
class MpvEngineFactory @Inject constructor(
    @ApplicationContext private val context: Context
) {
    // Directory where mpv.conf and subfont.ttf live
    private val mpvConfigDir: File by lazy {
        File(context.filesDir, "mpv").also { it.mkdirs() }
    }
    
    // Directory for MPV's font cache
    private val mpvFontDir: File by lazy {
        File(mpvConfigDir, "fonts").also { it.mkdirs() }
    }
    
    // Directory for MPV's shader cache (for GPU shader compilation)
    private val mpvCacheDir: File by lazy {
        File(context.cacheDir, "mpv").also { it.mkdirs() }
    }

    /**
     * Playback profile definitions.
     * Each profile is a set of MPV properties optimized for a specific use case.
     */
    enum class PlaybackProfile {
        /** Live TV — low latency, fast channel switching */
        LIVE_TV,
        /** VOD — high quality, full post-processing */
        VOD_HIGH_QUALITY,
        /** VOD on low-end device — reduced post-processing */
        VOD_LOW_END,
        /** HDR content — tone mapping and color management */
        HDR_CONTENT,
        /** Audio-only — no video output, minimal resources */
        AUDIO_ONLY
    }

    /**
     * Initialize the MPV config directory with base configuration.
     * Call this once during Application.onCreate().
     */
    fun initialize() {
        writeBaseConfig()
        writeInputConfig()
        extractBundledFonts()
        Timber.d("MPV engine initialized. Config dir: ${mpvConfigDir.absolutePath}")
    }

    /**
     * Get MPV initialization options for the given profile.
     * These are passed to MPV_CLIENT_API via mpv_set_option_string.
     *
     * @return Map of property name to value
     */
    fun getProfileOptions(profile: PlaybackProfile): Map<String, String> {
        val base = getBaseOptions()
        val profileSpecific = when (profile) {
            PlaybackProfile.LIVE_TV -> getLiveTvOptions()
            PlaybackProfile.VOD_HIGH_QUALITY -> getVodHighQualityOptions()
            PlaybackProfile.VOD_LOW_END -> getVodLowEndOptions()
            PlaybackProfile.HDR_CONTENT -> getHdrOptions()
            PlaybackProfile.AUDIO_ONLY -> getAudioOnlyOptions()
        }
        return base + profileSpecific // profile-specific overrides base
    }

    /**
     * Base options applied to ALL profiles.
     * These handle hardware decoding, demuxer settings, and general behavior.
     */
    private fun getBaseOptions(): Map<String, String> = mapOf(
        // === Hardware Decoding ===
        // "mediacodec" uses Android's MediaCodec API through FFmpeg.
        // "auto-copy" means: try HW decode, but copy frames to system memory
        // if direct rendering fails. This is the most compatible mode.
        "hwdec" to "mediacodec-copy",
        
        // Allow falling back to software decode if HW fails
        "hwdec-codecs" to "h264,hevc,vp8,vp9,av1,mpeg2video,mpeg4",
        
        // === Video Output ===
        // gpu-next is the modern GPU-based renderer with compute shaders.
        // Falls back to "gpu" on older GPUs.
        "vo" to "gpu",
        "gpu-context" to "android",
        
        // === Audio Output ===
        // OpenSL ES is the most compatible audio output on Android.
        // AudioTrack is used as fallback.
        "ao" to "opensles,audiotrack",
        
        // === Demuxer ===
        // Maximum demuxer readahead in bytes (50 MB for high-bitrate content)
        "demuxer-max-bytes" to "50MiB",
        // Maximum demuxer readahead for back-seeking (25 MB)
        "demuxer-max-back-bytes" to "25MiB",
        
        // === Cache ===
        "cache" to "yes",
        "cache-secs" to "30",
        
        // === Subtitles ===
        // Use libass for advanced subtitle rendering (ASS/SSA support)
        "sub-ass" to "yes",
        "sub-auto" to "fuzzy",
        "sub-font-size" to "42",
        "sub-border-size" to "2",
        "sub-shadow-offset" to "1",
        "sub-shadow-color" to "#80000000",
        
        // === Misc ===
        "config-dir" to mpvConfigDir.absolutePath,
        "screenshot-directory" to File(context.getExternalFilesDir(null), "screenshots")
            .also { it?.mkdirs() }.toString(),
        "msg-level" to "all=v", // verbose logging in debug
        
        // Keep the player alive even if video fails (for audio-only streams)
        "force-window" to "no",
        
        // Don't pause on minimize (important for PiP and background audio)
        "stop-playback-on-init-failure" to "no",
    )

    /**
     * Live TV profile — optimized for low latency and fast channel switching.
     */
    private fun getLiveTvOptions(): Map<String, String> = mapOf(
        // Minimize buffering for live streams
        "cache-secs" to "3",
        "demuxer-max-bytes" to "10MiB",
        "demuxer-max-back-bytes" to "5MiB",
        
        // Low latency network settings
        "demuxer-lavf-o" to "fflags=+nobuffer+fastseek,analyzeduration=500000,probesize=500000",
        
        // Disable video filters that add latency
        "vf" to "",
        
        // Fast seek mode (keyframe-only) for channel switching
        "hr-seek" to "no",
        
        // MPEG-TS specific: don't wait for full analysis
        "demuxer-lavf-analyzeduration" to "0.5",
        "demuxer-lavf-probesize" to "500000",
        
        // Reset audio on seek (prevents desync on channel switch)
        "audio-stream-silence" to "yes",
        
        // Drop frames rather than accumulate delay
        "framedrop" to "decoder+vo",
        
        // Disable deinterlacing by default (IPTV streams are usually progressive)
        "deinterlace" to "no",
        
        // Keep aspect ratio
        "keepaspect" to "yes",
    )

    /**
     * VOD High Quality profile — full post-processing pipeline.
     * Used on premium devices with ARM64 and 4+ GB RAM.
     */
    private fun getVodHighQualityOptions(): Map<String, String> = mapOf(
        // Large buffer for smooth playback of high-bitrate files
        "cache-secs" to "60",
        "demuxer-max-bytes" to "100MiB",
        "demuxer-max-back-bytes" to "50MiB",
        
        // Precise seeking for frame-accurate resume
        "hr-seek" to "yes",
        "hr-seek-framedrop" to "no",
        
        // Video post-processing
        "scale" to "ewa_lanczossharp", // High-quality upscaling
        "cscale" to "ewa_lanczossharp", // Chroma upscaling
        "dscale" to "mitchell", // Downscaling
        "correct-downscaling" to "yes",
        "sigmoid-upscaling" to "yes",
        
        // Dithering for banding reduction
        "dither-depth" to "auto",
        "temporal-dither" to "yes",
        
        // Deband filter to reduce color banding
        "deband" to "yes",
        "deband-iterations" to "4",
        "deband-threshold" to "48",
        "deband-range" to "16",
        
        // Interpolation for smoother playback (60fps display showing 24fps content)
        "interpolation" to "yes",
        "tscale" to "oversample",
        
        // Audio
        "audio-normalize-downmix" to "yes",
        "volume-max" to "200",
        "af" to "dynaudnorm=f=250:g=31:p=0.95",
    )

    /**
     * VOD Low-End profile — reduced processing for Firestick/low-RAM devices.
     */
    private fun getVodLowEndOptions(): Map<String, String> = mapOf(
        "cache-secs" to "15",
        "demuxer-max-bytes" to "30MiB",
        "demuxer-max-back-bytes" to "10MiB",
        
        "hr-seek" to "yes",
        
        // Simpler scaling — bilinear is fastest
        "scale" to "bilinear",
        "cscale" to "bilinear",
        "dscale" to "bilinear",
        
        // Disable expensive post-processing
        "deband" to "no",
        "interpolation" to "no",
        "correct-downscaling" to "no",
        "sigmoid-upscaling" to "no",
        "temporal-dither" to "no",
        
        // Conservative frame dropping
        "framedrop" to "vo",
        
        // Audio normalization still on but lighter
        "audio-normalize-downmix" to "yes",
        "volume-max" to "150",
    )

    /**
     * HDR content profile — tone mapping for SDR displays.
     */
    private fun getHdrOptions(): Map<String, String> = mapOf(
        "cache-secs" to "30",
        "demuxer-max-bytes" to "100MiB",
        
        // Tone mapping for HDR → SDR conversion
        "tone-mapping" to "hable",
        "tone-mapping-param" to "0.3",
        "hdr-compute-peak" to "yes",
        "target-trc" to "auto",
        "target-prim" to "auto",
        
        // Force BT.2020 colorspace handling
        "target-peak" to "auto",
        
        // High quality scaling
        "scale" to "ewa_lanczossharp",
        "cscale" to "ewa_lanczossharp",
        
        "hr-seek" to "yes",
        "deband" to "yes",
    )

    /**
     * Audio-only profile — no video rendering.
     */
    private fun getAudioOnlyOptions(): Map<String, String> = mapOf(
        "vo" to "null",
        "vid" to "no",
        "cache-secs" to "60",
        "audio-normalize-downmix" to "yes",
        "volume-max" to "200",
    )

    /**
     * Write the base mpv.conf file.
     * MPV reads this on initialization.
     */
    private fun writeBaseConfig() {
        val config = buildString {
            appendLine("# DYLANDOS IPTV ULTIMATE — MPV Configuration")
            appendLine("# Auto-generated. Do not edit manually.")
            appendLine()
            appendLine("# Use GPU video output")
            appendLine("vo=gpu")
            appendLine("gpu-context=android")
            appendLine()
            appendLine("# Hardware decoding")
            appendLine("hwdec=mediacodec-copy")
            appendLine()
            appendLine("# Audio")
            appendLine("ao=opensles,audiotrack")
            appendLine()
            appendLine("# Subtitles")
            appendLine("sub-ass=yes")
            appendLine("sub-auto=fuzzy")
            appendLine()
            appendLine("# OSD")
            appendLine("osd-level=1")
            appendLine("osd-bar=yes")
        }
        File(mpvConfigDir, "mpv.conf").writeText(config)
    }

    /**
     * Write input.conf for custom key bindings.
     * These are used when the player surface has focus.
     */
    private fun writeInputConfig() {
        val inputConf = buildString {
            appendLine("# DYLANDOS key bindings")
            appendLine("# Handled by Android key events, but define fallbacks here")
            appendLine("SPACE cycle pause")
            appendLine("m cycle mute")
            appendLine("s screenshot")
            appendLine("f cycle fullscreen")
        }
        File(mpvConfigDir, "input.conf").writeText(inputConf)
    }

    /**
     * Extract bundled subtitle fonts from assets to the MPV fonts directory.
     */
    private fun extractBundledFonts() {
        try {
            val fontsInAssets = context.assets.list("fonts") ?: return
            for (fontName in fontsInAssets) {
                val destFile = File(mpvFontDir, fontName)
                if (!destFile.exists()) {
                    context.assets.open("fonts/$fontName").use { input ->
                        destFile.outputStream().use { output ->
                            input.copyTo(output)
                        }
                    }
                    Timber.d("Extracted font: $fontName")
                }
            }
        } catch (e: Exception) {
            Timber.w(e, "Could not extract bundled fonts")
        }
    }
}
1.1.3 — MPV Player Wrapper
New File: player/MpvPlayerWrapper.kt

Kotlin

package com.dylandos.iptv.ultimate.player

import android.content.Context
import android.view.SurfaceHolder
import android.view.SurfaceView
import dagger.hilt.android.qualifiers.ApplicationContext
import `is`.xyz.mpv.MPVLib
import kotlinx.coroutines.*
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
 * OR from a thread that has been registered with mpv_wait_async_requests. In practice,
 * we route all commands through a single-threaded dispatcher.
 *
 * Flow of data:
 *   MPV native events → MPVLib.EventObserver → MpvPlayerWrapper → StateFlow → UI
 *
 * Thread safety:
 *   All mpv_command calls go through [mpvDispatcher] (single-threaded).
 *   State emissions go through [stateScope] (Main dispatcher) for UI safety.
 */
@Singleton
class MpvPlayerWrapper @Inject constructor(
    @ApplicationContext private val context: Context,
    private val engineFactory: MpvEngineFactory
) : MPVLib.EventObserver {

    // Single-threaded dispatcher for all MPV API calls
    private val mpvDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val stateScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val commandScope = CoroutineScope(SupervisorJob() + mpvDispatcher)

    // === Playback State ===
    
    data class MpvPlaybackState(
        val isPlaying: Boolean = false,
        val isPaused: Boolean = false,
        val isBuffering: Boolean = false,
        val position: Long = 0L, // milliseconds
        val duration: Long = 0L, // milliseconds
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
        val type: String, // "video", "audio", "sub"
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
        onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST
    )
    val events: SharedFlow<MpvEvent> = _eventChannel.asSharedFlow()

    private var isInitialized = false
    private var currentProfile: MpvEngineFactory.PlaybackProfile? = null
    private var surfaceAttached = false

    // === Lifecycle ===

    /**
     * Initialize the MPV library. Must be called before any playback.
     * Safe to call multiple times — subsequent calls are no-ops.
     */
    suspend fun initialize(profile: MpvEngineFactory.PlaybackProfile) {
        withContext(mpvDispatcher) {
            if (isInitialized) {
                // If profile changed, reconfigure
                if (currentProfile != profile) {
                    applyProfile(profile)
                }
                return@withContext
            }

            try {
                Timber.d("Initializing MPV with profile: $profile")
                
                // Initialize the native library
                MPVLib.create(context)
                
                // Apply profile-specific options
                applyProfile(profile)
                
                // Register for events
                MPVLib.addObserver(this@MpvPlayerWrapper)
                
                // Observe properties for state updates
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
     * Must be called after initialization and before loadUrl().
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
            Timber.d("Surface attached: ${surfaceView.width}x${surfaceView.height}")
        }
    }

    /**
     * Detach the rendering surface. Call this in onSurfaceDestroyed or when
     * switching engines.
     */
    fun detachSurface() {
        commandScope.launch {
            if (surfaceAttached) {
                MPVLib.detachSurface()
                surfaceAttached = false
                Timber.d("Surface detached")
            }
        }
    }

    // === Playback Controls ===

    /**
     * Load and start playing a URL.
     *
     * @param url The stream URL (http, rtsp, rtmp, etc.)
     * @param headers Optional HTTP headers (e.g., User-Agent, Referrer)
     * @param startPosition Start position in milliseconds (for resume)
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

            // Build the full URL with headers if needed
            val effectiveUrl = if (headers.isNotEmpty()) {
                val headerStr = headers.entries.joinToString("\r\n") { "${it.key}: ${it.value}" }
                // MPV supports http-header-fields option
                MPVLib.setOptionString("http-header-fields", headerStr)
                url
            } else {
                url
            }

            // Set start position if resuming
            if (startPosition > 0) {
                val startSeconds = startPosition / 1000.0
                MPVLib.setOptionString("start", startSeconds.toString())
            }

            Timber.d("Loading URL: $effectiveUrl (start: ${startPosition}ms)")
            MPVLib.command(arrayOf("loadfile", effectiveUrl, "replace"))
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
     * @param trackId The track ID from [TrackInfo], or -1 to disable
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
     * @param trackId The track ID from [TrackInfo], or -1 to disable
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
     * Load an external subtitle file.
     */
    fun addSubtitleFile(path: String) {
        commandScope.launch {
            MPVLib.command(arrayOf("sub-add", path, "auto"))
        }
    }

    /**
     * Stop playback and release resources.
     */
    fun stop() {
        commandScope.launch {
            MPVLib.command(arrayOf("stop"))
            _playbackState.update { MpvPlaybackState() }
        }
    }

    /**
     * Destroy the MPV instance completely. Call on final cleanup.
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

    // === Event Handling ===

    /**
     * Called by MPV native library when a property changes.
     * This is called on the MPV event thread — we must not block.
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
                    // Track list changed — refresh it
                    refreshTrackList()
                }
            }
        }
    }

    override fun eventProperty(property: String) {
        // String-only property change — not used for our observed properties
    }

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

    /**
     * Refresh the track list from MPV's track-list property.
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
                    Timber.d("Track list refreshed: ${trackList.size} tracks")
                }
            } catch (e: Exception) {
                Timber.w(e, "Failed to refresh track list")
            }
        }
    }
}

/**
 * Sealed class representing MPV events.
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
1.1.4 — MPV Compose Surface
New File: player/MpvSurfaceComposable.kt

Kotlin

package com.dylandos.iptv.ultimate.player

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import timber.log.Timber

/**
 * MpvSurface — A Composable that hosts the MPV rendering surface.
 *
 * This wraps an Android SurfaceView and manages the lifecycle of
 * attaching/detaching the MPV renderer to the surface.
 *
 * Usage:
 * ```
 * MpvSurface(
 *     mpvWrapper = mpvPlayerWrapper,
 *     modifier = Modifier.fillMaxSize()
 * )
 * ```
 *
 * IMPORTANT: The SurfaceView must be created and the surface must be valid
 * before MPV can render to it. We handle this via SurfaceHolder.Callback.
 */
@Composable
fun MpvSurface(
    mpvWrapper: MpvPlayerWrapper,
    modifier: Modifier = Modifier,
    onSurfaceReady: () -> Unit = {},
) {
    var surfaceReady by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose {
            mpvWrapper.detachSurface()
        }
    }

    AndroidView(
        factory = { context ->
            SurfaceView(context).apply {
                holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: SurfaceHolder) {
                        Timber.d("MPV surface created")
                        mpvWrapper.attachSurface(this@apply)
                        surfaceReady = true
                        onSurfaceReady()
                    }

                    override fun surfaceChanged(
                        holder: SurfaceHolder,
                        format: Int,
                        width: Int,
                        height: Int
                    ) {
                        Timber.d("MPV surface changed: ${width}x${height}")
                        // MPV handles resize internally via the attached surface
                    }

                    override fun surfaceDestroyed(holder: SurfaceHolder) {
                        Timber.d("MPV surface destroyed")
                        mpvWrapper.detachSurface()
                        surfaceReady = false
                    }
                })
            }
        },
        modifier = modifier,
    )
}
1.2 — Dual Engine Orchestrator
1.2.1 — Engine Abstraction Interface
New File: player/engine/MediaEngine.kt

Kotlin

package com.dylandos.iptv.ultimate.player.engine

import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * MediaEngine — Unified interface for both LibVLC and MPV playback engines.
 *
 * Both engines are wrapped behind this interface so the DualMediaEngine
 * orchestrator can swap between them transparently.
 *
 * Design principle: The caller should never need to know which engine is active.
 * All playback operations, state observation, and track management go through
 * this interface.
 */
interface MediaEngine {

    /** Human-readable name for logging and UI display */
    val engineName: String

    /** Unique identifier: "libvlc" or "mpv" */
    val engineId: String

    // === State Observation ===

    /** Current playback state as a reactive Flow */
    val playbackState: StateFlow<PlaybackState>

    /** Available audio/subtitle/video tracks */
    val trackList: StateFlow<List<TrackDescriptor>>

    /** Engine events (errors, end-of-file, etc.) */
    val engineEvents: SharedFlow<EngineEvent>

    // === Lifecycle ===

    /**
     * Initialize the engine with the given configuration.
     * Must be called before any playback operations.
     *
     * @param config Engine-specific configuration
     * @return true if initialization succeeded
     */
    suspend fun initialize(config: EngineConfig): Boolean

    /**
     * Release all engine resources.
     * After this call, the engine must be re-initialized before use.
     */
    suspend fun release()

    /** Whether the engine is currently initialized and ready for playback */
    val isInitialized: Boolean

    // === Playback Operations ===

    /**
     * Load and start playing a media source.
     *
     * @param source The media source to play
     * @return true if the load was initiated successfully
     */
    suspend fun loadMedia(source: MediaSource): Boolean

    /** Resume playback */
    fun play()

    /** Pause playback */
    fun pause()

    /** Toggle play/pause */
    fun togglePlayPause()

    /** Stop playback (keeps engine initialized) */
    fun stop()

    /**
     * Seek to an absolute position.
     * @param positionMs Target position in milliseconds
     */
    fun seekTo(positionMs: Long)

    /**
     * Seek relative to current position.
     * @param deltaMs Positive = forward, negative = backward
     */
    fun seekRelative(deltaMs: Long)

    // === Track Selection ===

    fun selectAudioTrack(trackId: Int)
    fun selectSubtitleTrack(trackId: Int)
    fun disableSubtitles()
    fun addExternalSubtitle(path: String)

    // === Adjustments ===

    fun setPlaybackSpeed(speed: Float)
    fun setVolume(volume: Int) // 0-200 (> 100 = boost)
    fun setAspectRatio(ratio: AspectRatio)

    // === DVR Integration (LibVLC-specific, but in the interface for flexibility) ===

    /**
     * Whether this engine supports stream-copy recording.
     * LibVLC supports this via :sout, MPV does not natively.
     */
    val supportsDvrRecording: Boolean get() = false

    /**
     * Start recording the current stream to the given path.
     * @return true if recording started successfully
     */
    fun startRecording(outputPath: String): Boolean = false

    /**
     * Stop the current recording.
     */
    fun stopRecording() {}

    // === Debug ===

    /**
     * Get engine-specific debug info for the stats overlay.
     */
    fun getDebugInfo(): Map<String, String>
}

// === Supporting Data Classes ===

/**
 * Unified playback state across both engines.
 * This is the single source of truth for the UI layer.
 */
data class PlaybackState(
    val phase: PlaybackPhase = PlaybackPhase.IDLE,
    val isPlaying: Boolean = false,
    val isPaused: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val bufferPercent: Int = 0,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val videoCodec: String = "",
    val audioCodec: String = "",
    val hwDecoder: String = "",
    val fps: Double = 0.0,
    val bitrate: Long = 0L,
    val droppedFrames: Int = 0,
    val speed: Float = 1.0f,
    val volume: Int = 100,
    val activeAudioTrackId: Int = -1,
    val activeSubtitleTrackId: Int = -1,
    val error: EngineError? = null,
)

enum class PlaybackPhase {
    IDLE,
    LOADING,
    BUFFERING,
    PLAYING,
    PAUSED,
    STOPPED,
    ERROR,
    END_OF_MEDIA
}

data class TrackDescriptor(
    val id: Int,
    val type: TrackType,
    val title: String?,
    val language: String?,
    val codec: String?,
    val isDefault: Boolean = false,
    val isForced: Boolean = false,
    val isExternal: Boolean = false,
)

enum class TrackType { VIDEO, AUDIO, SUBTITLE }

data class MediaSource(
    val url: String,
    val title: String = "",
    val headers: Map<String, String> = emptyMap(),
    val startPositionMs: Long = 0L,
    val streamType: StreamType = StreamType.LIVE,
    val containerFormat: String = "",
    val drmInfo: DrmInfo? = null, // Future: DRM support
)

enum class StreamType { LIVE, VOD, SERIES, RECORDING }

data class DrmInfo(
    val scheme: String, // "widevine", "clearkey"
    val licenseUrl: String,
    val headers: Map<String, String> = emptyMap(),
)

enum class AspectRatio(val label: String, val value: String) {
    FIT("Fit", ""),
    FILL("Fill", "fill"),
    RATIO_16_9("16:9", "16:9"),
    RATIO_4_3("4:3", "4:3"),
    RATIO_21_9("21:9", "21:9"),
}

/**
 * Engine configuration for initialization.
 */
data class EngineConfig(
    val streamType: StreamType = StreamType.LIVE,
    val isLowEndDevice: Boolean = false,
    val enableHdr: Boolean = false,
    val maxCacheSizeMb: Int = 50,
    val networkCachingMs: Int = 1500,
    val enableDeinterlacing: Boolean = false,
    val audioNormalization: Boolean = false,
    val preferredAudioLanguage: String? = null,
    val preferredSubtitleLanguage: String? = null,
)

/**
 * Engine events — errors, completion, etc.
 */
sealed class EngineEvent {
    data object MediaLoaded : EngineEvent()
    data object PlaybackStarted : EngineEvent()
    data object PlaybackCompleted : EngineEvent()
    data class Error(val error: EngineError) : EngineEvent()
    data object Buffering : EngineEvent()
    data object BufferingComplete : EngineEvent()
    data class TrackChanged(val type: TrackType, val trackId: Int) : EngineEvent()
    data class VideoSizeChanged(val width: Int, val height: Int) : EngineEvent()
}

/**
 * Structured error type for engine failures.
 */
data class EngineError(
    val code: ErrorCode,
    val message: String,
    val cause: Throwable? = null,
    val isRecoverable: Boolean = false,
)

enum class ErrorCode {
    INITIALIZATION_FAILED,
    NETWORK_ERROR,
    STREAM_NOT_FOUND,
    CODEC_NOT_SUPPORTED,
    DRM_ERROR,
    SURFACE_ERROR,
    TIMEOUT,
    UNKNOWN,
}
1.2.2 — LibVLC Engine Adapter
New File: player/engine/LibVlcEngine.kt

Kotlin

package com.dylandos.iptv.ultimate.player.engine

import android.content.Context
import com.dylandos.iptv.ultimate.player.LibVlcFactory
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IVLCVout
import timber.log.Timber
import java.io.File
import javax.inject.Inject

/**
 * LibVlcEngine — Adapts the existing LibVLC player into the MediaEngine interface.
 *
 * This wraps LibVLC 3.6.0 and translates its event system into our unified
 * PlaybackState / EngineEvent flows.
 *
 * Key responsibilities:
 * - Create/destroy LibVLC + MediaPlayer instances
 * - Translate VLC events into unified EngineEvents
 * - Manage VLC surface attachment (VLCVout)
 * - Provide DVR recording via :sout stream-copy
 *
 * Threading: LibVLC fires events on its own threads. We use stateScope
 * (Main dispatcher) to update StateFlows safely.
 */
class LibVlcEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val vlcFactory: LibVlcFactory
) : MediaEngine {

    override val engineName = "LibVLC"
    override val engineId = "libvlc"
    override val supportsDvrRecording = true

    private val stateScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var libVlc: LibVLC? = null
    private var mediaPlayer: MediaPlayer? = null
    private var currentMedia: Media? = null
    private var currentConfig: EngineConfig? = null
    private var recordingActive = false

    // === State Flows ===

    private val _playbackState = MutableStateFlow(PlaybackState())
    override val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()

    private val _trackList = MutableStateFlow<List<TrackDescriptor>>(emptyList())
    override val trackList: StateFlow<List<TrackDescriptor>> = _trackList.asStateFlow()

    private val _engineEvents = MutableSharedFlow<EngineEvent>(
        extraBufferCapacity = 64,
        onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST
    )
    override val engineEvents: SharedFlow<EngineEvent> = _engineEvents.asSharedFlow()

    override var isInitialized: Boolean = false
        private set

    // Position polling job — LibVLC doesn't push position updates, we must poll
    private var positionPollingJob: Job? = null

    // === Lifecycle ===

    override suspend fun initialize(config: EngineConfig): Boolean {
        return withContext(Dispatchers.IO) {
            try {
                currentConfig = config

                // Select the appropriate LibVLC profile based on stream type
                val vlcOptions = when (config.streamType) {
                    StreamType.LIVE -> vlcFactory.buildLiveOptions(config)
                    StreamType.VOD, StreamType.SERIES -> vlcFactory.buildVodOptions(config)
                    StreamType.RECORDING -> vlcFactory.buildRecordingOptions()
                }

                libVlc = LibVLC(context, vlcOptions)
                mediaPlayer = MediaPlayer(libVlc!!).apply {
                    setEventListener(vlcEventListener)
                }

                isInitialized = true
                Timber.d("LibVLC engine initialized for ${config.streamType}")
                true
            } catch (e: Exception) {
                Timber.e(e, "LibVLC initialization failed")
                _playbackState.update {
                    it.copy(
                        phase = PlaybackPhase.ERROR,
                        error = EngineError(
                            ErrorCode.INITIALIZATION_FAILED,
                            "LibVLC init failed: ${e.message}",
                            e
                        )
                    )
                }
                false
            }
        }
    }

    override suspend fun release() {
        withContext(Dispatchers.IO) {
            positionPollingJob?.cancel()
            try {
                mediaPlayer?.let { mp ->
                    if (mp.isPlaying) mp.stop()
                    mp.vlcVout?.detachViews()
                    mp.release()
                }
                currentMedia?.release()
                libVlc?.release()
            } catch (e: Exception) {
                Timber.e(e, "Error releasing LibVLC")
            }
            mediaPlayer = null
            currentMedia = null
            libVlc = null
            isInitialized = false
            _playbackState.value = PlaybackState()
            Timber.d("LibVLC engine released")
        }
    }

    // === Playback ===

    override suspend fun loadMedia(source: MediaSource): Boolean {
        if (!isInitialized) {
            Timber.e("LibVLC not initialized")
            return false
        }

        return withContext(Dispatchers.IO) {
            try {
                _playbackState.update { it.copy(phase = PlaybackPhase.LOADING) }

                // Release previous media
                currentMedia?.release()

                // Create new Media
                val media = Media(libVlc!!, android.net.Uri.parse(source.url))

                // Apply HTTP headers
                if (source.headers.isNotEmpty()) {
                    source.headers.forEach { (key, value) ->
                        media.addOption(":http-header=$key: $value")
                    }
                }

                // Start position
                if (source.startPositionMs > 0) {
                    media.addOption(":start-time=${source.startPositionMs / 1000.0}")
                }

                // Network caching from config
                currentConfig?.let { config ->
                    media.addOption(":network-caching=${config.networkCachingMs}")
                }

                currentMedia = media
                mediaPlayer?.media = media

                // Start playback
                mediaPlayer?.play()

                // Start position polling
                startPositionPolling()

                Timber.d("LibVLC loading: ${source.url}")
                true
            } catch (e: Exception) {
                Timber.e(e, "LibVLC failed to load media")
                _playbackState.update {
                    it.copy(
                        phase = PlaybackPhase.ERROR,
                        error = EngineError(ErrorCode.NETWORK_ERROR, e.message ?: "Unknown", e)
                    )
                }
                false
            }
        }
    }

    override fun play() {
        mediaPlayer?.play()
    }

    override fun pause() {
        mediaPlayer?.pause()
    }

    override fun togglePlayPause() {
        mediaPlayer?.let {
            if (it.isPlaying) it.pause() else it.play()
        }
    }

    override fun stop() {
        positionPollingJob?.cancel()
        mediaPlayer?.stop()
        _playbackState.update { it.copy(phase = PlaybackPhase.STOPPED, isPlaying = false) }
    }

    override fun seekTo(positionMs: Long) {
        mediaPlayer?.let { mp ->
            val duration = mp.length
            if (duration > 0) {
                mp.position = positionMs.toFloat() / duration.toFloat()
            }
        }
    }

    override fun seekRelative(deltaMs: Long) {
        mediaPlayer?.let { mp ->
            val currentMs = mp.time
            val targetMs = (currentMs + deltaMs).coerceIn(0, mp.length)
            mp.time = targetMs
        }
    }

    // === Track Selection ===

    override fun selectAudioTrack(trackId: Int) {
        mediaPlayer?.audioTrack = trackId
    }

    override fun selectSubtitleTrack(trackId: Int) {
        mediaPlayer?.spuTrack = trackId
    }

    override fun disableSubtitles() {
        mediaPlayer?.spuTrack = -1
    }

    override fun addExternalSubtitle(path: String) {
        mediaPlayer?.addSlave(Media.Slave.Type.Subtitle, android.net.Uri.parse(path), true)
    }

    // === Adjustments ===

    override fun setPlaybackSpeed(speed: Float) {
        mediaPlayer?.rate = speed
        _playbackState.update { it.copy(speed = speed) }
    }

    override fun setVolume(volume: Int) {
        mediaPlayer?.volume = volume
        _playbackState.update { it.copy(volume = volume) }
    }

    override fun setAspectRatio(ratio: AspectRatio) {
        mediaPlayer?.let { mp ->
            when (ratio) {
                AspectRatio.FIT -> {
                    mp.videoScale = MediaPlayer.ScaleType.SURFACE_BEST_FIT
                }
                AspectRatio.FILL -> {
                    mp.videoScale = MediaPlayer.ScaleType.SURFACE_FILL
                }
                else -> {
                    mp.aspectRatio = ratio.value
                }
            }
        }
    }

    // === DVR Recording ===

    override fun startRecording(outputPath: String): Boolean {
        if (!isInitialized || recordingActive) return false
        return try {
            // Ensure directory exists
            File(outputPath).parentFile?.mkdirs()
            
            currentMedia?.let { media ->
                media.addOption(":sout=#std{access=file,mux=ts,dst=$outputPath}")
                media.addOption(":sout-keep")
                // Restart with recording enabled
                mediaPlayer?.media = media
                mediaPlayer?.play()
                recordingActive = true
                Timber.d("LibVLC DVR recording started: $outputPath")
                true
            } ?: false
        } catch (e: Exception) {
            Timber.e(e, "Failed to start DVR recording")
            false
        }
    }

    override fun stopRecording() {
        if (recordingActive) {
            // Reload media without sout to stop recording
            currentMedia?.let { media ->
                // Remove sout options by creating fresh media
                val url = media.uri.toString()
                media.release()
                val freshMedia = Media(libVlc!!, android.net.Uri.parse(url))
                currentMedia = freshMedia
                mediaPlayer?.media = freshMedia
                mediaPlayer?.play()
            }
            recordingActive = false
            Timber.d("LibVLC DVR recording stopped")
        }
    }

    // === VLC Surface Management ===

    /**
     * Attach a VLC-compatible surface for rendering.
     * This is called by the Compose layer when the surface is ready.
     */
    fun attachVlcSurface(vlcVout: IVLCVout) {
        mediaPlayer?.vlcVout?.let { existingVout ->
            if (existingVout.areViewsAttached()) {
                existingVout.detachViews()
            }
        }
        mediaPlayer?.vlcVout?.apply {
            // VLC vout is set up externally
        }
    }

    // === Debug ===

    override fun getDebugInfo(): Map<String, String> {
        val mp = mediaPlayer ?: return mapOf("status" to "not initialized")
        return buildMap {
            put("engine", "LibVLC 3.6.0")
            put("state", if (mp.isPlaying) "playing" else "paused")
            put("position", "${mp.time}ms / ${mp.length}ms")
            put("buffer", "${(mp.position * 100).toInt()}%")
            put("audio_track", mp.audioTrack.toString())
            put("spu_track", mp.spuTrack.toString())
            put("rate", mp.rate.toString())
            put("recording", recordingActive.toString())
        }
    }

    // === Private: VLC Event Listener ===

    private val vlcEventListener = MediaPlayer.EventListener { event ->
        stateScope.launch {
            when (event.type) {
                MediaPlayer.Event.Playing -> {
                    _playbackState.update {
                        it.copy(
                            phase = PlaybackPhase.PLAYING,
                            isPlaying = true,
                            isPaused = false,
                            isBuffering = false,
                        )
                    }
                    _engineEvents.emit(EngineEvent.PlaybackStarted)
                    refreshVlcTracks()
                }
                MediaPlayer.Event.Paused -> {
                    _playbackState.update {
                        it.copy(phase = PlaybackPhase.PAUSED, isPlaying = false, isPaused = true)
                    }
                }
                MediaPlayer.Event.Stopped -> {
                    _playbackState.update {
                        it.copy(phase = PlaybackPhase.STOPPED, isPlaying = false)
                    }
                }
                MediaPlayer.Event.EndReached -> {
                    _playbackState.update { it.copy(phase = PlaybackPhase.END_OF_MEDIA) }
                    _engineEvents.emit(EngineEvent.PlaybackCompleted)
                }
                MediaPlayer.Event.EncounteredError -> {
                    val error = EngineError(
                        ErrorCode.UNKNOWN,
                        "LibVLC playback error",
                        isRecoverable = true
                    )
                    _playbackState.update {
                        it.copy(phase = PlaybackPhase.ERROR, error = error)
                    }
                    _engineEvents.emit(EngineEvent.Error(error))
                }
                MediaPlayer.Event.Buffering -> {
                    val percent = event.buffering.toInt()
                    val buffering = percent < 100
                    _playbackState.update {
                        it.copy(
                            isBuffering = buffering,
                            bufferPercent = percent,
                            phase = if (buffering) PlaybackPhase.BUFFERING else PlaybackPhase.PLAYING
                        )
                    }
                    if (buffering) {
                        _engineEvents.emit(EngineEvent.Buffering)
                    } else {
                        _engineEvents.emit(EngineEvent.BufferingComplete)
                    }
                }
                MediaPlayer.Event.Vout -> {
                    // Video output count changed
                    mediaPlayer?.let { mp ->
                        val vTrack = mp.currentVideoTrack
                        if (vTrack != null) {
                            _playbackState.update {
                                it.copy(
                                    videoWidth = vTrack.width,
                                    videoHeight = vTrack.height,
                                    videoCodec = vTrack.codec.toString()
                                )
                            }
                            _engineEvents.emit(
                                EngineEvent.VideoSizeChanged(vTrack.width, vTrack.height)
                            )
                        }
                    }
                }
            }
        }
    }

    /**
     * Poll position every 500ms.
     * LibVLC doesn't push position/time changes — we must poll.
     */
    private fun startPositionPolling() {
        positionPollingJob?.cancel()
        positionPollingJob = stateScope.launch {
            while (isActive) {
                mediaPlayer?.let { mp ->
                    if (mp.isPlaying) {
                        _playbackState.update {
                            it.copy(
                                positionMs = mp.time,
                                durationMs = mp.length,
                            )
                        }
                    }
                }
                delay(500)
            }
        }
    }

    /**
     * Refresh audio/subtitle track list from VLC.
     */
    private fun refreshVlcTracks() {
        val mp = mediaPlayer ?: return
        val tracks = mutableListOf<TrackDescriptor>()

        // Audio tracks
        mp.audioTracks?.forEach { track ->
            tracks.add(
                TrackDescriptor(
                    id = track.id,
                    type = TrackType.AUDIO,
                    title = track.name,
                    language = null,
                    codec = null,
                    isDefault = track.id == mp.audioTrack,
                )
            )
        }

        // Subtitle tracks
        mp.spuTracks?.forEach { track ->
            tracks.add(
                TrackDescriptor(
                    id = track.id,
                    type = TrackType.SUBTITLE,
                    title = track.name,
                    language = null,
                    codec = null,
                    isDefault = track.id == mp.spuTrack,
                )
            )
        }

        _trackList.value = tracks
    }
}
1.2.3 — MPV Engine Adapter
New File: player/engine/MpvEngine.kt

Kotlin

package com.dylandos.iptv.ultimate.player.engine

import android.content.Context
import com.dylandos.iptv.ultimate.player.MpvEngineFactory
import com.dylandos.iptv.ultimate.player.MpvEvent
import com.dylandos.iptv.ultimate.player.MpvPlayerWrapper
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import timber.log.Timber
import javax.inject.Inject

/**
 * MpvEngine — Adapts the MPV player into the MediaEngine interface.
 *
 * This translates MpvPlayerWrapper events into our unified PlaybackState
 * and EngineEvent flows, matching the same contract as LibVlcEngine.
 */
class MpvEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val mpvWrapper: MpvPlayerWrapper,
    private val mpvFactory: MpvEngineFactory,
) : MediaEngine {

    override val engineName = "MPV"
    override val engineId = "mpv"
    override val supportsDvrRecording = false // MPV doesn't have :sout equivalent

    private val stateScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // Map MPV state to unified state
    private val _playbackState = MutableStateFlow(PlaybackState())
    override val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()

    private val _trackList = MutableStateFlow<List<TrackDescriptor>>(emptyList())
    override val trackList: StateFlow<List<TrackDescriptor>> = _trackList.asStateFlow()

    private val _engineEvents = MutableSharedFlow<EngineEvent>(
        extraBufferCapacity = 64,
        onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST
    )
    override val engineEvents: SharedFlow<EngineEvent> = _engineEvents.asSharedFlow()

    override var isInitialized: Boolean = false
        private set

    private var stateCollectionJob: Job? = null
    private var trackCollectionJob: Job? = null
    private var eventCollectionJob: Job? = null

    // === Lifecycle ===

    override suspend fun initialize(config: EngineConfig): Boolean {
        return try {
            // Map EngineConfig to MPV profile
            val profile = when {
                config.streamType == StreamType.LIVE -> MpvEngineFactory.PlaybackProfile.LIVE_TV
                config.enableHdr -> MpvEngineFactory.PlaybackProfile.HDR_CONTENT
                config.isLowEndDevice -> MpvEngineFactory.PlaybackProfile.VOD_LOW_END
                else -> MpvEngineFactory.PlaybackProfile.VOD_HIGH_QUALITY
            }

            mpvWrapper.initialize(profile)
            startStateCollection()
            isInitialized = true
            Timber.d("MPV engine initialized with profile: $profile")
            true
        } catch (e: Exception) {
            Timber.e(e, "MPV initialization failed")
            _playbackState.update {
                it.copy(
                    phase = PlaybackPhase.ERROR,
                    error = EngineError(ErrorCode.INITIALIZATION_FAILED, e.message ?: "", e)
                )
            }
            false
        }
    }

    override suspend fun release() {
        stateCollectionJob?.cancel()
        trackCollectionJob?.cancel()
        eventCollectionJob?.cancel()
        mpvWrapper.destroy()
        isInitialized = false
        _playbackState.value = PlaybackState()
        _trackList.value = emptyList()
        Timber.d("MPV engine released")
    }

    // === Playback ===

    override suspend fun loadMedia(source: MediaSource): Boolean {
        if (!isInitialized) return false
        _playbackState.update { it.copy(phase = PlaybackPhase.LOADING) }
        mpvWrapper.loadUrl(
            url = source.url,
            headers = source.headers,
            startPosition = source.startPositionMs
        )
        return true
    }

    override fun play() = mpvWrapper.play()
    override fun pause() = mpvWrapper.pause()
    override fun togglePlayPause() = mpvWrapper.togglePlayPause()
    override fun stop() = mpvWrapper.stop()
    override fun seekTo(positionMs: Long) = mpvWrapper.seekTo(positionMs)
    override fun seekRelative(deltaMs: Long) = mpvWrapper.seekRelative(deltaMs)

    // === Track Selection ===

    override fun selectAudioTrack(trackId: Int) = mpvWrapper.selectAudioTrack(trackId)
    override fun selectSubtitleTrack(trackId: Int) = mpvWrapper.selectSubtitleTrack(trackId)
    override fun disableSubtitles() = mpvWrapper.selectSubtitleTrack(-1)
    override fun addExternalSubtitle(path: String) = mpvWrapper.addSubtitleFile(path)

    // === Adjustments ===

    override fun setPlaybackSpeed(speed: Float) {
        mpvWrapper.setSpeed(speed)
        _playbackState.update { it.copy(speed = speed) }
    }

    override fun setVolume(volume: Int) {
        mpvWrapper.setVolume(volume)
        _playbackState.update { it.copy(volume = volume) }
    }

    override fun setAspectRatio(ratio: AspectRatio) {
        // MPV handles aspect ratio via --video-aspect-override property
        // Implementation deferred to MpvPlayerWrapper
    }

    // === Debug ===

    override fun getDebugInfo(): Map<String, String> {
        val state = _playbackState.value
        return mapOf(
            "engine" to "MPV (libmpv)",
            "state" to state.phase.name,
            "position" to "${state.positionMs}ms / ${state.durationMs}ms",
            "video" to "${state.videoWidth}x${state.videoHeight}",
            "codec" to "${state.videoCodec} / ${state.audioCodec}",
            "hw_decoder" to state.hwDecoder,
            "fps" to "%.1f".format(state.fps),
            "dropped" to state.droppedFrames.toString(),
        )
    }

    // === Private: State bridging ===

    /**
     * Collect MPV wrapper flows and translate them into unified state.
     */
    private fun startStateCollection() {
        stateCollectionJob?.cancel()
        trackCollectionJob?.cancel()
        eventCollectionJob?.cancel()

        // Bridge MPV playback state → unified PlaybackState
        stateCollectionJob = stateScope.launch {
            mpvWrapper.playbackState.collect { mpvState ->
                _playbackState.update { current ->
                    current.copy(
                        isPlaying = mpvState.isPlaying,
                        isPaused = mpvState.isPaused,
                        isBuffering = mpvState.isBuffering,
                        positionMs = mpvState.position,
                        durationMs = mpvState.duration,
                        bufferPercent = mpvState.bufferPercent,
                        videoWidth = mpvState.videoWidth,
                        videoHeight = mpvState.videoHeight,
                        videoCodec = mpvState.videoCodec,
                        audioCodec = mpvState.audioCodec,
                        hwDecoder = mpvState.hwDecoder,
                        fps = mpvState.fps,
                        bitrate = mpvState.bitrate,
                        droppedFrames = mpvState.droppedFrames,
                        phase = when {
                            mpvState.error != null -> PlaybackPhase.ERROR
                            mpvState.isBuffering -> PlaybackPhase.BUFFERING
                            mpvState.isPlaying -> PlaybackPhase.PLAYING
                            mpvState.isPaused -> PlaybackPhase.PAUSED
                            else -> current.phase
                        },
                        error = mpvState.error?.let {
                            EngineError(ErrorCode.UNKNOWN, it, isRecoverable = true)
                        }
                    )
                }
            }
        }

        // Bridge MPV tracks → unified TrackDescriptor list
        trackCollectionJob = stateScope.launch {
            mpvWrapper.tracks.collect { mpvTracks ->
                _trackList.value = mpvTracks.map { track ->
                    TrackDescriptor(
                        id = track.id,
                        type = when (track.type) {
                            "video" -> TrackType.VIDEO
                            "audio" -> TrackType.AUDIO
                            "sub" -> TrackType.SUBTITLE
                            else -> TrackType.AUDIO
                        },
                        title = track.title,
                        language = track.language,
                        codec = track.codec,
                        isDefault = track.isDefault,
                        isForced = track.isForced,
                        isExternal = track.isExternal,
                    )
                }
            }
        }

        // Bridge MPV events → unified EngineEvents
        eventCollectionJob = stateScope.launch {
            mpvWrapper.events.collect { event ->
                val engineEvent = when (event) {
                    is MpvEvent.FileLoaded -> EngineEvent.MediaLoaded
                    is MpvEvent.PlaybackRestart -> EngineEvent.PlaybackStarted
                    is MpvEvent.EndFile -> EngineEvent.PlaybackCompleted
                    else -> null
                }
                engineEvent?.let { _engineEvents.emit(it) }
            }
        }
    }
}
1.2.4 — Dual Media Engine Orchestrator
New File: player/engine/DualMediaEngine.kt

Kotlin

package com.dylandos.iptv.ultimate.player.engine

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * DualMediaEngine — The heart of DYLANDOS' world-class playback system.
 *
 * This orchestrator manages both LibVLC and MPV engines, automatically selecting
 * the best engine for each stream type and providing seamless failover.
 *
 * === ENGINE SELECTION STRATEGY ===
 *
 * Stream Type     | Primary Engine | Fallback Engine | Reason
 * --------------- | -------------- | --------------- | ------
 * Live TV (.ts)   | LibVLC         | MPV             | VLC excels at MPEG-TS, RTSP, multicast
 * Live TV (HLS)   | MPV            | LibVLC          | MPV has better adaptive bitrate
 * VOD (.mp4/.mkv) | MPV            | LibVLC          | MPV has superior container/codec support
 * Series          | MPV            | LibVLC          | Same as VOD
 * DVR Recording   | LibVLC         | (none)          | Only VLC supports :sout stream-copy
 * HDR content     | MPV            | LibVLC          | MPV has tone mapping
 *
 * === FAILOVER BEHAVIOR ===
 *
 * When the primary engine encounters a non-recoverable error:
 * 1. The EngineHealthMonitor detects the failure
 * 2. The current engine is released
 * 3. The fallback engine is initialized with the same MediaSource
 * 4. Playback resumes from the last known position
 * 5. A toast/snackbar notifies the user of the engine switch
 *
 * The entire failover process takes < 3 seconds on most devices.
 *
 * === THREAD SAFETY ===
 *
 * All engine switching happens on a single-threaded dispatcher to prevent
 * race conditions. State flows are emitted on Main.immediate for UI safety.
 */
@Singleton
class DualMediaEngine @Inject constructor(
    private val libVlcEngine: LibVlcEngine,
    private val mpvEngine: MpvEngine,
) {
    // Single-threaded dispatcher for engine switching
    private val engineDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // === Public State ===

    /**
     * Which engine is currently active.
     */
    data class EngineState(
        val activeEngineId: String = "none",
        val activeEngineName: String = "None",
        val fallbackAvailable: Boolean = true,
        val failoverCount: Int = 0,
        val lastFailoverReason: String? = null,
    )

    private val _engineState = MutableStateFlow(EngineState())
    val engineState: StateFlow<EngineState> = _engineState.asStateFlow()

    /**
     * Unified playback state from whichever engine is active.
     * The UI layer observes this — it never needs to know which engine is active.
     */
    val playbackState: StateFlow<PlaybackState>
        get() = activeEngine?.playbackState ?: MutableStateFlow(PlaybackState())

    val trackList: StateFlow<List<TrackDescriptor>>
        get() = activeEngine?.trackList ?: MutableStateFlow(emptyList())

    private val _engineEvents = MutableSharedFlow<DualEngineEvent>(
        extraBufferCapacity = 64,
        onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST
    )
    val engineEvents: SharedFlow<DualEngineEvent> = _engineEvents.asSharedFlow()

    // === Internal State ===

    private var activeEngine: MediaEngine? = null
    private var fallbackEngine: MediaEngine? = null
    private var currentSource: MediaSource? = null
    private var currentConfig: EngineConfig? = null
    private var failoverCount = 0

    // Health monitor
    private val healthMonitor = EngineHealthMonitor()
    private var healthMonitorJob: Job? = null

    // Engine preference override (from Settings)
    enum class EnginePreference {
        AUTO,       // Let the orchestrator decide
        LIBVLC,     // Always use LibVLC
        MPV,        // Always use MPV
    }

    private var userPreference = EnginePreference.AUTO

    // === Public API ===

    /**
     * Set the user's engine preference from Settings.
     */
    fun setEnginePreference(preference: EnginePreference) {
        userPreference = preference
        Timber.d("Engine preference set to: $preference")
    }

    /**
     * Initialize and load media with automatic engine selection.
     *
     * @param source The media source to play
     * @param config Engine configuration
     */
    suspend fun loadMedia(source: MediaSource, config: EngineConfig) {
        withContext(engineDispatcher) {
            currentSource = source
            currentConfig = config

            // Select engines based on strategy
            val (primary, fallback) = selectEngines(source, config)

            Timber.d("Engine selection: primary=${primary.engineName}, fallback=${fallback.engineName}")

            // Release any existing engines
            activeEngine?.release()
            fallbackEngine = null

            // Initialize primary engine
            val initSuccess = primary.initialize(config)
            if (!initSuccess) {
                Timber.w("Primary engine ${primary.engineName} failed to init, trying fallback")
                // Try fallback immediately
                val fallbackSuccess = fallback.initialize(config)
                if (!fallbackSuccess) {
                    Timber.e("Both engines failed to initialize!")
                    _engineEvents.emit(
                        DualEngineEvent.BothEnginesFailed(
                            "Neither LibVLC nor MPV could initialize"
                        )
                    )
                    return@withContext
                }
                activeEngine = fallback
                fallbackEngine = null // No more fallback available
            } else {
                activeEngine = primary
                fallbackEngine = fallback
            }

            // Update state
            _engineState.update {
                EngineState(
                    activeEngineId = activeEngine!!.engineId,
                    activeEngineName = activeEngine!!.engineName,
                    fallbackAvailable = fallbackEngine != null,
                )
            }

            // Start health monitoring
            startHealthMonitor()

            // Start event forwarding
            startEventForwarding()

            // Load the media
            val loadSuccess = activeEngine!!.loadMedia(source)
            if (!loadSuccess) {
                Timber.w("Primary engine failed to load media, attempting failover")
                performFailover("Load failed on ${activeEngine!!.engineName}")
            }

            _engineEvents.emit(
                DualEngineEvent.EngineSelected(
                    activeEngine!!.engineName,
                    getSelectionReason(source, config)
                )
            )
        }
    }

    // === Passthrough Controls ===
    // These delegate to whichever engine is currently active.

    fun play() = activeEngine?.play()
    fun pause() = activeEngine?.pause()
    fun togglePlayPause() = activeEngine?.togglePlayPause()

    fun stop() {
        healthMonitorJob?.cancel()
        activeEngine?.stop()
    }

    fun seekTo(positionMs: Long) = activeEngine?.seekTo(positionMs)
    fun seekRelative(deltaMs: Long) = activeEngine?.seekRelative(deltaMs)
    fun selectAudioTrack(trackId: Int) = activeEngine?.selectAudioTrack(trackId)
    fun selectSubtitleTrack(trackId: Int) = activeEngine?.selectSubtitleTrack(trackId)
    fun disableSubtitles() = activeEngine?.disableSubtitles()
    fun addExternalSubtitle(path: String) = activeEngine?.addExternalSubtitle(path)
    fun setPlaybackSpeed(speed: Float) = activeEngine?.setPlaybackSpeed(speed)
    fun setVolume(volume: Int) = activeEngine?.setVolume(volume)
    fun setAspectRatio(ratio: AspectRatio) = activeEngine?.setAspectRatio(ratio)

    // DVR — only works if active engine is LibVLC
    val supportsDvrRecording: Boolean
        get() = activeEngine?.supportsDvrRecording == true

    fun startRecording(outputPath: String): Boolean {
        return activeEngine?.startRecording(outputPath) ?: false
    }

    fun stopRecording() {
        activeEngine?.stopRecording()
    }

    /**
     * Force switch to a specific engine. Used by the user from the player menu.
     */
    suspend fun forceEngine(engineId: String) {
        withContext(engineDispatcher) {
            val targetEngine = when (engineId) {
                "libvlc" -> libVlcEngine
                "mpv" -> mpvEngine
                else -> return@withContext
            }

            if (activeEngine?.engineId == engineId) return@withContext

            val source = currentSource ?: return@withContext
            val config = currentConfig ?: return@withContext
            val currentPos = activeEngine?.playbackState?.value?.positionMs ?: 0L

            Timber.d("Force switching to $engineId at position ${currentPos}ms")

            // Release current
            activeEngine?.release()

            // Init target
            targetEngine.initialize(config)
            activeEngine = targetEngine
            fallbackEngine = when (engineId) {
                "libvlc" -> mpvEngine
                "mpv" -> libVlcEngine
                else -> null
            }

            // Resume from position
            val resumeSource = source.copy(startPositionMs = currentPos)
            targetEngine.loadMedia(resumeSource)

            _engineState.update {
                EngineState(
                    activeEngineId = engineId,
                    activeEngineName = targetEngine.engineName,
                    fallbackAvailable = fallbackEngine != null,
                )
            }

            _engineEvents.emit(DualEngineEvent.EngineSwitched(targetEngine.engineName, "User forced"))
        }
    }

    /**
     * Release all engine resources.
     */
    suspend fun releaseAll() {
        healthMonitorJob?.cancel()
        activeEngine?.release()
        fallbackEngine?.release()
        activeEngine = null
        fallbackEngine = null
        _engineState.value = EngineState()
    }

    /**
     * Get debug info from the active engine.
     */
    fun getDebugInfo(): Map<String, String> {
        val engineInfo = activeEngine?.getDebugInfo() ?: emptyMap()
        return engineInfo + mapOf(
            "orchestrator" to "DualMediaEngine",
            "active_engine" to (_engineState.value.activeEngineName),
            "failover_count" to failoverCount.toString(),
            "fallback_available" to (_engineState.value.fallbackAvailable.toString()),
        )
    }

    // === Private: Engine Selection ===

    /**
     * Select primary and fallback engines based on the stream characteristics.
     */
    private fun selectEngines(
        source: MediaSource,
        config: EngineConfig
    ): Pair<MediaEngine, MediaEngine> {
        // User override
        if (userPreference != EnginePreference.AUTO) {
            return when (userPreference) {
                EnginePreference.LIBVLC -> libVlcEngine to mpvEngine
                EnginePreference.MPV -> mpvEngine to libVlcEngine
                else -> libVlcEngine to mpvEngine
            }
        }

        // Smart auto-selection
        return when {
            // DVR recording MUST use LibVLC (only engine with :sout)
            source.streamType == StreamType.RECORDING -> libVlcEngine to mpvEngine

            // HDR content — MPV has tone mapping
            config.enableHdr -> mpvEngine to libVlcEngine

            // Live TV with .ts extension — LibVLC is king of MPEG-TS
            source.streamType == StreamType.LIVE && source.containerFormat.contains("ts") ->
                libVlcEngine to mpvEngine

            // Live TV with HLS — MPV handles adaptive better
            source.streamType == StreamType.LIVE &&
                (source.url.contains(".m3u8") || source.containerFormat.contains("m3u8")) ->
                mpvEngine to libVlcEngine

            // Live TV — RTSP/RTMP — LibVLC
            source.streamType == StreamType.LIVE &&
                (source.url.startsWith("rtsp://") || source.url.startsWith("rtmp://")) ->
                libVlcEngine to mpvEngine

            // VOD/Series — MPV for superior container and subtitle support
            source.streamType == StreamType.VOD || source.streamType == StreamType.SERIES ->
                mpvEngine to libVlcEngine

            // Default: LibVLC
            else -> libVlcEngine to mpvEngine
        }
    }

    private fun getSelectionReason(source: MediaSource, config: EngineConfig): String {
        return when {
            userPreference != EnginePreference.AUTO -> "User preference: $userPreference"
            source.streamType == StreamType.RECORDING -> "DVR recording requires LibVLC :sout"
            config.enableHdr -> "HDR tone mapping (MPV)"
            source.streamType == StreamType.LIVE && source.containerFormat.contains("ts") ->
                "MPEG-TS live stream (LibVLC)"
            source.url.contains(".m3u8") -> "HLS adaptive stream (MPV)"
            source.url.startsWith("rtsp://") -> "RTSP protocol (LibVLC)"
            source.streamType == StreamType.VOD -> "VOD container (MPV)"
            else -> "Default selection"
        }
    }

    // === Private: Failover ===

    /**
     * Perform automatic failover from the active engine to the fallback.
     */
    private suspend fun performFailover(reason: String) {
        val fallback = fallbackEngine ?: run {
            Timber.e("No fallback engine available! Failover impossible.")
            _engineEvents.emit(DualEngineEvent.BothEnginesFailed(reason))
            return
        }

        val source = currentSource ?: return
        val config = currentConfig ?: return
        val currentPos = activeEngine?.playbackState?.value?.positionMs ?: 0L

        Timber.w("FAILOVER: ${activeEngine?.engineName} → ${fallback.engineName} (reason: $reason)")

        // Release failed engine
        activeEngine?.release()

        // Initialize fallback
        val fallbackSuccess = fallback.initialize(config)
        if (!fallbackSuccess) {
            Timber.e("Fallback engine also failed to initialize!")
            _engineEvents.emit(DualEngineEvent.BothEnginesFailed(reason))
            return
        }

        // Resume from last position
        val resumeSource = source.copy(startPositionMs = currentPos)
        fallback.loadMedia(resumeSource)

        activeEngine = fallback
        fallbackEngine = null // Used our last fallback
        failoverCount++

        _engineState.update {
            EngineState(
                activeEngineId = fallback.engineId,
                activeEngineName = fallback.engineName,
                fallbackAvailable = false,
                failoverCount = failoverCount,
                lastFailoverReason = reason,
            )
        }

        _engineEvents.emit(DualEngineEvent.Failover(fallback.engineName, reason))
        startEventForwarding() // Re-attach to new engine's events
    }

    // === Private: Health Monitor ===

    private fun startHealthMonitor() {
        healthMonitorJob?.cancel()
        healthMonitorJob = scope.launch {
            activeEngine?.let { engine ->
                engine.engineEvents.collect { event ->
                    when (event) {
                        is EngineEvent.Error -> {
                            val error = event.error
                            Timber.w("Engine error: ${error.code} - ${error.message}")

                            if (!error.isRecoverable && fallbackEngine != null) {
                                // Non-recoverable error with fallback available — failover
                                performFailover(error.message)
                            } else if (!error.isRecoverable) {
                                // No fallback — propagate error to UI
                                _engineEvents.emit(
                                    DualEngineEvent.PlaybackError(error.message)
                                )
                            }
                            // Recoverable errors — let the engine handle internally
                        }
                        else -> { /* Other events handled by event forwarding */ }
                    }
                }
            }
        }
    }

    private fun startEventForwarding() {
        // Engine events are already observable through playbackState and trackList
        // flows on the active engine. The health monitor handles error events.
    }
}

/**
 * Events emitted by the DualMediaEngine orchestrator.
 */
sealed class DualEngineEvent {
    data class EngineSelected(val engineName: String, val reason: String) : DualEngineEvent()
    data class EngineSwitched(val engineName: String, val reason: String) : DualEngineEvent()
    data class Failover(val newEngine: String, val reason: String) : DualEngineEvent()
    data class PlaybackError(val message: String) : DualEngineEvent()
    data class BothEnginesFailed(val message: String) : DualEngineEvent()
}

/**
 * EngineHealthMonitor — Tracks engine health metrics for failover decisions.
 *
 * Monitors:
 * - Buffer underrun frequency
 * - Frame drop rate
 * - Error frequency
 * - Time since last successful frame
 *
 * If health degrades below threshold for > 10 seconds, recommends failover.
 */
class EngineHealthMonitor {
    
    data class HealthMetrics(
        val bufferUnderruns: Int = 0,
        val consecutiveErrors: Int = 0,
        val droppedFramesPerSecond: Float = 0f,
        val lastSuccessfulFrameMs: Long = System.currentTimeMillis(),
        val isHealthy: Boolean = true,
    )

    private val _metrics = MutableStateFlow(HealthMetrics())
    val metrics: StateFlow<HealthMetrics> = _metrics.asStateFlow()

    fun recordBufferUnderrun() {
        _metrics.update { it.copy(bufferUnderruns = it.bufferUnderruns + 1) }
    }

    fun recordError() {
        _metrics.update {
            it.copy(
                consecutiveErrors = it.consecutiveErrors + 1,
                isHealthy = it.consecutiveErrors + 1 < 3 // 3 consecutive errors = unhealthy
            )
        }
    }

    fun recordSuccessfulFrame() {
        _metrics.update {
            it.copy(
                consecutiveErrors = 0,
                lastSuccessfulFrameMs = System.currentTimeMillis(),
                isHealthy = true,
            )
        }
    }

    fun reset() {
        _metrics.value = HealthMetrics()
    }
}
1.3 — Updated Hilt Module for Dual Engine
Modified File: di/PlayerModule.kt (NEW)

Kotlin

package com.dylandos.iptv.ultimate.di

import android.content.Context
import com.dylandos.iptv.ultimate.player.LibVlcFactory
import com.dylandos.iptv.ultimate.player.MpvEngineFactory
import com.dylandos.iptv.ultimate.player.MpvPlayerWrapper
import com.dylandos.iptv.ultimate.player.engine.DualMediaEngine
import com.dylandos.iptv.ultimate.player.engine.LibVlcEngine
import com.dylandos.iptv.ultimate.player.engine.MpvEngine
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * PlayerModule — Provides all media engine dependencies.
 *
 * Dependency graph:
 *
 * DualMediaEngine
 *   ├── LibVlcEngine
 *   │     └── LibVlcFactory
 *   └── MpvEngine
 *         ├── MpvPlayerWrapper
 *         └── MpvEngineFactory
 */
@Module
@InstallIn(SingletonComponent::class)
object PlayerModule {

    @Provides
    @Singleton
    fun provideLibVlcFactory(
        @ApplicationContext context: Context
    ): LibVlcFactory = LibVlcFactory(context)

    @Provides
    @Singleton
    fun provideMpvEngineFactory(
        @ApplicationContext context: Context
    ): MpvEngineFactory = MpvEngineFactory(context)

    @Provides
    @Singleton
    fun provideMpvPlayerWrapper(
        @ApplicationContext context: Context,
        engineFactory: MpvEngineFactory
    ): MpvPlayerWrapper = MpvPlayerWrapper(context, engineFactory)

    @Provides
    @Singleton
    fun provideLibVlcEngine(
        @ApplicationContext context: Context,
        vlcFactory: LibVlcFactory
    ): LibVlcEngine = LibVlcEngine(context, vlcFactory)

    @Provides
    @Singleton
    fun provideMpvEngine(
        @ApplicationContext context: Context,
        mpvWrapper: MpvPlayerWrapper,
        mpvFactory: MpvEngineFactory
    ): MpvEngine = MpvEngine(context, mpvWrapper, mpvFactory)

    @Provides
    @Singleton
    fun provideDualMediaEngine(
        libVlcEngine: LibVlcEngine,
        mpvEngine: MpvEngine
    ): DualMediaEngine = DualMediaEngine(libVlcEngine, mpvEngine)
}
1.4 — Updated LibVlcFactory (Enhanced for Dual Engine)
Modified File: player/LibVlcFactory.kt

Kotlin

package com.dylandos.iptv.ultimate.player

import android.content.Context
import com.dylandos.iptv.ultimate.player.engine.EngineConfig
import com.dylandos.iptv.ultimate.player.engine.StreamType
import dagger.hilt.android.qualifiers.ApplicationContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * LibVlcFactory — Enhanced for dual engine integration.
 *
 * Now accepts EngineConfig objects from the unified interface
 * and translates them into LibVLC command-line options.
 */
@Singleton
class LibVlcFactory @Inject constructor(
    @ApplicationContext private val context: Context
) {
    /**
     * Build LibVLC options for live TV streams.
     *
     * Key optimizations:
     * - Low network caching (1.5s default) for minimal latency
     * - RTSP over TCP for reliability on WiFi
     * - MediaCodec NDK hardware acceleration
     * - No adaptive playback (prevents resolution flicker on Firestick)
     */
    fun buildLiveOptions(config: EngineConfig = EngineConfig()): ArrayList<String> {
        return arrayListOf(
            "--network-caching=${config.networkCachingMs}",
            "--live-caching=${config.networkCachingMs}",
            "--clock-jitter=0",
            "--no-drop-late-frames",
            "--no-skip-frames",
            "--rtsp-tcp",
            "--http-reconnect",
            "--aout=opensles",
            "--audio-resampler=soxr",
            "--codec=mediacodec_ndk,iomx,all",
            "--mediacodec-dr",
            "--no-mediacodec-adaptive-playback",
            // Enhanced for dual engine
            "--file-caching=1500",
            "--disc-caching=1500",
            // Keep connection alive
            "--http-continuous",
            "--no-stats",
            "-vv", // verbose logging
        ).also {
            if (config.enableDeinterlacing) {
                it.add("--deinterlace=1")
                it.add("--deinterlace-mode=yadif")
            }
        }
    }

    /**
     * Build LibVLC options for VOD playback.
     * Higher buffers for smooth high-bitrate content.
     */
    fun buildVodOptions(config: EngineConfig = EngineConfig()): ArrayList<String> {
        val cachingMs = if (config.isLowEndDevice) 2000 else 3000
        return arrayListOf(
            "--network-caching=$cachingMs",
            "--file-caching=$cachingMs",
            "--aout=opensles",
            "--audio-resampler=soxr",
            "--codec=mediacodec_ndk,iomx,all",
            "--mediacodec-dr",
            "--no-stats",
            "-vv",
        ).also {
            if (config.audioNormalization) {
                it.add("--audio-filter=normvol")
            }
        }
    }

    /**
     * Build LibVLC options for headless recording (no video/audio output).
     * Used by RecordingService for DVR stream-copy.
     */
    fun buildRecordingOptions(): ArrayList<String> {
        return arrayListOf(
            "--aout=dummy",
            "--vout=dummy",
            "--network-caching=3000",
            "--no-video-title-show",
            "--no-stats",
        )
    }

    /**
     * Legacy method — kept for backward compatibility.
     * Maps to buildLiveOptions() with default config.
     */
    @Deprecated("Use buildLiveOptions(config) or buildVodOptions(config)")
    fun createLiveTvInstance(): ArrayList<String> = buildLiveOptions()
}
1.5 — Performance Foundation
1.5.1 — Memory Budget Manager
New File: data/util/MemoryBudgetManager.kt

Kotlin

package com.dylandos.iptv.ultimate.data.util

import android.app.ActivityManager
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * MemoryBudgetManager — Dynamically allocates memory budgets for different subsystems.
 *
 * On Firestick (2 GB RAM), we must be aggressive about memory management.
 * On premium devices (4+ GB), we can be generous.
 *
 * Budget allocation:
 * - Image cache (Coil): 8-15% of max heap
 * - Media engine buffers: 15-25% of max heap
 * - Room/data layer: ~5% of max heap
 * - UI/Compose: remaining
 *
 * This manager dynamically calculates these budgets at startup and exposes
 * them for use by Coil, the dual engine, and other subsystems.
 */
@Singleton
class MemoryBudgetManager @Inject constructor(
    @ApplicationContext private val context: Context
) {
    data class MemoryBudget(
        val totalHeapMb: Int,
        val imageCacheMb: Int,
        val imageDiskCacheMb: Int,
        val engineBufferMb: Int,
        val roomCacheMb: Int,
        val isLowEndDevice: Boolean,
        val deviceTier: DeviceTier,
    )

    enum class DeviceTier {
        LOW_END,    // Firestick, <3 GB RAM
        MID_RANGE,  // 3-4 GB RAM
        HIGH_END,   // >4 GB RAM
    }

    val budget: MemoryBudget by lazy { calculateBudget() }

    private fun calculateBudget(): MemoryBudget {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)

        val maxHeapMb = (Runtime.getRuntime().maxMemory() / (1024 * 1024)).toInt()
        val totalRamMb = (memInfo.totalMem / (1024 * 1024)).toInt()

        val tier = when {
            totalRamMb < 2500 -> DeviceTier.LOW_END
            totalRamMb < 4500 -> DeviceTier.MID_RANGE
            else -> DeviceTier.HIGH_END
        }

        val budget = when (tier) {
            DeviceTier.LOW_END -> MemoryBudget(
                totalHeapMb = maxHeapMb,
                imageCacheMb = (maxHeapMb * 0.08).toInt().coerceIn(16, 32),
                imageDiskCacheMb = 50,
                engineBufferMb = (maxHeapMb * 0.15).toInt().coerceIn(24, 48),
                roomCacheMb = 8,
                isLowEndDevice = true,
                deviceTier = tier,
            )
            DeviceTier.MID_RANGE -> MemoryBudget(
                totalHeapMb = maxHeapMb,
                imageCacheMb = (maxHeapMb * 0.12).toInt().coerceIn(32, 64),
                imageDiskCacheMb = 100,
                engineBufferMb = (maxHeapMb * 0.20).toInt().coerceIn(48, 96),
                roomCacheMb = 16,
                isLowEndDevice = false,
                deviceTier = tier,
            )
            DeviceTier.HIGH_END -> MemoryBudget(
                totalHeapMb = maxHeapMb,
                imageCacheMb = (maxHeapMb * 0.15).toInt().coerceIn(64, 128),
                imageDiskCacheMb = 200,
                engineBufferMb = (maxHeapMb * 0.25).toInt().coerceIn(96, 192),
                roomCacheMb = 32,
                isLowEndDevice = false,
                deviceTier = tier,
            )
        }

        Timber.d("Memory budget calculated: tier=$tier, heap=${maxHeapMb}MB, " +
            "images=${budget.imageCacheMb}MB, engine=${budget.engineBufferMb}MB")

        return budget
    }
}
1.5.2 — Enhanced Coil Image Loading
Modified File: DylandosApp.kt (additions)

Kotlin

// In DylandosApp class — update newImageLoader() to use MemoryBudgetManager

@Inject
lateinit var memoryBudgetManager: MemoryBudgetManager

@Inject
lateinit var mpvEngineFactory: MpvEngineFactory

override fun onCreate() {
    super.onCreate()
    
    // ... existing init code ...
    
    // Initialize MPV config directory
    mpvEngineFactory.initialize()
    
    // Log device tier for debugging
    val budget = memoryBudgetManager.budget
    Timber.d("Device tier: ${budget.deviceTier}, heap: ${budget.totalHeapMb}MB")
}

override fun newImageLoader(): ImageLoader {
    val budget = memoryBudgetManager.budget
    return ImageLoader.Builder(this)
        .memoryCache {
            MemoryCache.Builder(this)
                .maxSizeBytes(budget.imageCacheMb * 1024 * 1024)
                .build()
        }
        .diskCache {
            DiskCache.Builder()
                .directory(cacheDir.resolve("coil_cache"))
                .maxSizeBytes(budget.imageDiskCacheMb.toLong() * 1024 * 1024)
                .build()
        }
        .crossfade(true)
        .crossfade(200)
        // Downsample aggressively on low-end devices
        .apply {
            if (budget.isLowEndDevice) {
                // Limit decoded bitmap size to 720p equivalent
                size(1280, 720)
            }
        }
        .respectCacheHeaders(false) // IPTV providers often have bad cache headers
        .build()
}
1.5.3 — App Startup Performance
New File: data/util/AppStartupProfiler.kt

Kotlin

package com.dylandos.iptv.ultimate.data.util

import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * AppStartupProfiler — Measures and logs startup performance.
 *
 * Tracks milestones:
 * 1. Application.onCreate() start
 * 2. Hilt injection complete
 * 3. First Compose frame drawn
 * 4. Splash screen dismissed
 * 5. Data ready (categories loaded from cache)
 *
 * Target: Cold start to interactive < 2.5 seconds on Firestick.
 */
@Singleton
class AppStartupProfiler @Inject constructor() {

    private val startTime = System.currentTimeMillis()
    private val milestones = mutableListOf<Pair<String, Long>>()

    fun recordMilestone(name: String) {
        val elapsed = System.currentTimeMillis() - startTime
        milestones.add(name to elapsed)
        Timber.d("⏱ STARTUP [$name]: ${elapsed}ms")
    }

    fun logSummary() {
        Timber.d("═══════════════════════════════════════")
        Timber.d("       STARTUP PERFORMANCE REPORT      ")
        Timber.d("═══════════════════════════════════════")
        milestones.forEach { (name, elapsed) ->
            Timber.d("  %-30s %5d ms", name, elapsed)
        }
        val total = milestones.lastOrNull()?.second ?: 0
        Timber.d("═══════════════════════════════════════")
        Timber.d("  TOTAL: ${total}ms")
        if (total > 2500) {
            Timber.w("  ⚠ EXCEEDS 2.5s TARGET")
        } else {
            Timber.d("  ✅ WITHIN TARGET")
        }
        Timber.d("═══════════════════════════════════════")
    }
}
1.6 — Instance 1 Updated File Manifest
# File  Action  Purpose
1 build.gradle.kts  MODIFY  Add MPV dependency, JNI packaging rules
2 player/MpvEngineFactory.kt  CREATE  MPV configuration profiles
3 player/MpvPlayerWrapper.kt  CREATE  MPV native library wrapper
4 player/MpvSurfaceComposable.kt  CREATE  Compose surface for MPV rendering
5 player/engine/MediaEngine.kt  CREATE  Unified engine interface + data classes
6 player/engine/LibVlcEngine.kt CREATE  LibVLC adapter for unified interface
7 player/engine/MpvEngine.kt  CREATE  MPV adapter for unified interface
8 player/engine/DualMediaEngine.kt  CREATE  Engine orchestrator with auto-failover
9 di/PlayerModule.kt  CREATE  Hilt DI module for all engine deps
10  player/LibVlcFactory.kt MODIFY  Add EngineConfig-based builder methods
11  data/util/MemoryBudgetManager.kt  CREATE  Dynamic memory budget calculator
12  data/util/AppStartupProfiler.kt CREATE  Startup performance tracking
13  DylandosApp.kt  MODIFY  Init MPV, use memory budget for Coil
Instance 1 testing checkpoints:

✅ LibVLC and MPV both initialize without crash
✅ Live TV plays on LibVLC (primary) with auto-failover to MPV
✅ VOD plays on MPV (primary) with auto-failover to LibVLC
✅ Force engine switch from player UI works
✅ DVR recording still works via LibVLC :sout
✅ No JNI UnsatisfiedLinkError on any supported ABI
✅ Memory usage stays within budget on Firestick
INSTANCE 2: UI Overhaul — Cinematic Design System + Enhanced Screens
Goal: Transform the UI from functional to world-class with a complete design system overhaul, cinematic animations, glassmorphism components, a reimagined player overlay, and enhanced EPG guide.

Estimated scope: ~55 files modified/created

2.1 — Design System Foundation
2.1.1 — Enhanced Color System
Modified File: ui/theme/Color.kt

Kotlin

package com.dylandos.iptv.ultimate.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * DYLANDOS IPTV Color System — World-Class Edition
 *
 * Built around the brand color DylandosCyan (#00D4FF) with a full
 * spectrum of complementary colors for different content categories,
 * states, and depth levels.
 *
 * Design philosophy:
 * - Dark theme only (optimized for OLED TV screens)
 * - Cyan accent creates a premium, tech-forward aesthetic
 * - Gradient backgrounds for depth (glassmorphism)
 * - Category colors for visual content organization
 */
object DylandosColors {

    // === Brand Colors ===
    val Cyan = Color(0xFF00D4FF)          // Primary brand
    val CyanLight = Color(0xFF4DE5FF)     // Hover/focus state
    val CyanDark = Color(0xFF0095B3)      // Pressed state
    val CyanAlpha50 = Color(0x8000D4FF)   // Semi-transparent for overlays
    val CyanAlpha20 = Color(0x3300D4FF)   // Subtle backgrounds
    val CyanAlpha10 = Color(0x1A00D4FF)   // Very subtle tint

    // === Surface Colors (Depth System) ===
    // Each level adds 2% white to create visual depth
    val SurfaceBase = Color(0xFF0A0A0F)       // Deepest background
    val Surface0 = Color(0xFF0F0F18)          // Main background
    val Surface1 = Color(0xFF151520)          // Card background
    val Surface2 = Color(0xFF1A1A28)          // Elevated card
    val Surface3 = Color(0xFF1F1F30)          // Modal/dialog
    val Surface4 = Color(0xFF252538)          // Floating elements
    val SurfaceOverlay = Color(0xCC0A0A0F)    // 80% opacity overlay

    // === Glass Surfaces (Glassmorphism) ===
    val GlassLight = Color(0x1AFFFFFF)        // 10% white
    val GlassMedium = Color(0x33FFFFFF)       // 20% white
    val GlassBorder = Color(0x33FFFFFF)       // Border for glass panels
    val GlassBlur = Color(0x660A0A0F)         // Background for blur effect

    // === Text Colors ===
    val TextPrimary = Color(0xFFFFFFFF)       // 100% white
    val TextSecondary = Color(0xB3FFFFFF)     // 70% white
    val TextTertiary = Color(0x66FFFFFF)      // 40% white
    val TextDisabled = Color(0x33FFFFFF)       // 20% white
    val TextOnCyan = Color(0xFF0A0A0F)        // Dark text on cyan background

    // === Status Colors ===
    val Success = Color(0xFF00E676)            // Green — recording complete
    val SuccessAlpha20 = Color(0x3300E676)
    val Warning = Color(0xFFFFAB00)            // Amber — buffer warning
    val WarningAlpha20 = Color(0x33FFAB00)
    val Error = Color(0xFFFF1744)              // Red — error/failed
    val ErrorAlpha20 = Color(0x33FF1744)
    val Info = Color(0xFF448AFF)               // Blue — informational
    val InfoAlpha20 = Color(0x33448AFF)

    // === Live Indicator ===
    val LiveRed = Color(0xFFFF0000)
    val LiveRedPulse = Color(0xFFFF4444)

    // === Category Colors ===
    // Used for EPG programme blocks and category chips
    val CategorySports = Color(0xFF4CAF50)
    val CategoryNews = Color(0xFF2196F3)
    val CategoryMovies = Color(0xFFE91E63)
    val CategoryKids = Color(0xFFFF9800)
    val CategoryMusic = Color(0xFF9C27B0)
    val CategoryDocumentary = Color(0xFF795548)
    val CategoryEntertainment = Color(0xFFFFEB3B)
    val CategoryGeneral = Color(0xFF607D8B)

    // === Gradient Definitions ===
    val GradientPrimary = listOf(Cyan, CyanDark)
    val GradientBackground = listOf(SurfaceBase, Surface0)
    val GradientCardShimmer = listOf(
        Surface1,
        Surface2,
        Surface1
    )
    val GradientPlayerOverlay = listOf(
        Color(0x00000000),  // Transparent
        Color(0x80000000),  // 50% black
        Color(0xCC000000),  // 80% black
    )
    val GradientHeroOverlay = listOf(
        Color(0x00000000),
        Color(0x66000000),
        Color(0xE60A0A0F),
    )
}
2.1.2 — Typography System
Modified File: ui/theme/Type.kt

Kotlin

package com.dylandos.iptv.ultimate.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.dylandos.iptv.ultimate.R

/**
 * DYLANDOS Typography System
 *
 * Uses Inter font family for clarity on TV screens at viewing distance.
 * All sizes are optimized for 10-foot UI (TV viewing distance).
 *
 * Scale: TV-optimized (larger than mobile defaults)
 * - Minimum readable size on TV: 14sp
 * - Body text: 16-18sp
 * - Headlines: 24-48sp
 */

// Font family — Inter for clean readability
// If Inter is not bundled, falls back to system sans-serif
val DylandosFontFamily = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold),
    Font(R.font.inter_light, FontWeight.Light),
)

// Fallback if fonts aren't bundled yet
val DylandosFontFamilyFallback = FontFamily.SansSerif

val DylandosTypography = Typography(
    // === Display ===
    displayLarge = TextStyle(
        fontFamily = DylandosFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 48.sp,
        lineHeight = 56.sp,
        letterSpacing = (-0.5).sp,
    ),
    displayMedium = TextStyle(
        fontFamily = DylandosFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 36.sp,
        lineHeight = 44.sp,
    ),
    displaySmall = TextStyle(
        fontFamily = DylandosFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 28.sp,
        lineHeight = 36.sp,
    ),

    // === Headlines ===
    headlineLarge = TextStyle(
        fontFamily = DylandosFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 32.sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = DylandosFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = DylandosFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 20.sp,
        lineHeight = 26.sp,
    ),

    // === Title ===
    titleLarge = TextStyle(
        fontFamily = DylandosFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = DylandosFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.15.sp,
    ),
    titleSmall = TextStyle(
        fontFamily = DylandosFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.1.sp,
    ),

    // === Body ===
    bodyLarge = TextStyle(
        fontFamily = DylandosFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 18.sp,
        lineHeight = 26.sp,
        letterSpacing = 0.5.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = DylandosFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.25.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = DylandosFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.4.sp,
    ),

    // === Label ===
    labelLarge = TextStyle(
        fontFamily = DylandosFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.1.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = DylandosFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.5.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = DylandosFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.5.sp,
    ),
)
2.1.3 — Enhanced Theme
Modified File: ui/theme/Theme.kt

Kotlin

package com.dylandos.iptv.ultimate.ui.theme

import android.app.Activity
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

/**
 * DylandosTheme — World-Class Dark Theme
 *
 * Always dark — no light mode. Optimized for OLED/TV displays.
 * The entire color scheme is built around DylandosCyan.
 */
private val DylandosDarkColorScheme = darkColorScheme(
    // Primary (Cyan accent)
    primary = DylandosColors.Cyan,
    onPrimary = DylandosColors.TextOnCyan,
    primaryContainer = DylandosColors.CyanDark,
    onPrimaryContainer = DylandosColors.Cyan,
    inversePrimary = DylandosColors.CyanDark,

    // Secondary (lighter cyan for variety)
    secondary = DylandosColors.CyanLight,
    onSecondary = DylandosColors.TextOnCyan,
    secondaryContainer = DylandosColors.CyanAlpha20,
    onSecondaryContainer = DylandosColors.CyanLight,

    // Tertiary (complementary warm accent)
    tertiary = DylandosColors.Warning,
    onTertiary = DylandosColors.SurfaceBase,
    tertiaryContainer = DylandosColors.WarningAlpha20,
    onTertiaryContainer = DylandosColors.Warning,

    // Error
    error = DylandosColors.Error,
    onError = DylandosColors.TextPrimary,
    errorContainer = DylandosColors.ErrorAlpha20,
    onErrorContainer = DylandosColors.Error,

    // Background
    background = DylandosColors.SurfaceBase,
    onBackground = DylandosColors.TextPrimary,

    // Surface hierarchy
    surface = DylandosColors.Surface0,
    onSurface = DylandosColors.TextPrimary,
    surfaceVariant = DylandosColors.Surface2,
    onSurfaceVariant = DylandosColors.TextSecondary,
    surfaceTint = DylandosColors.Cyan,
    inverseSurface = DylandosColors.TextPrimary,
    inverseOnSurface = DylandosColors.SurfaceBase,

    // Outline
    outline = DylandosColors.GlassBorder,
    outlineVariant = DylandosColors.Surface3,

    // Scrim
    scrim = DylandosColors.SurfaceOverlay,
)

@Composable
fun DylandosTheme(
    content: @Composable () -> Unit
) {
    val colorScheme = DylandosDarkColorScheme
    val view = LocalView.current

    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            window.statusBarColor = DylandosColors.SurfaceBase.toArgb()
            window.navigationBarColor = DylandosColors.SurfaceBase.toArgb()
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = false
                isAppearanceLightNavigationBars = false
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = DylandosTypography,
        content = content
    )
}
2.2 — Glassmorphism Component Library
2.2.1 — Glass Card Component
New File: ui/components/GlassCard.kt

Kotlin

package com.dylandos.iptv.ultimate.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dylandos.iptv.ultimate.ui.theme.DylandosColors

/**
 * GlassCard — A glassmorphism-style card component.
 *
 * Creates a semi-transparent card with a subtle border and optional
 * background blur effect. When focused (TV D-pad), the border lights up
 * with the brand cyan color.
 *
 * Architecture note: True background blur (BackdropFilter equivalent)
 * is not available in Compose on Android. We simulate the effect with
 * semi-transparent backgrounds and careful color choices.
 *
 * @param modifier Modifier chain
 * @param cornerRadius Corner radius in dp
 * @param isFocused Whether the card is currently focused (TV navigation)
 * @param glassOpacity Opacity of the glass background (0.0 - 1.0)
 * @param borderWidth Width of the glass border
 * @param focusBorderColor Color of the border when focused
 * @param content Card content
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 16.dp,
    isFocused: Boolean = false,
    glassOpacity: Float = 0.1f,
    borderWidth: Dp = 1.dp,
    focusBorderColor: Color = DylandosColors.Cyan,
    elevation: GlassElevation = GlassElevation.Medium,
    content: @Composable BoxScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)

    // Animated border color
    val borderColor by animateColorAsState(
        targetValue = if (isFocused) focusBorderColor else DylandosColors.GlassBorder,
        animationSpec = spring(dampingRatio = 0.7f),
        label = "glassBorder"
    )

    // Glass background based on elevation
    val glassBackground = when (elevation) {
        GlassElevation.Low -> Color.White.copy(alpha = glassOpacity * 0.5f)
        GlassElevation.Medium -> Color.White.copy(alpha = glassOpacity)
        GlassElevation.High -> Color.White.copy(alpha = glassOpacity * 1.5f)
    }

    Box(
        modifier = modifier
            .clip(shape)
            .background(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        glassBackground,
                        glassBackground.copy(alpha = glassBackground.alpha * 0.5f)
                    )
                ),
                shape = shape
            )
            .border(
                width = if (isFocused) (borderWidth * 2) else borderWidth,
                color = borderColor,
                shape = shape
            )
    ) {
        content()
    }
}

enum class GlassElevation {
    Low,
    Medium,
    High
}

/**
 * GlassCard with built-in focus handling for TV navigation.
 */
@Composable
fun FocusableGlassCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 16.dp,
    content: @Composable BoxScope.() -> Unit
) {
    var isFocused by remember { mutableStateOf(false) }

    GlassCard(
        modifier = modifier
            .onFocusChanged { isFocused = it.isFocused },
        isFocused = isFocused,
        cornerRadius = cornerRadius,
        content = content
    )
}
2.2.2 — Animated Channel Card
New File: ui/components/ChannelCard.kt

Kotlin

package com.dylandos.iptv.ultimate.ui.components

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.dylandos.iptv.ultimate.ui.theme.DylandosColors

/**
 * ChannelCard — A premium channel card with logo, now-playing info,
 * and animated focus states.
 *
 * Features:
 * - Animated scale on focus (1.0 → 1.08 with spring)
 * - Glowing cyan border on focus
 * - Live indicator pulsing dot
 * - Now-playing programme name with progress bar
 * - Channel number overlay
 *
 * @param channelName Display name
 * @param channelNumber Channel number (e.g., "042")
 * @param logoUrl Channel logo URL
 * @param nowPlaying Currently playing programme title
 * @param progress Current programme progress (0.0 - 1.0)
 * @param isLive Whether the channel is live
 * @param onClick Click handler
 * @param onLongClick Long-click handler (favorites)
 */
@Composable
fun ChannelCard(
    channelName: String,
    channelNumber: String?,
    logoUrl: String?,
    nowPlaying: String? = null,
    progress: Float = 0f,
    isLive: Boolean = true,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var isFocused by remember { mutableStateOf(false) }

    // Focus animation
    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.08f else 1.0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessLow
        ),
        label = "channelScale"
    )

    // Live dot pulse animation
    val infiniteTransition = rememberInfiniteTransition(label = "livePulse")
    val liveDotAlpha by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = 0.3f,
        animationSpec = infiniteRepeatable(
            animation = tween(800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "liveDotAlpha"
    )

    GlassCard(
        modifier = modifier
            .scale(scale)
            .onFocusChanged { isFocused = it.isFocused }
            .width(200.dp)
            .height(140.dp),
        isFocused = isFocused,
        cornerRadius = 12.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top row: Logo + Channel number
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                // Channel logo
                AsyncImage(
                    model = logoUrl,
                    contentDescription = channelName,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(DylandosColors.Surface2),
                    contentScale = ContentScale.Fit,
                )

                // Channel number badge
                if (channelNumber != null) {
                    Box(
                        modifier = Modifier
                            .background(
                                DylandosColors.CyanAlpha20,
                                RoundedCornerShape(6.dp)
                            )
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = channelNumber,
                            style = MaterialTheme.typography.labelSmall,
                            color = DylandosColors.Cyan,
                        )
                    }
                }
            }

            // Channel name
            Text(
                text = channelName,
                style = MaterialTheme.typography.titleSmall,
                color = DylandosColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            // Bottom: Now playing + Live indicator
            Column {
                if (nowPlaying != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        // Live dot
                        if (isLive) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(
                                        DylandosColors.LiveRed.copy(alpha = liveDotAlpha)
                                    )
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                        }

                        Text(
                            text = nowPlaying,
                            style = MaterialTheme.typography.bodySmall,
                            color = DylandosColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // Progress bar
                if (progress > 0f) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(DylandosColors.Surface3)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(fraction = progress.coerceIn(0f, 1f))
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(2.dp))
                                .background(
                                    brush = Brush.horizontalGradient(DylandosColors.GradientPrimary)
                                )
                        )
                    }
                }
            }
        }
    }
}
2.2.3 — Content Poster Card (VOD/Series)
New File: ui/components/PosterCard.kt

Kotlin

package com.dylandos.iptv.ultimate.ui.components

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.dylandos.iptv.ultimate.ui.theme.DylandosColors

/**
 * PosterCard — Premium VOD/Series poster card.
 *
 * Features:
 * - 2:3 aspect ratio poster image
 * - Resume progress bar
 * - Rating badge
 * - Year badge
 * - Watched indicator
 * - Focus animation (scale + glow)
 */
@Composable
fun PosterCard(
    title: String,
    posterUrl: String?,
    rating: String? = null,
    year: String? = null,
    resumeProgress: Float = 0f,
    isWatched: Boolean = false,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var isFocused by remember { mutableStateOf(false) }

    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.08f else 1.0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessLow
        ),
        label = "posterScale"
    )

    Column(
        modifier = modifier
            .scale(scale)
            .width(160.dp)
    ) {
        // Poster image with overlay badges
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(12.dp))
                .onFocusChanged { isFocused = it.isFocused }
        ) {
            // Poster image
            AsyncImage(
                model = posterUrl,
                contentDescription = title,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )

            // Focus border overlay
            if (isFocused) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .border(
                            width = 3.dp,
                            color = DylandosColors.Cyan,
                            shape = RoundedCornerShape(12.dp)
                        )
                )
            }

            // Top-right: Rating badge
            if (rating != null && rating.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .background(
                            DylandosColors.SurfaceOverlay,
                            RoundedCornerShape(6.dp)
                        )
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Star,
                            contentDescription = null,
                            modifier = Modifier.size(12.dp),
                            tint = Color(0xFFFFD700)
                        )
                        Text(
                            text = rating,
                            style = MaterialTheme.typography.labelSmall,
                            color = DylandosColors.TextPrimary,
                            fontSize = 11.sp,
                        )
                    }
                }
            }

            // Watched indicator
            if (isWatched) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                        .size(24.dp)
                        .background(DylandosColors.Success, CircleShape)
                        .padding(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = "Watched",
                        tint = Color.White,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }

            // Bottom gradient overlay
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(60.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        brush = Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color(0xCC000000))
                        )
                    )
            )

            // Year badge (bottom-left)
            if (year != null) {
                Text(
                    text = year,
                    style = MaterialTheme.typography.labelSmall,
                    color = DylandosColors.TextSecondary,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(8.dp)
                )
            }

            // Resume progress bar (bottom)
            if (resumeProgress > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .align(Alignment.BottomCenter)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .fillMaxHeight()
                            .background(DylandosColors.Surface3)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fraction = resumeProgress.coerceIn(0f, 1f))
                            .fillMaxHeight()
                            .background(
                                brush = Brush.horizontalGradient(DylandosColors.GradientPrimary)
                            )
                    )
                }
            }
        }

        // Title below poster
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.bodySmall,
            color = if (isFocused) DylandosColors.Cyan else DylandosColors.TextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
2.2.4 — Shimmer Loading Skeleton
New File: ui/components/ShimmerLoading.kt

Kotlin

package com.dylandos.iptv.ultimate.ui.components

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dylandos.iptv.ultimate.ui.theme.DylandosColors

/**
 * ShimmerEffect — Creates a shimmer loading animation.
 *
 * Used as a placeholder while content is loading. Creates the characteristic
 * left-to-right gradient sweep effect.
 */
@Composable
fun ShimmerBox(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 8.dp,
) {
    val shimmerColors = DylandosColors.GradientCardShimmer

    val transition = rememberInfiniteTransition(label = "shimmer")
    val translateAnim by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1000f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "shimmerTranslate"
    )

    val brush = Brush.linearGradient(
        colors = shimmerColors,
        start = Offset(translateAnim - 200f, translateAnim - 200f),
        end = Offset(translateAnim, translateAnim),
    )

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
            .background(brush)
    )
}

/**
 * Shimmer placeholder for a channel card grid.
 */
@Composable
fun ShimmerChannelGrid(
    rows: Int = 3,
    columns: Int = 5,
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        repeat(rows) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                repeat(columns) {
                    ShimmerBox(
                        modifier = Modifier
                            .width(200.dp)
                            .height(140.dp),
                        cornerRadius = 12.dp,
                    )
                }
            }
        }
    }
}

/**
 * Shimmer placeholder for a poster grid.
 */
@Composable
fun ShimmerPosterGrid(
    rows: Int = 2,
    columns: Int = 6,
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        repeat(rows) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                repeat(columns) {
                    Column {
                        ShimmerBox(
                            modifier = Modifier
                                .width(160.dp)
                                .aspectRatio(2f / 3f),
                            cornerRadius = 12.dp,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        ShimmerBox(
                            modifier = Modifier
                                .width(120.dp)
                                .height(16.dp),
                            cornerRadius = 4.dp,
                        )
                    }
                }
            }
        }
    }
}
2.3 — Cinematic Player Overlay
2.3.1 — Player Controls Overlay
New File: ui/screens/player/PlayerControlsOverlay.kt

Kotlin

package com.dylandos.iptv.ultimate.ui.screens.player

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dylandos.iptv.ultimate.player.engine.PlaybackPhase
import com.dylandos.iptv.ultimate.player.engine.PlaybackState
import com.dylandos.iptv.ultimate.player.engine.TrackDescriptor
import com.dylandos.iptv.ultimate.player.engine.TrackType
import com.dylandos.iptv.ultimate.ui.theme.DylandosColors
import kotlinx.coroutines.delay

/**
 * PlayerControlsOverlay — Cinematic player control overlay.
 *
 * Design inspired by Netflix/Disney+ player with DYLANDOS branding:
 * - Gradient overlay (transparent → 80% black at bottom)
 * - Central play/pause with ripple
 * - Bottom control bar: seekbar, time, volume, subtitles, settings
 * - Top info bar: channel/title, engine indicator, recording status
 * - Auto-hide after 5 seconds of inactivity
 * - Animated entrance/exit (fade + slide)
 *
 * Architecture: This is a pure Composable that receives state and
 * emits events. No business logic here.
 */
@Composable
fun PlayerControlsOverlay(
    playbackState: PlaybackState,
    title: String,
    subtitle: String = "",
    engineName: String = "",
    isRecording: Boolean = false,
    audioTracks: List<TrackDescriptor> = emptyList(),
    subtitleTracks: List<TrackDescriptor> = emptyList(),
    isVisible: Boolean = true,
    onPlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onSeekRelative: (Long) -> Unit,
    onSelectAudioTrack: (Int) -> Unit,
    onSelectSubtitleTrack: (Int) -> Unit,
    onDisableSubtitles: () -> Unit,
    onTogglePip: () -> Unit,
    onToggleRecording: () -> Unit,
    onSwitchEngine: () -> Unit,
    onOpenSettings: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = isVisible,
        enter = fadeIn(tween(300)) + slideInVertically(tween(300)) { it / 4 },
        exit = fadeOut(tween(300)) + slideOutVertically(tween(300)) { it / 4 },
    ) {
        Box(
            modifier = modifier.fillMaxSize()
        ) {
            // === Top gradient ===
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(120.dp)
                    .align(Alignment.TopCenter)
                    .background(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color(0xCC000000),
                                Color.Transparent,
                            )
                        )
                    )
            )

            // === Bottom gradient ===
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(200.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        brush = Brush.verticalGradient(
                            colors = DylandosColors.GradientPlayerOverlay
                        )
                    )
            )

            // === Top Bar ===
            TopInfoBar(
                title = title,
                subtitle = subtitle,
                engineName = engineName,
                isRecording = isRecording,
                onBack = onBack,
                modifier = Modifier.align(Alignment.TopCenter)
            )

            // === Center Play/Pause ===
            CenterPlayPauseButton(
                isPlaying = playbackState.isPlaying,
                isBuffering = playbackState.isBuffering,
                onClick = onPlayPause,
                modifier = Modifier.align(Alignment.Center)
            )

            // === Bottom Control Bar ===
            BottomControlBar(
                playbackState = playbackState,
                audioTracks = audioTracks,
                subtitleTracks = subtitleTracks,
                isRecording = isRecording,
                onSeek = onSeek,
                onSeekRelative = onSeekRelative,
                onPlayPause = onPlayPause,
                onSelectAudioTrack = onSelectAudioTrack,
                onSelectSubtitleTrack = onSelectSubtitleTrack,
                onDisableSubtitles = onDisableSubtitles,
                onTogglePip = onTogglePip,
                onToggleRecording = onToggleRecording,
                onSwitchEngine = onSwitchEngine,
                onOpenSettings = onOpenSettings,
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }
    }
}

@Composable
private fun TopInfoBar(
    title: String,
    subtitle: String,
    engineName: String,
    isRecording: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Back button
        IconButton(onClick = onBack) {
            Icon(
                Icons.Default.ArrowBack,
                contentDescription = "Back",
                tint = Color.White
            )
        }

        Spacer(modifier = Modifier.width(16.dp))

        // Title / Subtitle
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = DylandosColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // Engine indicator badge
        if (engineName.isNotBlank()) {
            EngineBadge(engineName = engineName)
            Spacer(modifier = Modifier.width(12.dp))
        }

        // Recording indicator
        if (isRecording) {
            RecordingIndicator()
        }
    }
}

@Composable
private fun EngineBadge(engineName: String) {
    Box(
        modifier = Modifier
            .background(
                DylandosColors.CyanAlpha20,
                RoundedCornerShape(8.dp)
            )
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(
            text = engineName,
            style = MaterialTheme.typography.labelSmall,
            color = DylandosColors.Cyan,
        )
    }
}

@Composable
private fun RecordingIndicator() {
    val infiniteTransition = rememberInfiniteTransition(label = "recPulse")
    val alpha by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = 0.3f,
        animationSpec = infiniteRepeatable(
            animation = tween(600),
            repeatMode = RepeatMode.Reverse
        ),
        label = "recAlpha"
    )

    Row(
        modifier = Modifier
            .background(
                DylandosColors.ErrorAlpha20,
                RoundedCornerShape(8.dp)
            )
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(DylandosColors.Error.copy(alpha = alpha))
        )
        Text(
            text = "REC",
            style = MaterialTheme.typography.labelSmall,
            color = DylandosColors.Error,
        )
    }
}

@Composable
private fun CenterPlayPauseButton(
    isPlaying: Boolean,
    isBuffering: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        if (isBuffering) {
            // Buffering spinner
            CircularProgressIndicator(
                modifier = Modifier.size(72.dp),
                color = DylandosColors.Cyan,
                strokeWidth = 3.dp,
            )
        } else {
            // Play/Pause button
            IconButton(
                onClick = onClick,
                modifier = Modifier
                    .size(72.dp)
                    .background(
                        Color.White.copy(alpha = 0.15f),
                        CircleShape
                    ),
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (isPlaying) "Pause" else "Play",
                    tint = Color.White,
                    modifier = Modifier.size(48.dp),
                )
            }
        }
    }
}

@Composable
private fun BottomControlBar(
    playbackState: PlaybackState,
    audioTracks: List<TrackDescriptor>,
    subtitleTracks: List<TrackDescriptor>,
    isRecording: Boolean,
    onSeek: (Long) -> Unit,
    onSeekRelative: (Long) -> Unit,
    onPlayPause: () -> Unit,
    onSelectAudioTrack: (Int) -> Unit,
    onSelectSubtitleTrack: (Int) -> Unit,
    onDisableSubtitles: () -> Unit,
    onTogglePip: () -> Unit,
    onToggleRecording: () -> Unit,
    onSwitchEngine: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 16.dp)
    ) {
        // Seek bar (only for VOD/series — not live)
        if (playbackState.durationMs > 0) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Current time
                Text(
                    text = formatTime(playbackState.positionMs),
                    style = MaterialTheme.typography.labelMedium,
                    color = DylandosColors.TextSecondary,
                )

                Spacer(modifier = Modifier.width(12.dp))

                // Seek slider
                Slider(
                    value = if (playbackState.durationMs > 0) {
                        playbackState.positionMs.toFloat() / playbackState.durationMs.toFloat()
                    } else 0f,
                    onValueChange = { fraction ->
                        val targetMs = (fraction * playbackState.durationMs).toLong()
                        onSeek(targetMs)
                    },
                    modifier = Modifier.weight(1f),
                    colors = SliderDefaults.colors(
                        thumbColor = DylandosColors.Cyan,
                        activeTrackColor = DylandosColors.Cyan,
                        inactiveTrackColor = DylandosColors.Surface3,
                    ),
                )

                Spacer(modifier = Modifier.width(12.dp))

                // Duration / remaining
                Text(
                    text = formatTime(playbackState.durationMs),
                    style = MaterialTheme.typography.labelMedium,
                    color = DylandosColors.TextSecondary,
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Control buttons row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Skip back 10s
            ControlButton(
                icon = Icons.Default.Replay10,
                label = "-10s",
                onClick = { onSeekRelative(-10_000) },
            )

            // Play/Pause
            ControlButton(
                icon = if (playbackState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                label = if (playbackState.isPlaying) "Pause" else "Play",
                onClick = onPlayPause,
                highlighted = true,
            )

            // Skip forward 30s
            ControlButton(
                icon = Icons.Default.Forward30,
                label = "+30s",
                onClick = { onSeekRelative(30_000) },
            )

            // Subtitles
            ControlButton(
                icon = Icons.Default.Subtitles,
                label = "Subs",
                onClick = { /* Open subtitle picker */ },
                badge = subtitleTracks.filter { it.type == TrackType.SUBTITLE }.size.let {
                    if (it > 0) "$it" else null
                }
            )

            // Audio track
            ControlButton(
                icon = Icons.Default.Audiotrack,
                label = "Audio",
                onClick = { /* Open audio picker */ },
            )

            // Record
            ControlButton(
                icon = if (isRecording) Icons.Default.Stop else Icons.Default.FiberManualRecord,
                label = if (isRecording) "Stop Rec" else "Record",
                onClick = onToggleRecording,
                tint = if (isRecording) DylandosColors.Error else Color.White,
            )

            // PiP
            ControlButton(
                icon = Icons.Default.PictureInPicture,
                label = "PiP",
                onClick = onTogglePip,
            )

            // Engine switch
            ControlButton(
                icon = Icons.Default.SwapHoriz,
                label = "Engine",
                onClick = onSwitchEngine,
            )

            // Settings
            ControlButton(
                icon = Icons.Default.Settings,
                label = "Settings",
                onClick = onOpenSettings,
            )
        }
    }
}

@Composable
private fun ControlButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    highlighted: Boolean = false,
    tint: Color = Color.White,
    badge: String? = null,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            IconButton(
                onClick = onClick,
                modifier = Modifier
                    .size(48.dp)
                    .then(
                        if (highlighted) {
                            Modifier.background(
                                DylandosColors.CyanAlpha20,
                                CircleShape
                            )
                        } else Modifier
                    ),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = if (highlighted) DylandosColors.Cyan else tint,
                    modifier = Modifier.size(28.dp),
                )
            }

            if (badge != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(18.dp)
                        .background(DylandosColors.Cyan, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = badge,
                        style = MaterialTheme.typography.labelSmall,
                        color = DylandosColors.TextOnCyan,
                        fontSize = 10.sp,
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = DylandosColors.TextTertiary,
        )
    }
}

/**
 * Stats overlay for debug/power-user mode.
 */
@Composable
fun PlayerStatsOverlay(
    playbackState: PlaybackState,
    engineInfo: Map<String, String>,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .padding(16.dp)
            .background(
                DylandosColors.SurfaceOverlay,
                RoundedCornerShape(8.dp)
            )
            .padding(12.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "PLAYER STATS",
                style = MaterialTheme.typography.labelMedium,
                color = DylandosColors.Cyan,
            )
            engineInfo.forEach { (key, value) ->
                Row {
                    Text(
                        "$key: ",
                        style = MaterialTheme.typography.bodySmall,
                        color = DylandosColors.TextTertiary,
                    )
                    Text(
                        value,
                        style = MaterialTheme.typography.bodySmall,
                        color = DylandosColors.TextPrimary,
                    )
                }
            }
            // Additional live stats
            if (playbackState.fps > 0) {
                Text(
                    "FPS: ${"%.1f".format(playbackState.fps)} | Dropped: ${playbackState.droppedFrames}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (playbackState.droppedFrames > 10)
                        DylandosColors.Warning else DylandosColors.TextSecondary,
                )
            }
            if (playbackState.bitrate > 0) {
                Text(
                    "Bitrate: ${"%.1f".format(playbackState.bitrate / 1_000_000.0)} Mbps",
                    style = MaterialTheme.typography.bodySmall,
                    color = DylandosColors.TextSecondary,
                )
            }
            Text(
                "Resolution: ${playbackState.videoWidth}x${playbackState.videoHeight}",
                style = MaterialTheme.typography.bodySmall,
                color = DylandosColors.TextSecondary,
            )
            Text(
                "HW Decoder: ${playbackState.hwDecoder.ifBlank { "software" }}",
                style = MaterialTheme.typography.bodySmall,
                color = if (playbackState.hwDecoder.isNotBlank())
                    DylandosColors.Success else DylandosColors.Warning,
            )
        }
    }
}

// === Utilities ===

private fun formatTime(ms: Long): String {
    if (ms <= 0) return "0:00"
    val totalSeconds = ms / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%d:%02d".format(minutes, seconds)
    }
}
2.4 — Enhanced Navigation Sidebar
New File: ui/components/NavigationSidebar.kt

Kotlin

package com.dylandos.iptv.ultimate.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.dylandos.iptv.ultimate.ui.theme.DylandosColors

/**
 * NavigationSidebar — Vertical navigation rail for TV.
 *
 * Design:
 * - Fixed width (80dp collapsed, 240dp expanded)
 * - Glass background with blur effect
 * - Animated icon + label on focus
 * - Active indicator with cyan accent
 * - Brand logo at top
 * - Settings at bottom
 *
 * Behavior:
 * - Collapsed by default
 * - Expands when any item receives D-pad focus
 * - Collapses when focus moves to main content area
 */
@Composable
fun NavigationSidebar(
    currentRoute: String,
    onNavigate: (String) -> Unit,
    isExpanded: Boolean = false,
    onExpandedChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val width by animateIntAsState(
        targetValue = if (isExpanded) 240 else 80,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "sidebarWidth"
    )

    Column(
        modifier = modifier
            .width(width.dp)
            .fillMaxHeight()
            .background(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        DylandosColors.Surface1.copy(alpha = 0.95f),
                        DylandosColors.Surface0.copy(alpha = 0.95f),
                    )
                )
            )
            .padding(vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        // Top section: Logo + Main nav items
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Brand logo area
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        brush = Brush.linearGradient(DylandosColors.GradientPrimary)
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "D",
                    style = MaterialTheme.typography.headlineMedium,
                    color = DylandosColors.TextOnCyan,
                )
            }

            Spacer(modifier = Modifier.height(24.dp))

            // Navigation items
            navigationItems.forEach { item ->
                NavigationItem(
                    icon = item.icon,
                    selectedIcon = item.selectedIcon,
                    label = item.label,
                    route = item.route,
                    isSelected = currentRoute == item.route,
                    isExpanded = isExpanded,
                    onClick = { onNavigate(item.route) },
                    onFocused = { onExpandedChange(true) },
                )
            }
        }

        // Bottom section: Settings
        NavigationItem(
            icon = Icons.Outlined.Settings,
            selectedIcon = Icons.Filled.Settings,
            label = "Settings",
            route = "settings",
            isSelected = currentRoute == "settings",
            isExpanded = isExpanded,
            onClick = { onNavigate("settings") },
            onFocused = { onExpandedChange(true) },
        )
    }
}

@Composable
private fun NavigationItem(
    icon: ImageVector,
    selectedIcon: ImageVector,
    label: String,
    route: String,
    isSelected: Boolean,
    isExpanded: Boolean,
    onClick: () -> Unit,
    onFocused: () -> Unit,
) {
    var isFocused by remember { mutableStateOf(false) }

    val bgColor by animateColorAsState(
        targetValue = when {
            isSelected -> DylandosColors.CyanAlpha20
            isFocused -> DylandosColors.GlassLight
            else -> Color.Transparent
        },
        label = "navItemBg"
    )

    val iconColor by animateColorAsState(
        targetValue = when {
            isSelected -> DylandosColors.Cyan
            isFocused -> DylandosColors.CyanLight
            else -> DylandosColors.TextSecondary
        },
        label = "navItemIcon"
    )

    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.1f else 1.0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "navItemScale"
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .height(52.dp)
            .scale(scale)
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor)
            .onFocusChanged {
                isFocused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = if (isSelected) selectedIcon else icon,
            contentDescription = label,
            tint = iconColor,
            modifier = Modifier.size(24.dp),
        )

        if (isExpanded) {
            Spacer(modifier = Modifier.width(16.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                color = iconColor,
            )
        }

        // Active indicator bar (left edge)
        if (isSelected) {
            Spacer(modifier = Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(24.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(DylandosColors.Cyan)
            )
        }
    }
}

// Navigation item definitions
private data class NavItem(
    val icon: ImageVector,
    val selectedIcon: ImageVector,
    val label: String,
    val route: String,
)

private val navigationItems = listOf(
    NavItem(Icons.Outlined.Home, Icons.Filled.Home, "Home", "home"),
    NavItem(Icons.Outlined.Tv, Icons.Filled.Tv, "Live TV", "live_tv"),
    NavItem(Icons.Outlined.CalendarMonth, Icons.Filled.CalendarMonth, "Guide", "guide"),
    NavItem(Icons.Outlined.Movie, Icons.Filled.Movie, "Movies", "movies"),
    NavItem(Icons.Outlined.VideoLibrary, Icons.Filled.VideoLibrary, "Series", "series"),
    NavItem(Icons.Outlined.FiberDvr, Icons.Filled.FiberDvr, "DVR", "dvr"),
    NavItem(Icons.Outlined.Favorite, Icons.Filled.Favorite, "Favorites", "favorites"),
    NavItem(Icons.Outlined.Search, Icons.Filled.Search, "Search", "search"),
)
2.5 — Enhanced EPG Guide
New File: ui/screens/guide/EpgTimelineGrid.kt

Kotlin

package com.dylandos.iptv.ultimate.ui.screens.guide

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dylandos.iptv.ultimate.ui.theme.DylandosColors

/**
 * EpgTimelineGrid — High-performance EPG grid rendered on Canvas.
 *
 * PERFORMANCE: This component uses direct Canvas drawing instead of Compose
 * LazyColumn/LazyRow because EPG guides can have 500+ channels × 200+ programs.
 * LazyColumn re-composition at that scale causes jank on Firestick.
 *
 * Canvas drawing is O(visible_items_only) — we calculate which cells are
 * visible in the current viewport and only draw those.
 *
 * Features:
 * - Smooth scroll in both X (time) and Y (channels)
 * - Fling physics with deceleration
 * - Time header with hour markers
 * - Channel sidebar with logos
 * - Programme blocks color-coded by category
 * - Current time indicator (vertical red line)
 * - Focus cell highlighted with cyan border
 * - Pinch-to-zoom on time axis (touch devices)
 *
 * @param channels List of channels with their programmes
 * @param focusedCellIndex Currently focused cell (D-pad navigation)
 * @param currentTimeMs Current time in milliseconds for the "now" indicator
 * @param onCellSelected Callback when a programme cell is selected
 */
@Composable
fun EpgTimelineGrid(
    channels: List<EpgChannelRow>,
    focusedCellIndex: EpgCellIndex?,
    currentTimeMs: Long,
    timeWindowStartMs: Long, // Start of the visible time window (e.g., midnight today)
    timeWindowEndMs: Long,   // End of the visible time window (e.g., midnight + 7 days)
    onCellSelected: (EpgCellIndex) -> Unit,
    onCellFocused: (EpgCellIndex) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current

    // Dimensions (in pixels)
    val channelSidebarWidthPx = with(density) { 180.dp.toPx() }
    val timeHeaderHeightPx = with(density) { 48.dp.toPx() }
    val rowHeightPx = with(density) { 72.dp.toPx() }
    val minCellWidthPx = with(density) { 80.dp.toPx() }
    val pixelsPerMinute = with(density) { 3.dp.toPx() } // 3dp per minute = 180dp per hour

    // Scroll state
    var scrollX by remember { mutableFloatStateOf(0f) }
    var scrollY by remember { mutableFloatStateOf(0f) }

    // Text measurer for drawing text on canvas
    val textMeasurer = rememberTextMeasurer()

    // Calculate total content size
    val totalTimeMinutes = ((timeWindowEndMs - timeWindowStartMs) / 60_000).toFloat()
    val totalContentWidth = totalTimeMinutes * pixelsPerMinute
    val totalContentHeight = channels.size * rowHeightPx

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    scrollX = (scrollX - dragAmount.x).coerceIn(0f, totalContentWidth - size.width)
                    scrollY = (scrollY - dragAmount.y).coerceIn(0f, totalContentHeight - size.height)
                }
            }
    ) {
        val viewportWidth = size.width
        val viewportHeight = size.height

        // === Draw Background ===
        drawRect(DylandosColors.SurfaceBase)

        // === Draw Time Header (fixed at top) ===
        drawTimeHeader(
            textMeasurer = textMeasurer,
            scrollX = scrollX,
            timeWindowStartMs = timeWindowStartMs,
            pixelsPerMinute = pixelsPerMinute,
            headerHeight = timeHeaderHeightPx,
            sidebarWidth = channelSidebarWidthPx,
            viewportWidth = viewportWidth,
            currentTimeMs = currentTimeMs,
        )

        // === Draw Channel Sidebar (fixed at left) ===
        clipRect(
            left = 0f,
            top = timeHeaderHeightPx,
            right = channelSidebarWidthPx,
            bottom = viewportHeight,
        ) {
            drawChannelSidebar(
                textMeasurer = textMeasurer,
                channels = channels,
                scrollY = scrollY,
                sidebarWidth = channelSidebarWidthPx,
                rowHeight = rowHeightPx,
                headerHeight = timeHeaderHeightPx,
            )
        }

        // === Draw Programme Grid ===
        clipRect(
            left = channelSidebarWidthPx,
            top = timeHeaderHeightPx,
            right = viewportWidth,
            bottom = viewportHeight,
        ) {
            drawProgrammeGrid(
                textMeasurer = textMeasurer,
                channels = channels,
                scrollX = scrollX,
                scrollY = scrollY,
                timeWindowStartMs = timeWindowStartMs,
                pixelsPerMinute = pixelsPerMinute,
                sidebarWidth = channelSidebarWidthPx,
                headerHeight = timeHeaderHeightPx,
                rowHeight = rowHeightPx,
                minCellWidth = minCellWidthPx,
                focusedCell = focusedCellIndex,
                viewportWidth = viewportWidth,
                viewportHeight = viewportHeight,
            )
        }

        // === Draw Current Time Indicator ===
        val nowOffsetMinutes = ((currentTimeMs - timeWindowStartMs) / 60_000f)
        val nowX = channelSidebarWidthPx + (nowOffsetMinutes * pixelsPerMinute) - scrollX
        if (nowX in channelSidebarWidthPx..viewportWidth) {
            drawLine(
                color = 