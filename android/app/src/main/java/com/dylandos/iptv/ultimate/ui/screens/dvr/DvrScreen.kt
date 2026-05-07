package com.dylandos.iptv.ultimate.ui.screens.dvr

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import com.dylandos.iptv.ultimate.ui.components.tvButtonFocusable
import com.dylandos.iptv.ultimate.ui.navigation.Screen
import com.dylandos.iptv.ultimate.ui.theme.*

/**
 * DYLANDOS IPTV ULTIMATE — DVR Screen
 *
 * Three tabs:
 *   Active      — currently recording channels with a stop button
 *   Completed   — finished recordings; play or delete
 *   Scheduled   — (placeholder) future EPG-scheduled recordings
 *
 * D-pad:
 *   UP/DOWN     — scroll list
 *   LEFT/RIGHT  — switch tabs
 *   OK          — activate focused button
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DvrScreen(
    navController: NavController,
    viewModel: DvrViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    var selectedTab by remember { mutableIntStateOf(0) }

    // Auto-jump to Completed tab when there are finished recordings but nothing active
    LaunchedEffect(uiState.completedRecordings.size, uiState.activeRecordings.size) {
        if (uiState.activeRecordings.isEmpty() && uiState.completedRecordings.isNotEmpty()) {
            selectedTab = 1
        }
    }

    val context = androidx.compose.ui.platform.LocalContext.current

    // SAF folder picker for OTG storage — persists the tree URI permission so it survives restarts
    val storagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val flags = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
            android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
        runCatching { viewModel.setStoragePath(uri.toString()) }
    }

    // Root container — LEFT/RIGHT switches tabs
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgBase)
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (event.key) {
                    Key.DirectionLeft  -> { if (selectedTab > 0) selectedTab--; true }
                    Key.DirectionRight -> { if (selectedTab < 2) selectedTab++; true }
                    else -> false
                }
            }
    ) {
        Column(modifier = Modifier.fillMaxSize()) {

            // ── Top Bar ────────────────────────────────────────────────────────
            TopAppBar(
                title = { Text("DVR Manager", fontWeight = FontWeight.Bold, color = TextPrimary) },
                navigationIcon = {
                    DvrIconBtn(onClick = { navController.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Accent)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = BgSurface, titleContentColor = TextPrimary
                )
            )

            // Storage status indicator (compact — no longer the only way to set storage)
            if (uiState.storagePath != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0x1400CC66))
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.CheckCircle, null, tint = Color(0xFF00CC66), modifier = Modifier.size(14.dp))
                    Text("Storage ready: OTG / SAF folder selected", color = Color(0xFF00CC66), fontSize = 12.sp)
                }
            }

            // ── Tabs ───────────────────────────────────────────────────────────
            TabRow(
                selectedTabIndex = selectedTab,
                containerColor = BgSurface2,
                contentColor = Accent
            ) {
                listOf("Active (${uiState.activeRecordings.size})", "Completed", "Scheduled").forEachIndexed { i, label ->
                    val dvrTabInteraction = remember(i) { MutableInteractionSource() }
                    val dvrTabFocused by dvrTabInteraction.collectIsFocusedAsState()
                    Tab(
                        selected = selectedTab == i,
                        onClick = { selectedTab = i },
                        text = { Text(label, fontSize = 13.sp) },
                        modifier = Modifier
                            .then(if (dvrTabFocused) Modifier.background(Accent.copy(alpha = 0.18f), RoundedCornerShape(4.dp)) else Modifier)
                            .focusable(interactionSource = dvrTabInteraction)
                    )
                }
            }

            // ── Content ────────────────────────────────────────────────────────
            val storagePickerLaunch: () -> Unit = {
                try { storagePicker.launch(null) }
                catch (_: Exception) {
                    // ActivityNotFoundException on some Fire OS builds — SAF picker not available.
                    // User will see no picker open; the recording path stays at internal default.
                }
            }
            Box(modifier = Modifier.fillMaxSize()) {
                when (selectedTab) {
                    0 -> ActiveTab(
                        recordings = uiState.activeRecordings,
                        viewModel = viewModel,
                        storagePath = uiState.storagePath,
                        onPickStorage = storagePickerLaunch
                    )
                    1 -> CompletedTab(uiState.completedRecordings, viewModel, navController)
                    2 -> ScheduledTab(
                        scheduledRecordings = uiState.scheduledRecordings,
                        onCancel = { viewModel.cancelScheduled(it) }
                    )
                }
            }
        }

        // ── Snackbar status message ────────────────────────────────────────────
        AnimatedVisibility(
            visible = uiState.statusMessage != null,
            enter = fadeIn(), exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            uiState.statusMessage?.let { msg ->
                LaunchedEffect(msg) {
                    kotlinx.coroutines.delay(3000)
                    viewModel.clearStatus()
                }
                Snackbar(
                    modifier = Modifier.padding(16.dp),
                    containerColor = BgElevated,
                    contentColor = TextPrimary
                ) { Text(msg) }
            }
        }
    }
}

// ── Active Recordings Tab ─────────────────────────────────────────────────────

@Composable
private fun ActiveTab(
    recordings: List<DvrRecording>,
    viewModel: DvrViewModel,
    storagePath: String?,
    onPickStorage: () -> Unit
) {
    // Auto-focus the storage picker card on entry so Firestick D-pad starts here, not the Back button
    val storageCardFR = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(120)
        runCatching { storageCardFR.requestFocus() }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // ── Storage Location Button (D-pad focusable, at top of tab content) ─
        StoragePickerCard(storagePath = storagePath, onPickStorage = onPickStorage, focusRequester = storageCardFR)

        if (recordings.isEmpty()) {
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                EmptyState(
                    icon = Icons.Default.RadioButtonChecked,
                    title = "No active recordings",
                    subtitle = "Start recording from the Live TV channel list or the player"
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(recordings, key = { it.id }) { rec ->
                    ActiveRecordingCard(rec, onStop = { viewModel.stopRecording(rec.id) })
                }
            }
        }
    }
}

/**
 * D-pad-focusable storage picker card shown at the top of the Active tab.
 * Press OK/Enter to open the SAF folder picker.
 * Optional [focusRequester] lets the caller auto-focus this card on screen entry.
 */
@Composable
private fun StoragePickerCard(storagePath: String?, onPickStorage: () -> Unit, focusRequester: FocusRequester? = null) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()

    val hasStorage = storagePath != null
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .then(if (isFocused) Modifier.border(3.dp, Accent, RoundedCornerShape(12.dp)) else Modifier)
            .focusable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onPickStorage
            )
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (event.key) {
                    Key.DirectionCenter, Key.Enter -> { onPickStorage(); true }
                    else -> false
                }
            },
        colors = CardDefaults.cardColors(
            containerColor = if (hasStorage)
                Color(0x1400CC66)
            else if (isFocused) Accent.copy(alpha = 0.15f)
            else Color(0x22FFAA00)
        ),
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                if (hasStorage) Icons.Default.CheckCircle else Icons.Default.FolderOpen,
                contentDescription = "Storage",
                tint = if (hasStorage) Color(0xFF00CC66) else if (isFocused) Accent else StatusWarning,
                modifier = Modifier.size(22.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (hasStorage) "Recording Storage Set" else "Set Recording Storage Location",
                    color = if (hasStorage) Color(0xFF00CC66) else if (isFocused) Accent else StatusWarning,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                )
                Text(
                    text = if (hasStorage) "OTG / SAF folder ready for DVR recording"
                           else "Press OK to choose USB / OTG drive folder",
                    color = TextSecondary,
                    fontSize = 12.sp
                )
            }
            if (!hasStorage) {
                Surface(
                    color = if (isFocused) Accent else Accent.copy(alpha = 0.3f),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        "[ OK ]",
                        color = if (isFocused) Color.Black else Accent,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}


@Composable
private fun ActiveRecordingCard(rec: DvrRecording, onStop: () -> Unit) {
    // Track Stop button focus to light up the card border
    val stopInteraction = remember { MutableInteractionSource() }
    val stopFocused     by stopInteraction.collectIsFocusedAsState()

    // Live elapsed timer — refreshes every second
    var elapsedLabel by remember { mutableStateOf(rec.formattedDuration()) }
    LaunchedEffect(rec.id) {
        while (true) {
            elapsedLabel = rec.formattedDuration()
            kotlinx.coroutines.delay(1000)
        }
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (stopFocused) Modifier.border(2.dp, Accent, RoundedCornerShape(12.dp)) else Modifier),
        colors = CardDefaults.cardColors(containerColor = BgSurface2),
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Recording dot pulse
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .background(StatusError, shape = RoundedCornerShape(5.dp))
            )
            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(rec.channelName, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Started: ${rec.formattedDate()}", color = TextSecondary, fontSize = 11.sp)
                    Text("Elapsed: $elapsedLabel", color = Accent, fontSize = 11.sp)
                }
            }

            // Stop button — D-pad focus lands here directly (no card-level focusable blocker)
            IconButton(
                onClick = onStop,
                modifier = Modifier
                    .tvButtonFocusable(interactionSource = stopInteraction)
                    .background(Color(0x22FF4444), RoundedCornerShape(8.dp))
            ) {
                Icon(Icons.Default.Stop, "Stop Recording", tint = StatusError)
            }
        }
    }
}

// ── Completed Tab ─────────────────────────────────────────────────────────────

@Composable
private fun CompletedTab(
    recordings: List<DvrRecording>,
    viewModel: DvrViewModel,
    navController: NavController
) {
    if (recordings.isEmpty()) {
        EmptyState(
            icon = Icons.Default.VideoLibrary,
            title = "No completed recordings",
            subtitle = "Completed recordings will appear here"
        )
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(recordings, key = { it.id }) { rec ->
                CompletedRecordingCard(
                    rec,
                    onPlay = {
                        // Navigate to PlayerScreen with the permanent file URI.
                        // Use stream type "dvr" so PlayerViewModel returns the URI directly
                        // without trying to construct an Xtream HTTP URL from it.
                        if (rec.filePath.isNotEmpty()) {
                            val encoded = android.net.Uri.encode(rec.filePath)
                            navController.navigate(
                                Screen.Player.createRoute("dvr", encoded, "ts")
                            )
                        }
                    },
                    onDelete = { viewModel.deleteRecording(rec.id) }
                )
            }
        }
    }
}

@Composable
private fun CompletedRecordingCard(rec: DvrRecording, onPlay: () -> Unit, onDelete: () -> Unit) {
    var showDeleteConfirm by remember { mutableStateOf(false) }

    // Separate FocusRequesters for each interactive element
    val playFocusReq    = remember { FocusRequester() }
    val deleteFocusReq  = remember { FocusRequester() }
    val cancelFocusReq  = remember { FocusRequester() }
    val confirmFocusReq = remember { FocusRequester() }

    // Track focus on individual buttons — card border lights up when ANY button inside is focused
    val playInteraction   = remember { MutableInteractionSource() }
    val deleteInteraction = remember { MutableInteractionSource() }
    val playFocused       by playInteraction.collectIsFocusedAsState()
    val deleteFocused     by deleteInteraction.collectIsFocusedAsState()
    val cardHighlighted   = playFocused || deleteFocused

    // Auto-focus Cancel button when confirmation row appears
    LaunchedEffect(showDeleteConfirm) {
        if (showDeleteConfirm) {
            kotlinx.coroutines.delay(50)  // allow AnimatedVisibility to complete its enter transition
            runCatching { cancelFocusReq.requestFocus() }
        }
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (cardHighlighted) Modifier.border(2.dp, Accent, RoundedCornerShape(12.dp))
                else Modifier
            ),
        colors = CardDefaults.cardColors(containerColor = BgSurface2),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(rec.channelName, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(rec.formattedDate(), color = TextSecondary, fontSize = 11.sp)
                        Text(rec.formattedDuration(), color = TextTertiary, fontSize = 11.sp)
                        if (rec.fileSizeBytes > 0)
                            Text(rec.formattedSize(), color = TextTertiary, fontSize = 11.sp)
                    }
                    if (rec.filePath.isNotEmpty()) {
                        Text(rec.filePath, color = TextTertiary, fontSize = 10.sp, maxLines = 1)
                    }
                }

                // Action buttons — Play is the primary D-pad landing point (LEFT/RIGHT between them)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.onKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                        when (event.key) {
                            Key.DirectionLeft  -> { runCatching { playFocusReq.requestFocus() };   true }
                            Key.DirectionRight -> { runCatching { deleteFocusReq.requestFocus() }; true }
                            else -> false
                        }
                    }
                ) {
                    val canPlay = rec.filePath.isNotEmpty()
                    // Play button — disabled (grey) while filePath is empty
                    IconButton(
                        onClick = onPlay,
                        enabled = canPlay,
                        modifier = Modifier.tvButtonFocusable(
                            focusRequester    = playFocusReq,
                            interactionSource = playInteraction
                        )
                    ) {
                        Icon(
                            Icons.Default.PlayArrow,
                            "Play",
                            tint = if (canPlay) Accent else TextSecondary.copy(alpha = 0.4f)
                        )
                    }
                    // Delete button
                    IconButton(
                        onClick = { showDeleteConfirm = true },
                        modifier = Modifier.tvButtonFocusable(
                            focusRequester    = deleteFocusReq,
                            interactionSource = deleteInteraction
                        )
                    ) {
                        Icon(Icons.Default.Delete, "Delete", tint = StatusError)
                    }
                }
            }

            // Inline delete confirmation — Cancel auto-focuses; LEFT/RIGHT between buttons
            AnimatedVisibility(showDeleteConfirm) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                        .onKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                            when (event.key) {
                                Key.DirectionLeft  -> { runCatching { cancelFocusReq.requestFocus() };  true }
                                Key.DirectionRight -> { runCatching { confirmFocusReq.requestFocus() }; true }
                                Key.Back -> { showDeleteConfirm = false; runCatching { deleteFocusReq.requestFocus() }; true }
                                else -> false
                            }
                        },
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Delete this recording?",
                        color = TextSecondary,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(
                        onClick = {
                            showDeleteConfirm = false
                            runCatching { deleteFocusReq.requestFocus() }
                        },
                        modifier = Modifier.tvButtonFocusable(focusRequester = cancelFocusReq)
                    ) { Text("Cancel", fontSize = 11.sp) }
                    Button(
                        onClick = { onDelete(); showDeleteConfirm = false },
                        colors = ButtonDefaults.buttonColors(containerColor = StatusError.copy(alpha = 0.7f)),
                        modifier = Modifier.tvButtonFocusable(focusRequester = confirmFocusReq)
                    ) { Text("Delete", fontSize = 11.sp) }
                }
            }
        }
    }
}

// ── Scheduled Tab ─────────────────────────────────────────────────────────────

@Composable
private fun ScheduledTab(
    scheduledRecordings: List<ScheduledRecording> = emptyList(),
    onCancel: (String) -> Unit = {}
) {
    if (scheduledRecordings.isEmpty()) {
        EmptyState(
            icon = Icons.Default.Schedule,
            title = "No scheduled recordings",
            subtitle = "Schedule recordings from the EPG Guide by pressing OK on any programme"
        )
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(scheduledRecordings, key = { it.id }) { rec ->
                ScheduledRecordingCard(rec = rec, onCancel = { onCancel(rec.id) })
            }
        }
    }
}

@Composable
private fun ScheduledRecordingCard(rec: ScheduledRecording, onCancel: () -> Unit) {
    val cancelInteraction = remember { MutableInteractionSource() }
    val cancelFocused by cancelInteraction.collectIsFocusedAsState()
    val isUpcoming = rec.scheduledStartMs > System.currentTimeMillis()

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = BgSurface),
        shape = RoundedCornerShape(10.dp),
        border = if (cancelFocused) BorderStroke(2.dp, Accent) else null
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Status indicator
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(if (isUpcoming) Accent else StatusWarning, RoundedCornerShape(50))
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(rec.programTitle, style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.Bold, maxLines = 1)
                Text(rec.channelName, style = MaterialTheme.typography.bodySmall, color = Accent)
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Schedule, null, tint = TextTertiary, modifier = Modifier.size(12.dp))
                    Text(rec.formattedTime(), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                }
                if (!isUpcoming) {
                    Text("Passed — not yet cancelled", style = MaterialTheme.typography.labelSmall, color = StatusWarning)
                }
            }
            // Cancel button
            OutlinedButton(
                onClick = onCancel,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = StatusError),
                modifier = Modifier.tvButtonFocusable(interactionSource = cancelInteraction)
            ) {
                Icon(Icons.Default.Close, null, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text("Cancel", fontSize = 11.sp)
            }
        }
    }
}

// ── Helpers ───────────────────────────────────────────────────────────────────

@Composable
private fun EmptyState(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(32.dp)
        ) {
            Icon(icon, null, tint = TextTertiary, modifier = Modifier.size(64.dp))
            Text(title, style = MaterialTheme.typography.titleLarge, color = TextSecondary)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = TextTertiary,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}

@Composable
private fun DvrIconBtn(onClick: () -> Unit, content: @Composable () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    IconButton(
        onClick = onClick,
        interactionSource = interactionSource,
        modifier = Modifier
            .then(if (isFocused) Modifier.border(2.dp, Accent, RoundedCornerShape(8.dp)) else Modifier)
    ) { content() }
}
