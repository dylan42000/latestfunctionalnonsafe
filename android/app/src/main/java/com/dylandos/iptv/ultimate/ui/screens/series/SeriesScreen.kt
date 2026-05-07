package com.dylandos.iptv.ultimate.ui.screens.series

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import coil.compose.AsyncImage
import coil.request.ImageRequest
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.painter.ColorPainter
import com.dylandos.iptv.ultimate.data.model.Episode
import com.dylandos.iptv.ultimate.data.model.Season
import com.dylandos.iptv.ultimate.data.model.XtreamCategory
import com.dylandos.iptv.ultimate.data.model.XtreamSeries
import com.dylandos.iptv.ultimate.data.model.XtreamSeriesInfo
import com.dylandos.iptv.ultimate.data.db.entity.WatchHistoryEntity
import com.dylandos.iptv.ultimate.data.util.displaySeasons
import com.dylandos.iptv.ultimate.ui.navigation.Screen
import com.dylandos.iptv.ultimate.ui.theme.*
import kotlinx.coroutines.delay

private const val SERIES_COLS = 5

/**
 * DYLANDOS IPTV ULTIMATE — Series Screen (Netflix style)
 *
 * Layout mirrors Movies: 12% category rail + 88% poster grid.
 * OK on a poster opens a large centered dialog: vertical **seasons** rail (left)
 * and **episodes** list (right) — tuned for Fire TV D-pad (Up/Down in each pane,
 * Right from a season to episodes, Left from an episode back to seasons, Back to close).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SeriesScreen(
    navController: NavController,
    viewModel: SeriesViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val navigateToPlayer by viewModel.navigateToPlayer.collectAsState()
    val categoryFR  = remember { FocusRequester() }
    val firstItemFR = remember { FocusRequester() }  // focuses item[0] in grid

    LaunchedEffect(Unit) {
        viewModel.loadIfNeeded()
        try { categoryFR.requestFocus() } catch (_: Exception) {}
    }

    LaunchedEffect(navigateToPlayer) {
        navigateToPlayer?.let { route ->
            // Reset BEFORE navigate: prevents LeftCompositionCancellationException.
            // If onNavigatedToPlayer() ran after navigate(), the composition could be
            // cancelled mid-block and the StateFlow would stay non-null, causing a
            // double-navigate when the screen is recomposed on back-press.
            viewModel.onNavigatedToPlayer()
            navController.navigate(route)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgBase)
        // Note: NO onKeyEvent — Compose native TV focus traversal handles all D-pad.
        // Manual key interception fought with native traversal and caused focus to
        // escape to the TopAppBar back button → navigating back to Home screen.
    ) {
        Column(modifier = Modifier.fillMaxSize()) {

            TopAppBar(
                title = { Text("TV Series", fontWeight = FontWeight.Bold) },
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
                            Text("Loading series...", color = TextSecondary)
                        }
                    }
                }

                uiState.error != null -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text("Error: ${uiState.error}", color = StatusError)
                            Button(
                                onClick = { viewModel.load() },
                                colors = ButtonDefaults.buttonColors(containerColor = Accent)
                            ) { Text("Retry") }
                        }
                    }
                }

                else -> {
                    Row(modifier = Modifier.fillMaxSize()) {

                        // ── Category Rail (12%) ───────────────────────────
                        SeriesCategoryRail(
                            categories = uiState.categories,
                            selectedId = uiState.selectedCategoryId,
                            onSelected = { viewModel.selectCategory(it) },
                            focusRequester = categoryFR,
                            onRightKey = { try { firstItemFR.requestFocus() } catch (_: Exception) {} },
                            modifier = Modifier
                                .fillMaxHeight()
                                .weight(0.12f)
                        )

                        Box(
                            Modifier
                                .fillMaxHeight()
                                .width(1.dp)
                                .background(BorderDefault)
                        )

                        // ── Poster Grid (88%) ─────────────────────────────
                        SeriesPosterGrid(
                            series = uiState.filteredSeries,
                            focusedRow = uiState.focusedRow,
                            focusedCol = uiState.focusedCol,
                            firstItemFR = firstItemFR,
                            categoryFR = categoryFR,
                            onItemFocused = { row, col -> viewModel.setFocus(row, col) },
                            onItemSelected = { series -> viewModel.openSeries(series) },
                            modifier = Modifier
                                .fillMaxHeight()
                                .weight(0.88f)
                        )
                    }
                }
            }
        }

        // ── Series detail: separate [Dialog] window = D-pad focus stays in seasons/episodes (not the grid) ─
        if (uiState.showPopup && uiState.selectedSeries != null) {
            Dialog(
                onDismissRequest = { viewModel.closePopup() },
                properties = DialogProperties(
                    usePlatformDefaultWidth = false,
                    dismissOnBackPress = true,
                    dismissOnClickOutside = false,
                    decorFitsSystemWindows = false
                )
            ) {
                Box(Modifier.fillMaxSize()) {
                    SeriesDetailPopup(
                        series = uiState.selectedSeries!!,
                        detail = uiState.seriesDetail,
                        selectedSeason = uiState.selectedSeason,
                        isLoading = uiState.detailLoading,
                        error = uiState.detailError,
                        resumeEpisode = uiState.resumeEpisode,
                        watchedEpisodeIds = uiState.watchedEpisodeIds,
                        viewModel = viewModel,
                        onClose = { viewModel.closePopup() },
                        onPlayEpisode = { episode ->
                            viewModel.playMedia(episode)
                        }
                    )
                }
            }
        }
    }
}

// ── Category Rail ─────────────────────────────────────────────────────────────

@Composable
private fun SeriesCategoryRail(
    categories: List<XtreamCategory>,
    selectedId: String,
    onSelected: (String) -> Unit,
    focusRequester: FocusRequester,
    onRightKey: () -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier
            .background(BgSurface)
            .focusRequester(focusRequester)
            .onKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionRight) {
                    onRightKey(); true
                } else false
            },
        contentPadding = PaddingValues(vertical = 4.dp)
    ) {
        itemsIndexed(categories) { _, cat ->
            val isSelected = cat.categoryId == selectedId
            val interactionSource = remember { MutableInteractionSource() }
            val isFocused by interactionSource.collectIsFocusedAsState()

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        when {
                            isSelected -> Accent.copy(alpha = 0.22f)
                            isFocused  -> FocusBgStrong
                            else       -> Color.Transparent
                        }
                    )
                    .then(
                        if (isFocused || isSelected)
                            Modifier.border(
                                if (isFocused) 2.5.dp else 1.dp,
                                Accent,
                                RoundedCornerShape(4.dp)
                            )
                        else Modifier
                    )
                    .clickable { onSelected(cat.categoryId) }
                    .focusable(interactionSource = interactionSource)
                    .padding(horizontal = 8.dp, vertical = 10.dp)
            ) {
                Text(
                    text = cat.categoryName,
                    color = if (isSelected) Accent else TextSecondary,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

// ── Poster Grid ───────────────────────────────────────────────────────────────

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun SeriesPosterGrid(
    series: List<XtreamSeries>,
    focusedRow: Int,
    focusedCol: Int,
    firstItemFR: FocusRequester,    // focuses item[0] when entering from category rail
    categoryFR: FocusRequester,     // used by LEFT-edge cards to return to category rail
    onItemFocused: (row: Int, col: Int) -> Unit,
    onItemSelected: (XtreamSeries) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(SERIES_COLS),
        modifier = modifier
            // Prevent focus escaping UPWARD to TopAppBar back button at row 0
            .focusProperties { up = FocusRequester.Cancel },
        contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        itemsIndexed(series) { index, s ->
            val row = index / SERIES_COLS
            val col = index % SERIES_COLS
            val isGridFocused = row == focusedRow && col == focusedCol

            SeriesPosterCard(
                series = s,
                isGridFocused = isGridFocused,
                col = col,
                focusRequester = if (index == 0) firstItemFR else null,
                onFocused = { onItemFocused(row, col) },
                onSelected = { onItemSelected(s) },
                onLeftEdge = { try { categoryFR.requestFocus() } catch (_: Exception) {} }
            )
        }
    }
}

@Composable
private fun SeriesPosterCard(
    series: XtreamSeries,
    isGridFocused: Boolean,
    col: Int,
    focusRequester: FocusRequester? = null,
    onFocused: () -> Unit,
    onSelected: () -> Unit,
    onLeftEdge: (() -> Unit)? = null
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isCompFocused by interactionSource.collectIsFocusedAsState()
    val showFocus = isGridFocused || isCompFocused

    val scale by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (showFocus) 1.08f else 1f,
        animationSpec = androidx.compose.animation.core.spring(
            dampingRatio = androidx.compose.animation.core.Spring.DampingRatioMediumBouncy,
            stiffness = androidx.compose.animation.core.Spring.StiffnessMedium
        ),
        label = "seriesScale"
    )

    Box(
        modifier = Modifier
            .aspectRatio(2f / 3f)
            .scale(scale)
            .clip(RoundedCornerShape(8.dp))
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .focusable(interactionSource = interactionSource)
            .onFocusChanged { if (it.isFocused) onFocused() }
            .onKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown &&
                    event.key == Key.DirectionLeft && col == 0 && onLeftEdge != null) {
                    onLeftEdge(); true
                } else false
            }
            .clickable { onSelected() }
            .then(if (showFocus) Modifier.border(2.5.dp, Accent, RoundedCornerShape(8.dp)) else Modifier)
    ) {
        if (!series.cover.isNullOrBlank()) {
            val context = LocalContext.current
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(series.cover)
                    .crossfade(true)
                    .build(),
                contentDescription = series.name,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                placeholder = ColorPainter(BgSurface3),
                error = ColorPainter(BgSurface3),
                fallback = ColorPainter(BgSurface3),
            )
        } else {
            Box(
                modifier = Modifier.fillMaxSize().background(BgSurface3),
                contentAlignment = Alignment.Center
            ) {
                Text(series.name.take(3), color = Accent, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE5000000))))
                .padding(8.dp)
        ) {
            Column {
                Text(series.name, color = TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (!series.rating.isNullOrBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        Icon(Icons.Default.Star, contentDescription = null, tint = StatusWarning, modifier = Modifier.size(10.dp))
                        Text(series.rating, color = TextSecondary, fontSize = 9.sp)
                    }
                }
            }
        }

        if (showFocus) {
            Box(modifier = Modifier.fillMaxSize().background(Accent.copy(alpha = 0.08f)))
        }
    }
}

// ── Series Detail Popup (Fire TV: two-pane seasons + episodes) ────────────────

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun SeriesDetailPopup(
    series: XtreamSeries,
    detail: XtreamSeriesInfo?,
    selectedSeason: Int,
    isLoading: Boolean,
    error: String?,
    resumeEpisode: WatchHistoryEntity?,
    watchedEpisodeIds: Set<String>,
    viewModel: SeriesViewModel,
    onClose: () -> Unit,
    onPlayEpisode: (Episode) -> Unit
) {
    val cardFocus = remember { FocusRequester() }
    LaunchedEffect(detail, isLoading, error) {
        if (!isLoading) {
            delay(120)
            runCatching { cardFocus.requestFocus() }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x80000000))
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth(0.78f)
                .fillMaxHeight(0.82f)
                .align(Alignment.Center)
                .padding(12.dp)
                .focusRequester(cardFocus)
                .focusable()
                .onKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && event.key == Key.Back) {
                        onClose()
                        true
                    } else false
                },
            colors = CardDefaults.cardColors(containerColor = BgElevated),
            shape = RoundedCornerShape(12.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 20.dp)
        ) {
            Column(Modifier.fillMaxSize()) {
                // Header: poster + title + short plot; close is remote-only (Back) / mouse click
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(BgSurface2)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    if (!series.cover.isNullOrBlank()) {
                        val popupContext = LocalContext.current
                        AsyncImage(
                            model = ImageRequest.Builder(popupContext)
                                .data(series.cover)
                                .crossfade(true)
                                .build(),
                            contentDescription = series.name,
                            modifier = Modifier
                                .size(72.dp)
                                .clip(RoundedCornerShape(8.dp)),
                            contentScale = ContentScale.Crop,
                            placeholder = ColorPainter(BgSurface3),
                            error = ColorPainter(BgSurface3),
                            fallback = ColorPainter(BgSurface3),
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = series.name,
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 20.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (detail != null && !detail.info.plot.isNullOrBlank()) {
                            Text(
                                text = detail.info.plot,
                                color = TextSecondary,
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        } else {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "D-pad: move between seasons and episodes. OK to play. Back to close.",
                                color = TextTertiary,
                                fontSize = 11.sp,
                                lineHeight = 15.sp
                            )
                        }
                    }
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier.align(Alignment.CenterVertically)
                    ) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "Close",
                            tint = TextSecondary
                        )
                    }
                }
                HorizontalDivider(color = BorderDefault, thickness = 1.dp)

                when {
                    isLoading -> {
                        Box(
                            Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(
                                color = Accent,
                                modifier = Modifier.size(40.dp)
                            )
                        }
                    }
                    error != null -> {
                        Box(
                            Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = error,
                                color = StatusError,
                                fontSize = 14.sp,
                                modifier = Modifier.padding(20.dp)
                            )
                        }
                    }
                    detail != null -> {
                        SeriesDetailTwoPane(
                            detail = detail,
                            selectedSeason = selectedSeason,
                            resumeEpisode = resumeEpisode,
                            watchedEpisodeIds = watchedEpisodeIds,
                            viewModel = viewModel,
                            onPlayEpisode = onPlayEpisode,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun SeriesDetailTwoPane(
    detail: XtreamSeriesInfo,
    selectedSeason: Int,
    resumeEpisode: WatchHistoryEntity?,
    watchedEpisodeIds: Set<String>,
    viewModel: SeriesViewModel,
    onPlayEpisode: (Episode) -> Unit,
    modifier: Modifier = Modifier
) {
    val orderedSeasons = remember(detail) {
        displaySeasons(detail)
    }
    val seasonFr = remember(orderedSeasons) {
        orderedSeasons.associate { s -> s.seasonNumber to FocusRequester() }
    }
    val firstEpisodeFr = remember { FocusRequester() }
    val resumeFr = remember { FocusRequester() }
    val episodes = viewModel.episodesForSeason(detail, selectedSeason)

    LaunchedEffect(orderedSeasons, resumeEpisode) {
        delay(100)
        when {
            resumeEpisode != null -> {
                try { resumeFr.requestFocus() } catch (_: Exception) {}
            }
            orderedSeasons.isNotEmpty() -> {
                val sn = orderedSeasons.first().seasonNumber
                try { seasonFr[sn]?.requestFocus() } catch (_: Exception) {}
            }
        }
    }

    fun focusSeason(sn: Int) = try { seasonFr[sn]?.requestFocus() } catch (_: Exception) {}

    if (orderedSeasons.isEmpty()) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Text("No season information available.", color = TextTertiary, fontSize = 16.sp)
        }
        return
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(BgBase)
    ) {
        if (resumeEpisode != null) {
            Button(
                onClick = {
                    val match = detail.episodes.values.flatten()
                        .firstOrNull { it.id == resumeEpisode.episodeId }
                    if (match != null) onPlayEpisode(match)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .heightIn(min = 50.dp)
                    .focusRequester(resumeFr)
                    .onKeyEvent { e ->
                        if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionDown) {
                            val firstSn = orderedSeasons.firstOrNull()?.seasonNumber
                            if (firstSn != null) {
                                viewModel.selectSeason(firstSn)
                                focusSeason(firstSn)
                            }
                            true
                        } else false
                    },
                colors = ButtonDefaults.buttonColors(containerColor = AccentSecondary)
            ) {
                Icon(
                    Icons.Default.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "Resume S${resumeEpisode.seasonNumber}E${resumeEpisode.episodeNumber}",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Row(Modifier.weight(1f).fillMaxWidth()) {
            // ── Seasons rail (D-pad UP / DOWN) ──
            Column(
                modifier = Modifier
                    .width(200.dp)
                    .fillMaxHeight()
                    .background(BgSurface2)
                    .padding(start = 8.dp, end = 4.dp, top = 8.dp, bottom = 8.dp)
            ) {
                Text(
                    text = "SEASONS",
                    color = TextTertiary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 8.dp, bottom = 8.dp)
                )
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(orderedSeasons, key = { s -> s.seasonNumber }) { season ->
                        val isFirst = season.seasonNumber == orderedSeasons.first().seasonNumber
                        val isSelected = season.seasonNumber == selectedSeason
                        val fr = seasonFr[season.seasonNumber] ?: return@items
                        val episodeCount = viewModel.episodesForSeason(detail, season.seasonNumber).size
                        SeriesSeasonListItem(
                            season = season,
                            isSelected = isSelected,
                            focusRequester = fr,
                            isFirstSeason = isFirst,
                            resumeFr = if (resumeEpisode != null) resumeFr else null,
                            onSelect = { viewModel.selectSeason(season.seasonNumber) },
                            onDpadUp = {
                                if (isFirst) {
                                    if (resumeEpisode != null) {
                                        try { resumeFr.requestFocus() } catch (_: Exception) {}
                                        true
                                    } else false
                                } else false
                            },
                            onDpadRight = {
                                if (episodeCount > 0) {
                                    try { firstEpisodeFr.requestFocus() } catch (_: Exception) {}
                                    true
                                } else false
                            }
                        )
                    }
                }
            }
            VerticalDivider(
                color = BorderDefault,
                thickness = 1.dp,
                modifier = Modifier.fillMaxHeight()
            )

            // ── Episodes (D-pad in list; Left returns to current season) ──
            Column(Modifier.weight(1f)) {
                Text(
                    text = "EPISODES",
                    color = TextTertiary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(
                        start = 12.dp,
                        end = 12.dp,
                        top = 8.dp,
                        bottom = 2.dp
                    )
                )
                val epCount = episodes.size
                Text(
                    text = "Season $selectedSeason  ·  $epCount item${if (epCount == 1) "" else "s"}",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(
                        start = 12.dp,
                        end = 12.dp,
                        bottom = 8.dp
                    )
                )
                if (episodes.isEmpty()) {
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("No episodes for this season", color = TextTertiary, fontSize = 15.sp)
                    }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(
                            start = 8.dp,
                            top = 0.dp,
                            end = 12.dp,
                            bottom = 12.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                        itemsIndexed(
                            items = episodes,
                            key = { _, ep -> ep.id }
                        ) { index, ep ->
                            EpisodeRow(
                                episode = ep,
                                isWatched = ep.id in watchedEpisodeIds,
                                onPlay = { onPlayEpisode(ep) },
                                focusRequester = if (index == 0) firstEpisodeFr else null,
                                onDpadLeftToSeasons = {
                                    focusSeason(selectedSeason)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun SeriesSeasonListItem(
    season: Season,
    isSelected: Boolean,
    focusRequester: FocusRequester,
    isFirstSeason: Boolean,
    resumeFr: FocusRequester?,
    onSelect: () -> Unit,
    onDpadUp: () -> Boolean,
    onDpadRight: () -> Boolean
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val title = "Season ${season.seasonNumber}"
    val sub = if (season.episodeCount > 0) "${season.episodeCount} ep${if (season.episodeCount == 1) "" else "s"}"
    else if (!season.name.isNullOrBlank()) season.name
    else null

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .then(
                if (isSelected || isFocused) Modifier.border(2.dp, Accent, RoundedCornerShape(8.dp))
                else Modifier
            )
            .background(
                if (isFocused) AccentSurfaceHover
                else if (isSelected) BgSurface3
                else BgBase,
                RoundedCornerShape(8.dp)
            )
            .focusRequester(focusRequester)
            .focusable(interactionSource = interactionSource)
            .onFocusChanged { if (it.isFocused) onSelect() }
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (e.key) {
                    Key.DirectionUp -> onDpadUp()
                    Key.DirectionRight -> onDpadRight()
                    else -> false
                }
            }
            .clickable { onSelect() }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            color = if (isSelected) Accent else TextPrimary,
            fontSize = 15.sp,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1
        )
        if (sub != null) {
            Spacer(Modifier.width(4.dp))
            Text(
                text = "($sub)",
                color = TextTertiary,
                fontSize = 11.sp,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun EpisodeRow(
    episode: Episode,
    isWatched: Boolean = false,
    onPlay: () -> Unit,
    focusRequester: FocusRequester? = null,
    onDpadLeftToSeasons: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .then(
                if (isFocused) Modifier.border(2.dp, Accent, RoundedCornerShape(8.dp))
                else Modifier
            )
            .background(
                if (isFocused) AccentSurfaceHover else BgSurface3.copy(alpha = 0.4f),
                RoundedCornerShape(8.dp)
            )
            .focusable(interactionSource = interactionSource)
            .onKeyEvent { e ->
                if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionLeft) {
                    onDpadLeftToSeasons()
                    true
                } else false
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null
            ) { onPlay() }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            color = AccentSurface,
            shape = RoundedCornerShape(6.dp)
        ) {
            Text(
                text = "S${episode.season}E${episode.episodeNum}",
                color = Accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = episode.title.ifBlank { "Episode ${episode.episodeNum}" },
                color = if (isWatched) TextTertiary else TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            episode.info?.duration?.let { dur ->
                Text(
                    text = dur,
                    color = TextTertiary,
                    fontSize = 12.sp
                )
            }
        }
        if (isWatched) {
            Icon(
                imageVector = Icons.Default.CheckCircle,
                contentDescription = "Watched",
                tint = StatusSuccess,
                modifier = Modifier.size(24.dp)
            )
        } else {
            Icon(
                imageVector = Icons.Default.PlayArrow,
                contentDescription = "Play",
                tint = if (isFocused) Accent else TextSecondary,
                modifier = Modifier.size(28.dp)
            )
        }
    }
}

