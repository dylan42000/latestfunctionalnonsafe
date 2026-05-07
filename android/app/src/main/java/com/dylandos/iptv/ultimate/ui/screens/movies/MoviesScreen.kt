package com.dylandos.iptv.ultimate.ui.screens.movies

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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import coil.compose.AsyncImage
import coil.request.ImageRequest
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.painter.ColorPainter
import com.dylandos.iptv.ultimate.data.db.entity.VodResumeEntity
import com.dylandos.iptv.ultimate.data.model.XtreamCategory
import com.dylandos.iptv.ultimate.data.model.XtreamMovie
import com.dylandos.iptv.ultimate.ui.navigation.Screen
import com.dylandos.iptv.ultimate.ui.theme.*

/**
 * DYLANDOS IPTV ULTIMATE — Movies Screen (Netflix style)
 *
 * Layout:
 *   ┌──────────┬─────────────────────────────────────────────────────┐
 *   │ Category │  Netflix-style poster grid (85-90%)                 │
 *   │  rail    │  [Poster][Poster][Poster]...                        │
 *   │  10-15%  │  [Poster][Poster][Poster]...                        │
 *   └──────────┴─────────────────────────────────────────────────────┘
 *
 * D-pad: UP/DOWN/LEFT/RIGHT navigate poster grid; LEFT from col 0 → category rail.
 */
private const val POSTER_COLS = 5   // Fixed columns for Firestick 1080p layout

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoviesScreen(
    navController: NavController,
    viewModel: MoviesViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val navigateToPlayer by viewModel.navigateToPlayer.collectAsState()
    val navigateToDetail by viewModel.navigateToDetail.collectAsState()

    // Focus requesters for the two panels
    val categoryFR  = remember { FocusRequester() }
    val firstItemFR = remember { FocusRequester() }  // focuses item[0] in grid

    // ONE-SHOT focus flag: category rail auto-focus runs only once per screen entry.
    // Previously used LaunchedEffect(uiState.categories.isNotEmpty()) which re-fired
    // every time the 5-min VOD cache expired and triggered a reload — trapping D-pad
    // focus on the category rail instead of returning to the poster grid.
    var initialFocusDone by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.loadIfNeeded()
        viewModel.refreshResume()   // re-check positions when returning from player
    }

    // Focus the category rail ONE TIME when categories first become available.
    // Subsequent data reloads (cache refresh, category switch) do NOT re-focus.
    LaunchedEffect(uiState.categories.isNotEmpty(), initialFocusDone) {
        if (uiState.categories.isNotEmpty() && !initialFocusDone) {
            initialFocusDone = true
            kotlinx.coroutines.delay(120)
            try { categoryFR.requestFocus() } catch (_: Exception) {}
        }
    }

    LaunchedEffect(navigateToPlayer) {
        navigateToPlayer?.let { route ->
            viewModel.onNavigatedToPlayer()
            navController.navigate(route)
        }
    }

    LaunchedEffect(navigateToDetail) {
        navigateToDetail?.let { streamId ->
            viewModel.onNavigatedToDetail()
            navController.navigate("movie_detail/$streamId")
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgBase)
        // Note: NO onKeyEvent here — Compose native TV focus traversal handles D-pad.
        // Outer-box key interception fought with the native traversal and caused
        // focus to escape to the TopAppBar back button (→ user navigated back to Home).
    ) {
        Column(modifier = Modifier.fillMaxSize()) {

            // ── Top Bar ───────────────────────────────────────────────
            TopAppBar(
                title = { Text("Movies", fontWeight = FontWeight.Bold) },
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
                            Text("Loading movies...", color = TextSecondary)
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
                        MovieCategoryRail(
                            categories = uiState.categories,
                            selectedId = uiState.selectedCategoryId,
                            onSelected = { viewModel.selectCategory(it) },
                            focusRequester = categoryFR,
                            onRightKey = { try { firstItemFR.requestFocus() } catch (_: Exception) {} },
                            modifier = Modifier
                                .fillMaxHeight()
                                .weight(0.12f)
                        )

                        // Divider
                        Box(
                            Modifier
                                .fillMaxHeight()
                                .width(1.dp)
                                .background(BorderDefault)
                        )

                        // ── Poster Grid (88%) ─────────────────────────────
                        MoviePosterGrid(
                            movies = uiState.filteredMovies,
                            resumeMap = uiState.resumeMap,
                            focusedRow = uiState.focusedRow,
                            focusedCol = uiState.focusedCol,
                            firstItemFR = firstItemFR,
                            categoryFR = categoryFR,
                            onItemFocused = { row, col -> viewModel.setFocus(row, col) },
                            onItemSelected = { movie -> viewModel.showDetail(movie) },
                            modifier = Modifier
                                .fillMaxHeight()
                                .weight(0.88f)
                        )
                    }
                }
            }
        }
    }
}

// ── Category Rail ─────────────────────────────────────────────────────────────

@Composable
private fun MovieCategoryRail(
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
            .focusRequester(focusRequester),
        contentPadding = PaddingValues(vertical = 4.dp)
    ) {
        // key {} ensures Compose reuses existing composables on category list updates
        // instead of recreating all items — preserves MutableInteractionSource/focus state.
        itemsIndexed(categories, key = { _, cat -> cat.categoryId }) { _, cat ->
            val isSelected = cat.categoryId == selectedId
            val interactionSource = remember { MutableInteractionSource() }
            val isFocused by interactionSource.collectIsFocusedAsState()

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        when {
                            isSelected -> Accent.copy(alpha = 0.18f)
                            isFocused  -> BgElevated
                            else       -> Color.Transparent
                        }
                    )
                    .then(
                        if (isFocused || isSelected)
                            Modifier.border(
                                if (isFocused) 2.dp else 1.dp,
                                if (isFocused) Accent else Accent.copy(alpha = 0.5f),
                                RoundedCornerShape(4.dp)
                            )
                        else Modifier
                    )
                    // FIXED: focusable BEFORE onKeyEvent so key handler only fires
                    // when this item actually has focus (prevents spurious callbacks).
                    .focusable(interactionSource = interactionSource)
                    .onKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                        when (event.key) {
                            // RIGHT or OK/Center → jump focus to the poster grid
                            Key.DirectionRight,
                            Key.DirectionCenter,
                            Key.Enter -> { onRightKey(); true }
                            else -> false
                        }
                    }
                    .clickable { onSelected(cat.categoryId) }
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
private fun MoviePosterGrid(
    movies: List<XtreamMovie>,
    resumeMap: Map<Int, VodResumeEntity>,
    focusedRow: Int,
    focusedCol: Int,
    firstItemFR: FocusRequester,    // focuses item[0] when entering from category rail
    categoryFR: FocusRequester,     // used by LEFT-edge cards to return to category rail
    onItemFocused: (row: Int, col: Int) -> Unit,
    onItemSelected: (XtreamMovie) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(POSTER_COLS),
        modifier = modifier
            // Prevent focus escaping UPWARD to the TopAppBar back button at row 0
            .focusProperties { up = FocusRequester.Cancel },
        contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // key {} prevents all cards from recomposing when filteredMovies list is updated
        // (category switch, resume map refresh). Preserves scroll position and focus state.
        itemsIndexed(movies, key = { _, movie -> movie.streamId }) { index, movie ->
            val row = index / POSTER_COLS
            val col = index % POSTER_COLS
            val isGridFocused = row == focusedRow && col == focusedCol

            MoviePosterCard(
                movie = movie,
                resumeEntry = resumeMap[movie.streamId],
                isGridFocused = isGridFocused,
                col = col,
                focusRequester = if (index == 0) firstItemFR else null,
                onFocused = { onItemFocused(row, col) },
                onSelected = { onItemSelected(movie) },
                onLeftEdge = { try { categoryFR.requestFocus() } catch (_: Exception) {} }
            )
        }
    }
}

// ── Poster Card ───────────────────────────────────────────────────────────────

@Composable
private fun MoviePosterCard(
    movie: XtreamMovie,
    resumeEntry: VodResumeEntity?,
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

    // PERF FIX: tween(120) replaces MediumBouncy spring — 40+ simultaneous spring
    // animations caused visible frame drops on Firestick 4K during D-pad navigation.
    val scale by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (showFocus) 1.08f else 1f,
        animationSpec = androidx.compose.animation.core.tween(durationMillis = 120),
        label = "posterScale"
    )

    Box(
        modifier = Modifier
            .aspectRatio(2f / 3f)       // Standard movie poster ratio
            .scale(scale)
            .clip(RoundedCornerShape(8.dp))
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .focusable(interactionSource = interactionSource)
            .onFocusChanged { if (it.isFocused) onFocused() }
            .onKeyEvent { event ->
                // Handle LEFT at column 0 → move focus to category rail
                if (event.type == KeyEventType.KeyDown &&
                    event.key == Key.DirectionLeft && col == 0 && onLeftEdge != null) {
                    onLeftEdge()
                    true
                } else false
            }
            .clickable { onSelected() }
            .then(
                if (showFocus)
                    Modifier.border(2.5.dp, Accent, RoundedCornerShape(8.dp))
                else Modifier
            )
    ) {
        // Poster image — uses ImageRequest so error/placeholder show a dark surface
        // instead of transparent nothing when the URL fails to load
        val context = LocalContext.current
        // diskCacheKey = streamId: IPTV CDN URLs rotate between sessions for the
        // same poster image. Using a stable key ensures Coil reuses cached images even
        // when the URL changes, eliminating redundant poster downloads.
        AsyncImage(
            model = ImageRequest.Builder(context)
                .data(movie.streamIcon?.takeIf { it.isNotBlank() })
                .crossfade(true)
                .diskCacheKey("poster_${movie.streamId}")
                .memoryCacheKey("poster_${movie.streamId}")
                .build(),
            contentDescription = movie.name,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
            placeholder = ColorPainter(BgSurface3),
            error = ColorPainter(BgSurface3),
            fallback = ColorPainter(BgSurface3),
        )
        // Title initial overlay shown when no poster image
        if (movie.streamIcon.isNullOrBlank()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = movie.name.take(3),
                    color = Accent,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // Gradient overlay + title at bottom
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color(0xE5000000)),
                        startY = 0f
                    )
                )
                .padding(8.dp)
        ) {
            Column {
                Text(
                    text = movie.name,
                    color = TextPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (!movie.rating.isNullOrBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Icon(
                            Icons.Default.Star,
                            contentDescription = "Rating",
                            tint = StatusWarning,
                            modifier = Modifier.size(10.dp)
                        )
                        Text(
                            text = movie.rating,
                            color = TextSecondary,
                            fontSize = 9.sp
                        )
                    }
                }
            }
        }

        // Focus glow overlay
        if (showFocus) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Accent.copy(alpha = 0.08f))
            )
        }

        // Resume progress bar (5%–89% watched)
        if (resumeEntry != null && resumeEntry.progressPct in 5..89) {
            LinearProgressIndicator(
                progress = { resumeEntry.progressPct / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .align(Alignment.BottomCenter),
                color = Accent,
                trackColor = Color.White.copy(alpha = 0.2f)
            )
        }

        // "Watched" checkmark badge for fully watched movies (>= 90%)
        if (resumeEntry != null && resumeEntry.isWatched) {
            Icon(
                imageVector = Icons.Default.CheckCircle,
                contentDescription = "Watched",
                tint = Accent,
                modifier = Modifier
                    .size(18.dp)
                    .align(Alignment.TopEnd)
                    .padding(top = 4.dp, end = 4.dp)
            )
        }
    }
}
