package com.dylandos.iptv.ultimate.ui.screens.movies

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dylandos.iptv.ultimate.data.db.dao.VodResumeDao
import com.dylandos.iptv.ultimate.data.db.entity.VodResumeEntity
import com.dylandos.iptv.ultimate.data.filter.ContentFilterRepository
import com.dylandos.iptv.ultimate.data.model.XtreamCategory
import com.dylandos.iptv.ultimate.data.model.XtreamMovie
import com.dylandos.iptv.ultimate.data.network.XtreamRepository
import com.dylandos.iptv.ultimate.data.util.sortCategories
import androidx.lifecycle.SavedStateHandle
import com.dylandos.iptv.ultimate.ui.screens.settings.dataStore
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

@HiltViewModel
class MoviesViewModel @Inject constructor(
    private val xtreamRepository: XtreamRepository,
    private val contentFilterRepository: ContentFilterRepository,
    private val vodResumeDao: VodResumeDao,
    private val savedStateHandle: SavedStateHandle,
    @ApplicationContext private val context: Context
) : ViewModel() {

    private fun normalizeCategoryId(raw: String?): String = raw?.trim().orEmpty()

    private fun categoryMatches(movieCategoryId: String?, selectedCategoryId: String): Boolean {
        return normalizeCategoryId(movieCategoryId) == normalizeCategoryId(selectedCategoryId)
    }

    private val KEY_HIDDEN_MOVIE = stringSetPreferencesKey("hidden_movie_categories")
    private val KEY_US_FIRST_MOVIES = booleanPreferencesKey("us_en_first_movies")

    private val _uiState = MutableStateFlow(MoviesUiState())
    val uiState: StateFlow<MoviesUiState> = _uiState.asStateFlow()

    private val _navigateToPlayer = MutableStateFlow<String?>(null)
    val navigateToPlayer: StateFlow<String?> = _navigateToPlayer.asStateFlow()

    private val _navigateToDetail = MutableStateFlow<Int?>(null)
    val navigateToDetail: StateFlow<Int?> = _navigateToDetail.asStateFlow()

    private var savedCategoryId: String
        get() = savedStateHandle.get<String>("selectedCategoryId") ?: "ALL"
        set(value) = savedStateHandle.set("selectedCategoryId", value)

    fun load() {
        if (!xtreamRepository.isConnected) {
            _uiState.value = _uiState.value.copy(error = "Not connected. Configure credentials in Settings.")
            return
        }
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, error = null)
            try {
                // Parallel fetch: categories + movies fire at the same time
                val prefs = context.dataStore.data.first()
                val hiddenIds = prefs[KEY_HIDDEN_MOVIE] ?: emptySet()
                val usFirst   = prefs[KEY_US_FIRST_MOVIES] ?: true
                val (rawCategories, rawMovies) = coroutineScope {
                    val categoriesDeferred = async { xtreamRepository.getVodCategories().getOrDefault(emptyList()) }
                    val moviesDeferred     = async { xtreamRepository.getVodStreams().getOrDefault(emptyList()) }
                    Pair(categoriesDeferred.await(), moviesDeferred.await())
                }
                val categories = contentFilterRepository.filterCategories(rawCategories)
                val movies = contentFilterRepository.filterMovies(rawMovies)

                val allCat = XtreamCategory("ALL", "All Movies", 0)
                val categoryList = listOf(allCat) + sortCategories(categories, hiddenIds, usFirst)

                // Keep persisted category only if still valid for current provider/category set.
                val requestedCat = normalizeCategoryId(savedCategoryId)
                val activeCatId = when {
                    requestedCat.isBlank() -> "ALL"
                    requestedCat == "ALL" -> "ALL"
                    categoryList.any { normalizeCategoryId(it.categoryId) == requestedCat } -> requestedCat
                    else -> "ALL"
                }
                if (activeCatId != savedCategoryId) {
                    savedCategoryId = activeCatId
                }

                val filtered = if (activeCatId == "ALL") {
                    movies
                } else {
                    movies.filter { categoryMatches(it.categoryId, activeCatId) }
                }

                // Load resume data for recently watched movies (last 90 days)
                val cutoff = System.currentTimeMillis() - 90L * 24 * 3600 * 1000
                val resumeList = vodResumeDao.getRecentlyWatched(cutoff)
                val resumeMap = resumeList.associateBy { it.streamId }
                _uiState.value = _uiState.value.copy(
                    categories = categoryList,
                    selectedCategoryId = activeCatId,
                    allMovies = movies,
                    filteredMovies = filtered,
                    resumeMap = resumeMap,
                    isLoading = false
                )
            } catch (e: Exception) {
                Timber.e(e, "Failed to load movies")
                _uiState.value = _uiState.value.copy(
                    error = e.message ?: "Unknown error",
                    isLoading = false
                )
            }
        }
    }

    /** Called on first entry — only load once if already loaded.
     * If the ViewModel survived navigation (data is present), re-apply the
     * saved category so the user returns to the exact folder they were browsing.
     */
    fun loadIfNeeded() {
        if (_uiState.value.allMovies.isEmpty() && !_uiState.value.isLoading) {
            load()
        } else {
            // ViewModel survived navigation — ensure UI state matches the persisted category.
            // Without this, rapid back-navigation can leave selectedCategoryId stale.
            val catId = savedCategoryId
            if (_uiState.value.selectedCategoryId != catId) {
                selectCategory(catId)
            }
        }
    }

    /** Called from MoviesScreen when returning from PlayerScreen to refresh resume positions. */
    fun refreshResume() {
        viewModelScope.launch {
            val cutoff = System.currentTimeMillis() - 90L * 24 * 3600 * 1000
            val resumeList = vodResumeDao.getRecentlyWatched(cutoff)
            _uiState.value = _uiState.value.copy(resumeMap = resumeList.associateBy { it.streamId })
        }
    }

    fun selectCategory(categoryId: String) {
        val requestedCategoryId = normalizeCategoryId(categoryId)
        val state = _uiState.value
        val activeCategoryId = when {
            requestedCategoryId.isBlank() -> "ALL"
            requestedCategoryId == "ALL" -> "ALL"
            state.categories.any { normalizeCategoryId(it.categoryId) == requestedCategoryId } -> requestedCategoryId
            else -> "ALL"
        }

        savedCategoryId = activeCategoryId
        // Trim both sides before comparing — guards against server whitespace inconsistencies.
        // Also handles the float-normalized IDs ("12" vs "12.0") that the FlexibleStringAdapter
        // now normalises at parse time, but this .trim() is a belt-and-suspenders safety net.
        val filtered = if (activeCategoryId == "ALL") state.allMovies
                       else state.allMovies.filter { categoryMatches(it.categoryId, activeCategoryId) }
        _uiState.value = state.copy(
            selectedCategoryId = activeCategoryId,
            filteredMovies = filtered,
            focusedRow = 0,
            focusedCol = 0
        )
    }

    fun showDetail(movie: XtreamMovie) {
        _navigateToDetail.value = movie.streamId
    }

    fun onNavigatedToDetail() {
        _navigateToDetail.value = null
    }

    fun playMedia(movie: XtreamMovie) {
        // Store the actual movie title so PlayerViewModel can display it instead of "Movie $streamId"
        xtreamRepository.pendingStreamTitle = movie.name
        _navigateToPlayer.value = "player/vod/${movie.streamId}/${movie.containerExtension ?: "mp4"}"
    }

    fun onNavigatedToPlayer() {
        _navigateToPlayer.value = null
    }

    fun moveFocus(dRow: Int, dCol: Int, colsPerRow: Int) {
        val state = _uiState.value
        val total = state.filteredMovies.size
        if (total == 0) return
        val rows = (total + colsPerRow - 1) / colsPerRow

        var newRow = state.focusedRow + dRow
        var newCol = state.focusedCol + dCol

        // Wrap columns within row
        newCol = newCol.coerceIn(0, colsPerRow - 1)
        // Wrap rows
        newRow = newRow.coerceIn(0, rows - 1)

        // Clamp to valid index
        val newIdx = newRow * colsPerRow + newCol
        if (newIdx < total) {
            _uiState.value = state.copy(focusedRow = newRow, focusedCol = newCol)
        }
    }

    fun setFocus(row: Int, col: Int) {
        _uiState.value = _uiState.value.copy(focusedRow = row, focusedCol = col)
    }
}

data class MoviesUiState(
    val categories: List<XtreamCategory> = emptyList(),
    val selectedCategoryId: String = "ALL",
    val allMovies: List<XtreamMovie> = emptyList(),
    val filteredMovies: List<XtreamMovie> = emptyList(),
    /** streamId → VodResumeEntity for movies with a saved resume position. */
    val resumeMap: Map<Int, VodResumeEntity> = emptyMap(),
    val focusedRow: Int = 0,
    val focusedCol: Int = 0,
    val isLoading: Boolean = false,
    val error: String? = null
)
