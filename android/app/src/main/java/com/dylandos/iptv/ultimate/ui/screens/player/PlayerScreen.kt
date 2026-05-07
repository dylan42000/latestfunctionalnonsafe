package com.dylandos.iptv.ultimate.ui.screens.player

import android.net.Uri
import android.os.ParcelFileDescriptor
import android.view.ViewGroup
import androidx.compose.animation.*
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.*
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import com.dylandos.iptv.ultimate.service.PlayerRecordingBridge
import com.dylandos.iptv.ultimate.ui.screens.settings.SettingsViewModel
import com.dylandos.iptv.ultimate.ui.navigation.popBackStackSafe
import com.dylandos.iptv.ultimate.ui.navigation.popBackStackSafeDebounced
import com.dylandos.iptv.ultimate.ui.player.PipController
import com.dylandos.iptv.ultimate.ui.theme.*
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout
import timber.log.Timber

/**
 * DYLANDOS IPTV ULTIMATE — Player Screen
 *
 * Engine: LibVLC — handles Live TV, Movies, and TV Series.
 *
 * Controls bar (shown on any D-pad press, auto-hides after 5 s):
 *   Live TV :  ◀◀  ▶/⏸  ▶▶  [CC]  [Audio]  [REC]  [⛶]  [✕]
 *   VOD     :  ◀◀  ▶/⏸  ▶▶  [Sub] [Audio]  [REC]  [⛶]  [✕]
 *
 * D-pad:
 *   LEFT / RIGHT  → move focus between control buttons
 *   OK            → activate focused button
 *   BACK          → close player
 *   UP (live)     → zap up (placeholder — wired via intent extras)
 *   DOWN (live)   → zap down
 */

// ── LibVLC factory functions ──────────────────────────────────────────────────

/**
 * Converts a hex color string like "#FFFFFF" to a LibVLC freetype ARGB integer
 * (0xAARRGGBB format with full alpha). Returns 0xFFFFFFFF on any parse error.
 */
private fun hexToVlcColor(hex: String): String {
    return try {
        val raw = android.graphics.Color.parseColor(hex)
        // LibVLC freetype color is 0xRRGGBB (no alpha in --freetype-color)
        "0x" + String.format("%06X", raw and 0xFFFFFF)
    } catch (_: Exception) { "0xFFFFFF" }
}

private fun makeLiveLibVLC(
    ctx: android.content.Context,
    subtitleSizeSp: Int = 24,
    subtitleColorHex: String = "#FFFFFF",
    subtitleOutlineColorHex: String = "#000000",
    subtitleBgOpacity: Int = 60
): LibVLC =
    LibVLC(ctx, arrayListOf(
        "--network-caching=3000",
        "--live-caching=3000",
        "--clock-jitter=0",           // Reduce jitter compensation — IPTV streams need this
        "--clock-synchro=0",          // Disable forced clock sync — prevents audio muting on PTS drift
        "--no-drop-late-frames",
        "--aout=android_audiotrack",  // AudioTrack is most reliable on Fire TV
        "--audio-resampler=soxr",     // Quality resampler — handles mismatched sample rates silently
        "--android-display-chroma=RV32",
        "--no-stats",
        // ── Subtitle rendering settings ───────────────────────────────────────
        "--freetype-fontsize=$subtitleSizeSp",
        "--freetype-color=${hexToVlcColor(subtitleColorHex)}",
        "--freetype-outline-color=${hexToVlcColor(subtitleOutlineColorHex)}",
        "--freetype-outline-thickness=2",
        "--freetype-background-opacity=${(subtitleBgOpacity * 255 / 100).coerceIn(0, 255)}"
    ))

private fun makeVodLibVLC(
    ctx: android.content.Context,
    subtitleSizeSp: Int = 24,
    subtitleColorHex: String = "#FFFFFF",
    subtitleOutlineColorHex: String = "#000000",
    subtitleBgOpacity: Int = 60
): LibVLC =
    LibVLC(ctx, arrayListOf(
        "--network-caching=5000",      // reduced from 8000 — 8s buffer caused long black screen on Firestick
        "--file-caching=5000",         // reduced from 8000 — same reason
        "--disc-caching=5000",
        "--clock-jitter=0",
        "--clock-synchro=0",
        "--no-drop-late-frames",
        "--no-skip-frames",
        "--http-reconnect",            // auto-reconnect stalled HLS segments without user intervention
        "--aout=android_audiotrack",         // AudioTrack is more reliable than OpenSL ES on Fire TV
        "--audio-resampler=soxr",            // High-quality resampler for VOD files
        "--android-display-chroma=RV32",
        "--no-stats",
        // ── Subtitle rendering settings ───────────────────────────────────────
        "--freetype-fontsize=$subtitleSizeSp",
        "--freetype-color=${hexToVlcColor(subtitleColorHex)}",
        "--freetype-outline-color=${hexToVlcColor(subtitleOutlineColorHex)}",
        "--freetype-outline-thickness=2",
        "--freetype-background-opacity=${(subtitleBgOpacity * 255 / 100).coerceIn(0, 255)}"
    ))

private fun buildMedia(libVLC: LibVLC, url: String, isLive: Boolean): Media =
    Media(libVLC, Uri.parse(url)).also { media ->
        if (isLive) {
            // Do NOT set :clock-jitter or :clock-synchro — they can cause audio dropout
            // by forcing the audio clock to sync too aggressively on IPTV streams.
            media.addOption(":network-caching=3000")
            media.addOption(":live-caching=3000")
        } else {
            media.addOption(":network-caching=5000")
            media.addOption(":file-caching=5000")
        }
    }

// ── Screen ────────────────────────────────────────────────────────────────────

/**
 * Resolves a DVR file URI to a LibVLC-playable URL string.
 *
 * SAF content:// → opens a fresh PFD and returns "file:///proc/self/fd/{n}"
 *   LibVLC Android opens /proc/self/fd/N as a regular file via the kernel symlink.
 *   "fd://{n}" is NOT supported by LibVLC on Android — it crashes immediately.
 *
 * Absolute path (no scheme) → prefix with "file://" so LibVLC knows the scheme.
 *   Uri.parse("/data/...") has null scheme → LibVLC native crash.
 *
 * file:// URI → pass through unchanged.
 */
private fun resolveDvrUri(
    context: android.content.Context,
    rawUri: String
): Pair<String, ParcelFileDescriptor?> {
    return when {
        rawUri.startsWith("content://") -> {
            try {
                val uri = Uri.parse(rawUri)
                val pfd = context.contentResolver.openFileDescriptor(uri, "r")
                if (pfd != null) {
                    // /proc/self/fd/{n} is the correct LibVLC format on Android.
                    // "fd://{n}" is a Windows VLC convention — NOT valid here.
                    val procPath = "file:///proc/self/fd/${pfd.fd}"
                    Timber.i("DVR playback: opened PFD fd=${pfd.fd} → $procPath for $rawUri")
                    Pair(procPath, pfd)
                } else {
                    Timber.w("DVR playback: contentResolver returned null PFD for $rawUri")
                    Pair(rawUri, null)
                }
            } catch (e: Exception) {
                Timber.e(e, "DVR playback: failed to open PFD for $rawUri")
                Pair(rawUri, null)
            }
        }
        rawUri.startsWith("file://") -> {
            // Already a proper URI — pass through
            Pair(rawUri, null)
        }
        rawUri.startsWith("/") -> {
            // Absolute path without scheme — add file:// so LibVLC can parse it
            Pair("file://$rawUri", null)
        }
        else -> Pair(rawUri, null)
    }
}

/** Elapsed and total (or "—" for unknown), plus local clock for live. */
private fun formatPlaybackTimeMs(ms: Long): String {
    if (ms < 0) return "—"
    val totalSec = (ms / 1000L).toInt()
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) String.format(Locale.getDefault(), "%d:%02d:%02d", h, m, s)
    else String.format(Locale.getDefault(), "%d:%02d", m, s)
}

private fun localTimeShortString(): String =
    DateFormat.getTimeInstance(DateFormat.SHORT, Locale.getDefault()).format(Date())

@Composable
private fun PlaybackTimeReadout(
    isLive: Boolean,
    mediaPlayer: MediaPlayer,
    timeTick: Int,
    textColor: Color,
    subtextColor: Color,
    mainFont: TextUnit,
    alignEnd: Boolean
) {
    // timeTick drives periodic recomposition for position, duration, and wall clock (live)
    @Suppress("unused")
    val _tick = timeTick
    val (current, endLabel) = run {
        try {
            val t = mediaPlayer.time
            val len = mediaPlayer.length
            val cur = formatPlaybackTimeMs(t)
            if (len > 0) cur to formatPlaybackTimeMs(len)
            else {
                if (t >= 0) cur to "—"
                else "—" to "—"
            }
        } catch (_: Exception) {
            "—" to "—"
        }
    }
    val local = if (isLive) localTimeShortString() else null
    val hAlign = if (alignEnd) Alignment.End else Alignment.Start
    Column(horizontalAlignment = hAlign) {
        Text(
            text = "$current / $endLabel",
            color = textColor,
            fontSize = mainFont,
            fontWeight = FontWeight.Medium
        )
        if (isLive) {
            Text(
                text = "Now: $local",
                color = subtextColor,
                fontSize = (mainFont.value * 0.75f).sp
            )
        }
    }
}

@Composable
fun PlayerScreen(
    navController: NavController,
    streamType: String,
    streamId: String,        // String so series episode IDs (non-numeric) work correctly
    extension: String,      // Container extension: "ts" for live, "mp4"/"mkv" for VOD/series
    viewModel: PlayerViewModel = hiltViewModel(),
    dvrViewModel: com.dylandos.iptv.ultimate.ui.screens.dvr.DvrViewModel = hiltViewModel(),
    settingsViewModel: SettingsViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsState()
    val settingsState by settingsViewModel.state.collectAsState()

    val isLive = streamType == "live"
    val isDvr  = streamType == "dvr"
    /** Center “now playing” card on each channel change / zap (live only). */
    var showLiveZapOsd by remember { mutableStateOf(false) }
    var showControls by remember { mutableStateOf(true) }
    var isPlaying by remember { mutableStateOf(false) }
    var controlIndex by remember { mutableIntStateOf(1) }  // Start on Play/Pause button
    var isRecording by remember { mutableStateOf(false) }  // DVR toggle state
    var autoRecoveryAttempts by remember { mutableIntStateOf(0) }  // VLC crash auto-recovery counter
    var activeRecordingId by remember { mutableStateOf<String?>(null) }  // DVR: ID of current recording for stop
    var isFullscreen by remember { mutableStateOf(false) }            // Fullscreen / immersive mode toggle
    var subtitleTracks by remember { mutableStateOf<List<MediaPlayer.TrackDescription>>(emptyList()) }
    var audioTracks    by remember { mutableStateOf<List<MediaPlayer.TrackDescription>>(emptyList()) }
    // Full subtitle picker sheet (LibVlcSubtitleManager-backed, replaces inline picker on long-press CC)
    var showFullSubtitleSheet by remember { mutableStateOf(false) }

    // LibVLC engine — use runCatching so a native load failure doesn't crash the
    // entire composable. If the .so cannot be loaded, vlcInitError is set and the
    // UI shows a recoverable error card instead of silently killing the activity.
    // Subtitle settings from SettingsViewModel are baked into LibVLC init args so
    // font size, color, outline color, and background opacity are applied immediately.
    var vlcInitError by remember { mutableStateOf<String?>(null) }
    val libVLC = remember(streamType, settingsState.subtitleSizeSp, settingsState.subtitleColorHex,
                          settingsState.subtitleOutlineColorHex, settingsState.subtitleBgOpacity) {
        runCatching {
            if (isLive) makeLiveLibVLC(
                ctx = context,
                subtitleSizeSp = settingsState.subtitleSizeSp,
                subtitleColorHex = settingsState.subtitleColorHex,
                subtitleOutlineColorHex = settingsState.subtitleOutlineColorHex,
                subtitleBgOpacity = settingsState.subtitleBgOpacity
            ) else makeVodLibVLC(
                ctx = context,
                subtitleSizeSp = settingsState.subtitleSizeSp,
                subtitleColorHex = settingsState.subtitleColorHex,
                subtitleOutlineColorHex = settingsState.subtitleOutlineColorHex,
                subtitleBgOpacity = settingsState.subtitleBgOpacity
            )
        }
            .onFailure { Timber.e(it, "LibVLC native init failed") }
            .getOrNull()
    }
    val mediaPlayer = remember(libVLC) {
        libVLC?.let {
            runCatching { MediaPlayer(it) }
                .onFailure { e -> Timber.e(e, "MediaPlayer creation failed") }
                .getOrNull()
        }
    }
    var vlcLayout by remember { mutableStateOf<VLCVideoLayout?>(null) }
    // Holds the open PFD for DVR content:// playback — closed when player is disposed
    var dvrPfd by remember { mutableStateOf<ParcelFileDescriptor?>(null) }

    // Auto-hide controls after 5 seconds of no D-pad input
    LaunchedEffect(showControls) {
        if (showControls) {
            delay(5000)
            showControls = false
        }
    }

    LaunchedEffect(uiState.streamUrl, isLive) {
        if (!isLive || uiState.streamUrl.isEmpty()) {
            showLiveZapOsd = false
            return@LaunchedEffect
        }
        showLiveZapOsd = true
        delay(6000)
        showLiveZapOsd = false
    }

    // Drive OSD time + progress bar updates ~1s while a player instance exists
    var timeTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(mediaPlayer) {
        if (mediaPlayer == null) return@LaunchedEffect
        while (isActive) {
            delay(1000)
            timeTick++
        }
    }

    // Track LibVLC playback state — nullable-safe (mediaPlayer can be null if init failed)
    DisposableEffect(mediaPlayer) {
        val listener = MediaPlayer.EventListener { event ->
            when (event.type) {
                MediaPlayer.Event.Playing -> {
                    isPlaying = true
                    autoRecoveryAttempts = 0  // Reset on successful play
                    // Re-read tracks — LibVLC only populates them AFTER Playing fires
                    subtitleTracks = try { mediaPlayer?.spuTracks?.toList() ?: emptyList() } catch (_: Exception) { emptyList() }
                    audioTracks    = try { mediaPlayer?.audioTracks?.toList() ?: emptyList() } catch (_: Exception) { emptyList() }
                }
                MediaPlayer.Event.Paused,
                MediaPlayer.Event.Stopped -> isPlaying = false
                MediaPlayer.Event.EncounteredError -> {
                    Timber.e("LibVLC error [$streamType] — auto-recovery attempt $autoRecoveryAttempts")
                    // Auto-restart up to 3 times before giving up and showing the error card
                    if (autoRecoveryAttempts < 3) {
                        autoRecoveryAttempts++
                    } else {
                        vlcInitError = "Stream error after $autoRecoveryAttempts retries. Check your connection."
                    }
                }
            }
        }
        mediaPlayer?.setEventListener(listener)
        onDispose { mediaPlayer?.setEventListener(null) }
    }

    // VOD resume: reset seek flag when a new stream starts; seek on first Playing event
    var resumedOnFirstPlay by remember { mutableStateOf(false) }
    LaunchedEffect(uiState.streamUrl) { resumedOnFirstPlay = false }
    LaunchedEffect(isPlaying) {
        if (!isPlaying || isLive || isDvr || resumedOnFirstPlay) return@LaunchedEffect
        val resumeMs = uiState.resumePositionMs
        if (resumeMs <= 5_000L) return@LaunchedEffect  // skip trivial positions
        resumedOnFirstPlay = true
        delay(300L) // let the stream buffer briefly before seeking
        try {
            mediaPlayer?.time = resumeMs
            Timber.i("VOD resume: seeked to ${resumeMs}ms")
        } catch (e: Exception) {
            Timber.e(e, "VOD resume seek failed")
        }
    }

    // Auto-recovery: when autoRecoveryAttempts increments (and < 3), restart playback
    LaunchedEffect(autoRecoveryAttempts) {        if (autoRecoveryAttempts in 1..3) {
            val mp     = mediaPlayer ?: return@LaunchedEffect
            val lc     = libVLC     ?: return@LaunchedEffect   // null-safe — never force !!
            val layout = vlcLayout  ?: return@LaunchedEffect
            val rawUrl = uiState.streamUrl.ifEmpty { return@LaunchedEffect }
            delay(2000L * autoRecoveryAttempts)  // backoff: 2s, 4s, 6s
            Timber.i("LibVLC auto-recovery attempt $autoRecoveryAttempts for $rawUrl")
            // For DVR, we must re-resolve the URI (open a fresh PFD) just like the
            // main playback LaunchedEffect does.  Passing the raw content:// or
            // absolute path directly to LibVLC causes the same crash we're recovering from.
            val (url, freshPfd) = if (isDvr) {
                dvrPfd?.let { try { it.close() } catch (_: Exception) {} }
                resolveDvrUri(context, rawUrl)
            } else {
                Pair(rawUrl, null)
            }
            dvrPfd = freshPfd
            try {
                try { mp.stop() } catch (_: Exception) {}
                try { mp.detachViews() } catch (_: Exception) {}
                delay(150)
                mp.attachViews(layout, null, false, false)
                val media = buildMedia(lc, url, isLive)
                mp.media = media
                media.release()
                mp.play()
            } catch (e: Exception) {
                Timber.e(e, "Auto-recovery failed: $url")
            }
        }
    }

    // Release on exit — nullable-safe. Also close any open DVR PFD.
    // Also clear the bridge so RecordingService knows the player is gone.
    DisposableEffect(Unit) {
        PipController.activate()   // signal MainActivity that PiP is available
        onDispose {
            PipController.deactivate()
            mediaPlayer?.stop()
            mediaPlayer?.detachViews()
            mediaPlayer?.release()
            libVLC?.release()
            dvrPfd?.let { try { it.close() } catch (_: Exception) {} }
            PlayerRecordingBridge.reportStopped()   // clears bridge URL → TEE watchdog auto-finalizes
        }
    }

    // ── Firestick Sleep Prevention ──────────────────────────────────────────────
    // FLAG_KEEP_SCREEN_ON: signals to the window manager that display must stay on.
    // SCREEN_BRIGHT_WAKE_LOCK: low-level power lock that forces the display to stay
    //   fully lit, bypassing Fire OS's aggressive 30-min display sleep timer.
    //   Combined with FLAG_KEEP_SCREEN_ON this reliably prevents Fire TV sleep
    //   (the 30-min inactivity shutdown that kills the video surface mid-stream).
    // ON_AFTER_RELEASE: keeps the screen on briefly after the lock releases so the
    //   user sees the UI rather than a black screen on player exit.
    // NO timeout cap — wake lock is held for the entire player session and released
    //   in onDispose when the player exits. This is safe because onDispose is always
    //   called (Compose guarantees DisposableEffect cleanup on recomposition exit).
    DisposableEffect(Unit) {
        val activity = context as? android.app.Activity
        activity?.window?.addFlags(
            android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
            android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
        )
        val pm = context.getSystemService(android.content.Context.POWER_SERVICE) as? android.os.PowerManager
        @Suppress("DEPRECATION")
        val wl = pm?.newWakeLock(
            android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
            android.os.PowerManager.ON_AFTER_RELEASE,
            "DylandosIPTV:PlayerScreenWakeLock"
        )?.also { it.acquire() }  // No timeout — released in onDispose below
        onDispose {
            wl?.let { if (it.isHeld) try { it.release() } catch (_: Exception) {} }
            activity?.window?.clearFlags(
                android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
            // Restore navigation bars if user exits while fullscreen mode is active
            activity?.window?.decorView?.let { dv ->
                @Suppress("DEPRECATION")
                dv.systemUiVisibility = android.view.View.SYSTEM_UI_FLAG_VISIBLE
            }
        }
    }

    // Single LaunchedEffect that guarantees attachViews() runs BEFORE play().
    // On channel zap (URL change), we must stop + detachViews() before re-attaching
    // to prevent LibVLC's "Can't set view when already attached" native exception.
    LaunchedEffect(vlcLayout, uiState.streamUrl) {
        val mp = mediaPlayer ?: run {
            vlcInitError = "Media engine failed to initialize. Please restart the app."
            return@LaunchedEffect
        }
        val layout = vlcLayout ?: return@LaunchedEffect
        val rawUrl = uiState.streamUrl.ifEmpty { return@LaunchedEffect }

        // For DVR recordings with content:// URIs, open a fresh PFD every time the
        // URL changes. Close the previous one first to avoid FD leaks.
        val (url, freshPfd) = if (isDvr) {
            dvrPfd?.let { try { it.close() } catch (_: Exception) {} }
            resolveDvrUri(context, rawUrl)
        } else {
            Pair(rawUrl, null)
        }
        dvrPfd = freshPfd

        try {
            // Always stop + detach first. On first play mp.isPlaying=false and
            // detachViews() is a no-op if nothing is attached, so this is safe.
            try { mp.stop() } catch (_: Exception) {}
            try { mp.detachViews() } catch (_: Exception) {}
            // Small delay so LibVLC surface state machine settles (critical on zap)
            kotlinx.coroutines.delay(if (isLive) 120L else 80L)
            mp.attachViews(layout, null, false, false)  // surface MUST be attached first
            val media = buildMedia(libVLC!!, url, isLive)
            mp.media = media
            media.release()
            mp.play()
            // Report active URL to bridge so RecordingService can detect it and
            // avoid opening a second Xtream connection (TEE mode).
            if (!isDvr) PlayerRecordingBridge.reportPlaying(url)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.e(e, "LibVLC playback failed: $url")
            vlcInitError = "Playback error: ${e.message}"
        }
    }

    // TEE recording: observe start request from RecordingService.
    // When DVR starts while this player is streaming the same URL, we reload VLC
    // with :sout=#duplicate so one connection feeds both display and file write.
    val teeRequest by PlayerRecordingBridge.teeRequest.collectAsState()
    LaunchedEffect(teeRequest) {
        val req    = teeRequest ?: return@LaunchedEffect
        val mp     = mediaPlayer ?: run { PlayerRecordingBridge.consumeTeeRequest(); return@LaunchedEffect }
        val lc     = libVLC     ?: run { PlayerRecordingBridge.consumeTeeRequest(); return@LaunchedEffect }
        val layout = vlcLayout  ?: run { PlayerRecordingBridge.consumeTeeRequest(); return@LaunchedEffect }
        val url    = uiState.streamUrl.ifEmpty { PlayerRecordingBridge.consumeTeeRequest(); return@LaunchedEffect }
        Timber.i("DVR TEE: reloading VLC with #duplicate for recording ${req.recordingId}")
        try {
            mp.stop()
            mp.detachViews()
            delay(100)
            mp.attachViews(layout, null, false, false)
            val media = Media(lc, Uri.parse(url)).apply {
                addOption(":network-caching=3000")
                addOption(":live-caching=3000")
                addOption(":sout=#duplicate{dst=display,dst=std{access=file,mux=ts,dst=${req.outputPath}}}")
                addOption(":sout-keep")
            }
            mp.media = media
            media.release()
            mp.play()
            isRecording = true
            activeRecordingId = req.recordingId
        } catch (e: Exception) {
            Timber.e(e, "DVR TEE reload failed")
        }
        PlayerRecordingBridge.consumeTeeRequest()
    }

    // TEE recording: observe stop request — reload VLC without :sout to resume clean playback.
    val teeStopId by PlayerRecordingBridge.teeStopId.collectAsState()
    LaunchedEffect(teeStopId) {
        val stopId = teeStopId ?: return@LaunchedEffect
        if (activeRecordingId != stopId) { PlayerRecordingBridge.consumeTeeStop(); return@LaunchedEffect }
        val mp     = mediaPlayer ?: run { PlayerRecordingBridge.consumeTeeStop(); return@LaunchedEffect }
        val lc     = libVLC     ?: run { PlayerRecordingBridge.consumeTeeStop(); return@LaunchedEffect }
        val layout = vlcLayout  ?: run { PlayerRecordingBridge.consumeTeeStop(); return@LaunchedEffect }
        val url    = uiState.streamUrl.ifEmpty { PlayerRecordingBridge.consumeTeeStop(); return@LaunchedEffect }
        Timber.i("DVR TEE STOP: reloading VLC without :sout for recording $stopId")
        try {
            mp.stop()
            mp.detachViews()
            delay(100)
            mp.attachViews(layout, null, false, false)
            val media = buildMedia(lc, url, isLive)
            mp.media = media
            media.release()
            mp.play()
            if (!isDvr) PlayerRecordingBridge.reportPlaying(url)
        } catch (e: Exception) {
            Timber.e(e, "DVR TEE stop reload failed")
        }
        isRecording = false
        activeRecordingId = null
        PlayerRecordingBridge.consumeTeeStop()
    }

    // Load stream URL — pass extension so VOD/series use the correct file extension
    LaunchedEffect(streamId, streamType) {
        viewModel.loadStream(streamType, streamId, extension)
    }

    // Subtitle/audio picker state hoisted here so the outer onKeyEvent can toggle them
    // directly when the user presses OK/Enter on control buttons 3 (sub) and 4 (audio).
    var showSubtitlePicker by remember { mutableStateOf(false) }
    var showAudioPicker    by remember { mutableStateOf(false) }
    // D-pad cursor index inside the open picker (0-based track index)
    var subtitlePickerFocusIndex by remember { mutableIntStateOf(0) }
    var audioPickerFocusIndex    by remember { mutableIntStateOf(0) }

    // Reset picker cursor to top whenever a picker is freshly opened
    LaunchedEffect(showSubtitlePicker) { if (showSubtitlePicker) subtitlePickerFocusIndex = 0 }
    LaunchedEffect(showAudioPicker)    { if (showAudioPicker)    audioPickerFocusIndex    = 0 }

    // Number of control buttons for the current mode: ◀◀ ▶/⏸ ▶▶ CC/Sub Audio Rec PiP ⛶ ✕
    // 9 total (indices 0-8) — Close button at index 8 must be reachable by D-pad.
    // Using 8 here previously caused modulo wrap to skip the Close button entirely.
    val controlCount = 9

    // Full-screen container — intercepts ALL D-pad
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                // Any key shows controls
                showControls = true
                when (event.key) {
                    Key.Back -> {
                        when {
                            showSubtitlePicker -> { showSubtitlePicker = false; true }
                            showAudioPicker    -> { showAudioPicker    = false; true }
                            else -> { mediaPlayer?.stop(); navController.popBackStackSafeDebounced(); true }
                        }
                    }
                    Key.DirectionLeft -> {
                        when {
                            showSubtitlePicker || showAudioPicker -> true  // pickers are vertical-only
                            showControls -> {
                                // Circular: wrap from 0 back to last button
                                controlIndex = (controlIndex - 1 + controlCount) % controlCount
                                true
                            }
                            else -> false
                        }
                    }
                    Key.DirectionRight -> {
                        when {
                            showSubtitlePicker || showAudioPicker -> true  // pickers are vertical-only
                            showControls -> {
                                // Circular: wrap from last button back to 0
                                controlIndex = (controlIndex + 1) % controlCount
                                true
                            }
                            else -> false
                        }
                    }
                    Key.DirectionCenter, Key.Enter -> {
                        showControls = true
                        // Picker selection takes priority — outer Box must not dispatch to
                        // control buttons while a track picker is open.
                        if (showSubtitlePicker) {
                            if (subtitleTracks.isNotEmpty()) {
                                val track = subtitleTracks.getOrNull(subtitlePickerFocusIndex)
                                if (track != null) {
                                    try { mediaPlayer?.spuTrack = track.id } catch (_: Exception) {}
                                }
                            }
                            showSubtitlePicker = false
                            return@onKeyEvent true
                        }
                        if (showAudioPicker) {
                            if (audioTracks.isNotEmpty()) {
                                val track = audioTracks.getOrNull(audioPickerFocusIndex)
                                if (track != null) {
                                    try { mediaPlayer?.audioTrack = track.id } catch (_: Exception) {}
                                }
                            }
                            showAudioPicker = false
                            return@onKeyEvent true
                        }
                        if (mediaPlayer != null) {
                            when (controlIndex) {
                                0 -> try { mediaPlayer.time = maxOf(0L, mediaPlayer.time - 10_000L) } catch (_: Exception) {}
                                1 -> try {
                                    if (mediaPlayer.isPlaying) mediaPlayer.pause() else mediaPlayer.play()
                                } catch (_: Exception) {}
                                2 -> try { mediaPlayer.time = mediaPlayer.time + 10_000L } catch (_: Exception) {}
                                3 -> showSubtitlePicker = !showSubtitlePicker
                                4 -> showAudioPicker    = !showAudioPicker
                                5 -> {
                                    // DVR Record / Stop toggle — bidirectional with proper ID tracking
                                    if (isRecording) {
                                        activeRecordingId?.let { dvrViewModel.stopRecording(it) }
                                        activeRecordingId = null
                                        isRecording = false
                                    } else {
                                        val state = uiState
                                        if (state.streamUrl.isNotEmpty()) {
                                            activeRecordingId = dvrViewModel.startRecording(
                                                channelName = state.streamTitle.ifEmpty { "Channel $streamId" },
                                                channelId   = streamId.toIntOrNull() ?: 0,
                                                streamUrl   = state.streamUrl
                                            )
                                            isRecording = true
                                        }
                                    }
                                }
                                6 -> {
                                    // Picture-in-Picture: the LibVLC surface keeps rendering;
                                    // MainActivity.onUserLeaveHint handles the API call, but we
                                    // also trigger directly here for the remote button press path.
                                    val activity = context as? android.app.Activity
                                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O
                                        && activity != null) {
                                        val params = android.app.PictureInPictureParams.Builder()
                                            .setAspectRatio(android.util.Rational(16, 9))
                                            .build()
                                        activity.enterPictureInPictureMode(params)
                                    }
                                }
                                7 -> {
                                    // Fullscreen toggle — hides Android navigation + status bars
                                    // for a true cinema-mode immersive experience.
                                    val activity = context as? android.app.Activity
                                    if (activity != null) {
                                        val decorView = activity.window.decorView
                                        if (isFullscreen) {
                                            @Suppress("DEPRECATION")
                                            decorView.systemUiVisibility = android.view.View.SYSTEM_UI_FLAG_VISIBLE
                                            isFullscreen = false
                                        } else {
                                            @Suppress("DEPRECATION")
                                            decorView.systemUiVisibility = (
                                                android.view.View.SYSTEM_UI_FLAG_FULLSCREEN or
                                                android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                                                android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                                            )
                                            isFullscreen = true
                                        }
                                    }
                                }
                                8 -> { mediaPlayer?.stop(); navController.popBackStackSafeDebounced() }
                            }
                        }
                        true  // Always consume — prevents system Back on some Firestick remotes
                    }
                    Key.DirectionUp -> {
                        when {
                            showSubtitlePicker -> {
                                subtitlePickerFocusIndex = (subtitlePickerFocusIndex - 1).coerceAtLeast(0)
                                true
                            }
                            showAudioPicker -> {
                                audioPickerFocusIndex = (audioPickerFocusIndex - 1).coerceAtLeast(0)
                                true
                            }
                            isLive -> {
                                showControls = true
                                viewModel.zapChannel(-1)
                                true
                            }
                            else -> true
                        }
                    }
                    Key.DirectionDown -> {
                        when {
                            showSubtitlePicker -> {
                                val maxIdx = (subtitleTracks.size - 1).coerceAtLeast(0)
                                subtitlePickerFocusIndex = (subtitlePickerFocusIndex + 1).coerceAtMost(maxIdx)
                                true
                            }
                            showAudioPicker -> {
                                val maxIdx = (audioTracks.size - 1).coerceAtLeast(0)
                                audioPickerFocusIndex = (audioPickerFocusIndex + 1).coerceAtMost(maxIdx)
                                true
                            }
                            isLive -> {
                                showControls = true
                                viewModel.zapChannel(+1)
                                true
                            }
                            else -> true
                        }
                    }
                    // ── FireStick / Android media remote keys ─────────────────────
                    // The dedicated Play/Pause, Rewind, and FastForward physical buttons
                    // on the Fire TV remote and most Android media remotes send these
                    // key codes. Map them directly to player actions regardless of
                    // whether the controls overlay is visible.
                    Key.MediaPlayPause -> {
                        showControls = true
                        try {
                            if (mediaPlayer?.isPlaying == true) mediaPlayer?.pause()
                            else mediaPlayer?.play()
                        } catch (_: Exception) {}
                        true
                    }
                    Key.MediaPlay -> {
                        showControls = true
                        try { mediaPlayer?.play() } catch (_: Exception) {}
                        true
                    }
                    Key.MediaPause -> {
                        showControls = true
                        try { mediaPlayer?.pause() } catch (_: Exception) {}
                        true
                    }
                    // Rewind / fast-forward — seek ±10 s for quick skips.
                    // Use MediaRewind / MediaFastForward (KEYCODE 89/90 on the remote).
                    Key.MediaRewind -> {
                        showControls = true
                        try { mediaPlayer?.let { it.time = maxOf(0L, it.time - 10_000L) } } catch (_: Exception) {}
                        true
                    }
                    Key.MediaFastForward -> {
                        showControls = true
                        try { mediaPlayer?.let { it.time = it.time + 10_000L } } catch (_: Exception) {}
                        true
                    }
                    // MediaSkipBackward / MediaSkipForward are KEYCODE 272/273 (Fire TV "chapter skip")
                    // — treat as ±30 s for a longer jump.
                    Key.MediaSkipBackward -> {
                        showControls = true
                        try { mediaPlayer?.let { it.time = maxOf(0L, it.time - 30_000L) } } catch (_: Exception) {}
                        true
                    }
                    Key.MediaSkipForward -> {
                        showControls = true
                        try { mediaPlayer?.let { it.time = it.time + 30_000L } } catch (_: Exception) {}
                        true
                    }
                    // MediaStop — stop and go back
                    Key.MediaStop -> {
                        mediaPlayer?.stop()
                        navController.popBackStackSafeDebounced()
                        true
                    }
                    else -> false
                }
            }
            .focusable()
    ) {
        when {
            uiState.isLoading -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        CircularProgressIndicator(color = Accent)
                        Text("Loading stream...", color = TextPrimary)
                    }
                }
            }

            // vlcInitError catches LibVLC native failures; uiState.error catches network/ViewModel failures
            vlcInitError != null || uiState.error != null -> {
                val displayError = vlcInitError ?: uiState.error ?: "Unknown error"
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        modifier = Modifier.padding(32.dp)
                    ) {
                        Icon(Icons.Default.Error, "Error", tint = StatusError, modifier = Modifier.size(64.dp))
                        Text("Playback Error", color = TextPrimary, fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.headlineSmall)
                        Text(displayError, color = TextSecondary)
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(
                                onClick = {
                                    vlcInitError = null
                                    autoRecoveryAttempts = 0
                                    // Force recompose of the playback LaunchedEffect by re-triggering
                                    viewModel.retryStream()
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = AccentSecondary)
                            ) { Text("Retry") }
                            Button(
                                onClick = { navController.popBackStackSafeDebounced() },
                                colors = ButtonDefaults.buttonColors(containerColor = Accent)
                            ) { Text("Go Back") }
                        }
                    }
                }
            }

            else -> {
                // LibVLC video surface
                AndroidView(
                    factory = { ctx ->
                        VLCVideoLayout(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            vlcLayout = this
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )

                // High-end live zapping / channel info (center) — EPG from short EPG
                AnimatedVisibility(
                    visible = isLive && showLiveZapOsd && uiState.streamUrl.isNotEmpty(),
                    enter = fadeIn(animationSpec = tween(280)) + scaleIn(initialScale = 0.94f, animationSpec = tween(320)),
                    exit = fadeOut(animationSpec = tween(400)),
                    modifier = Modifier.align(Alignment.Center)
                ) {
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 40.dp)
                            .widthIn(max = 520.dp)
                            .background(
                                brush = Brush.verticalGradient(
                                    listOf(
                                        Color(0xE6181820),
                                        Color(0xF00D1117)
                                    )
                                ),
                                shape = RoundedCornerShape(16.dp)
                            )
                            .border(1.5.dp, Accent.copy(alpha = 0.65f), RoundedCornerShape(16.dp))
                            .padding(horizontal = 28.dp, vertical = 22.dp)
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = uiState.streamTitle,
                                color = Color.White,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 2,
                                textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(8.dp))
                            if (!uiState.liveEpgTitle.isNullOrBlank()) {
                                Text(
                                    text = uiState.liveEpgTitle!!,
                                    color = TextPrimary.copy(alpha = 0.95f),
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 2,
                                    textAlign = TextAlign.Center
                                )
                            } else {
                                Text(
                                    text = "Program info loading…",
                                    color = TextTertiary,
                                    fontSize = 14.sp
                                )
                            }
                            if (!uiState.liveEpgTime.isNullOrBlank()) {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = uiState.liveEpgTime!!,
                                    color = Accent.copy(alpha = 0.9f),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }

                // Controls overlay (animated slide-in from bottom)
                AnimatedVisibility(
                    visible = showControls,
                    enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
                    exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
                    modifier = Modifier.align(Alignment.BottomCenter)
                ) {
                    // Guard: only render controls when mediaPlayer is confirmed non-null
                    // (vlcInitError would already be shown above if null)
                    if (mediaPlayer != null) {
                        PlayerControls(
                            title = uiState.streamTitle,
                            isLive = isLive,
                            isPlaying = isPlaying,
                            isRecording = isRecording,
                            isFullscreen = isFullscreen,
                            focusedIndex = controlIndex,
                            mediaPlayer = mediaPlayer,
                            timeTick = timeTick,
                            subtitleTracks = subtitleTracks,
                            audioTracks    = audioTracks,
                            showSubtitlePicker = showSubtitlePicker,
                            showAudioPicker    = showAudioPicker,
                            subtitlePickerFocusIndex = subtitlePickerFocusIndex,
                            audioPickerFocusIndex    = audioPickerFocusIndex,
                            onFocusChanged = { controlIndex = it },
                            onSubtitlePickerChange = { showSubtitlePicker = it },
                            onAudioPickerChange    = { showAudioPicker = it },
                            onControlAction = { idx ->
                                showControls = true
                                when (idx) {
                                    0 -> try { mediaPlayer.time = maxOf(0L, mediaPlayer.time - 10_000L) } catch (_: Exception) {}
                                    1 -> try { if (mediaPlayer.isPlaying) mediaPlayer.pause() else mediaPlayer.play() } catch (_: Exception) {}
                                    2 -> try { mediaPlayer.time = mediaPlayer.time + 10_000L } catch (_: Exception) {}
                                    // 3: CC/Subtitle — first press toggles quick inline picker;
                                    //    second press (while picker is open) opens full sheet.
                                    3 -> {
                                        if (showSubtitlePicker) {
                                            showSubtitlePicker = false
                                            showFullSubtitleSheet = true
                                        } else {
                                            showSubtitlePicker = true
                                        }
                                    }
                                    4 -> showAudioPicker    = !showAudioPicker
                                    5 -> {
                                        if (isRecording) {
                                            activeRecordingId?.let { dvrViewModel.stopRecording(it) }
                                            activeRecordingId = null
                                            isRecording = false
                                        } else {
                                            val state = uiState
                                            if (state.streamUrl.isNotEmpty()) {
                                                activeRecordingId = dvrViewModel.startRecording(
                                                    channelName = state.streamTitle.ifEmpty { "Channel $streamId" },
                                                    channelId   = streamId.toIntOrNull() ?: 0,
                                                    streamUrl   = state.streamUrl
                                                )
                                                isRecording = true
                                            }
                                        }
                                    }
                                    6 -> {
                                        val activity = context as? android.app.Activity
                                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O
                                            && activity != null) {
                                            val params = android.app.PictureInPictureParams.Builder()
                                                .setAspectRatio(android.util.Rational(16, 9))
                                                .build()
                                            activity.enterPictureInPictureMode(params)
                                        }
                                    }
                                    7 -> {
                                        val activity = context as? android.app.Activity
                                        if (activity != null) {
                                            val decorView = activity.window.decorView
                                            if (isFullscreen) {
                                                @Suppress("DEPRECATION")
                                                decorView.systemUiVisibility = android.view.View.SYSTEM_UI_FLAG_VISIBLE
                                                isFullscreen = false
                                            } else {
                                                @Suppress("DEPRECATION")
                                                decorView.systemUiVisibility = (
                                                    android.view.View.SYSTEM_UI_FLAG_FULLSCREEN or
                                                    android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                                                    android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                                                )
                                                isFullscreen = true
                                            }
                                        }
                                    }
                                    8 -> { mediaPlayer.stop(); navController.popBackStackSafeDebounced() }
                                }
                            },
                            onBack = {
                                mediaPlayer.stop()
                                navController.popBackStackSafeDebounced()
                            },
                            onHide = { showControls = false }
                        )
                    }
                }

                // Title overlay (top) always visible for 3 s on start
                AnimatedVisibility(
                    visible = showControls,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.align(Alignment.TopStart)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xAA000000))
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Channel logo (only shown for live TV streams when an icon URL is available)
                        if (uiState.streamIconUrl.isNotEmpty()) {
                            coil.compose.AsyncImage(
                                model = uiState.streamIconUrl,
                                contentDescription = uiState.streamTitle,
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(4.dp)),
                                contentScale = androidx.compose.ui.layout.ContentScale.Fit
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                        }
                        Text(
                            text = uiState.streamTitle,
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )
                        if (isLive) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Surface(
                                color = StatusError.copy(alpha = 0.8f),
                                shape = RoundedCornerShape(4.dp)
                            ) {
                                Text(
                                    "LIVE",
                                    color = Color.White,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        if (mediaPlayer != null) {
                            Spacer(modifier = Modifier.weight(1f))
                            PlaybackTimeReadout(
                                isLive = isLive,
                                mediaPlayer = mediaPlayer,
                                timeTick = timeTick,
                                textColor = TextPrimary,
                                subtextColor = TextSecondary,
                                mainFont = 14.sp,
                                alignEnd = true
                            )
                        }
                    }
                }

                // ── Full-featured SubtitlePickerSheet overlay ──────────────────────
                // Uses LibVlcSubtitleManager to enumerate/select embedded tracks and
                // expose subtitle appearance controls without leaving playback.
                if (showFullSubtitleSheet && mediaPlayer != null) {
                    val subtitleManager = remember(mediaPlayer) {
                        com.dylandos.iptv.ultimate.player.subtitle.LibVlcSubtitleManager(mediaPlayer)
                    }
                    com.dylandos.iptv.ultimate.player.subtitle.SubtitlePickerSheet(
                        subtitleManager = subtitleManager,
                        isLiveTv = isLive,
                        onDismiss = { showFullSubtitleSheet = false }
                    )
                }
            }
        }
    }
}

// ── Controls Overlay ──────────────────────────────────────────────────────────

@Composable
private fun PlayerControls(
    title: String,
    isLive: Boolean,
    isPlaying: Boolean,
    isRecording: Boolean,
    isFullscreen: Boolean,
    focusedIndex: Int,
    mediaPlayer: MediaPlayer,
    timeTick: Int,
    subtitleTracks: List<MediaPlayer.TrackDescription>,
    audioTracks: List<MediaPlayer.TrackDescription>,
    showSubtitlePicker: Boolean,
    showAudioPicker: Boolean,
    subtitlePickerFocusIndex: Int,
    audioPickerFocusIndex: Int,
    onFocusChanged: (Int) -> Unit,
    onSubtitlePickerChange: (Boolean) -> Unit,
    onAudioPickerChange: (Boolean) -> Unit,
    onControlAction: (Int) -> Unit,
    onBack: () -> Unit,
    onHide: () -> Unit
    ) {
    @Suppress("unused")
    val _tick = timeTick

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xCC000000))
            .padding(vertical = 16.dp, horizontal = 24.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {

            // Progress bar (VOD / DVR; live usually has no duration)
            if (!isLive) {
                val position = try { mediaPlayer.position } catch (_: Exception) { 0f }
                LinearProgressIndicator(
                    progress = { position },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp),
                    color = Accent,
                    trackColor = BgSurface3
                )
            }

            PlaybackTimeReadout(
                isLive = isLive,
                mediaPlayer = mediaPlayer,
                timeTick = timeTick,
                textColor = TextPrimary,
                subtextColor = TextSecondary,
                mainFont = 13.sp,
                alignEnd = false
            )

            // Controls row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 0: Rewind
                PlayerControlBtn(
                    icon = Icons.Default.FastRewind,
                    label = "Rewind",
                    index = 0,
                    focusedIndex = focusedIndex,
                    onFocused = { onFocusChanged(0) },
                    onClick = { onControlAction(0) }
                )

                // 1: Play / Pause
                PlayerControlBtn(
                    icon = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    label = if (isPlaying) "Pause" else "Play",
                    index = 1,
                    focusedIndex = focusedIndex,
                    onFocused = { onFocusChanged(1) },
                    isPrimary = true,
                    onClick = { onControlAction(1) }
                )

                // 2: Fast-forward
                PlayerControlBtn(
                    icon = Icons.Default.FastForward,
                    label = "Forward",
                    index = 2,
                    focusedIndex = focusedIndex,
                    onFocused = { onFocusChanged(2) },
                    onClick = { onControlAction(2) }
                )

                // Divider visual
                Box(modifier = Modifier.width(1.dp).height(32.dp).background(BorderDefault))

                // 3: Subtitles (VOD) / Closed Caption (Live)
                PlayerControlBtn(
                    icon = Icons.Default.ClosedCaption,
                    label = if (isLive) "CC" else "Sub",
                    index = 3,
                    focusedIndex = focusedIndex,
                    onFocused = { onFocusChanged(3) },
                    onClick = { onControlAction(3) }
                )

                // 4: Audio track
                PlayerControlBtn(
                    icon = Icons.Default.RecordVoiceOver,
                    label = "Audio",
                    index = 4,
                    focusedIndex = focusedIndex,
                    onFocused = { onFocusChanged(4) },
                    onClick = { onControlAction(4) }
                )

                // Divider visual
                Box(modifier = Modifier.width(1.dp).height(32.dp).background(BorderDefault))

                // 5: Record / Stop Recording
                PlayerControlBtn(
                    icon = if (isRecording) Icons.Default.Stop else Icons.Default.FiberManualRecord,
                    label = if (isRecording) "Stop REC" else "REC",
                    index = 5,
                    focusedIndex = focusedIndex,
                    isActive = isRecording,
                    onFocused = { onFocusChanged(5) },
                    tint = StatusError,
                    onClick = { onControlAction(5) }
                )

                // 6: Picture-in-Picture
                PlayerControlBtn(
                    icon = Icons.Default.PictureInPicture,
                    label = "PiP",
                    index = 6,
                    focusedIndex = focusedIndex,
                    onFocused = { onFocusChanged(6) },
                    onClick = { onControlAction(6) }
                )

                // 7: Fullscreen / Exit Fullscreen
                PlayerControlBtn(
                    icon = if (isFullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                    label = if (isFullscreen) "Exit FS" else "Full",
                    index = 7,
                    focusedIndex = focusedIndex,
                    onFocused = { onFocusChanged(7) },
                    onClick = { onControlAction(7) }
                )

                // 8: Close / Back
                PlayerControlBtn(
                    icon = Icons.Default.Close,
                    label = "Close",
                    index = 8,
                    focusedIndex = focusedIndex,
                    onFocused = { onFocusChanged(8) },
                    onClick = { onControlAction(8) }
                )
            }
        }

        // Subtitle / CC track picker — shows feedback even when no tracks found
        if (showSubtitlePicker) {
            // Build an enhanced track list: "Disable" option + all SPU tracks.
            // For live TV, LibVLC names CC tracks "CC1", "CC2", "Service 1" etc.
            // We add a "Disable" entry first (trackId = -1) so the user can always
            // turn off subtitles without leaving the picker.
            val disableEntry = Pair(-1, "Disable CC / Subtitles")
            val enhancedTracks: List<Pair<Int, String>> = listOf(disableEntry) +
                subtitleTracks.map { track ->
                    // Improve track display names: label empty/generic names
                    val rawName = track.name ?: ""
                    val displayName = when {
                        rawName.isBlank() -> if (isLive) "Closed Caption" else "Subtitle ${track.id}"
                        rawName.equals("Track 1", ignoreCase = true) ||
                        rawName.equals("Track 2", ignoreCase = true) -> {
                            if (isLive) "CC $rawName" else rawName
                        }
                        else -> rawName
                    }
                    Pair(track.id, displayName)
                }

            EnhancedSubtitlePicker(
                tracks            = enhancedTracks,
                selectedId        = try { mediaPlayer.spuTrack } catch (_: Exception) { -1 },
                focusedItemIndex  = subtitlePickerFocusIndex,
                isLive            = isLive,
                mediaPlayer       = mediaPlayer,
                onSelect          = { trackId ->
                    try { mediaPlayer.spuTrack = trackId } catch (_: Exception) {}
                    onSubtitlePickerChange(false)
                },
                onDismiss         = { onSubtitlePickerChange(false) },
                modifier          = Modifier.align(Alignment.BottomCenter)
            )
        }

        // Audio track picker
        if (showAudioPicker) {
            if (audioTracks.isNotEmpty()) {
                TrackPickerDropdown(
                    tracks = audioTracks.map { Pair(it.id, it.name ?: "Audio ${it.id}") },
                    selectedId = try { mediaPlayer.audioTrack } catch (_: Exception) { -1 },
                    focusedItemIndex = audioPickerFocusIndex,
                    onSelect = { trackId ->
                        try { mediaPlayer.audioTrack = trackId } catch (_: Exception) {}
                        onAudioPickerChange(false)
                    },
                    onDismiss = { onAudioPickerChange(false) },
                    modifier = Modifier.align(Alignment.BottomCenter)
                )
            } else {
                NoTracksCard(
                    message = "No audio tracks found — stream may still be loading",
                    onDismiss = { onAudioPickerChange(false) },
                    modifier = Modifier.align(Alignment.BottomCenter)
                )
            }
        }
    }
}

// ── Control Button ────────────────────────────────────────────────────────────

@Composable
private fun PlayerControlBtn(
    icon: ImageVector,
    label: String,
    index: Int,
    focusedIndex: Int,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    isPrimary: Boolean = false,
    isActive: Boolean = false,   // true while DVR is recording — drives pulsing red ring
    tint: Color = TextPrimary
) {
    val isKeyFocused = index == focusedIndex
    val interactionSource = remember { MutableInteractionSource() }
    val isCompFocused by interactionSource.collectIsFocusedAsState()
    val showFocus = isKeyFocused || isCompFocused

    val scale by animateFloatAsState(
        targetValue = if (showFocus) 1.18f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "btnScale"
    )

    // Pulsing alpha for the recording-active ring
    val pulseTransition = rememberInfiniteTransition(label = "activePulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.35f, targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(750, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseAlpha"
    )

    val circleSize = if (isPrimary) 52.dp else 44.dp
    val iconSize   = if (isPrimary) 28.dp else 22.dp

    val bgColor = when {
        isActive && showFocus -> StatusError.copy(alpha = 0.35f)
        isActive              -> StatusError.copy(alpha = 0.20f)
        showFocus             -> Accent.copy(alpha = 0.28f)
        else                  -> BgSurface2
    }
    val borderColor = when {
        isActive  -> StatusError.copy(alpha = pulseAlpha)
        showFocus -> Accent
        else      -> Color.Transparent
    }
    val borderWidth = when {
        isActive && showFocus -> 3.dp
        isActive              -> 2.5.dp
        showFocus             -> 2.dp
        else                  -> 0.dp
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.scale(scale)
    ) {
        Box(
            modifier = Modifier
                .size(circleSize)
                .background(color = bgColor, shape = CircleShape)
                .border(borderWidth, borderColor, CircleShape)
                .clickable { onFocused(); onClick() }
                .focusable(interactionSource = interactionSource)
                .onFocusChanged { if (it.isFocused) onFocused() },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = when {
                    isActive  -> StatusError
                    showFocus -> Accent
                    else      -> tint
                },
                modifier = Modifier.size(iconSize)
            )
        }
        Text(
            text = label,
            color = when {
                isActive  -> StatusError
                showFocus -> Accent
                else      -> TextTertiary
            },
            fontSize = 9.sp,
            fontWeight = if (showFocus || isActive) FontWeight.Bold else FontWeight.Normal
        )
    }
}

// ── No-Tracks Feedback Card ───────────────────────────────────────────────────

@Composable
private fun NoTracksCard(message: String, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier
            .widthIn(min = 220.dp, max = 360.dp)
            .padding(bottom = 80.dp)
            .clickable { onDismiss() },
        colors = CardDefaults.cardColors(containerColor = BgElevated),
        shape = RoundedCornerShape(8.dp),
        elevation = CardDefaults.cardElevation(8.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(Icons.Default.Info, null, tint = TextSecondary, modifier = Modifier.size(18.dp))
            Text(message, color = TextSecondary, fontSize = 12.sp, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun TrackPickerDropdown(
    tracks: List<Pair<Int, String>>,   // Pair(libVlcTrackId, displayName)
    selectedId: Int,
    focusedItemIndex: Int = -1,
    onSelect: (Int) -> Unit,           // called with actual LibVLC track ID
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier
            .widthIn(min = 200.dp, max = 320.dp)
            .padding(bottom = 80.dp),
        colors = CardDefaults.cardColors(containerColor = BgElevated),
        shape = RoundedCornerShape(8.dp),
        elevation = CardDefaults.cardElevation(8.dp)
    ) {
        Column(modifier = Modifier.padding(8.dp)) {
            tracks.forEachIndexed { listIndex, (trackId, name) ->
                val interactionSource = remember { MutableInteractionSource() }
                val isFocused by interactionSource.collectIsFocusedAsState()

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            if (isFocused || listIndex == focusedItemIndex) AccentSurfaceHover else Color.Transparent,
                            RoundedCornerShape(4.dp)
                        )
                        .then(
                            if (isFocused || listIndex == focusedItemIndex)
                                Modifier.border(1.dp, Accent, RoundedCornerShape(4.dp))
                            else Modifier
                        )
                        // Pass the ACTUAL LibVLC track ID — not the list index
                        .clickable { onSelect(trackId) }
                        .focusable(interactionSource = interactionSource)
                        .onKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                            when (event.key) {
                                Key.DirectionCenter, Key.Enter -> { onSelect(trackId); true }
                                else -> false
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (trackId == selectedId) {
                        Icon(Icons.Default.Check, "Selected", tint = Accent, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                    } else {
                        Spacer(modifier = Modifier.width(20.dp))
                    }
                    Text(
                        text = name,
                        color = if (trackId == selectedId) Accent else TextSecondary,
                        fontSize = 13.sp
                    )
                }
            }
        }
    }
}

// ── Enhanced Subtitle / CC Picker ─────────────────────────────────────────────
// Shows track list + a subtitle delay control row so the user can nudge
// subtitles early/late without leaving the picker.

@Composable
private fun EnhancedSubtitlePicker(
    tracks: List<Pair<Int, String>>,   // Pair(libVlcTrackId, displayName)
    selectedId: Int,
    focusedItemIndex: Int = -1,
    isLive: Boolean,
    mediaPlayer: MediaPlayer,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    // Current subtitle delay in milliseconds (LibVLC spuDelay is in microseconds)
    var delayMs by remember {
        mutableIntStateOf(
            try { (mediaPlayer.spuDelay / 1000L).toInt() } catch (_: Exception) { 0 }
        )
    }
    fun applyDelay(newMs: Int) {
        delayMs = newMs
        try { mediaPlayer.spuDelay = newMs * 1000L } catch (_: Exception) {}
    }

    Card(
        modifier = modifier
            .widthIn(min = 240.dp, max = 400.dp)
            .padding(bottom = 80.dp),
        colors = CardDefaults.cardColors(containerColor = BgElevated),
        shape = RoundedCornerShape(10.dp),
        elevation = CardDefaults.cardElevation(10.dp)
    ) {
        Column(modifier = Modifier.padding(8.dp)) {
            // Section header
            Text(
                text = if (isLive) "Closed Captions" else "Subtitles",
                color = Accent,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
            )

            // Track list (includes Disable entry at top)
            if (tracks.size > 1) {  // >1 because "Disable" is always prepended
                tracks.forEachIndexed { listIndex, (trackId, name) ->
                    val interactionSource = remember { MutableInteractionSource() }
                    val isFocused by interactionSource.collectIsFocusedAsState()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                if (isFocused || listIndex == focusedItemIndex) AccentSurfaceHover
                                else Color.Transparent,
                                RoundedCornerShape(4.dp)
                            )
                            .then(
                                if (isFocused || listIndex == focusedItemIndex)
                                    Modifier.border(1.dp, Accent, RoundedCornerShape(4.dp))
                                else Modifier
                            )
                            .clickable { onSelect(trackId) }
                            .focusable(interactionSource = interactionSource)
                            .onKeyEvent { event ->
                                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                                when (event.key) {
                                    Key.DirectionCenter, Key.Enter -> { onSelect(trackId); true }
                                    else -> false
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val isSelected = trackId == selectedId
                        if (isSelected) {
                            Icon(Icons.Default.Check, null, tint = Accent, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(6.dp))
                        } else {
                            Spacer(Modifier.width(20.dp))
                        }
                        Text(
                            text = name,
                            color = if (isSelected) Accent else TextSecondary,
                            fontSize = 13.sp
                        )
                    }
                }
            } else {
                // No actual subtitle tracks — show info + Disable option
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.Info, null, tint = TextTertiary, modifier = Modifier.size(14.dp))
                    Text(
                        "No ${if (isLive) "CC" else "subtitle"} tracks found.\nStream may still be loading.",
                        color = TextTertiary,
                        fontSize = 11.sp
                    )
                }
            }

            HorizontalDivider(color = BorderDefault, modifier = Modifier.padding(vertical = 4.dp))

            // ── Subtitle Delay row ──────────────────────────────────────────
            Text(
                "Subtitle Delay",
                color = TextSecondary,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SubDelayBtn("-500") { applyDelay(delayMs - 500) }
                SubDelayBtn("-100") { applyDelay(delayMs - 100) }
                Text(
                    text = if (delayMs == 0) "0 ms" else "${if (delayMs > 0) "+" else ""}${delayMs} ms",
                    color = if (delayMs == 0) TextSecondary else Accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f)
                )
                SubDelayBtn("+100") { applyDelay(delayMs + 100) }
                SubDelayBtn("+500") { applyDelay(delayMs + 500) }
            }
            if (delayMs != 0) {
                val resetInteraction = remember { MutableInteractionSource() }
                val resetFocused by resetInteraction.collectIsFocusedAsState()
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.Center) {
                    Text(
                        "Reset delay",
                        color = if (resetFocused) Accent else TextTertiary,
                        fontSize = 11.sp,
                        modifier = Modifier
                            .focusable(interactionSource = resetInteraction)
                            .clickable(resetInteraction, null) { applyDelay(0) }
                            .padding(4.dp)
                    )
                }
            }

            // Close row
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.End
            ) {
                val dismissInteraction = remember { MutableInteractionSource() }
                val dismissFocused by dismissInteraction.collectIsFocusedAsState()
                Text(
                    "Close",
                    color = if (dismissFocused) Accent else TextTertiary,
                    fontSize = 11.sp,
                    modifier = Modifier
                        .focusable(interactionSource = dismissInteraction)
                        .clickable(dismissInteraction, null) { onDismiss() }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun SubDelayBtn(label: String, onClick: () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    Surface(
        modifier = Modifier
            .focusable(interactionSource = interactionSource)
            .then(if (isFocused) Modifier.border(1.dp, Accent, RoundedCornerShape(4.dp)) else Modifier)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick),
        color = if (isFocused) Accent.copy(alpha = 0.18f) else BgSurface2,
        shape = RoundedCornerShape(4.dp)
    ) {
        Text(
            label,
            color = if (isFocused) Accent else TextSecondary,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
        )
    }
}

