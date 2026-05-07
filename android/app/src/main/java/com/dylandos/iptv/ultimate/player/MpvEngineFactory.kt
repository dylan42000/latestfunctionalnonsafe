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
    @Suppress("unused")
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
        // "mediacodec-copy" tries HW decode but copies frames to system memory
        // if direct rendering fails — most compatible mode on Android.
        "hwdec" to "mediacodec-copy",

        // Fallback codec list if HW fails
        "hwdec-codecs" to "h264,hevc,vp8,vp9,av1,mpeg2video,mpeg4",

        // === Video Output ===
        // "gpu" is the modern GPU-based renderer; "gpu-next" for compute shaders.
        "vo" to "gpu",
        "gpu-context" to "android",

        // === Audio Output ===
        // OpenSL ES is the most compatible audio output on Android.
        "ao" to "opensles,audiotrack",

        // === Demuxer ===
        // 50 MB forward readahead for high-bitrate content
        "demuxer-max-bytes" to "50MiB",
        // 25 MB backward seek buffer
        "demuxer-max-back-bytes" to "25MiB",

        // === Cache ===
        "cache" to "yes",
        "cache-secs" to "30",

        // === Subtitles ===
        // libass for advanced ASS/SSA subtitle rendering
        "sub-ass" to "yes",
        "sub-auto" to "fuzzy",
        "sub-font-size" to "42",
        "sub-border-size" to "2",
        "sub-shadow-offset" to "1",
        "sub-shadow-color" to "#80000000",

        // === Misc ===
        "config-dir" to mpvConfigDir.absolutePath,
        "screenshot-directory" to (
            File(context.getExternalFilesDir(null), "screenshots")
                .also { it?.mkdirs() }.toString()
            ),
        "msg-level" to "all=v",

        // Keep the player alive even if video fails (e.g. audio-only streams)
        "force-window" to "no",

        // Don't pause on init failure — allows partial stream playback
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

        // Keyframe-only seeking for fast channel switching
        "hr-seek" to "no",

        // MPEG-TS specific: don't wait for full analysis
        "demuxer-lavf-analyzeduration" to "0.5",
        "demuxer-lavf-probesize" to "500000",

        // Reset audio on seek to prevent desync on channel switch
        "audio-stream-silence" to "yes",

        // Drop frames rather than accumulate delay
        "framedrop" to "decoder+vo",

        // Most IPTV streams are progressive
        "deinterlace" to "no",

        // Always maintain correct aspect ratio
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

        // Video post-processing — high-quality scaling
        "scale" to "ewa_lanczossharp",
        "cscale" to "ewa_lanczossharp",
        "dscale" to "mitchell",
        "correct-downscaling" to "yes",
        "sigmoid-upscaling" to "yes",

        // Dithering for banding reduction
        "dither-depth" to "auto",
        "temporal-dither" to "yes",

        // Deband filter
        "deband" to "yes",
        "deband-iterations" to "4",
        "deband-threshold" to "48",
        "deband-range" to "16",

        // Interpolation for smooth 24fps→60fps display
        "interpolation" to "yes",
        "tscale" to "oversample",

        // Audio normalization
        "audio-normalize-downmix" to "yes",
        "volume-max" to "200",
        "af" to "dynaudnorm=f=250:g=31:p=0.95",
    )

    /**
     * VOD Low-End profile — reduced processing for Firestick / low-RAM devices.
     */
    private fun getVodLowEndOptions(): Map<String, String> = mapOf(
        "cache-secs" to "15",
        "demuxer-max-bytes" to "30MiB",
        "demuxer-max-back-bytes" to "10MiB",

        "hr-seek" to "yes",

        // Bilinear scaling is fastest on constrained devices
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
     * Handled primarily by Android key events, but defines fallbacks here.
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
            Timber.w(e, "Could not extract bundled fonts (no fonts/ in assets — this is OK)")
        }
    }
}
