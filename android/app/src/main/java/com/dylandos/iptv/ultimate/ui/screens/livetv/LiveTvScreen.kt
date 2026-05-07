package com.dylandos.iptv.ultimate.ui.screens.livetv

import android.view.KeyEvent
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.core.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import coil.compose.AsyncImage
import com.dylandos.iptv.ultimate.data.model.XtreamCategory
import com.dylandos.iptv.ultimate.data.model.XtreamChannel
import com.dylandos.iptv.ultimate.data.model.XtreamEpgProgram
import com.dylandos.iptv.ultimate.ui.navigation.Screen
import com.dylandos.iptv.ultimate.ui.theme.*

/**
 * DYLANDOS IPTV ULTIMATE — Live TV Screen
 *
 * Layout:
 *   ┌─────────────┬────────────────────────────────────────────────┐
 *   │  Categories │  Channel List (with EPG now-playing info)       │
 *   │    ~12%     │                    ~88%                         │
 *   └─────────────┴────────────────────────────────────────────────┘
 *
 * D-pad behaviour:
 *   UP / DOWN  → zap channels (focused channel scrolls into view)
 *   LEFT       → move focus to category rail
 *   RIGHT      → move focus back to channel list
 *   OK/CENTER  → play selected channel
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveTvScreen(
    navController: NavController,
    viewModel: LiveTvViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val channelListState = rememberLazyListState()
    val categoryListState = rememberLazyListState()


    // Auto-scroll channel list to keep focused channel visible
    LaunchedEffect(uiState.focusedChannelIndex, uiState.filteredChannels.size) {
        if (uiState.filteredChannels.isNotEmpty()) {
            val bounded = uiState.focusedChannelIndex.coerceIn(0, uiState.filteredChannels.lastIndex)
            channelListState.animateScrollToItem(bounded)
        }
    }

    // Use cache-first load to avoid forced rebuffer/network storms when revisiting Live TV.
    LaunchedEffect(Unit) { viewModel.loadChannels(forceRefresh = false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgBase)
            .onKeyEvent { event ->
                // Capture numeric keys anywhere in the screen for channel number jump
                if (event.type == KeyEventType.KeyDown) {
                    event.key.toDigitOrNull()?.let { digit ->
                        viewModel.onNumberKeyPressed(digit)
                        return@onKeyEvent true
                    }
                }
                false
            }
    ) {
        Column(modifier = Modifier.fillMaxSize()) {

            // ── Top Bar ───────────────────────────────────────────────
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Live TV", fontWeight = FontWeight.Bold)
                        if (uiState.isRefreshing) {
                            Surface(
                                color = Accent.copy(alpha = 0.18f),
                                shape = RoundedCornerShape(4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(10.dp),
                                        strokeWidth = 1.5.dp,
                                        color = Accent
                                    )
                                    Text("Refreshing\u2026", color = Accent, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Accent)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = BgSurface,
                    titleContentColor = TextPrimary
                )
            )

            when {
                uiState.isLoading -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            CircularProgressIndicator(color = Accent)
                            Text("Loading channels...", color = TextSecondary)
                        }
                    }
                }

                uiState.error != null -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            Text("Error: ${uiState.error}", color = StatusError)
                            Button(onClick = { viewModel.loadChannels() },
                                colors = ButtonDefaults.buttonColors(containerColor = Accent)
                            ) { Text("Retry") }
                        }
                    }
                }

                else -> {
                    // ── Split layout: Category Rail + Channel List ────────
                    Row(modifier = Modifier.fillMaxSize()) {

                        // ── Category Rail (12%) ───────────────────────────
                        CategoryRail(
                            categories = uiState.categories,
                            selectedCategoryId = uiState.selectedCategoryId,
                            onCategorySelected = { viewModel.selectCategory(it) },
                            listState = categoryListState,
                            modifier = Modifier
                                .fillMaxHeight()
                                .weight(0.12f)
                        )

                        // Divider
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .width(1.dp)
                                .background(BorderDefault)
                        )

                        // ── Channel List (88%) ────────────────────────────
                        ChannelList(
                            channels = uiState.filteredChannels,
                            epgData = uiState.epgData,
                            focusedIndex = uiState.focusedChannelIndex,
                            listState = channelListState,
                            onChannelFocused = { viewModel.setFocusedChannel(it) },
                            onChannelSelected = { channel ->
                                val idx = uiState.filteredChannels.indexOf(channel)
                                viewModel.setActiveChannel(idx)
                                navController.navigate(
                                    Screen.Player.createRoute("live", channel.streamId.toString(), "ts")
                                )
                            },
                            onZapUp = { viewModel.zapUp() },
                            onZapDown = { viewModel.zapDown() },
                            onVisibleChannelsChanged = { first, last ->
                                viewModel.onVisibleChannelsChanged(first, last)
                            },
                            modifier = Modifier
                                .fillMaxHeight()
                                .weight(0.88f)
                        )
                    }
                }
            }
        }

        // ── Channel Number Jump Overlay ───────────────────────────────────────
        // Appears when user types digits on the remote. Dismisses after 1.5s.
        AnimatedVisibility(
            visible = uiState.showChannelJumpOverlay,
            enter = fadeIn(),
            exit  = fadeOut(),
            modifier = Modifier.align(Alignment.Center)
        ) {
            Surface(
                color  = BgSurface.copy(alpha = 0.94f),
                shape  = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
                border = BorderStroke(2.dp, Accent),
                tonalElevation = 8.dp
            ) {
                androidx.compose.foundation.layout.Column(
                    modifier = Modifier.padding(horizontal = 48.dp, vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text       = uiState.channelNumberInput.ifEmpty { "—" },
                        fontSize   = 64.sp,
                        fontWeight = FontWeight.Black,
                        color      = Accent
                    )
                    Text(
                        text          = "CHANNEL",
                        fontSize      = 12.sp,
                        color         = TextSecondary,
                        letterSpacing = 4.sp
                    )
                }
            }
        }
    }
}

// ── Numeric key → digit helper ────────────────────────────────────────────────

private fun Key.toDigitOrNull(): Char? = when (this) {
    Key.Zero,  Key.NumPad0 -> '0'
    Key.One,   Key.NumPad1 -> '1'
    Key.Two,   Key.NumPad2 -> '2'
    Key.Three, Key.NumPad3 -> '3'
    Key.Four,  Key.NumPad4 -> '4'
    Key.Five,  Key.NumPad5 -> '5'
    Key.Six,   Key.NumPad6 -> '6'
    Key.Seven, Key.NumPad7 -> '7'
    Key.Eight, Key.NumPad8 -> '8'
    Key.Nine,  Key.NumPad9 -> '9'
    else -> null
}

// ── Category Rail ─────────────────────────────────────────────────────────────

@Composable
private fun CategoryRail(
    categories: List<XtreamCategory>,
    selectedCategoryId: String,
    onCategorySelected: (String) -> Unit,
    listState: androidx.compose.foundation.lazy.LazyListState,
    modifier: Modifier = Modifier
) {
    val focusManager = LocalFocusManager.current
    LazyColumn(
        state = listState,
        modifier = modifier.background(BgSurface),
        contentPadding = PaddingValues(vertical = 4.dp)
    ) {
        itemsIndexed(categories) { idx, category ->
            val isSelected = category.categoryId == selectedCategoryId
            val interactionSource = remember { MutableInteractionSource() }
            val isFocused by interactionSource.collectIsFocusedAsState()

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        when {
                            isFocused  -> FocusBgStrong
                            isSelected -> Accent.copy(alpha = 0.22f)
                            else       -> Color.Transparent
                        },
                        RoundedCornerShape(4.dp)
                    )
                    .then(
                        if (isFocused)
                            Modifier.border(3.dp, Accent, RoundedCornerShape(4.dp))
                        else if (isSelected)
                            Modifier.border(1.5.dp, Accent.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                        else Modifier
                    )
                    .clickable { onCategorySelected(category.categoryId) }
                    .focusable(interactionSource = interactionSource)
                    .onKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                        when (event.key) {
                            Key.DirectionCenter, Key.Enter -> {
                                onCategorySelected(category.categoryId)
                                true
                            }
                            Key.DirectionRight -> {
                                // Move focus to the channel list
                                focusManager.moveFocus(FocusDirection.Right)
                                true
                            }
                            Key.DirectionUp -> {
                                focusManager.moveFocus(FocusDirection.Up)
                                true
                            }
                            Key.DirectionDown -> {
                                focusManager.moveFocus(FocusDirection.Down)
                                true
                            }
                            else -> false
                        }
                    }
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Text(
                    text = category.categoryName,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isSelected) Accent else TextSecondary,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    fontSize = 11.sp
                )
            }
        }
    }
}

// ── Channel List ──────────────────────────────────────────────────────────────

@Composable
private fun ChannelList(
    channels: List<XtreamChannel>,
    epgData: Map<Int, List<XtreamEpgProgram>>,
    focusedIndex: Int,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onChannelFocused: (Int) -> Unit,
    onChannelSelected: (XtreamChannel) -> Unit,
    onZapUp: () -> Unit,
    onZapDown: () -> Unit,
    onVisibleChannelsChanged: (Int, Int) -> Unit,
    modifier: Modifier = Modifier
) {
    // Trigger EPG load for the visible viewport on every scroll
    LaunchedEffect(listState.firstVisibleItemIndex, listState.layoutInfo.visibleItemsInfo.size) {
        val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index
            ?: listState.firstVisibleItemIndex
        onVisibleChannelsChanged(listState.firstVisibleItemIndex, lastVisible)
    }
    LazyColumn(
        state = listState,
        modifier = modifier
            .onKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown) {
                    when (event.key) {
                        Key.DirectionUp   -> { onZapUp();   true }
                        Key.DirectionDown -> { onZapDown(); true }
                        else -> false
                    }
                } else false
            },
        contentPadding = PaddingValues(vertical = 4.dp, horizontal = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        itemsIndexed(channels) { index, channel ->
            val epgPrograms = epgData[channel.streamId] ?: emptyList()
            val nowSec = System.currentTimeMillis() / 1000L
            val nowPlaying = epgPrograms.firstOrNull { it.startTimestamp <= nowSec && it.stopTimestamp > nowSec }
                ?: epgPrograms.firstOrNull()
            val isFocused = index == focusedIndex

            ChannelRow(
                channel = channel,
                nowPlaying = nowPlaying,
                isFocused = isFocused,
                onFocused = { onChannelFocused(index) },
                onSelected = { onChannelSelected(channel) }
            )
        }
    }
}

// ── Channel Row ───────────────────────────────────────────────────────────────

@Composable
private fun ChannelRow(
    channel: XtreamChannel,
    nowPlaying: XtreamEpgProgram?,
    isFocused: Boolean,
    onFocused: () -> Unit,
    onSelected: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isCompFocused by interactionSource.collectIsFocusedAsState()
    val showFocus = isFocused || isCompFocused

    // Pulsing glow when focused — makes it unmissable on TV
    val infiniteTransition = androidx.compose.animation.core.rememberInfiniteTransition(label = "channelGlow")
    val glowAlpha by infiniteTransition.animateFloat(
        initialValue = 0.7f,
        targetValue = 1.0f,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            animation = androidx.compose.animation.core.tween(600),
            repeatMode = androidx.compose.animation.core.RepeatMode.Reverse
        ),
        label = "channelGlowAlpha"
    )

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .height(if (nowPlaying != null) 76.dp else 60.dp)
            .focusable(interactionSource = interactionSource)
            .onFocusChanged { if (it.isFocused) onFocused() }
            .clickable { onSelected() }
            .then(
                if (showFocus)
                    Modifier.border(4.dp, Accent.copy(alpha = glowAlpha), RoundedCornerShape(8.dp))
                else Modifier
            ),
        colors = CardDefaults.cardColors(
            containerColor = if (showFocus) FocusBgStrong else BgSurface2
        ),
        shape = RoundedCornerShape(8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Channel Number badge
            Surface(
                color = AccentSurface,
                shape = RoundedCornerShape(4.dp),
                modifier = Modifier.width(36.dp)
            ) {
                Text(
                    text = channel.num.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = Accent,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                    maxLines = 1
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            // Channel logo
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(BgSurface3)
            ) {
                if (!channel.streamIcon.isNullOrBlank()) {
                    AsyncImage(
                        model = channel.streamIcon,
                        contentDescription = channel.name,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit
                    )
                } else {
                    Text(
                        text = channel.name.firstOrNull()?.toString() ?: "?",
                        style = MaterialTheme.typography.titleMedium,
                        color = Accent,
                        modifier = Modifier.align(Alignment.Center)
                    )
                }
            }

            Spacer(modifier = Modifier.width(10.dp))

            // Channel name + now-playing EPG
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = channel.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (nowPlaying != null) {
                    Text(
                        text = "▶ ${nowPlaying.title.ifBlank { "Now Playing" }}",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextAccent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Live badge
            Surface(
                color = StatusError.copy(alpha = 0.2f),
                shape = RoundedCornerShape(4.dp)
            ) {
                Text(
                    text = "LIVE",
                    style = MaterialTheme.typography.labelSmall,
                    color = StatusError,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }
    }
}
