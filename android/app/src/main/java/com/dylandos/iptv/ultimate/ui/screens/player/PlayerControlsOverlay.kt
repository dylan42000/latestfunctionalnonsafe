package com.dylandos.iptv.ultimate.ui.screens.player

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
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
import androidx.compose.ui.unit.sp
import com.dylandos.iptv.ultimate.player.engine.PlaybackState
import com.dylandos.iptv.ultimate.player.engine.TrackDescriptor
import com.dylandos.iptv.ultimate.player.engine.TrackType
import com.dylandos.iptv.ultimate.ui.theme.DylandosPalette

/**
 * PlayerControlsOverlay — Cinematic player control overlay for DYLANDOS IPTV.
 *
 * Design inspired by Netflix/Disney+ with DYLANDOS brand colours:
 *  - Top gradient (black → transparent) with back button + title + engine badge
 *  - Bottom gradient (transparent → 80 % black) with seek bar + action buttons
 *  - Central play/pause button with buffering spinner
 *  - Auto-hide: caller is responsible for tracking the [isVisible] flag and
 *    resetting it via a [LaunchedEffect] on user interaction
 *  - Animated entrance / exit (fade + slide)
 *
 * Architecture: pure composable — receives state, emits events. No logic here.
 *
 * @param playbackState         Live playback state from the active engine
 * @param title                 Stream / channel / movie title
 * @param subtitle              Secondary info (e.g. episode title, category)
 * @param engineName            Short engine label shown in the badge ("MPV", "ExoPlayer")
 * @param isRecording           Whether DVR recording is currently active
 * @param audioTracks           Available audio tracks for the picker
 * @param subtitleTracks        Available subtitle tracks for the picker
 * @param isVisible             Whether the overlay is currently shown
 * @param onPlayPause           Toggle play / pause
 * @param onSeek                Seek to absolute position (ms)
 * @param onSeekRelative        Seek forward (+) or backward (−) by delta ms
 * @param onSelectAudioTrack    Select audio track by ID
 * @param onSelectSubtitleTrack Select subtitle track by ID
 * @param onDisableSubtitles    Disable subtitle rendering
 * @param onTogglePip           Enter / exit Picture-in-Picture
 * @param onToggleRecording     Start / stop DVR recording
 * @param onSwitchEngine        Swap between MPV ↔ ExoPlayer engines
 * @param onOpenSettings        Open the player settings sheet
 * @param onBack                Navigate back to the channel / content browser
 * @param modifier              Modifier chain — typically [Modifier.fillMaxSize]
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
        enter   = fadeIn(tween(300)) + slideInVertically(tween(300)) { it / 4 },
        exit    = fadeOut(tween(300)) + slideOutVertically(tween(300)) { it / 4 },
    ) {
        Box(modifier = modifier.fillMaxSize()) {

            // ── Top gradient scrim ─────────────────────────────────────────
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(120.dp)
                    .align(Alignment.TopCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color(0xCC000000), Color.Transparent),
                        )
                    ),
            )

            // ── Bottom gradient scrim ──────────────────────────────────────
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(200.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(colors = DylandosPalette.GradientPlayerOverlay),
                    ),
            )

            // ── Top info bar ───────────────────────────────────────────────
            TopInfoBar(
                title      = title,
                subtitle   = subtitle,
                engineName = engineName,
                isRecording = isRecording,
                onBack     = onBack,
                modifier   = Modifier.align(Alignment.TopCenter),
            )

            // ── Centre play/pause button ───────────────────────────────────
            CenterPlayPauseButton(
                isPlaying   = playbackState.isPlaying,
                isBuffering = playbackState.isBuffering,
                onClick     = onPlayPause,
                modifier    = Modifier.align(Alignment.Center),
            )

            // ── Bottom control bar ─────────────────────────────────────────
            BottomControlBar(
                playbackState         = playbackState,
                audioTracks           = audioTracks,
                subtitleTracks        = subtitleTracks,
                isRecording           = isRecording,
                onSeek                = onSeek,
                onSeekRelative        = onSeekRelative,
                onPlayPause           = onPlayPause,
                onSelectAudioTrack    = onSelectAudioTrack,
                onSelectSubtitleTrack = onSelectSubtitleTrack,
                onDisableSubtitles    = onDisableSubtitles,
                onTogglePip           = onTogglePip,
                onToggleRecording     = onToggleRecording,
                onSwitchEngine        = onSwitchEngine,
                onOpenSettings        = onOpenSettings,
                modifier              = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Top info bar
// ─────────────────────────────────────────────────────────────────────────────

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
        IconButton(onClick = onBack) {
            Icon(
                imageVector        = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "Back",
                tint               = Color.White,
            )
        }

        Spacer(modifier = Modifier.width(16.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text     = title,
                style    = MaterialTheme.typography.titleLarge,
                color    = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text     = subtitle,
                    style    = MaterialTheme.typography.bodyMedium,
                    color    = DylandosPalette.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (engineName.isNotBlank()) {
            EngineBadge(engineName = engineName)
            Spacer(modifier = Modifier.width(12.dp))
        }

        if (isRecording) {
            RecordingIndicator()
        }
    }
}

@Composable
private fun EngineBadge(engineName: String) {
    Box(
        modifier = Modifier
            .background(DylandosPalette.CyanAlpha20, RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(
            text  = engineName,
            style = MaterialTheme.typography.labelSmall,
            color = DylandosPalette.Cyan,
        )
    }
}

@Composable
private fun RecordingIndicator() {
    val infiniteTransition = rememberInfiniteTransition(label = "recPulse")
    val alpha by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue  = 0.3f,
        animationSpec = infiniteRepeatable(
            animation  = tween(600),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "recAlpha",
    )
    Row(
        modifier = Modifier
            .background(DylandosPalette.ErrorAlpha20, RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment     = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(DylandosPalette.Error.copy(alpha = alpha)),
        )
        Text(
            text  = "REC",
            style = MaterialTheme.typography.labelSmall,
            color = DylandosPalette.Error,
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Centre play/pause button
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun CenterPlayPauseButton(
    isPlaying: Boolean,
    isBuffering: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier        = modifier,
        contentAlignment = Alignment.Center,
    ) {
        if (isBuffering) {
            CircularProgressIndicator(
                modifier    = Modifier.size(72.dp),
                color       = DylandosPalette.Cyan,
                strokeWidth = 3.dp,
            )
        } else {
            IconButton(
                onClick  = onClick,
                modifier = Modifier
                    .size(72.dp)
                    .background(Color.White.copy(alpha = 0.15f), CircleShape),
            ) {
                Icon(
                    imageVector        = if (isPlaying) Icons.Default.Pause
                                        else Icons.Default.PlayArrow,
                    contentDescription = if (isPlaying) "Pause" else "Play",
                    tint               = Color.White,
                    modifier           = Modifier.size(48.dp),
                )
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Bottom control bar
// ─────────────────────────────────────────────────────────────────────────────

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
            .padding(horizontal = 24.dp, vertical = 16.dp),
    ) {
        // Seek bar — only shown for VOD / recordings (durationMs > 0)
        if (playbackState.durationMs > 0) {
            Row(
                modifier          = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text  = formatTime(playbackState.positionMs),
                    style = MaterialTheme.typography.labelMedium,
                    color = DylandosPalette.TextSecondary,
                )
                Spacer(modifier = Modifier.width(12.dp))
                Slider(
                    value        = (playbackState.positionMs.toFloat() /
                                    playbackState.durationMs.toFloat()).coerceIn(0f, 1f),
                    onValueChange = { fraction ->
                        onSeek((fraction * playbackState.durationMs).toLong())
                    },
                    modifier = Modifier.weight(1f),
                    colors   = SliderDefaults.colors(
                        thumbColor         = DylandosPalette.Cyan,
                        activeTrackColor   = DylandosPalette.Cyan,
                        inactiveTrackColor = DylandosPalette.Surface3,
                    ),
                )
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text  = formatTime(playbackState.durationMs),
                    style = MaterialTheme.typography.labelMedium,
                    color = DylandosPalette.TextSecondary,
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // ── Action buttons row ─────────────────────────────────────────────
        Row(
            modifier              = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment     = Alignment.CenterVertically,
        ) {
            // Skip back 10 s
            ControlButton(
                icon    = Icons.Default.Replay10,
                label   = "-10s",
                onClick = { onSeekRelative(-10_000L) },
            )
            // Play / Pause
            ControlButton(
                icon        = if (playbackState.isPlaying) Icons.Default.Pause
                              else Icons.Default.PlayArrow,
                label       = if (playbackState.isPlaying) "Pause" else "Play",
                onClick     = onPlayPause,
                highlighted = true,
            )
            // Skip forward 30 s
            ControlButton(
                icon    = Icons.Default.Forward30,
                label   = "+30s",
                onClick = { onSeekRelative(30_000L) },
            )
            // Subtitle tracks
            val subCount = subtitleTracks.count { it.type == TrackType.SUBTITLE }
            ControlButton(
                icon    = Icons.Default.Subtitles,
                label   = "Subs",
                onClick = { /* caller opens subtitle picker sheet */ },
                badge   = if (subCount > 0) "$subCount" else null,
            )
            // Audio tracks
            val audioCount = audioTracks.count { it.type == TrackType.AUDIO }
            ControlButton(
                icon    = Icons.Default.Audiotrack,
                label   = "Audio",
                onClick = { /* caller opens audio picker sheet */ },
                badge   = if (audioCount > 1) "$audioCount" else null,
            )
            // DVR record
            ControlButton(
                icon    = if (isRecording) Icons.Default.Stop
                          else Icons.Default.FiberManualRecord,
                label   = if (isRecording) "Stop Rec" else "Record",
                onClick = onToggleRecording,
                tint    = if (isRecording) DylandosPalette.Error else Color.White,
            )
            // Picture-in-picture
            ControlButton(
                icon    = Icons.Default.PictureInPicture,
                label   = "PiP",
                onClick = onTogglePip,
            )
            // Engine switch (MPV ↔ ExoPlayer)
            ControlButton(
                icon    = Icons.Default.SwapHoriz,
                label   = "Engine",
                onClick = onSwitchEngine,
            )
            // Settings
            ControlButton(
                icon    = Icons.Default.Settings,
                label   = "Settings",
                onClick = onOpenSettings,
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Individual control button
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun ControlButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    highlighted: Boolean = false,
    tint: Color = Color.White,
    badge: String? = null,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box {
            IconButton(
                onClick  = onClick,
                modifier = Modifier
                    .size(48.dp)
                    .then(
                        if (highlighted) Modifier.background(
                            DylandosPalette.CyanAlpha20, CircleShape,
                        ) else Modifier
                    ),
            ) {
                Icon(
                    imageVector        = icon,
                    contentDescription = label,
                    tint               = if (highlighted) DylandosPalette.Cyan else tint,
                    modifier           = Modifier.size(28.dp),
                )
            }

            // Badge (e.g. track count)
            if (badge != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(18.dp)
                        .background(DylandosPalette.Cyan, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text     = badge,
                        style    = MaterialTheme.typography.labelSmall,
                        color    = DylandosPalette.TextOnCyan,
                        fontSize = 10.sp,
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        Text(
            text  = label,
            style = MaterialTheme.typography.labelSmall,
            color = DylandosPalette.TextTertiary,
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Stats for Nerds debug overlay
// ─────────────────────────────────────────────────────────────────────────────

/**
 * PlayerStatsOverlay — "Stats for Nerds" debug panel.
 *
 * Display in the top-right corner over the player. Toggle with a long-press
 * on the remote select button (caller manages the visibility flag).
 *
 * @param playbackState Live state from the active engine
 * @param engineInfo    Extra key/value pairs from the engine (e.g. decoder name, URL)
 * @param modifier      Modifier — typically `Modifier.align(Alignment.TopEnd)`
 */
@Composable
fun PlayerStatsOverlay(
    playbackState: PlaybackState,
    engineInfo: Map<String, String> = emptyMap(),
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .padding(16.dp)
            .background(DylandosPalette.SurfaceOverlay, RoundedCornerShape(8.dp))
            .padding(12.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text  = "▶ PLAYER STATS",
                style = MaterialTheme.typography.labelMedium,
                color = DylandosPalette.Cyan,
            )

            // Caller-supplied engine key/value pairs
            engineInfo.forEach { (key, value) ->
                Row {
                    Text(
                        text  = "$key: ",
                        style = MaterialTheme.typography.bodySmall,
                        color = DylandosPalette.TextTertiary,
                    )
                    Text(
                        text  = value,
                        style = MaterialTheme.typography.bodySmall,
                        color = DylandosPalette.TextPrimary,
                    )
                }
            }

            // FPS + dropped frames
            if (playbackState.fps > 0.0) {
                val droppedColor = if (playbackState.droppedFrames > 10)
                    DylandosPalette.Warning else DylandosPalette.TextSecondary
                Text(
                    text  = "FPS: ${"%.1f".format(playbackState.fps)}" +
                            "  •  Dropped: ${playbackState.droppedFrames}",
                    style = MaterialTheme.typography.bodySmall,
                    color = droppedColor,
                )
            }

            // Bitrate
            if (playbackState.bitrate > 0L) {
                Text(
                    text  = "Bitrate: ${"%.2f".format(playbackState.bitrate / 1_000_000.0)} Mbps",
                    style = MaterialTheme.typography.bodySmall,
                    color = DylandosPalette.TextSecondary,
                )
            }

            // Resolution
            if (playbackState.videoWidth > 0) {
                Text(
                    text  = "Resolution: ${playbackState.videoWidth}×${playbackState.videoHeight}",
                    style = MaterialTheme.typography.bodySmall,
                    color = DylandosPalette.TextSecondary,
                )
            }

            // Codecs
            if (playbackState.videoCodec.isNotBlank() || playbackState.audioCodec.isNotBlank()) {
                Text(
                    text  = "Video: ${playbackState.videoCodec.ifBlank { "—" }}" +
                            "  •  Audio: ${playbackState.audioCodec.ifBlank { "—" }}",
                    style = MaterialTheme.typography.bodySmall,
                    color = DylandosPalette.TextSecondary,
                )
            }

            // Hardware decoder
            Text(
                text  = "HW Decoder: ${playbackState.hwDecoder.ifBlank { "software" }}",
                style = MaterialTheme.typography.bodySmall,
                color = if (playbackState.hwDecoder.isNotBlank()) DylandosPalette.Success
                        else DylandosPalette.Warning,
            )

            // Buffer
            if (playbackState.bufferPercent > 0) {
                Text(
                    text  = "Buffer: ${playbackState.bufferPercent} %",
                    style = MaterialTheme.typography.bodySmall,
                    color = DylandosPalette.TextSecondary,
                )
            }

            // Position / duration
            Text(
                text  = "Position: ${formatTime(playbackState.positionMs)}" +
                        if (playbackState.durationMs > 0)
                            " / ${formatTime(playbackState.durationMs)}" else "",
                style = MaterialTheme.typography.bodySmall,
                color = DylandosPalette.TextSecondary,
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Utility
// ─────────────────────────────────────────────────────────────────────────────

/** Formats a millisecond timestamp as H:MM:SS (or M:SS when < 1 hour). */
private fun formatTime(ms: Long): String {
    if (ms <= 0L) return "0:00"
    val totalSeconds = ms / 1_000L
    val hours   = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds)
           else           "%d:%02d".format(minutes, seconds)
}
