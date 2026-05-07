package com.dylandos.iptv.ultimate.player

import android.content.Context
import com.dylandos.iptv.ultimate.player.engine.EngineConfig
import com.dylandos.iptv.ultimate.player.engine.StreamType
import dagger.hilt.android.qualifiers.ApplicationContext
import org.videolan.libvlc.LibVLC
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * DYLANDOS IPTV ULTIMATE — LibVLC Instance Factory
 *
 * Enhanced for dual-engine integration. Now an injectable singleton that
 * accepts [EngineConfig] objects from the unified [MediaEngine] interface.
 *
 * Provides optimized LibVLC option sets for different stream types:
 *  - [buildLiveOptions] — low-latency live IPTV (MPEG-TS, RTSP, RTMP, HLS)
 *  - [buildVodOptions]  — high-quality VOD buffering (MP4, MKV, AVI)
 *  - [buildRecordingOptions] — headless DVR recording via :sout stream-copy
 *
 * Usage (legacy — still valid):
 *   val vlc = libVlcFactory.buildLiveOptions()   → use with LibVLC(context, options)
 *
 * Usage (new, via DI):
 *   @Inject lateinit var vlcFactory: LibVlcFactory
 *   val options = vlcFactory.buildLiveOptions(engineConfig)
 */
@Singleton
class LibVlcFactory @Inject constructor(
    @ApplicationContext private val context: Context
) {
    // ── Public factory methods returning LibVLC instances ─────────────────────

    /** Create a LibVLC instance optimised for live TV. */
    fun createForLiveTV(): LibVLC = LibVLC(context, buildLiveOptions())

    /** Create a LibVLC instance optimised for VOD. */
    fun createForVod(): LibVLC = LibVLC(context, buildVodOptions())

    /** Create a headless LibVLC instance for background DVR recording. */
    fun createForRecording(): LibVLC = LibVLC(context, buildRecordingOptions())

    // ── Option builders ───────────────────────────────────────────────────────

    /**
     * Build LibVLC options for live TV streams.
     *
     * Key optimisations:
     * - Low network caching (1.5 s default) for minimal zapping latency
     * - RTSP over TCP for reliability on WiFi
     * - MediaCodec NDK hardware acceleration
     * - No adaptive playback (prevents resolution flicker on Firestick)
     */
    fun buildLiveOptions(config: EngineConfig = EngineConfig()): ArrayList<String> {
        return arrayListOf(
            "--network-caching=${config.networkCachingMs}",
            "--live-caching=${config.networkCachingMs}",
            "--file-caching=1500",
            "--disc-caching=1500",
            "--clock-jitter=0",             // No clock jitter compensation — keeps latency low
            "--clock-synchro=0",
            "--no-drop-late-frames",        // Never drop frames during live playback
            "--no-skip-frames",
            "--rtsp-tcp",                   // Force TCP for RTSP — more reliable than UDP on WiFi
            "--http-reconnect",             // Auto-reconnect on stream drop
            "--http-continuous",            // Keep connection alive
            "--aout=opensles",              // Best audio output on FireOS / Android TV
            "--audio-resampler=soxr",       // High-quality resampling
            "--codec=mediacodec_ndk,iomx,all", // Prefer hardware decoder (MediaCodec NDK)
            "--mediacodec-dr",              // Direct rendering — saves memory
            "--no-mediacodec-adaptive-playback", // Prevent resolution flicker
            "--no-stats",
            "-vv",
        ).also { opts ->
            if (config.enableDeinterlacing) {
                opts.add("--deinterlace=1")
                opts.add("--deinterlace-mode=yadif")
            }
        }
    }

    /**
     * Build LibVLC options for VOD playback.
     * Higher buffers for smooth playback of high-bitrate MKV / MP4 files.
     */
    fun buildVodOptions(config: EngineConfig = EngineConfig()): ArrayList<String> {
        val cachingMs = if (config.isLowEndDevice) 2000 else 3000
        return arrayListOf(
            "--network-caching=$cachingMs",
            "--file-caching=$cachingMs",
            "--disc-caching=1000",
            "--sout-mux-caching=$cachingMs",
            "--http-reconnect",
            "--aout=opensles",
            "--audio-resampler=soxr",
            "--codec=mediacodec_ndk,iomx,all",
            "--mediacodec-dr",
            "--no-mediacodec-adaptive-playback",
            "--no-stats",
            "-vv",
        ).also { opts ->
            if (config.audioNormalization) {
                opts.add("--audio-filter=normvol")
            }
        }
    }

    /**
     * Build LibVLC options for headless recording (no video/audio output).
     * Used by [RecordingService] for DVR stream-copy via :sout.
     */
    fun buildRecordingOptions(): ArrayList<String> {
        return arrayListOf(
            "--aout=dummy",
            "--vout=dummy",
            "--no-audio",
            "--no-video",
            "--network-caching=3000",       // 3 s buffer absorbs network hiccups
            "--live-caching=3000",
            "--file-caching=1000",
            "--clock-jitter=0",
            "--clock-synchro=0",
            "--no-drop-late-frames",
            "--sout-mux-caching=3000",
            "--no-video-title-show",
            "--no-stats",
            "--no-sub-autodetect-file",
        )
    }
}
