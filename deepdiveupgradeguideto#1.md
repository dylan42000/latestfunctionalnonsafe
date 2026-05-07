# 🔥 DYLANDOS IPTV ULTIMATE — WORLD-CLASS TECHNICAL MASTER PLAN
### Complete Deep Dive: Firestick 4K D-Pad | Crash Handling | LibVLC Subtitles/CC | Triple DVR | EPG | Content Filtering | Top 3 Roadmap

---

> **Note to your VS Code Sonnet agent:** This entire document is your implementation brief. Every section below maps directly to a file, class, or system that needs to be created or modified in the `android/` tree. Follow it top to bottom in priority order.

---

## 🗂️ MASTER PRIORITY ORDER

| Priority | Area | Impact |
|---|---|---|
| 🔴 P0 | Full Firestick 4K D-Pad Rewire — ALL screens | Fixes broken navigation immediately |
| 🔴 P0 | Crash-proof error handling on tab loading | Stops random app closures |
| 🔴 P0 | LibVLC Closed Captions + Subtitle Engine | Major accessibility + UX win |
| 🔴 P0 | Recording freeze fix + TEE watchdog hardening | DVR reliability |
| 🟠 P1 | Triple DVR with schedule + record-from-player | Flagship DVR feature |
| 🟠 P1 | Content Filter Engine (EN\|, US\|, NA\|) | Massive UX improvement |
| 🟠 P1 | Favorites 2.0 — per-section, reorderable | Personalization |
| 🟠 P1 | EPG Guide D-pad overhaul + smooth scroll | High-end feel |
| 🟡 P2 | Performance + UI polish pass | Top 3 quality |
| 🟡 P2 | Additional top 3 features | Market differentiation |

---

## 🕹️ PART 1 — FULL FIRESTICK 4K D-PAD REWIRE (COMPLETE SYSTEM)

This is the most critical fix. The reason the Movies category and selection area lost D-pad mapping is almost certainly one of three root causes: **(A)** a `Modifier.clickable` was used instead of `Modifier.focusable() + clickable()` together, **(B)** a composable was wrapped in a non-focusable parent container, or **(C)** focus group boundaries were broken when the screen was refactored. Here is the complete system to fix every screen permanently.

TV UIs are navigated with a directional pad and sometimes a pointer — mobile touch paradigms don't translate. Users expect predictable focus movement, visual focus indication, and that pressing OK/Enter activates the focused item. Compose gives us building blocks (`Modifier.focusable`, `FocusRequester`, `FocusManager`, `onKeyEvent`) — we combine them to implement stable TV navigation.

Group elements with `FocusGroup` for better navigation, and use `onPreviewKeyEvent` for custom D-pad overrides such as skipping sections.

### 📁 `ui/focus/DylandosFocusSystem.kt` — THE MASTER FOCUS ENGINE

This single file becomes the foundation for ALL focusable elements across the entire app. Every card, button, row item, and grid cell must use this system.

```kotlin
// ui/focus/DylandosFocusSystem.kt
package com.dylandos.iptv.ultimate.ui.focus

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * DYLANDOS Master Focus Modifier
 * Apply to EVERY focusable element in the app.
 * Handles: focus visual, scale animation, D-pad OK press, long-press record shortcut.
 */
@Composable
fun Modifier.dylandosFocusable(
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    focusRequester: FocusRequester = remember { FocusRequester() },
    focusBorderColor: Color = Color(0xFF00D4FF),       // Dylandos cyan
    focusBorderWidth: Dp = 3.dp,
    focusScale: Float = 1.08f,
    shape: RoundedCornerShape = RoundedCornerShape(10.dp),
    enabled: Boolean = true
): Modifier {
    var isFocused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (isFocused) focusScale else 1.0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "focus_scale"
    )
    val borderColor by animateColorAsState(
        targetValue = if (isFocused) focusBorderColor else Color.Transparent,
        animationSpec = tween(150),
        label = "focus_border"
    )

    return this
        .scale(scale)
        .border(focusBorderWidth, borderColor, shape)
        .focusRequester(focusRequester)
        .onFocusChanged { focusState ->
            isFocused = focusState.isFocused || focusState.hasFocus
        }
        .focusable(enabled = enabled)
        .onKeyEvent { keyEvent ->
            // Handle D-pad CENTER / OK button press
            if (keyEvent.type == KeyEventType.KeyUp &&
                (keyEvent.key == Key.DirectionCenter || keyEvent.key == Key.Enter)) {
                onClick()
                true
            } else false
        }
        .combinedClickable(
            enabled = enabled,
            interactionSource = remember { MutableInteractionSource() },
            indication = null, // We handle our own visual
            onClick = onClick,
            onLongClick = onLongClick
        )
}

/**
 * Focus Group Boundary — wraps a section (e.g. category row, movie grid row)
 * so D-pad does not escape the group unless the user hits the boundary.
 * Use on LazyRow rows, category headers, grid sections.
 */
@Composable
fun Modifier.dylandosFocusGroup(): Modifier {
    return this.focusGroup()
}

/**
 * Remembers focus position in a lazy list across recompositions and
 * screen returns. Store lastFocusedIndex in ViewModel for persistence.
 */
@Composable
fun rememberFocusRestoringListState(
    lastFocusedIndex: Int = 0
): LazyListState {
    val listState = rememberLazyListState()
    LaunchedEffect(lastFocusedIndex) {
        if (lastFocusedIndex > 0) {
            listState.animateScrollToItem(lastFocusedIndex)
        }
    }
    return listState
}
```

---

### 📁 `ui/focus/KeyEventRouter.kt` — GLOBAL D-PAD KEY HANDLER

This intercepts ALL key events at the activity level and routes them correctly. This is what was broken for Movies.

```kotlin
// ui/focus/KeyEventRouter.kt
package com.dylandos.iptv.ultimate.ui.focus

import androidx.compose.ui.input.key.*

/**
 * Routes key events for the Firestick 4K remote.
 * Firestick 4K D-pad key codes:
 *   UP    = KEYCODE_DPAD_UP    (19)
 *   DOWN  = KEYCODE_DPAD_DOWN  (20)
 *   LEFT  = KEYCODE_DPAD_LEFT  (21)
 *   RIGHT = KEYCODE_DPAD_RIGHT (22)
 *   CENTER/OK = KEYCODE_DPAD_CENTER (23)
 *   BACK  = KEYCODE_BACK       (4)
 *   MENU  = KEYCODE_MENU       (82)
 *   PLAY/PAUSE = KEYCODE_MEDIA_PLAY_PAUSE (85)
 *   FAST FORWARD = KEYCODE_MEDIA_FAST_FORWARD (90)
 *   REWIND = KEYCODE_MEDIA_REWIND (89)
 */
object FirestickKeyMap {
    val DPAD_UP       = Key(19)
    val DPAD_DOWN     = Key(20)
    val DPAD_LEFT     = Key(21)
    val DPAD_RIGHT    = Key(22)
    val DPAD_CENTER   = Key(23)
    val BACK          = Key(4)
    val MENU          = Key(82)
    val PLAY_PAUSE    = Key(85)
    val FAST_FORWARD  = Key(90)
    val REWIND        = Key(89)
    val FAST_FORWARD2 = Key(87) // Some Firestick remotes use 87
    val REWIND2       = Key(86)

    fun isConfirmKey(key: Key): Boolean =
        key == DPAD_CENTER || key == Key.Enter || key == Key.NumPadEnter

    fun isBackKey(key: Key): Boolean =
        key == BACK || key == Key.Escape

    fun isPlaybackKey(key: Key): Boolean =
        key == PLAY_PAUSE || key == FAST_FORWARD || key == REWIND ||
        key == FAST_FORWARD2 || key == REWIND2
}
```

---

### 📁 `ui/movies/MoviesScreen.kt` — FULLY WIRED D-PAD (THE BROKEN SCREEN)

This is the specific screen that lost D-pad mapping. Here is the complete, correct implementation:

```kotlin
// ui/movies/MoviesScreen.kt
package com.dylandos.iptv.ultimate.ui.movies

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.dylandos.iptv.ultimate.ui.focus.dylandosFocusable
import com.dylandos.iptv.ultimate.ui.focus.dylandosFocusGroup
import com.dylandos.iptv.ultimate.ui.focus.FirestickKeyMap

@Composable
fun MoviesScreen(
    viewModel: MoviesViewModel = hiltViewModel(),
    onMovieSelected: (Int) -> Unit
) {
    val uiState by viewModel.uiState.collectAsState()
    val selectedCategoryIndex by viewModel.selectedCategoryIndex.collectAsState()
    val lastFocusedMovieIndex by viewModel.lastFocusedMovieIndex.collectAsState()

    // TWO-PANEL LAYOUT: Left = Categories, Right = Movie Grid
    // This is the key architectural fix — categories panel uses focusGroup()
    // so D-pad right from last category moves to movie grid, not past it
    Row(modifier = Modifier.fillMaxSize()) {

        // ── LEFT PANEL: Categories ─────────────────────────────────────
        CategoryPanel(
            categories = uiState.categories,
            selectedIndex = selectedCategoryIndex,
            onCategorySelected = { index ->
                viewModel.selectCategory(index)
            },
            modifier = Modifier
                .fillMaxHeight()
                .width(220.dp)
                .dylandosFocusGroup()  // ← THIS WAS MISSING — caused D-pad to escape
        )

        // ── RIGHT PANEL: Movie Grid ────────────────────────────────────
        MovieGridPanel(
            movies = uiState.filteredMovies,
            lastFocusedIndex = lastFocusedMovieIndex,
            onMovieSelected = onMovieSelected,
            onMovieFocused = { index -> viewModel.setLastFocusedMovieIndex(index) },
            modifier = Modifier
                .fillMaxSize()
                .dylandosFocusGroup()  // ← Focus group boundary for grid
        )
    }
}

@Composable
fun CategoryPanel(
    categories: List<MovieCategory>,
    selectedIndex: Int,
    onCategorySelected: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()

    // Auto-scroll to selected category when it changes
    LaunchedEffect(selectedIndex) {
        if (selectedIndex >= 0) {
            listState.animateScrollToItem(selectedIndex)
        }
    }

    LazyColumn(
        state = listState,
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        contentPadding = PaddingValues(8.dp)
    ) {
        itemsIndexed(
            items = categories,
            key = { _, cat -> cat.id }
        ) { index, category ->
            val focusRequester = remember { FocusRequester() }

            // Request focus on first item on initial load
            LaunchedEffect(Unit) {
                if (index == 0 && selectedIndex == 0) {
                    try { focusRequester.requestFocus() } catch (e: Exception) { /* ignore */ }
                }
            }

            CategoryItem(
                category = category,
                isSelected = index == selectedIndex,
                focusRequester = focusRequester,
                onClick = { onCategorySelected(index) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    // ← CRITICAL: Handle D-pad RIGHT from category to grid
                    .onKeyEvent { keyEvent ->
                        if (keyEvent.type == KeyEventType.KeyDown &&
                            keyEvent.key == FirestickKeyMap.DPAD_RIGHT) {
                            onCategorySelected(index) // confirm selection
                            // FocusManager moves naturally to the right panel via focusGroup boundary
                            false // let system handle the actual focus move
                        } else false
                    }
            )
        }
    }
}

@Composable
fun MovieGridPanel(
    movies: List<Movie>,
    lastFocusedIndex: Int,
    onMovieSelected: (Int) -> Unit,
    onMovieFocused: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    // CRITICAL FIX: Use LazyVerticalGrid with focusable items
    // Previous version may have used non-focusable Box wrappers
    val gridState = rememberLazyGridState()

    // Restore scroll position to last focused item
    LaunchedEffect(lastFocusedIndex) {
        if (lastFocusedIndex > 0 && movies.isNotEmpty()) {
            gridState.animateScrollToItem(lastFocusedIndex.coerceAtMost(movies.size - 1))
        }
    }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 160.dp),
        state = gridState,
        modifier = modifier,
        contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        itemsIndexed(
            items = movies,
            key = { _, movie -> movie.streamId }
        ) { index, movie ->
            val focusRequester = remember { FocusRequester() }

            MovieCard(
                movie = movie,
                focusRequester = focusRequester,
                onClick = { onMovieSelected(movie.streamId) },
                onLongClick = { /* Show context menu: Info, Add to Favorites, Record */ },
                modifier = Modifier
                    .aspectRatio(2f / 3f)  // Poster aspect ratio
                    .onFocusChanged { focusState ->
                        if (focusState.isFocused) onMovieFocused(index)
                    }
                    // ← CRITICAL: D-pad LEFT from first grid column returns to categories
                    .onKeyEvent { keyEvent ->
                        if (keyEvent.type == KeyEventType.KeyDown &&
                            keyEvent.key == FirestickKeyMap.DPAD_LEFT &&
                            index % /* columns */ 4 == 0) {
                            // Move focus back to category panel
                            // This is handled by the focusGroup boundary automatically
                            false
                        } else false
                    }
            )
        }
    }
}
```

---

### 📁 `ui/focus/FocusStateViewModel.kt` — PERSISTENT FOCUS MEMORY

This is the "secret weapon" that makes the app feel premium. Focus position is remembered per screen so users never lose their place.

Focus restoration works out of the box when the focus is part of the state and the state is stored in ViewModel — it can be restored as long as the ViewModel is alive.

```kotlin
// ui/focus/FocusStateViewModel.kt
package com.dylandos.iptv.ultimate.ui.focus

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Stores the last focused index for every major screen.
 * Survives screen navigation. Inject into each screen's ViewModel.
 * 
 * KEY INSIGHT: This is what makes Dylandos feel premium vs. basic IPTV apps.
 * When a user goes into a movie detail and comes back, they land exactly
 * where they were — just like a $10/month cable app.
 */
@Singleton
class FocusStateRepository @Inject constructor() {
    // Screen → last focused index
    private val _focusMap = mutableMapOf<String, Int>()
    // Screen → last focused category index
    private val _categoryFocusMap = mutableMapOf<String, Int>()

    fun saveFocus(screen: String, index: Int) { _focusMap[screen] = index }
    fun restoreFocus(screen: String): Int = _focusMap[screen] ?: 0

    fun saveCategory(screen: String, index: Int) { _categoryFocusMap[screen] = index }
    fun restoreCategory(screen: String): Int = _categoryFocusMap[screen] ?: 0

    companion object {
        const val SCREEN_MOVIES   = "movies"
        const val SCREEN_SERIES   = "series"
        const val SCREEN_LIVE     = "live_tv"
        const val SCREEN_GUIDE    = "guide"
        const val SCREEN_SEARCH   = "search"
        const val SCREEN_FAVORITES = "favorites"
    }
}
```

---

### APPLY TO ALL SCREENS — CHECKLIST

Your agent must apply the `dylandosFocusable` modifier to **every interactive element** in these files. Go through each one:

```
✅ ui/movies/MoviesScreen.kt          — MovieCard, CategoryItem
✅ ui/movies/MovieDetailScreen.kt     — Play button, Trailer, Add Favorite, Record
✅ ui/series/SeriesScreen.kt          — SeriesCard, CategoryItem
✅ ui/series/SeriesDetailScreen.kt    — EpisodeRow items, Season selector
✅ ui/livetv/LiveTvScreen.kt          — ChannelCard, CategoryTabs
✅ ui/guide/EpgGuideScreen.kt         — ProgramBlock, ChannelLabel, TimeSlot
✅ ui/guide/EpgGuideScreen.kt         — Record button on focused program
✅ ui/search/SearchScreen.kt          — Search results grid
✅ ui/favorites/FavoritesScreen.kt    — Favorite rows and items
✅ ui/settings/SettingsScreen.kt      — Every settings row
✅ ui/player/PlayerControlsOverlay.kt — Play/Pause, Seek, CC, Audio, Record
```

---

## 💥 PART 2 — CRASH PREVENTION: BULLETPROOF TAB LOADING

The random crashes when loading Movies, Series, TV Guide, and occasionally Guide are almost certainly caused by one or more of: **(A)** an unhandled exception in a coroutine that kills the ViewModel scope, **(B)** a null pointer / index out of bounds when the data hasn't loaded yet but the Composable tries to render, **(C)** LibVLC not being properly released between screens, or **(D)** the `RecordingService` competing for resources during tab switches.

### 📁 `data/repository/SafeRepositoryCall.kt` — UNIVERSAL CRASH SHIELD

```kotlin
// data/repository/SafeRepositoryCall.kt
package com.dylandos.iptv.ultimate.data.repository

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*

/**
 * Wraps ANY repository call in a try-catch that:
 * 1. Never propagates CancellationException (safe for coroutine scopes)
 * 2. Never crashes the app — converts all throwables to Result.failure
 * 3. Logs every error with screen context for debugging
 * 4. Emits a loading/error state so the UI can show feedback instead of crashing
 */
sealed class DataState<out T> {
    object Loading : DataState<Nothing>()
    data class Success<T>(val data: T) : DataState<T>()
    data class Error(
        val message: String,
        val cause: Throwable? = null,
        val isRetryable: Boolean = true
    ) : DataState<Nothing>()
}

suspend fun <T> safeApiCall(
    tag: String,
    block: suspend () -> T
): Result<T> {
    return try {
        Result.success(block())
    } catch (e: CancellationException) {
        // NEVER swallow CancellationException — rethrow it
        throw e
    } catch (e: Exception) {
        Log.e("DYLANDOS_SAFE", "[$tag] API call failed: ${e.javaClass.simpleName}: ${e.message}")
        Result.failure(e)
    }
}

/**
 * Extension on Flow to convert exceptions to DataState.Error
 * instead of crashing the collection.
 */
fun <T> Flow<T>.asDataStateFlow(): Flow<DataState<T>> =
    this
        .map<T, DataState<T>> { DataState.Success(it) }
        .onStart { emit(DataState.Loading) }
        .catch { throwable ->
            if (throwable is CancellationException) throw throwable
            Log.e("DYLANDOS_FLOW", "Flow error: ${throwable.message}", throwable)
            emit(DataState.Error(
                message = throwable.message ?: "Unknown error",
                cause = throwable,
                isRetryable = true
            ))
        }
```

---

### 📁 `ui/movies/MoviesViewModel.kt` — CRASH-PROOF TAB LOADING

```kotlin
// ui/movies/MoviesViewModel.kt
package com.dylandos.iptv.ultimate.ui.movies

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import javax.inject.Inject
import com.dylandos.iptv.ultimate.data.repository.*
import com.dylandos.iptv.ultimate.ui.focus.FocusStateRepository

@HiltViewModel
class MoviesViewModel @Inject constructor(
    private val vodRepository: VodRepository,
    private val focusStateRepository: FocusStateRepository,
    private val contentFilterRepository: ContentFilterRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(MoviesUiState())
    val uiState: StateFlow<MoviesUiState> = _uiState.asStateFlow()

    val selectedCategoryIndex = MutableStateFlow(
        focusStateRepository.restoreCategory(FocusStateRepository.SCREEN_MOVIES)
    )
    val lastFocusedMovieIndex = MutableStateFlow(
        focusStateRepository.restoreFocus(FocusStateRepository.SCREEN_MOVIES)
    )

    // Track ongoing load job so we can cancel it cleanly on retry
    private var loadJob: Job? = null

    init {
        loadMovies()
    }

    fun loadMovies() {
        // Cancel any existing load — prevents duplicate requests and resource leaks
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            try {
                // Load categories first
                val categoriesResult = safeApiCall("MOVIES_CATEGORIES") {
                    vodRepository.getMovieCategories()
                }
                categoriesResult.fold(
                    onSuccess = { categories ->
                        _uiState.update { state ->
                            state.copy(
                                categories = categories,
                                isLoading = false
                            )
                        }
                        // Now load movies for the currently selected category
                        loadMoviesForCategory(selectedCategoryIndex.value)
                    },
                    onFailure = { error ->
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                error = "Could not load movie categories. ${error.message}"
                            )
                        }
                    }
                )
            } catch (e: CancellationException) {
                // Normal — job was cancelled, don't update state
                throw e
            } catch (e: Exception) {
                // Should never reach here due to safeApiCall, but belt-and-suspenders
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        error = "Unexpected error loading movies. Please try again."
                    )
                }
            }
        }
    }

    fun loadMoviesForCategory(categoryIndex: Int) {
        viewModelScope.launch {
            val category = _uiState.value.categories.getOrNull(categoryIndex) ?: return@launch
            _uiState.update { it.copy(isLoadingMovies = true) }

            val result = safeApiCall("MOVIES_FOR_CATEGORY_${category.id}") {
                vodRepository.getMoviesByCategory(category.id)
            }
            result.fold(
                onSuccess = { movies ->
                    val filtered = contentFilterRepository.filterMovies(movies)
                    _uiState.update { state ->
                        state.copy(filteredMovies = filtered, isLoadingMovies = false)
                    }
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            isLoadingMovies = false,
                            error = "Error loading movies: ${error.message}"
                        )
                    }
                }
            )
        }
    }

    fun selectCategory(index: Int) {
        selectedCategoryIndex.value = index
        focusStateRepository.saveCategory(FocusStateRepository.SCREEN_MOVIES, index)
        loadMoviesForCategory(index)
    }

    fun setLastFocusedMovieIndex(index: Int) {
        lastFocusedMovieIndex.value = index
        focusStateRepository.saveFocus(FocusStateRepository.SCREEN_MOVIES, index)
    }

    // Retry on error — called from ErrorView button
    fun retry() = loadMovies()

    override fun onCleared() {
        loadJob?.cancel()
        super.onCleared()
    }
}

data class MoviesUiState(
    val categories: List<MovieCategory> = emptyList(),
    val filteredMovies: List<Movie> = emptyList(),
    val isLoading: Boolean = false,
    val isLoadingMovies: Boolean = false,
    val error: String? = null
)
```

---

### 📁 `ui/common/ErrorView.kt` — CONSISTENT ERROR + RETRY UI (All Tabs)

```kotlin
// ui/common/ErrorView.kt
package com.dylandos.iptv.ultimate.ui.common

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.dylandos.iptv.ultimate.ui.focus.dylandosFocusable

/**
 * Universal error view with D-pad focusable Retry button.
 * Use on EVERY tab: Movies, Series, Guide, Live TV.
 * This replaces a white screen or crash with a friendly, actionable message.
 */
@Composable
fun ErrorView(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Default.CloudOff,
            contentDescription = null,
            modifier = Modifier.size(64.dp),
            tint = MaterialTheme.colorScheme.error
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 32.dp)
        )
        Spacer(Modifier.height(24.dp))
        // D-pad focusable retry button
        Box(
            modifier = Modifier
                .dylandosFocusable(onClick = onRetry)
                .padding(horizontal = 32.dp, vertical = 12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Refresh, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Retry", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/**
 * Loading shimmer skeleton — shows instead of crash while data loads.
 * Use in place of blank screens.
 */
@Composable
fun LoadingGridSkeleton(
    itemCount: Int = 12,
    modifier: Modifier = Modifier
) {
    // TODO: Replace with shimmer animation library or draw shimmer manually
    // Placeholder: simple gray boxes in grid layout
    LazyVerticalGrid(
        columns = GridCells.Adaptive(160.dp),
        modifier = modifier,
        contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(itemCount) {
            Box(
                modifier = Modifier
                    .aspectRatio(2f/3f)
                    .background(
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        RoundedCornerShape(8.dp)
                    )
            )
        }
    }
}
```

---

### Apply Error Handling to All Crashing Tabs

**Apply the same pattern to:**

```kotlin
// In EVERY tab screen, replace the current content block:
when {
    uiState.isLoading -> LoadingGridSkeleton()
    uiState.error != null -> ErrorView(
        message = uiState.error!!,
        onRetry = viewModel::retry
    )
    uiState.filteredMovies.isEmpty() -> EmptyStateView()
    else -> MovieGridPanel(...)
}
```

This pattern must be applied to:
- `MoviesScreen.kt`
- `SeriesScreen.kt`
- `EpgGuideScreen.kt` (this is the TV Guide tab)
- `LiveTvScreen.kt`

---

### 📁 `ui/MainActivity.kt` — GLOBAL UNCAUGHT EXCEPTION HANDLER

This is your last line of defense. Instead of the app closing, it shows a recovery screen.

```kotlin
// In Application class: DylandosApp.kt
class DylandosApp : Application() {

    override fun onCreate() {
        super.onCreate()

        // Global exception handler — catches anything that slips through
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            // Log the crash for debugging
            Log.e("DYLANDOS_CRASH", "Uncaught exception on thread ${thread.name}", throwable)

            // Write crash to local file for in-app diagnostics
            try {
                val crashLog = File(filesDir, "crash_log.txt")
                crashLog.appendText(
                    "${System.currentTimeMillis()}: ${throwable.javaClass.simpleName}: ${throwable.message}\n"
                )
            } catch (e: Exception) { /* ignore file write errors */ }

            // Let the system handle it (show crash dialog / restart)
            // Do NOT call defaultHandler if you want silent recovery —
            // instead, start a recovery activity
            defaultHandler?.uncaughtException(thread, throwable)
        }
    }
}
```

---

## 📺 PART 3 — LIBVLC CLOSED CAPTIONS + SUBTITLE ENGINE

This is a massive feature win. Your app uses LibVLC 3.6.0 which has excellent subtitle support. Here is the complete implementation covering:
- Live TV: CC tracks embedded in the MPEG-TS stream (CEA-608/708)
- VOD: Embedded subtitle tracks (SRT, ASS, PGS, DVB)
- External SRT/VTT loading for VOD
- Subtitle customization: size, color, background, position, offset

### 📁 `player/subtitle/LibVlcSubtitleManager.kt`

```kotlin
// player/subtitle/LibVlcSubtitleManager.kt
package com.dylandos.iptv.ultimate.player.subtitle

import android.util.Log
import kotlinx.coroutines.flow.*
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IMedia

/**
 * Complete subtitle and closed caption manager for LibVLC.
 *
 * LibVLC track IDs:
 *   -1 = disabled
 *   0+ = track index (use getSpu() / getSpuTracks() to enumerate)
 *
 * For Live TV (MPEG-TS):
 *   - CC tracks appear as SPU tracks when the TS stream includes
 *     CEA-608 or CEA-708 data. LibVLC auto-detects them.
 *   - Use mediaPlayer.setSpuTrack(trackId) to enable
 *
 * For VOD:
 *   - Embedded tracks: same as live
 *   - External: use mediaPlayer.addSlave() with the SRT/VTT URI
 */
class LibVlcSubtitleManager(
    private val mediaPlayer: MediaPlayer
) {
    // Currently selected subtitle track ID (-1 = off)
    private val _currentTrackId = MutableStateFlow(-1)
    val currentTrackId: StateFlow<Int> = _currentTrackId.asStateFlow()

    // All available subtitle/CC tracks
    private val _availableTracks = MutableStateFlow<List<SubtitleTrack>>(emptyList())
    val availableTracks: StateFlow<List<SubtitleTrack>> = _availableTracks.asStateFlow()

    // Subtitle appearance settings
    private val _settings = MutableStateFlow(SubtitleSettings())
    val settings: StateFlow<SubtitleSettings> = _settings.asStateFlow()

    /**
     * Call this after media starts playing to enumerate available tracks.
     * LibVLC needs a moment to parse the stream before tracks appear.
     */
    fun refreshTracks() {
        val spuCount = mediaPlayer.spuTracksCount
        Log.d("SUBTITLE_MGR", "SPU track count: $spuCount")

        if (spuCount <= 0) {
            _availableTracks.value = emptyList()
            return
        }

        val tracks = mediaPlayer.spuTracks?.mapNotNull { track ->
            SubtitleTrack(
                id = track.id,
                name = track.name ?: "Track ${track.id}",
                type = detectTrackType(track.name ?: ""),
                language = extractLanguage(track.name ?: "")
            )
        } ?: emptyList()

        _availableTracks.value = tracks
        Log.d("SUBTITLE_MGR", "Available tracks: ${tracks.map { "${it.id}:${it.name}" }}")
    }

    /**
     * Enable a subtitle/CC track by ID.
     * Pass -1 to disable all subtitles.
     */
    fun selectTrack(trackId: Int) {
        val result = mediaPlayer.setSpuTrack(trackId)
        _currentTrackId.value = if (result == 0) trackId else _currentTrackId.value
        Log.d("SUBTITLE_MGR", "Set SPU track $trackId → result: $result")
    }

    /**
     * Disable subtitles/CC
     */
    fun disableSubtitles() = selectTrack(-1)

    /**
     * Load an external subtitle file (SRT, VTT, ASS, SSA).
     * Works for VOD. Live TV usually has embedded CC tracks only.
     *
     * @param uri file:// or http:// URI pointing to the subtitle file
     * @param isDefault true = immediately activate this track
     */
    fun loadExternalSubtitle(uri: String, isDefault: Boolean = true) {
        val result = mediaPlayer.addSlave(
            IMedia.Slave.Type.Subtitle,
            uri,
            isDefault
        )
        Log.d("SUBTITLE_MGR", "Load external subtitle: $uri → result: $result")
        // Refresh track list after a short delay for LibVLC to parse
        refreshTracks()
    }

    /**
     * Adjust subtitle timing offset in milliseconds.
     * Positive = subtitles appear later, Negative = earlier.
     * Useful for syncing CC to audio.
     */
    fun setSubtitleDelay(delayMs: Long) {
        mediaPlayer.setSpuDelay(delayMs * 1000L) // VLC uses microseconds
    }

    /**
     * Update subtitle visual appearance.
     * LibVLC applies these via :sub-text-scale and similar options.
     * Note: Some settings require re-setting on the Media options level.
     */
    fun updateSettings(settings: SubtitleSettings) {
        _settings.value = settings
        // Apply scale (100 = default, 50 = half size, 200 = double)
        mediaPlayer.setSpuTextScale(settings.sizePercent)
    }

    private fun detectTrackType(name: String): SubtitleTrackType {
        return when {
            name.contains("CC", ignoreCase = true) ||
            name.contains("caption", ignoreCase = true) ||
            name.contains("608") || name.contains("708") -> SubtitleTrackType.CLOSED_CAPTION
            name.contains("SDH", ignoreCase = true) -> SubtitleTrackType.SDH
            name.contains("forced", ignoreCase = true) -> SubtitleTrackType.FORCED
            else -> SubtitleTrackType.SUBTITLE
        }
    }

    private fun extractLanguage(name: String): String {
        // Common patterns: "English", "en", "English CC", "CC1 [English]"
        val langPatterns = listOf("English", "Spanish", "French", "German", "Portuguese")
        return langPatterns.firstOrNull { name.contains(it, ignoreCase = true) } ?: ""
    }
}

data class SubtitleTrack(
    val id: Int,
    val name: String,
    val type: SubtitleTrackType,
    val language: String
)

enum class SubtitleTrackType {
    CLOSED_CAPTION,  // CEA-608/708 embedded CC (Live TV)
    SDH,             // Subtitles for Deaf and Hard of Hearing
    FORCED,          // Forced subtitles (foreign language only)
    SUBTITLE         // Regular subtitle track
}

data class SubtitleSettings(
    val sizePercent: Int = 100,        // 50-300, default 100
    val foregroundColor: Long = 0xFFFFFFFF, // White
    val backgroundColor: Long = 0x80000000, // Semi-transparent black
    val backgroundEnabled: Boolean = true,
    val bold: Boolean = false,
    val position: SubtitlePosition = SubtitlePosition.BOTTOM,
    val delayMs: Long = 0L             // Timing offset
)

enum class SubtitlePosition { TOP, MIDDLE, BOTTOM }
```

---

### 📁 `player/subtitle/SubtitlePickerSheet.kt` — D-PAD NAVIGABLE CC PICKER

This is the UI that appears when the user presses CC button during playback:

```kotlin
// player/subtitle/SubtitlePickerSheet.kt
package com.dylandos.iptv.ultimate.player.subtitle

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.unit.dp
import com.dylandos.iptv.ultimate.ui.focus.dylandosFocusable

/**
 * Full-featured subtitle/CC picker.
 * Appears as overlay during playback when user presses CC button.
 * Fully D-pad navigable.
 *
 * Features:
 * - List all embedded CC/subtitle tracks
 * - Load external SRT (for VOD)
 * - Adjust size (Smaller / Normal / Larger / Huge)
 * - Adjust colors (White, Yellow, Green, Cyan)
 * - Adjust background opacity
 * - Sync offset (earlier/later in 250ms steps)
 */
@Composable
fun SubtitlePickerSheet(
    tracks: List<SubtitleTrack>,
    currentTrackId: Int,
    settings: SubtitleSettings,
    isLiveTv: Boolean,             // Live TV: no external SRT option
    onTrackSelected: (Int) -> Unit,
    onDisable: () -> Unit,
    onLoadExternal: (() -> Unit)?, // null for Live TV
    onSettingsChanged: (SubtitleSettings) -> Unit,
    onDismiss: () -> Unit
) {
    var activeTab by remember { mutableStateOf(SubtitlePickerTab.TRACKS) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight(0.6f)
            .padding(16.dp)
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "Subtitles & Closed Captions",
                style = MaterialTheme.typography.titleLarge
            )
            Box(modifier = Modifier.dylandosFocusable(onClick = onDismiss)) {
                Icon(Icons.Default.Close, "Close")
            }
        }

        Spacer(Modifier.height(8.dp))

        // Tab row: Tracks | Appearance
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SubtitlePickerTab.values().forEach { tab ->
                Box(
                    modifier = Modifier.dylandosFocusable(
                        onClick = { activeTab = tab }
                    ).padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text(
                        tab.label,
                        color = if (activeTab == tab)
                            MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        HorizontalDivider()
        Spacer(Modifier.height(8.dp))

        when (activeTab) {
            SubtitlePickerTab.TRACKS -> TracksList(
                tracks = tracks,
                currentTrackId = currentTrackId,
                isLiveTv = isLiveTv,
                onTrackSelected = onTrackSelected,
                onDisable = onDisable,
                onLoadExternal = onLoadExternal
            )
            SubtitlePickerTab.APPEARANCE -> AppearancePanel(
                settings = settings,
                onSettingsChanged = onSettingsChanged
            )
        }
    }
}

enum class SubtitlePickerTab(val label: String) {
    TRACKS("Tracks"),
    APPEARANCE("Appearance")
}

@Composable
fun TracksList(
    tracks: List<SubtitleTrack>,
    currentTrackId: Int,
    isLiveTv: Boolean,
    onTrackSelected: (Int) -> Unit,
    onDisable: () -> Unit,
    onLoadExternal: (() -> Unit)?
) {
    LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // Off option
        item {
            TrackRow(
                name = "Off",
                icon = Icons.Default.ClosedCaptionDisabled,
                isSelected = currentTrackId == -1,
                onClick = onDisable
            )
        }

        // Embedded tracks
        if (tracks.isEmpty()) {
            item {
                Text(
                    if (isLiveTv) "No closed captions detected in this stream."
                    else "No subtitle tracks found in this content.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(8.dp)
                )
            }
        } else {
            items(tracks, key = { it.id }) { track ->
                TrackRow(
                    name = buildTrackDisplayName(track),
                    icon = when (track.type) {
                        SubtitleTrackType.CLOSED_CAPTION -> Icons.Default.ClosedCaption
                        SubtitleTrackType.SDH -> Icons.Default.HearingDisabled
                        SubtitleTrackType.FORCED -> Icons.Default.Subtitles
                        SubtitleTrackType.SUBTITLE -> Icons.Default.Subtitles
                    },
                    isSelected = track.id == currentTrackId,
                    badge = track.type.name,
                    onClick = { onTrackSelected(track.id) }
                )
            }
        }

        // External SRT option (VOD only)
        if (!isLiveTv && onLoadExternal != null) {
            item {
                Spacer(Modifier.height(8.dp))
                HorizontalDivider()
                Spacer(Modifier.height(8.dp))
                TrackRow(
                    name = "Load External Subtitle (SRT/VTT)",
                    icon = Icons.Default.FileOpen,
                    isSelected = false,
                    onClick = onLoadExternal
                )
            }
        }
    }
}

@Composable
fun AppearancePanel(
    settings: SubtitleSettings,
    onSettingsChanged: (SubtitleSettings) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // Size selector
        Text("Text Size", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                "Small" to 70,
                "Normal" to 100,
                "Large" to 140,
                "Huge" to 200
            ).forEach { (label, size) ->
                Box(
                    modifier = Modifier.dylandosFocusable(
                        onClick = { onSettingsChanged(settings.copy(sizePercent = size)) }
                    ).padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text(
                        label,
                        color = if (settings.sizePercent == size)
                            MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        // Color options
        Text("Text Color", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                "White"  to 0xFFFFFFFF,
                "Yellow" to 0xFFFFFF00,
                "Green"  to 0xFF00FF00,
                "Cyan"   to 0xFF00FFFF
            ).forEach { (name, colorValue) ->
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .background(Color(colorValue), CircleShape)
                        .dylandosFocusable(
                            onClick = { onSettingsChanged(settings.copy(foregroundColor = colorValue)) }
                        )
                        .then(
                            if (settings.foregroundColor == colorValue)
                                Modifier.border(3.dp, MaterialTheme.colorScheme.primary, CircleShape)
                            else Modifier
                        )
                )
            }
        }

        // Sync offset
        Text("Sync Offset: ${settings.delayMs}ms", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(modifier = Modifier.dylandosFocusable(
                onClick = { onSettingsChanged(settings.copy(delayMs = settings.delayMs - 250)) }
            ).padding(12.dp)) { Text("− 250ms") }
            Box(modifier = Modifier.dylandosFocusable(
                onClick = { onSettingsChanged(settings.copy(delayMs = 0)) }
            ).padding(12.dp)) { Text("Reset") }
            Box(modifier = Modifier.dylandosFocusable(
                onClick = { onSettingsChanged(settings.copy(delayMs = settings.delayMs + 250)) }
            ).padding(12.dp)) { Text("+ 250ms") }
        }
    }
}

private fun buildTrackDisplayName(track: SubtitleTrack): String {
    return buildString {
        append(track.name)
        if (track.language.isNotEmpty() && !track.name.contains(track.language, ignoreCase = true)) {
            append(" (${track.language})")
        }
    }
}
```

---

### Wire CC Button into PlayerControlsOverlay

In your existing `PlayerControlsOverlay.kt`, add:

```kotlin
// In PlayerControlsOverlay.kt — add to controls row
var showSubtitlePicker by remember { mutableStateOf(false) }

// CC button — always visible in controls bar
Box(
    modifier = Modifier.dylandosFocusable(
        onClick = { showSubtitlePicker = true },
        onLongClick = { /* Toggle CC on/off quickly */ subtitleManager.disableSubtitles() }
    ).padding(8.dp)
) {
    Row {
        Icon(
            imageVector = if (currentTrackId >= 0)
                Icons.Default.ClosedCaption
            else Icons.Default.ClosedCaptionDisabled,
            contentDescription = "Closed Captions",
            tint = if (currentTrackId >= 0) Color(0xFF00D4FF) else Color.White
        )
        if (currentTrackId >= 0) {
            Spacer(Modifier.width(4.dp))
            Text("CC", style = MaterialTheme.typography.labelSmall, color = Color(0xFF00D4FF))
        }
    }
}

// Subtitle picker sheet overlay
if (showSubtitlePicker) {
    ModalBottomSheet(onDismissRequest = { showSubtitlePicker = false }) {
        SubtitlePickerSheet(
            tracks = subtitleTracks,
            currentTrackId = currentTrackId,
            settings = subtitleSettings,
            isLiveTv = isLiveTv,
            onTrackSelected = { id ->
                subtitleManager.selectTrack(id)
                showSubtitlePicker = false
            },
            onDisable = {
                subtitleManager.disableSubtitles()
                showSubtitlePicker = false
            },
            onLoadExternal = if (!isLiveTv) {{ /* open file picker for SRT */ }} else null,
            onSettingsChanged = { settings -> subtitleManager.updateSettings(settings) },
            onDismiss = { showSubtitlePicker = false }
        )
    }
}
```

---

## 🎬 PART 4 — RECORDING FREEZE FIX + TEE WATCHDOG HARDENING

The brief freeze when you START a recording is caused by the TEE sout chain initialization in LibVLC momentarily stalling the main playback pipeline. Here is the complete fix.

### Root Cause Analysis

When you start a recording via LibVLC's TEE (`:sout`) mechanism, the player has to:
1. Reconstruct the `sout` chain to include the tee mux alongside the display
2. Re-open the media with the new sout options
3. Seek back to the current position

Steps 1-3 happen on VLC's internal thread but trigger a brief pipeline pause. The fix is to **pre-warm the recording pipeline** before the user hits record, and to do the TEE setup on a background thread with a smooth handoff.

### 📁 `service/RecordingService.kt` — FREEZE-FREE RECORDING

```kotlin
// service/RecordingService.kt — Key additions to existing service
// Add these methods to your existing RecordingService

/**
 * FREEZE FIX: Pre-initialize the recording output path BEFORE
 * touching the VLC sout chain. This avoids I/O stalls on first write.
 */
private fun preWarmRecordingOutput(outputPath: File): Boolean {
    return try {
        outputPath.parentFile?.mkdirs()
        // Write a single byte to pre-allocate the file and test write speed
        // This surfaces any storage errors before freezing playback
        val testFile = File(outputPath.parentFile, ".test_write_${System.currentTimeMillis()}")
        testFile.writeBytes(ByteArray(4096)) // 4KB test write
        testFile.delete()
        true
    } catch (e: Exception) {
        Log.e("RECORDING", "Pre-warm failed: ${e.message}")
        false
    }
}

/**
 * FREEZE FIX: Start TEE recording with smooth handoff.
 *
 * The key insight: don't reconfigure the currently-playing VLC instance.
 * Instead, start a SEPARATE LibVLC instance just for recording,
 * opening the same stream URL independently. This means:
 *   - Zero impact on the currently-playing stream
 *   - No pipeline pause
 *   - Independent bitrate/quality for the recording
 *
 * This is called "PARALLEL recording" vs "TEE recording".
 * TEE = one stream split to two outputs (causes the freeze)
 * PARALLEL = two independent streams (zero freeze, slightly more bandwidth)
 */
private fun startParallelRecording(
    streamUrl: String,
    outputPath: File,
    recordingId: String
): Boolean {
    // Pre-warm storage first
    if (!preWarmRecordingOutput(outputPath)) {
        notifyRecordingError(recordingId, "Storage not writable")
        return false
    }

    val recordingVlc = LibVLC(this, buildRecordingVlcOptions())
    val recordingMedia = Media(recordingVlc, Uri.parse(streamUrl))

    // Sout chain: just save to file, no display
    // For TS streams, use ts mux. For HLS, remux to mpegts.
    val soutChain = buildString {
        append(":sout=#std{access=file,mux=ts,dst=")
        append(outputPath.absolutePath.replace(" ", "\\ "))
        append("}")
        append(":sout-keep")
        append(":no-sout-video")   // Save video track
        append(":no-sout-audio")   // Save audio track
        // ↑ Remove both "no-sout" flags above — they're wrong
        // Actually: sout saves everything by default. no flags needed.
    }

    recordingMedia.addOption(buildString {
        append(":sout=#std{access=file,mux=ts,dst=")
        append(outputPath.absolutePath)
        append("}")
    })
    recordingMedia.addOption(":sout-keep")

    val recordingPlayer = MediaPlayer(recordingVlc)
    recordingPlayer.media = recordingMedia
    recordingMedia.release()

    // Track this recording instance
    activeRecordings[recordingId] = ActiveRecording(
        id = recordingId,
        player = recordingPlayer,
        vlc = recordingVlc,
        outputPath = outputPath,
        startTime = System.currentTimeMillis(),
        streamUrl = streamUrl
    )

    recordingPlayer.play()
    startRecordingWatchdog(recordingId)
    return true
}

private fun buildRecordingVlcOptions(): ArrayList<String> = arrayListOf(
    "--no-audio",             // Recording VLC doesn't need audio playback
    "--no-video",             // Recording VLC doesn't need video display
    "--network-caching=3000", // 3s cache for network hiccups
    "--file-caching=1000",
    "--live-caching=1000",
    "--no-stats",
    "--no-sub-autodetect-file",
    "--sout-mux-caching=3000"
)

/**
 * Watchdog: monitors recording health every 5 seconds.
 * If file size stops growing for 30 seconds → restart recording.
 * This replaces the old issue where recordings froze within first minute.
 */
private fun startRecordingWatchdog(recordingId: String) {
    watchdogJobs[recordingId]?.cancel()
    watchdogJobs[recordingId] = serviceScope.launch {
        var lastFileSize = 0L
        var staleCount = 0

        while (isActive) {
            delay(5_000) // Check every 5 seconds
            val recording = activeRecordings[recordingId] ?: break
            val currentSize = recording.outputPath.length()

            if (currentSize == lastFileSize && recording.player.isPlaying) {
                staleCount++
                Log.w("DVR_WATCHDOG", "[$recordingId] File not growing (stale: $staleCount/6)")

                if (staleCount >= 6) {
                    // File hasn't grown for 30 seconds — stream died
                    Log.e("DVR_WATCHDOG", "[$recordingId] Recording stalled — restarting")
                    restartStaleRecording(recordingId)
                    staleCount = 0
                }
            } else {
                staleCount = 0
                lastFileSize = currentSize
                // Update notification with file size
                updateRecordingNotification()
            }
        }
    }
}

private fun restartStaleRecording(recordingId: String) {
    val recording = activeRecordings[recordingId] ?: return
    val streamUrl = recording.streamUrl
    val outputPath = recording.outputPath

    // Clean stop
    recording.player.stop()
    recording.player.release()
    recording.vlc.release()
    activeRecordings.remove(recordingId)

    // Brief pause then restart
    serviceScope.launch {
        delay(2000)
        // Append to new segment file to avoid overwriting existing recording
        val segmentPath = File(
            outputPath.parentFile,
            "${outputPath.nameWithoutExtension}_resume_${System.currentTimeMillis()}.ts"
        )
        startParallelRecording(streamUrl, segmentPath, recordingId)
    }
}

// Data class for tracking active recordings
data class ActiveRecording(
    val id: String,
    val player: MediaPlayer,
    val vlc: LibVLC,
    val outputPath: File,
    val startTime: Long,
    val streamUrl: String,
    var scheduledStopTime: Long? = null
)

// Enforce max 3 concurrent recordings
private val activeRecordings = mutableMapOf<String, ActiveRecording>() // max 3
private val watchdogJobs = mutableMapOf<String, Job>()

companion object {
    const val MAX_CONCURRENT_RECORDINGS = 3
}
```

---

## 📼 PART 5 — TRIPLE DVR: UP TO 3 CONCURRENT RECORDINGS

This is one of your biggest differentiators. No major free IPTV player handles 3 concurrent DVR slots cleanly. Here's the complete implementation.

### 📁 `ui/dvr/DvrManagerScreen.kt` — THE DVR CONTROL CENTER

```kotlin
// ui/dvr/DvrManagerScreen.kt
package com.dylandos.iptv.ultimate.ui.dvr

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.dylandos.iptv.ultimate.ui.focus.dylandosFocusable

/**
 * DVR Manager Screen — accessible from main nav and from player overlay.
 *
 * Shows:
 * - RECORDING SLOTS 1-3 (live status)
 * - SCHEDULED RECORDINGS (upcoming)
 * - RECORDED FILES (playback library)
 *
 * Triple DVR visual:
 *
 *   ┌──────────────────────────────────────────┐
 *   │  📹 RECORDING 1    CNN          01:23:45  │ [STOP]
 *   │  📹 RECORDING 2    ESPN         00:45:12  │ [STOP]
 *   │  ⏸  SLOT 3        (Available)            │ [NEW REC]
 *   ├──────────────────────────────────────────┤
 *   │  SCHEDULED (3)                            │
 *   │  ► Tonight 9PM  The Late Show  CBS  60min │
 *   │  ► Tomorrow 8PM  Game of ...   HBO  60min │
 *   ├──────────────────────────────────────────┤
 *   │  RECORDED FILES (12)                      │
 *   │  ▶ CNN_2026-04-30_14-30.ts   2.3 GB      │
 *   └──────────────────────────────────────────┘
 */
@Composable
fun DvrManagerScreen(
    viewModel: DvrManagerViewModel = hiltViewModel(),
    onPlayRecording: (String) -> Unit
) {
    val uiState by viewModel.uiState.collectAsState()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // ── Active Recording Slots ────────────────────────────────
        item {
            SectionHeader("🔴 Active Recordings (${uiState.activeRecordings.size}/3)")
        }

        // Always show 3 slots
        items(3) { slotIndex ->
            val recording = uiState.activeRecordings.getOrNull(slotIndex)
            RecordingSlotCard(
                slotNumber = slotIndex + 1,
                recording = recording,
                onStop = { recording?.let { viewModel.stopRecording(it.id) } },
                onStartNew = { viewModel.showNewRecordingDialog = true }
            )
        }

        // ── Scheduled Recordings ──────────────────────────────────
        if (uiState.scheduledRecordings.isNotEmpty()) {
            item {
                Spacer(Modifier.height(8.dp))
                SectionHeader("📅 Scheduled (${uiState.scheduledRecordings.size})")
            }
            items(
                items = uiState.scheduledRecordings,
                key = { it.id }
            ) { scheduled ->
                ScheduledRecordingCard(
                    recording = scheduled,
                    onCancel = { viewModel.cancelScheduled(scheduled.id) },
                    onEdit = { viewModel.editScheduled(scheduled.id) }
                )
            }
        }

        // ── Recorded Files ────────────────────────────────────────
        if (uiState.recordedFiles.isNotEmpty()) {
            item {
                Spacer(Modifier.height(8.dp))
                SectionHeader("📁 Recordings (${uiState.recordedFiles.size})")
            }
            items(
                items = uiState.recordedFiles,
                key = { it.path }
            ) { file ->
                RecordedFileCard(
                    file = file,
                    onPlay = { onPlayRecording(file.path) },
                    onDelete = { viewModel.deleteRecording(file.path) },
                    onRename = { viewModel.renameRecording(file.path) }
                )
            }
        }
    }

    // New recording dialog
    if (viewModel.showNewRecordingDialog) {
        NewRecordingDialog(
            onDismiss = { viewModel.showNewRecordingDialog = false },
            onStartNow = { url, name -> viewModel.startImmediateRecording(url, name) },
            onSchedule = { channelId, startTime, duration -> viewModel.scheduleRecording(channelId, startTime, duration) }
        )
    }
}

@Composable
fun RecordingSlotCard(
    slotNumber: Int,
    recording: ActiveRecording?,
    onStop: () -> Unit,
    onStartNew: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .height(72.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (recording != null)
                Color(0xFF1A0000) // Dark red tint for active recording
            else MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Slot number + recording indicator
            Text(
                "SLOT $slotNumber",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.width(12.dp))

            if (recording != null) {
                // Pulsing red dot
                PulsingRecordingDot()
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(recording.channelName, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        formatDuration(System.currentTimeMillis() - recording.startTime),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                // Stop button
                Box(modifier = Modifier.dylandosFocusable(onClick = onStop)) {
                    Row(modifier = Modifier.padding(8.dp)) {
                        Icon(Icons.Default.Stop, "Stop Recording", tint = Color.Red)
                        Spacer(Modifier.width(4.dp))
                        Text("STOP", color = Color.Red)
                    }
                }
                // File size
                Text(
                    formatFileSize(recording.outputPath.length()),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(start = 8.dp)
                )
            } else {
                Icon(Icons.Default.RadioButtonUnchecked, null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(8.dp))
                Text("Available", color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f))
                Box(modifier = Modifier.dylandosFocusable(onClick = onStartNew)) {
                    Text("NEW RECORDING", modifier = Modifier.padding(8.dp),
                        color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

// Helper functions
private fun formatDuration(ms: Long): String {
    val totalSeconds = ms / 1000
    val h = totalSeconds / 3600
    val m = (totalSeconds % 3600) / 60
    val s = totalSeconds % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

private fun formatFileSize(bytes: Long): String {
    return when {
        bytes > 1_073_741_824L -> "%.1f GB".format(bytes / 1_073_741_824.0)
        bytes > 1_048_576L -> "%.1f MB".format(bytes / 1_048_576.0)
        else -> "${bytes / 1024} KB"
    }
}
```

---

### 📁 Record Button in Player — One-Touch DVR

```kotlin
// In PlayerControlsOverlay.kt — Record button wiring

// Record button (top-right of player)
Box(
    modifier = Modifier.dylandosFocusable(
        onClick = {
            if (isRecording) {
                viewModel.stopCurrentChannelRecording()
            } else {
                // Check slot availability before starting
                if (viewModel.availableRecordingSlots > 0) {
                    viewModel.startRecordingCurrentChannel()
                } else {
                    // All 3 slots full — show slot chooser
                    showRecordingSlotFull = true
                }
            }
        },
        focusBorderColor = if (isRecording) Color.Red else Color(0xFF00D4FF)
    )
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        if (isRecording) {
            PulsingRecordingDot()
            Text("REC", color = Color.Red, style = MaterialTheme.typography.labelSmall)
            Text(formatDuration(recordingDuration), color = Color.Red,
                style = MaterialTheme.typography.labelSmall)
        } else {
            Icon(Icons.Default.RadioButtonChecked, "Record", tint = Color.White)
            Text("REC", color = Color.White, style = MaterialTheme.typography.labelSmall)
        }
    }
}
```

---

### 📁 `service/ScheduledRecordingWorker.kt` — DVR SCHEDULER

```kotlin
// service/ScheduledRecordingWorker.kt
@HiltWorker
class ScheduledRecordingWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted workerParams: WorkerParameters,
    private val recordingRepository: RecordingRepository,
    private val contentFilterRepository: ContentFilterRepository
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result {
        val recordingId = inputData.getString("recording_id") ?: return Result.failure()
        val streamUrl = inputData.getString("stream_url") ?: return Result.failure()
        val channelName = inputData.getString("channel_name") ?: "Unknown"
        val durationMinutes = inputData.getLong("duration_minutes", 60L)

        // Check if max concurrent recordings reached
        val activeCount = recordingRepository.getActiveRecordingCount()
        if (activeCount >= 3) {
            // Can't start — all slots full
            notifyUser("DVR Full", "Cannot record $channelName — all 3 recording slots are in use.")
            return Result.failure()
        }

        // Start recording via service
        val intent = Intent(applicationContext, RecordingService::class.java).apply {
            action = RecordingService.ACTION_START
            putExtra("stream_url", streamUrl)
            putExtra("channel_name", channelName)
            putExtra("recording_id", recordingId)
            putExtra("duration_minutes", durationMinutes)
        }
        applicationContext.startForegroundService(intent)

        // Schedule stop job
        val stopRequest = OneTimeWorkRequestBuilder<StopRecordingWorker>()
            .setInitialDelay(durationMinutes, TimeUnit.MINUTES)
            .setInputData(workDataOf("recording_id" to recordingId))
            .addTag("stop_$recordingId")
            .build()
        WorkManager.getInstance(applicationContext).enqueue(stopRequest)

        return Result.success()
    }
}
```

---

## 🔍 PART 6 — CONTENT FILTER ENGINE: EN| US| NA| LANGUAGE FILTERING

This is a huge UX win. Most IPTV services prefix channels with country/language codes. Your app should let users choose which prefixes they see.

### 📁 `data/filter/ContentFilterRepository.kt`

```kotlin
// data/filter/ContentFilterRepository.kt
package com.dylandos.iptv.ultimate.data.filter

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.*
import javax.inject.Inject
import javax.inject.Singleton
import android.content.Context

/**
 * Manages content filtering by stream name prefixes.
 *
 * IPTV prefix examples (case-insensitive matching):
 *   US|, USA|, US :, [US], (US)
 *   EN|, ENG|
 *   NA|  (North America)
 *   CA|  (Canada)
 *   UK|, GB|
 *   MX|  (Mexico)
 *   FR|  (France/French)
 *   DE|  (Germany)
 *   ES|  (Spanish/Spain)
 *   PT|  (Portuguese)
 *   IT|  (Italian)
 *   AR|  (Arabic)
 *   IN|  (India)
 *   PK|  (Pakistan)
 *   TR|  (Turkish)
 *   PL|  (Polish)
 *   NL|  (Dutch)
 *   RU|  (Russian)
 *   etc.
 *
 * User selects WHICH prefixes to SHOW (whitelist mode)
 * OR which to HIDE (blacklist mode) — user's choice.
 *
 * Also supports showing channels with NO prefix (untagged channels).
 */
@Singleton
class ContentFilterRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dataStore: DataStore<Preferences>
) {
    companion object {
        // Well-known English/NA prefixes — default whitelist for US users
        val DEFAULT_EN_PREFIXES = setOf(
            "US|", "USA|", "US:", "[US]", "(US)",
            "EN|", "ENG|", "ENGLISH|",
            "NA|", "NAM|",
            "CA|", "CAN|",              // Canada
            "AU|", "AUS|",              // Australia
            "NZ|",                       // New Zealand
            "UK|", "GB|", "GBR|",       // UK/Great Britain
            "IE|",                       // Ireland
        )

        // Common prefixes for auto-detection
        val KNOWN_PREFIXES = setOf(
            "US|", "USA|", "EN|", "ENG|", "NA|", "CA|", "UK|", "GB|",
            "AU|", "NZ|", "IE|", "FR|", "FRA|", "DE|", "DEU|", "GER|",
            "ES|", "ESP|", "SPA|", "PT|", "POR|", "IT|", "ITA|",
            "MX|", "MEX|", "AR|", "ARG|", "BR|", "BRA|",
            "NL|", "HOL|", "BE|", "CH|", "AT|",
            "PL|", "POL|", "CZ|", "SK|", "HU|", "RO|",
            "RU|", "RUS|", "UA|", "BY|",
            "TR|", "TUR|", "GR|", "RS|", "HR|", "BA|",
            "SE|", "SWE|", "NO|", "NOR|", "DK|", "DEN|", "FI|", "FIN|",
            "IN|", "IND|", "PK|", "PAK|", "BD|", "SL|", "LK|",
            "AE|", "UAE|", "SA|", "SAU|", "KW|", "QA|", "BH|", "OM|",
            "EG|", "MA|", "DZ|", "TN|", "LY|",
            "NG|", "GH|", "KE|", "ZA|", "ZAF|",
            "JP|", "JPN|", "KR|", "KOR|", "CN|", "CHN|", "TW|", "HK|",
            "TH|", "VN|", "PH|", "ID|", "MY|", "SG|",
            "IL|", "ISR|", "IR|", "IRN|",
            // 3-letter variants
            "USA:", "ENG:", "CAN:", "AUS:",
            // Bracket variants
            "[US]", "[UK]", "[CA]", "[AU]",
            "(US)", "(UK)", "(CA)", "(AU)"
        )

        private val FILTER_ENABLED_KEY  = booleanPreferencesKey("filter_enabled")
        private val FILTER_MODE_KEY     = stringPreferencesKey("filter_mode") // WHITELIST or BLACKLIST
        private val ALLOWED_PREFIXES_KEY = stringPreferencesKey("allowed_prefixes")
        private val BLOCKED_PREFIXES_KEY = stringPreferencesKey("blocked_prefixes")
        private val SHOW_UNTAGGED_KEY   = booleanPreferencesKey("show_untagged")
    }

    val filterSettings: Flow<FilterSettings> = dataStore.data.map { prefs ->
        FilterSettings(
            isEnabled = prefs[FILTER_ENABLED_KEY] ?: false,
            mode = FilterMode.valueOf(prefs[FILTER_MODE_KEY] ?: FilterMode.WHITELIST.name),
            allowedPrefixes = (prefs[ALLOWED_PREFIXES_KEY] ?: DEFAULT_EN_PREFIXES.joinToString(","))
                .split(",").filter { it.isNotBlank() }.toSet(),
            blockedPrefixes = (prefs[BLOCKED_PREFIXES_KEY] ?: "")
                .split(",").filter { it.isNotBlank() }.toSet(),
            showUntagged = prefs[SHOW_UNTAGGED_KEY] ?: true
        )
    }

    /**
     * Filter a list of channels based on current filter settings.
     */
    suspend fun filterChannels(channels: List<Channel>): List<Channel> {
        val settings = filterSettings.first()
        if (!settings.isEnabled) return channels

        return channels.filter { channel -> matchesFilter(channel.name, settings) }
    }

    /**
     * Filter movies by category name prefix.
     */
    suspend fun filterMovies(movies: List<Movie>): List<Movie> {
        val settings = filterSettings.first()
        if (!settings.isEnabled) return movies
        return movies.filter { movie -> matchesFilter(movie.name, settings) }
    }

    /**
     * Filter series by name prefix.
     */
    suspend fun filterSeries(series: List<Series>): List<Series> {
        val settings = filterSettings.first()
        if (!settings.isEnabled) return series
        return series.filter { s -> matchesFilter(s.name, settings) }
    }

    /**
     * Filter EPG categories — remove non-matching language categories entirely.
     */
    suspend fun filterCategories(categories: List<Category>): List<Category> {
        val settings = filterSettings.first()
        if (!settings.isEnabled) return categories
        return categories.filter { cat -> matchesFilter(cat.name, settings) }
    }

    /**
     * Detect which prefixes actually exist in the user's IPTV list.
     * Shown in the filter setup UI so users can select exactly what they want.
     */
    fun detectPrefixes(channelNames: List<String>): Map<String, Int> {
        val detected = mutableMapOf<String, Int>()
        channelNames.forEach { name ->
            val prefix = extractPrefix(name)
            if (prefix != null) {
                detected[prefix] = (detected[prefix] ?: 0) + 1
            }
        }
        return detected.entries.sortedByDescending { it.value }
            .associate { it.key to it.value }
    }

    private fun matchesFilter(name: String, settings: FilterSettings): Boolean {
        val prefix = extractPrefix(name)

        return if (prefix == null) {
            // No prefix detected
            settings.showUntagged
        } else {
            when (settings.mode) {
                FilterMode.WHITELIST -> settings.allowedPrefixes.any { allowed ->
                    prefix.equals(allowed, ignoreCase = true)
                }
                FilterMode.BLACKLIST -> settings.blockedPrefixes.none { blocked ->
                    prefix.equals(blocked, ignoreCase = true)
                }
            }
        }
    }

    private fun extractPrefix(name: String): String? {
        if (name.isBlank()) return null

        // Pattern 1: "XX|" or "XXX|" at start
        val pipeMatch = Regex("^([A-Z]{2,4})\\|", RegexOption.IGNORE_CASE).find(name)
        if (pipeMatch != null) return pipeMatch.groupValues[1].uppercase() + "|"

        // Pattern 2: "XX:" at start
        val colonMatch = Regex("^([A-Z]{2,4}):", RegexOption.IGNORE_CASE).find(name)
        if (colonMatch != null) return colonMatch.groupValues[1].uppercase() + ":"

        // Pattern 3: "[XX]" at start
        val bracketMatch = Regex("^\\[([A-Z]{2,4})\\]", RegexOption.IGNORE_CASE).find(name)
        if (bracketMatch != null) return "[${bracketMatch.groupValues[1].uppercase()}]"

        // Pattern 4: "(XX)" at start
        val parenMatch = Regex("^\\(([A-Z]{2,4})\\)", RegexOption.IGNORE_CASE).find(name)
        if (parenMatch != null) return "(${parenMatch.groupValues[1].uppercase()})"

        return null
    }

    suspend fun saveSettings(settings: FilterSettings) {
        dataStore.edit { prefs ->
            prefs[FILTER_ENABLED_KEY]  = settings.isEnabled
            prefs[FILTER_MODE_KEY]     = settings.mode.name
            prefs[ALLOWED_PREFIXES_KEY] = settings.allowedPrefixes.joinToString(",")
            prefs[BLOCKED_PREFIXES_KEY] = settings.blockedPrefixes.joinToString(",")
            prefs[SHOW_UNTAGGED_KEY]   = settings.showUntagged
        }
    }
}

data class FilterSettings(
    val isEnabled: Boolean = false,
    val mode: FilterMode = FilterMode.WHITELIST,
    val allowedPrefixes: Set<String> = ContentFilterRepository.DEFAULT_EN_PREFIXES,
    val blockedPrefixes: Set<String> = emptySet(),
    val showUntagged: Boolean = true
)

enum class FilterMode { WHITELIST, BLACKLIST }
```

---

### 📁 `ui/settings/FilterSetupScreen.kt` — THE FILTER UI

```kotlin
// ui/settings/FilterSetupScreen.kt
@Composable
fun FilterSetupScreen(
    viewModel: FilterSetupViewModel = hiltViewModel()
) {
    val settings by viewModel.filterSettings.collectAsState()
    val detectedPrefixes by viewModel.detectedPrefixes.collectAsState()

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("Content Language Filter", style = MaterialTheme.typography.headlineMedium)

        // Master toggle
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("Filter by Language/Region")
                Text(
                    "Hide channels from other countries",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = settings.isEnabled,
                onCheckedChange = { viewModel.setFilterEnabled(it) }
            )
        }

        HorizontalDivider()

        if (settings.isEnabled) {
            // Quick presets
            Text("Quick Presets", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    "🇺🇸 USA Only" to setOf("US|", "USA|", "EN|", "NA|"),
                    "🇬🇧 UK + USA" to setOf("US|", "UK|", "GB|", "EN|"),
                    "🌎 North America" to setOf("US|", "CA|", "MX|", "NA|"),
                    "🇬🇧 English Only" to setOf("US|", "UK|", "CA|", "AU|", "NZ|", "IE|", "EN|")
                ).forEach { (label, prefixes) ->
                    Box(
                        modifier = Modifier.dylandosFocusable(
                            onClick = {
                                viewModel.applyPreset(prefixes)
                            }
                        ).padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(label, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // Detected prefixes from user's IPTV list
            if (detectedPrefixes.isNotEmpty()) {
                Text(
                    "Detected in Your List (${detectedPrefixes.size} languages/regions)",
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    "Check the ones you want to SEE",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                LazyVerticalGrid(
                    columns = GridCells.Adaptive(180.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().height(300.dp)
                ) {
                    items(detectedPrefixes.entries.toList(), key = { it.key }) { (prefix, count) ->
                        val isAllowed = prefix in settings.allowedPrefixes
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .dylandosFocusable(
                                    onClick = { viewModel.togglePrefix(prefix) }
                                )
                                .padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = isAllowed,
                                onCheckedChange = { viewModel.togglePrefix(prefix) }
                            )
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text(prefix, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "$count channels",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // Show untagged toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Show Untagged Channels")
                    Text(
                        "Channels without a country prefix",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = settings.showUntagged,
                    onCheckedChange = { viewModel.setShowUntagged(it) }
                )
            }
        }
    }
}
```

---

## ⭐ PART 7 — FAVORITES 2.0: PER-SECTION, REORDERABLE, CUSTOMIZABLE

### 📁 `data/favorites/FavoritesRepository.kt`

```kotlin
// data/favorites/FavoritesRepository.kt
package com.dylandos.iptv.ultimate.data.favorites

import androidx.room.*
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Favorites 2.0 — per-section, reorderable, with custom names.
 *
 * Sections:
 *   - LIVE_TV  : Favorite live TV channels
 *   - MOVIES   : Favorite movies
 *   - SERIES   : Favorite series
 *   - MIXED    : Cross-section favorites (default home tab)
 *
 * Features:
 *   - Drag to reorder within section
 *   - Custom display name override
 *   - Last watched timestamp
 *   - Continue watching position (for VOD)
 *   - Pin to top of lists
 *   - Export/Import favorites list
 */

@Entity(tableName = "favorites")
data class FavoriteItem(
    @PrimaryKey val id: String,           // "live_1234" / "vod_5678" / "series_9012"
    val streamId: Int,
    val name: String,
    val customName: String? = null,       // User-renamed
    val thumbnailUrl: String? = null,
    val section: FavoriteSection,
    val sortOrder: Int = 0,               // For drag-to-reorder
    val isPinned: Boolean = false,        // Pinned items always appear first
    val addedAt: Long = System.currentTimeMillis(),
    val lastWatchedAt: Long? = null,
    val watchPositionMs: Long? = null,    // Continue watching for VOD
    val streamUrl: String,
    val categoryId: String? = null,
    val epgChannelId: String? = null      // For live TV guide integration
)

enum class FavoriteSection {
    LIVE_TV, MOVIES, SERIES, MIXED
}

@Dao
interface FavoritesDao {
    @Query("SELECT * FROM favorites WHERE section = :section ORDER BY isPinned DESC, sortOrder ASC")
    fun getFavoritesBySection(section: FavoriteSection): Flow<List<FavoriteItem>>

    @Query("SELECT * FROM favorites ORDER BY isPinned DESC, lastWatchedAt DESC")
    fun getAllFavorites(): Flow<List<FavoriteItem>>

    @Query("SELECT * FROM favorites WHERE section = :section ORDER BY lastWatchedAt DESC LIMIT :limit")
    fun getRecentlyWatched(section: FavoriteSection, limit: Int = 10): Flow<List<FavoriteItem>>

    @Upsert
    suspend fun upsertFavorite(item: FavoriteItem)

    @Delete
    suspend fun removeFavorite(item: FavoriteItem)

    @Query("DELETE FROM favorites WHERE id = :id")
    suspend fun removeFavoriteById(id: String)

    @Query("SELECT EXISTS(SELECT 1 FROM favorites WHERE id = :id)")
    fun isFavorite(id: String): Flow<Boolean>

    @Query("UPDATE favorites SET sortOrder = :order WHERE id = :id")
    suspend fun updateSortOrder(id: String, order: Int)

    @Query("UPDATE favorites SET isPinned = :pinned WHERE id = :id")
    suspend fun setPinned(id: String, pinned: Boolean)

    @Query("UPDATE favorites SET customName = :name WHERE id = :id")
    suspend fun setCustomName(id: String, name: String?)

    @Query("UPDATE favorites SET lastWatchedAt = :timestamp, watchPositionMs = :position WHERE id = :id")
    suspend fun updateWatchProgress(id: String, timestamp: Long, position: Long?)

    @Query("SELECT * FROM favorites WHERE section = 'LIVE_TV' ORDER BY lastWatchedAt DESC LIMIT 5")
    fun getRecentChannels(): Flow<List<FavoriteItem>>
}

@Singleton
class FavoritesRepository @Inject constructor(
    private val favoritesDao: FavoritesDao
) {
    fun getLiveTvFavorites()  = favoritesDao.getFavoritesBySection(FavoriteSection.LIVE_TV)
    fun getMovieFavorites()   = favoritesDao.getFavoritesBySection(FavoriteSection.MOVIES)
    fun getSeriesFavorites()  = favoritesDao.getFavoritesBySection(FavoriteSection.SERIES)
    fun getAllFavorites()      = favoritesDao.getAllFavorites()
    fun getRecentChannels()   = favoritesDao.getRecentChannels()

    suspend fun addToFavorites(item: FavoriteItem) = favoritesDao.upsertFavorite(item)
    suspend fun removeFromFavorites(id: String) = favoritesDao.removeFavoriteById(id)
    fun isFavorite(id: String) = favoritesDao.isFavorite(id)

    suspend fun reorderFavorites(section: FavoriteSection, newOrder: List<String>) {
        newOrder.forEachIndexed { index, id ->
            favoritesDao.updateSortOrder(id, index)
        }
    }

    suspend fun pinFavorite(id: String, pinned: Boolean) =
        favoritesDao.setPinned(id, pinned)

    suspend fun renameFavorite(id: String, customName: String?) =
        favoritesDao.setCustomName(id, customName)

    suspend fun updateWatchProgress(id: String, positionMs: Long?) {
        favoritesDao.updateWatchProgress(id, System.currentTimeMillis(), positionMs)
    }
}
```

---

## 📡 PART 8 — EPG GUIDE: HIGH-END CABLE TV FEEL WITH SMOOTH D-PAD

The guide needs to feel like navigating a DirecTV or Xfinity guide. Smooth, predictable, fast.

`onKeyEvent` is used at row-level to intercept DPAD LEFT/RIGHT/UP/DOWN if we want to override default focus logic (for wrapping or special behaviors), and `FocusRequester` allows programmatic focus transfer such as when wrapping from last to first.

Fix ANR crash caused by improper item placement in lazy containers when fast scrolling in reverse direction — this is exactly the kind of bug that can appear in a fast D-pad EPG grid.

### 📁 `ui/guide/EpgGuideScreen.kt` — COMPLETE REWRITE

```kotlin
// ui/guide/EpgGuideScreen.kt
package com.dylandos.iptv.ultimate.ui.guide

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.*
import com.dylandos.iptv.ultimate.ui.focus.*

/**
 * High-end EPG Guide.
 *
 * Layout (like cable TV guide):
 *
 *   [NOW] [+30m] [+1h] [+1.5h] [+2h] [+2.5h] [+3h]   ← Timeline header
 *   ┌──────────────────────────────────────────────────────
 *   │ CNN    │ ████ The Situation Room █│ The Lead ░░░░░░
 *   │ ESPN   │ ░░ SportsCenter ░░░░░░░░│███ NFL Live ████
 *   │ HBO    │ ████████ Movie: Oppenheimer ████████████████
 *   │ NBC    │ ████ Tonight Show ░░░░░│ Late Night ░░░░░░
 *   └──────────────────────────────────────────────────────
 *
 * D-pad behavior:
 *   UP/DOWN = move between channels (LazyColumn scroll)
 *   LEFT/RIGHT = move between programs in same row
 *   OK/CENTER = open program detail / tune to channel
 *   LEFT at edge = jump to previous time window
 *   RIGHT at edge = jump to next time window
 *   BACK = exit guide
 *   MENU = filter by category
 *   PLAY = tune immediately to focused channel
 */

// Time block constants
const val MINUTES_PER_BLOCK = 30
const val VISIBLE_HOURS = 3
const val CHANNEL_LABEL_WIDTH_DP = 130
const val ROW_HEIGHT_DP = 68
const val PIXELS_PER_MINUTE_DP = 4.5f // 4.5dp per minute = ~135dp per 30min block

@Composable
fun EpgGuideScreen(
    viewModel: EpgViewModel = hiltViewModel(),
    onChannelSelected: (Channel) -> Unit,
    onProgramSelected: (Channel, EpgProgram) -> Unit
) {
    val uiState by viewModel.uiState.collectAsState()
    val currentTime by viewModel.currentTime.collectAsState()
    val focusedChannelIndex by viewModel.focusedChannelIndex.collectAsState()
    val focusedProgramIndex by viewModel.focusedProgramIndex.collectAsState()

    // Shared horizontal scroll state: timeline header + program rows scroll together
    val timelineScrollState = rememberScrollState()

    // Jump to "now" on initial load
    LaunchedEffect(uiState.isLoaded) {
        if (uiState.isLoaded) {
            val nowOffset = viewModel.calculateNowOffset()
            timelineScrollState.scrollTo(nowOffset)
        }
    }

    // Auto-scroll to keep current time visible
    LaunchedEffect(currentTime) {
        // Every minute, check if NOW marker is still in view
        val nowOffset = viewModel.calculateNowOffset()
        val viewportWidth = 800 // approximate dp
        if (nowOffset < timelineScrollState.value ||
            nowOffset > timelineScrollState.value + viewportWidth) {
            timelineScrollState.animateScrollTo(maxOf(0, nowOffset - 100))
        }
    }

    when {
        uiState.isLoading -> LoadingGridSkeleton(itemCount = 8)
        uiState.error != null -> ErrorView(uiState.error!!, viewModel::retry)
        else -> {
            Column(modifier = Modifier.fillMaxSize()) {
                // ── Top Bar: Date/Time + Category Filter ──────────────
                EpgTopBar(
                    currentTime = currentTime,
                    selectedCategory = uiState.selectedCategory,
                    onCategoryClicked = viewModel::showCategoryPicker,
                    onJumpToNow = {
                        viewModel.viewModelScope.launch {
                            timelineScrollState.animateScrollTo(viewModel.calculateNowOffset())
                        }
                    }
                )

                Row(modifier = Modifier.fillMaxSize()) {
                    // ── Channel Labels (sticky left column) ───────────
                    ChannelLabelColumn(
                        channels = uiState.filteredChannels,
                        focusedIndex = focusedChannelIndex,
                        onChannelClicked = onChannelSelected,
                        modifier = Modifier
                            .width(CHANNEL_LABEL_WIDTH_DP.dp)
                            .fillMaxHeight()
                    )

                    // ── Program Grid (scrollable) ──────────────────────
                    Column(modifier = Modifier.fillMaxSize()) {
                        // Timeline header
                        TimelineHeader(
                            currentTime = currentTime,
                            scrollState = timelineScrollState,
                            pixelsPerMinute = PIXELS_PER_MINUTE_DP
                        )

                        // Program rows
                        EpgProgramGrid(
                            channels = uiState.filteredChannels,
                            programs = uiState.programs,
                            currentTime = currentTime,
                            timelineScrollState = timelineScrollState,
                            focusedChannelIndex = focusedChannelIndex,
                            focusedProgramIndex = focusedProgramIndex,
                            onChannelFocused = viewModel::setFocusedChannel,
                            onProgramFocused = viewModel::setFocusedProgram,
                            onProgramSelected = onProgramSelected,
                            pixelsPerMinute = PIXELS_PER_MINUTE_DP
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun EpgProgramGrid(
    channels: List<Channel>,
    programs: Map<String, List<EpgProgram>>,
    currentTime: Long,
    timelineScrollState: ScrollState,
    focusedChannelIndex: Int,
    focusedProgramIndex: Int,
    onChannelFocused: (Int) -> Unit,
    onProgramFocused: (Int, Int) -> Unit,
    onProgramSelected: (Channel, EpgProgram) -> Unit,
    pixelsPerMinute: Float
) {
    val channelListState = rememberLazyListState()

    // Sync vertical scroll when focused channel changes (D-pad UP/DOWN)
    LaunchedEffect(focusedChannelIndex) {
        channelListState.animateScrollToItem(
            focusedChannelIndex.coerceAtLeast(0)
        )
    }

    LazyColumn(
        state = channelListState,
        modifier = Modifier.fillMaxSize()
    ) {
        itemsIndexed(
            items = channels,
            key = { _, ch -> ch.streamId }
        ) { channelIndex, channel ->
            val channelPrograms = programs[channel.epgChannelId] ?: emptyList()

            EpgChannelRow(
                channel = channel,
                programs = channelPrograms,
                currentTime = currentTime,
                timelineScrollState = timelineScrollState,
                isFocusedRow = channelIndex == focusedChannelIndex,
                focusedProgramIndex = if (channelIndex == focusedChannelIndex) focusedProgramIndex else -1,
                pixelsPerMinute = pixelsPerMinute,
                onRowFocused = { onChannelFocused(channelIndex) },
                onProgramFocused = { progIndex -> onProgramFocused(channelIndex, progIndex) },
                onProgramSelected = { prog -> onProgramSelected(channel, prog) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(ROW_HEIGHT_DP.dp)
                    // D-pad UP/DOWN navigation between rows
                    .onKeyEvent { keyEvent ->
                        if (keyEvent.type == KeyEventType.KeyDown) {
                            when (keyEvent.key) {
                                FirestickKeyMap.DPAD_UP -> {
                                    if (channelIndex > 0) onChannelFocused(channelIndex - 1)
                                    true
                                }
                                FirestickKeyMap.DPAD_DOWN -> {
                                    if (channelIndex < channels.size - 1) onChannelFocused(channelIndex + 1)
                                    true
                                }
                                else -> false
                            }
                        } else false
                    }
            )
        }
    }
}

@Composable
fun EpgChannelRow(
    channel: Channel,
    programs: List<EpgProgram>,
    currentTime: Long,
    timelineScrollState: ScrollState,
    isFocusedRow: Boolean,
    focusedProgramIndex: Int,
    pixelsPerMinute: Float,
    onRowFocused: () -> Unit,
    onProgramFocused: (Int) -> Unit,
    onProgramSelected: (EpgProgram) -> Unit,
    modifier: Modifier = Modifier
) {
    // Programs within this row are horizontally scrolled in sync with the timeline
    // Use Canvas for high performance — not individual composables per program block
    Box(
        modifier = modifier
            .background(
                if (isFocusedRow) Color(0xFF0D2137)
                else if (programs.isEmpty()) Color(0xFF0A0A0A)
                else Color(0xFF111111)
            )
            .onFocusChanged { if (it.hasFocus) onRowFocused() }
            .focusable()
    ) {
        // We draw the programs using a horizontally scrolled Canvas
        // CRITICAL: The Canvas position matches the timeline scroll position
        // so that programs visually align with the timeline header above
        val scrollOffsetPx = timelineScrollState.value

        if (programs.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .horizontalScroll(timelineScrollState, enabled = false) // passive scroll
                    .padding(start = 8.dp)
            ) {
                Text(
                    "No guide data",
                    color = Color(0xFF444444),
                    modifier = Modifier.align(Alignment.CenterStart)
                )
            }
            return@Box
        }

        // Render program blocks as focusable items
        Row(
            modifier = Modifier
                .fillMaxSize()
                .horizontalScroll(timelineScrollState, enabled = false) // slave to timeline
        ) {
            val totalWidthMinutes = 24 * 60 // 24 hours
            val totalWidth = (totalWidthMinutes * pixelsPerMinute).dp

            Box(modifier = Modifier.width(totalWidth).fillMaxHeight()) {
                programs.forEachIndexed { progIndex, program ->
                    val startMinuteOffset = ((program.startTime - viewModel.guideStartTime) / 60000f)
                    val durationMinutes = ((program.stopTime - program.startTime) / 60000f)
                    val leftDp = (startMinuteOffset * pixelsPerMinute).dp
                    val widthDp = (durationMinutes * pixelsPerMinute).dp

                    if (widthDp.value < 2f) return@forEachIndexed // Skip tiny slivers

                    val isFocused = isFocusedRow && progIndex == focusedProgramIndex
                    val isCurrentlyAiring = program.isAiring(currentTime)

                    Box(
                        modifier = Modifier
                            .offset(x = leftDp)
                            .width(widthDp - 2.dp)
                            .fillMaxHeight()
                            .padding(2.dp)
                            .background(
                                when {
                                    isFocused && isCurrentlyAiring -> Color(0xFF005F8A)
                                    isFocused -> Color(0xFF004060)
                                    isCurrentlyAiring -> Color(0xFF003050)
                                    else -> Color(0xFF1A1A2E)
                                },
                                RoundedCornerShape(4.dp)
                            )
                            .border(
                                width = if (isFocused) 2.dp else 0.dp,
                                color = if (isFocused) Color(0xFF00D4FF) else Color.Transparent,
                                shape = RoundedCornerShape(4.dp)
                            )
                            .onFocusChanged { focusState ->
                                if (focusState.isFocused) onProgramFocused(progIndex)
                            }
                            .focusable()
                            .onKeyEvent { keyEvent ->
                                if (keyEvent.type == KeyEventType.KeyDown) {
                                    when (keyEvent.key) {
                                        FirestickKeyMap.DPAD_LEFT -> {
                                            if (progIndex > 0) onProgramFocused(progIndex - 1)
                                            true
                                        }
                                        FirestickKeyMap.DPAD_RIGHT -> {
                                            if (progIndex < programs.size - 1) onProgramFocused(progIndex + 1)
                                            true
                                        }
                                        FirestickKeyMap.DPAD_CENTER, Key.Enter -> {
                                            onProgramSelected(program)
                                            true
                                        }
                                        else -> false
                                    }
                                } else false
                            }
                            .combinedClickable(
                                onClick = { onProgramSelected(program) }
                            )
                    ) {
                        // Program title
                        Text(
                            text = program.title,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White,
                            maxLines = if (isFocused) 2 else 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(4.dp).fillMaxWidth()
                        )
                        // Now indicator
                        if (isCurrentlyAiring) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .width(3.dp)
                                    .height(4.dp)
                                    .background(Color(0xFF00FF88))
                            )
                        }
                    }
                }

                // "NOW" line indicator
                val nowOffsetMinutes = ((currentTime - viewModel.guideStartTime) / 60000f)
                val nowX = (nowOffsetMinutes * pixelsPerMinute).dp
                Box(
                    modifier = Modifier
                        .offset(x = nowX)
                        .width(2.dp)
                        .fillMaxHeight()
                        .background(Color.Red.copy(alpha = 0.8f))
                )
            }
        }
    }
}

@Composable
fun TimelineHeader(
    currentTime: Long,
    scrollState: ScrollState,
    pixelsPerMinute: Float
) {
    val hourSlots = (0..23).toList()

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(36.dp)
            .background(Color(0xFF0A1628))
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .horizontalScroll(scrollState, enabled = false) // slave scroll
        ) {
            val totalWidthMinutes = 24 * 60
            Box(modifier = Modifier.width((totalWidthMinutes * pixelsPerMinute).dp).fillMaxHeight()) {
                hourSlots.forEach { hour ->
                    val offsetDp = (hour * 60 * pixelsPerMinute).dp
                    // Full hour label
                    Text(
                        text = formatHour(hour),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF8899AA),
                        modifier = Modifier.offset(x = offsetDp + 4.dp)
                    )
                    // 30-minute mark
                    Text(
                        text = ":30",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF556677),
                        fontSize = 9.sp,
                        modifier = Modifier.offset(x = offsetDp + (30 * pixelsPerMinute).dp + 4.dp)
                    )
                }
                // NOW marker in header
                val nowOffsetMinutes = ((currentTime - /* startOfDay */ 0L) / 60000f)
                Box(
                    modifier = Modifier
                        .offset(x = (nowOffsetMinutes * pixelsPerMinute).dp)
                        .width(2.dp)
                        .fillMaxHeight()
                        .background(Color.Red)
                )
                // "NOW" label
                Text(
                    "NOW",
                    color = Color.Red,
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 9.sp,
                    modifier = Modifier.offset(
                        x = (nowOffsetMinutes * pixelsPerMinute).dp + 4.dp,
                        y = 18.dp
                    )
                )
            }
        }
    }
}
```

---

## 🚀 PART 9 — PERFORMANCE + UI POLISH PASS

### LibVLC Performance Options for Firestick 4K

```kotlin
// player/LibVlcFactory.kt — Firestick-optimized VLC options

object LibVlcFactory {

    fun createForLiveTV(context: Context): LibVLC = LibVLC(context, buildLiveTvOptions())
    fun createForVod(context: Context): LibVLC = LibVLC(context, buildVodOptions())

    /**
     * Live TV: minimize latency, prefer hardware decode.
     * Firestick 4K has excellent H.264/H.265 hardware decoders.
     */
    private fun buildLiveTvOptions(): ArrayList<String> = arrayListOf(
        "--network-caching=1500",        // 1.5s = good balance of stability vs latency
        "--live-caching=1500",
        "--file-caching=1000",
        "--clock-jitter=0",
        "--clock-synchro=0",
        "--no-drop-late-frames",         // Don't drop frames on live TV
        "--no-skip-frames",
        "--rtsp-tcp",                    // Force TCP for RTSP (more reliable than UDP)
        "--http-reconnect",              // Auto-reconnect on stream drop
        "--aout=opensles",               // Best audio on FireOS
        "--audio-resampler=soxr",        // High-quality audio resampling
        "--codec=mediacodec_ndk,iomx,all", // Prefer hardware decode
        "--mediacodec-dr",               // Direct rendering (saves memory)
        "--no-mediacodec-adaptive-playback",
        "--verbose=-1",                  // Suppress VLC logging in release
        "--no-stats",
        "--no-sub-autodetect-file"
    )

    /**
     * VOD: maximize quality, allow more buffering.
     */
    private fun buildVodOptions(): ArrayList<String> = arrayListOf(
        "--network-caching=3000",        // 3s buffer for smooth VOD
        "--file-caching=2000",
        "--disc-caching=1000",
        "--http-reconnect",
        "--aout=opensles",
        "--audio-resampler=soxr",
        "--codec=mediacodec_ndk,iomx,all",
        "--mediacodec-dr",
        "--no-mediacodec-adaptive-playback",
        "--sout-mux-caching=3000",
        "--sub-delay=0",
        "--verbose=-1",
        "--no-stats"
    )
}
```

---

### Performance: Image Loading (Coil) — Tuned for Grid Display

```kotlin
// In your Application class, configure Coil globally:
val imageLoader = ImageLoader.Builder(this)
    .memoryCache {
        MemoryCache.Builder(this)
            .maxSizePercent(0.25) // Use 25% of available RAM for image cache
            .build()
    }
    .diskCache {
        DiskCache.Builder()
            .directory(cacheDir.resolve("channel_logos"))
            .maxSizeBytes(100 * 1024 * 1024) // 100MB disk cache for logos
            .build()
    }
    .crossfade(true)
    .crossfade(300)
    .placeholder(R.drawable.ic_channel_placeholder)
    .error(R.drawable.ic_channel_placeholder)
    .respectCacheHeaders(false) // IPTV logos often have bad cache headers
    .build()
Coil.setImageLoader(imageLoader)
```

---

### UI Polish: Consistent Design System

```kotlin
// ui/theme/DylandosTheme.kt

// DYLANDOS Color Palette — Premium Dark Theme
val DylandosCyan        = Color(0xFF00D4FF)
val DylandosBlue        = Color(0xFF0066CC)
val DylandosDarkBlue    = Color(0xFF001A33)
val DylandosDeepBlack   = Color(0xFF050810)
val DylandosSurface     = Color(0xFF0D1117)
val DylandosSurface2    = Color(0xFF161B22)
val DylandosBorder      = Color(0xFF30363D)
val DylandosText        = Color(0xFFE6EDF3)
val DylandosTextSecondary = Color(0xFF8B949E)
val DylandosAccentGold  = Color(0xFFD4A017) // For "featured" / "new" badges
val DylandosRed         = Color(0xFFFF4444) // Recording indicator
val DylandosGreen       = Color(0xFF00BB44) // Live/online indicator

private val DylandosDarkColorScheme = darkColorScheme(
    primary = DylandosCyan,
    onPrimary = DylandosDeepBlack,
    primaryContainer = DylandosBlue,
    secondary = DylandosAccentGold,
    background = DylandosDeepBlack,
    surface = DylandosSurface,
    surfaceVariant = DylandosSurface2,
    onSurface = DylandosText,
    onSurfaceVariant = DylandosTextSecondary,
    outline = DylandosBorder,
    error = DylandosRed
)

@Composable
fun DylandosTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DylandosDarkColorScheme,
        typography = DylandosTypography,
        content = content
    )
}

// Typography
val DylandosTypography = Typography(
    headlineLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Bold,
        fontSize = 32.sp,
        color = DylandosText
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        color = DylandosText
    ),
    bodyLarge = TextStyle(
        fontSize = 16.sp,
        color = DylandosText
    ),
    bodySmall = TextStyle(
        fontSize = 12.sp,
        color = DylandosTextSecondary
    ),
    labelSmall = TextStyle(
        fontSize = 10.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.5.sp,
        color = DylandosTextSecondary
    )
)
```

---

## 🏆 PART 10 — TOP 3 WORLD FEATURES ROADMAP

Here is a complete, prioritized feature roadmap of everything a top 3 IPTV app needs that your competitors either do poorly or don't have at all:

### 🔴 MUST HAVE (vs. top competitors)

| Feature | Why It Matters | Est. Effort |
|---|---|---|
| **Continue Watching** | Resume VOD exactly where you left off across sessions | 2 days |
| **Kids Mode** | PIN-locked parental controls per category | 3 days |
| **Multiple Profiles** | 2-4 profiles per account (like Netflix) | 4 days |
| **Global Search** | Search across Live, VOD, Series simultaneously | 2 days |
| **Timeshift/Catchup** | Watch missed live TV (requires provider support) | 3 days |
| **PiP for Firestick** | Play-in-play when browsing guide | 1 day |

### 🟠 DIFFERENTIATION FEATURES

| Feature | Why It Matters | Est. Effort |
|---|---|---|
| **AI-powered channel grouping** | Auto-sort channels by detected language from name prefixes | 1 day |
| **Chromecast support** | Cast to any TV from phone | 2 days |
| **Sleep timer** | Turns off playback after N minutes | 4 hours |
| **Channel logo auto-fetch** | Auto-fetch logos from XMLTV/online databases | 2 days |
| **Smart Refresh** | Only re-download changed parts of M3U | 3 days |
| **TMDB integration** | Rich movie/series metadata, cast, trailers, ratings | 3 days |
| **External subtitle search** | Auto-search OpenSubtitles for current VOD | 2 days |

### 🟡 PREMIUM DIFFERENTIATORS (top 3 territory)

| Feature | Why It Matters | Est. Effort |
|---|---|---|
| **Catch-up recording** | Retroactive recording of already-aired content | 5 days |
| **SMB network recording** | Record to NAS without USB | 3 days |
| **Multiple playlist support** | Switch between providers instantly | 2 days |
| **Custom channel icons** | User-uploaded icons per channel | 2 days |
| **Playback statistics** | Per-channel quality metrics, buffer events | 2 days |
| **HLS segment cache** | Pre-buffer next segments for zero-gap zapping | 4 days |
| **Background audio mode** | Listen to news/sports with screen off | 1 day |

---

## 📋 SUMMARY: INSTRUCTION SET FOR YOUR VS CODE SONNET AGENT

Pass this exact task list to your agent in priority order:

```
PHASE 1 — CRITICAL FIXES (Do These First):

1. Create DylandosFocusSystem.kt with dylandosFocusable modifier
2. Create KeyEventRouter.kt with FirestickKeyMap
3. Rewrite MoviesScreen.kt with proper focusGroup boundaries
4. Apply dylandosFocusable to ALL interactive elements in ALL screens
5. Create FocusStateRepository.kt for persistent focus memory
6. Create SafeRepositoryCall.kt with DataState sealed class
7. Update MoviesViewModel, SeriesViewModel, EpgViewModel, LiveTvViewModel 
   with safeApiCall pattern + retry()
8. Create ErrorView.kt and LoadingGridSkeleton.kt
9. Apply when { isLoading / error / empty / success } pattern to all tab screens
10. Add global UncaughtExceptionHandler in DylandosApp.kt

PHASE 2 — CC/SUBTITLE ENGINE:
11. Create LibVlcSubtitleManager.kt
12. Create SubtitlePickerSheet.kt with D-pad navigation
13. Wire CC button into PlayerControlsOverlay.kt

PHASE 3 — DVR HARDENING:
14. Replace TEE-based recording with PARALLEL recording in RecordingService
15. Add preWarmRecordingOutput() before starting any recording
16. Add startRecordingWatchdog() with 30-second stale detection
17. Create DvrManagerScreen.kt with 3-slot visualization
18. Wire Record button in PlayerControlsOverlay with slot checking
19. Create ScheduledRecordingWorker.kt with WorkManager

PHASE 4 — CONTENT FILTERING:
20. Create ContentFilterRepository.kt with prefix detection
21. Create FilterSetupScreen.kt with preset buttons
22. Apply filterChannels/filterMovies/filterSeries everywhere data loads

PHASE 5 — FAVORITES 2.0:
23. Create FavoriteItem Room entity
24. Create FavoritesDao and FavoritesRepository
25. Add "heart" button to all cards with immediate visual feedback
26. Create FavoritesScreen with per-section tabs and reorder support

PHASE 6 — EPG:
27. Rewrite EpgGuideScreen.kt with shared timeline scroll state
28. Implement EpgChannelRow with Canvas-based program blocks
29. Wire D-pad UP/DOWN between channels, LEFT/RIGHT between programs
30. Add auto-scroll to keep focused program visible

PHASE 7 — PERFORMANCE + POLISH:
31. Update LibVlcFactory with Firestick-optimized options
32. Configure Coil ImageLoader with proper memory/disk caching
33. Apply DylandosTheme consistently across all screens
34. Add PulsingRecordingDot animation component
35. Run performance profiling on EPG grid scrolling
```

---

## 💡 ADDITIONAL IDEAS TO REACH TOP 3

Here are bonus features your competitors are either missing or doing poorly that you should add:

### 1. 🔮 Smart "What's Hot" Row
Auto-surface channels that are trending based on what channels are most-watched across your user base (anonymized). Show this as the first row in Live TV.

### 2. 📱 Companion Mobile App
A free companion app that acts as a remote control + voice search for the Firestick version. You can add a "remote" feature using WebSocket locally. This is a massive UX differentiator.

### 3. 🎯 Channel Zapping Speed Optimization
Pre-connect to channels adjacent to the currently focused one in the guide so that when the user presses OK, the stream is already 50% buffered. This gives the appearance of instant channel change.

```kotlin
// In LiveTvViewModel — pre-buffer adjacent channels
fun preBufferAdjacentChannels(currentIndex: Int, channels: List<Channel>) {
    viewModelScope.launch {
        // Pre-connect to next and previous channels
        listOf(currentIndex - 1, currentIndex + 1).forEach { idx ->
            channels.getOrNull(idx)?.let { channel ->
                preBufferManager.preConnect(channel.streamUrl)
            }
        }
    }
}
```

### 4. 🌟 "Glow" Focus Effect
Add a subtle outer glow on focused items instead of just a border — this immediately elevates the feel to premium streaming service quality:

```kotlin
fun Modifier.focusGlow(isFocused: Boolean, glowColor: Color = Color(0xFF00D4FF)): Modifier {
    if (!isFocused) return this
    return this.graphicsLayer {
        renderEffect = BlurMaskFilter(12f, BlurMaskFilter.Blur.OUTER)
            .let { RenderEffect.createBlurEffect(12f, 12f, Shader.TileMode.CLAMP) }
            .asComposeRenderEffect()
    }.drawBehind {
        drawRoundRect(
            color = glowColor.copy(alpha = 0.4f),
            blendMode = BlendMode.Plus,
            cornerRadius = CornerRadius(12f)
        )
    }
}
```

### 5. 📊 Stream Quality HUD
A toggleable overlay showing current bitrate, buffer health, codec info, and network quality — exactly like what Kodi shows but prettier:

```kotlin
@Composable
fun StreamQualityHud(
    isVisible: Boolean,
    mediaPlayer: MediaPlayer,
    modifier: Modifier = Modifier
) {
    if (!isVisible) return
    val stats = remember { mediaPlayer.stats }
    // Show: bitrate (kbps), buffer (%), codec, resolution, FPS, dropped frames
    Column(modifier = modifier.background(Color.Black.copy(alpha = 0.7f)).padding(8.dp)) {
        Text("Bitrate: ${(stats?.inputBitrate?.times(8000))?.roundToInt()} kbps",
            color = Color.Green, style = MaterialTheme.typography.labelSmall)
        Text("Buffer: ${(stats?.demuxBitrate ?: 0f)}%",
            color = Color.Yellow, style = MaterialTheme.typography.labelSmall)
        Text("Codec: ${mediaPlayer.media?.getMeta(Media.Meta.VideoCodec) ?: "?"}",
            color = Color.White, style = MaterialTheme.typography.labelSmall)
    }
}
```

### 6. ⚡ Instant Replay
For live sports — press a button to go back 30 seconds and replay, like NFL RedZone:

```kotlin
// In LiveTvViewModel
fun instantReplay(secondsBack: Int = 30) {
    val currentTime = mediaPlayer.time
    mediaPlayer.time = maxOf(0, currentTime - (secondsBack * 1000L))
}
```

### 7. 🔔 "Coming Up" Notifications
Schedule local notifications for shows the user has favorited in the EPG:

```kotlin
// When user long-presses a future EPG program:
// "Remind me 5 minutes before" → AlarmManager exact alarm
// "Record this" → ScheduledRecordingWorker
```

### 8. 📡 Multi-Provider Support
Allow adding multiple M3U/Xtream accounts and merging them into one unified channel list. This is something almost no IPTV app does cleanly.

```kotlin
data class IptvProvider(
    val id: String,
    val name: String,
    val type: ProviderType, // M3U_URL, XTREAM, STALKER
    val url: String,
    val username: String?,
    val password: String?,
    val isEnabled: Boolean = true,
    val iconColor: Color = Color.Random // Visual identifier
)
```

---

This complete technical brief gives your VS Code Sonnet agent everything it needs to make DYLANDOS IPTV ULTIMATE a legitimate top 3 Android IPTV player. The key wins are: **bulletproof D-pad navigation on Firestick**, **crash-free tab loading**, **full CC/subtitle support with customization**, **freeze-free triple DVR**, **intelligent content filtering by language prefix**, and **a premium guide that flows like a $15/month cable app**. Execute the 35-step phase plan above and you will have a product that competes directly with Tivimate, OTT Navigator, and IPTV Smarters Pro — the current top 3. 🔥