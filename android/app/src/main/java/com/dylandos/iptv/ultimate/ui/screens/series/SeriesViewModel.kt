package com.dylandos.iptv.ultimate.ui.screens.series

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dylandos.iptv.ultimate.data.db.dao.WatchHistoryDao
import com.dylandos.iptv.ultimate.data.db.entity.WatchHistoryEntity
import com.dylandos.iptv.ultimate.data.filter.ContentFilterRepository
import com.dylandos.iptv.ultimate.data.model.Episode
import com.dylandos.iptv.ultimate.data.model.XtreamCategory
import com.dylandos.iptv.ultimate.data.model.XtreamSeries
import com.dylandos.iptv.ultimate.data.model.XtreamSeriesInfo
import com.dylandos.iptv.ultimate.data.network.XtreamRepository
import com.dylandos.iptv.ultimate.data.util.firstSelectableSeasonNumber
import com.dylandos.iptv.ultimate.data.util.episodesForSeasonRaw
import com.dylandos.iptv.ultimate.data.util.sortCategories
import com.dylandos.iptv.ultimate.ui.screens.settings.dataStore
import androidx.lifecycle.SavedStateHandle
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

/**
 * DYLANDOS IPTV ULTIMATE — Series ViewModel
 *
 * Manages:
 *   - Category rail
 *   - Netflix-style poster grid of series
 *   - Series detail popup (seasons + episodes)
 *   - D-pad focus tracking
 */
@HiltViewModel
class SeriesViewModel @Inject constructor(
    private val xtreamRepository: XtreamRepository,
    private val contentFilterRepository: ContentFilterRepository,
    private val watchHistoryDao: WatchHistoryDao,
    private val savedStateHandle: SavedStateHandle,
    @ApplicationContext private val context: Context
) : ViewModel() {

    private fun normalizeCategoryId(raw: String?): String = raw?.trim().orEmpty()

    private fun categoryMatches(seriesCategoryId: String?, selectedCategoryId: String): Boolean {
        return normalizeCategoryId(seriesCategoryId) == normalizeCategoryId(selectedCategoryId)
    }

    private val KEY_HIDDEN_SERIES  = stringSetPreferencesKey("hidden_series_categories")
    private val KEY_US_FIRST_SERIES = booleanPreferencesKey("us_en_first_series")

    private val _uiState = MutableStateFlow(SeriesUiState())
    val uiState: StateFlow<SeriesUiState> = _uiState.asStateFlow()

    private val _navigateToPlayer = MutableStateFlow<String?>(null)
    val navigateToPlayer: StateFlow<String?> = _navigateToPlayer.asStateFlow()

    private var savedCategoryId: String
        get() = savedStateHandle.get<String>("selectedCategoryId") ?: "ALL"
        set(value) = savedStateHandle.set("selectedCategoryId", value)

    private val POSTER_COLS = 5

    /** Called on first entry — only load once if already loaded.
     * If the ViewModel survived navigation (data is present), re-apply the
     * saved category so the user returns to the exact folder they were browsing.
     */
    fun loadIfNeeded() {
        if (_uiState.value.allSeries.isEmpty() && !_uiState.value.isLoading) {
            load()
        } else {
            // ViewModel survived navigation — ensure UI state matches the persisted category.
            val catId = normalizeCategoryId(savedCategoryId)
            if (_uiState.value.selectedCategoryId != catId) {
                selectCategory(catId)
            }
        }
    }

    fun load() {
        if (!xtreamRepository.isConnected) {
            _uiState.value = _uiState.value.copy(error = "Not connected. Configure credentials in Settings.")
            return
        }
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, error = null)
            try {
                // Parallel fetch: categories + series fire at the same time
                val prefs = context.dataStore.data.first()
                val hiddenIds = prefs[KEY_HIDDEN_SERIES] ?: emptySet()
                val usFirst   = prefs[KEY_US_FIRST_SERIES] ?: true
                val (rawCategories, rawSeries) = coroutineScope {
                    val categoriesDeferred = async { xtreamRepository.getSeriesCategories().getOrDefault(emptyList()) }
                    val seriesDeferred     = async { xtreamRepository.getSeries().getOrDefault(emptyList()) }
                    Pair(categoriesDeferred.await(), seriesDeferred.await())
                }
                val categories = contentFilterRepository.filterCategories(rawCategories)
                val series = contentFilterRepository.filterSeries(rawSeries)

                val allCat = XtreamCategory("ALL", "All Series", 0)
                val fullCategoryList = listOf(allCat) + sortCategories(categories, hiddenIds, usFirst)
                // Read from SavedStateHandle to remember category on return
                val requestedCategoryId = normalizeCategoryId(savedCategoryId)
                val activeCategoryId = when {
                    requestedCategoryId.isBlank() -> "ALL"
                    requestedCategoryId == "ALL" -> "ALL"
                    fullCategoryList.any { normalizeCategoryId(it.categoryId) == requestedCategoryId } -> requestedCategoryId
                    else -> "ALL"
                }
                val filtered = if (activeCategoryId == "ALL") series
                else series.filter { categoryMatches(it.categoryId, activeCategoryId) }
                _uiState.value = _uiState.value.copy(
                    categories = fullCategoryList,
                    selectedCategoryId = activeCategoryId,
                    allSeries = series,
                    filteredSeries = filtered,
                    isLoading = false
                )
            } catch (e: Exception) {
                Timber.e(e, "Failed to load series")
                _uiState.value = _uiState.value.copy(
                    error = e.message ?: "Unknown error",
                    isLoading = false
                )
            }
        }
    }

    fun selectCategory(categoryId: String) {
        val state = _uiState.value
        val requestedCategoryId = normalizeCategoryId(categoryId)
        val activeCategoryId = when {
            requestedCategoryId.isBlank() -> "ALL"
            requestedCategoryId == "ALL" -> "ALL"
            state.categories.any { normalizeCategoryId(it.categoryId) == requestedCategoryId } -> requestedCategoryId
            else -> "ALL"
        }
        savedCategoryId = activeCategoryId
        val filtered = if (activeCategoryId == "ALL") state.allSeries
                       else state.allSeries.filter { categoryMatches(it.categoryId, activeCategoryId) }
        _uiState.value = state.copy(
            selectedCategoryId = activeCategoryId,
            filteredSeries = filtered,
            focusedRow = 0,
            focusedCol = 0
        )
    }

    fun playMedia(episode: Episode) {
        closePopup()
        // Build "Series Name S01E01 – Episode Title" for the player OSD
        val state = _uiState.value
        val seriesName = state.selectedSeries?.name
            ?: state.seriesDetail?.info?.name ?: ""
        val seasonStr  = episode.season.toString().padStart(2, '0')
        val epStr      = episode.episodeNum.toString().padStart(2, '0')
        val epTitle    = episode.title.ifBlank { "" }
        val displayTitle = buildString {
            if (seriesName.isNotBlank()) append(seriesName).append(" ")
            append("S${seasonStr}E${epStr}")
            if (epTitle.isNotBlank()) append(" \u2013 $epTitle")
        }
        xtreamRepository.pendingStreamTitle = displayTitle
        _navigateToPlayer.value = "player/series/${episode.id}/${episode.containerExtension.ifEmpty { "mp4" }}"
    }

    fun onNavigatedToPlayer() {
        _navigateToPlayer.value = null
    }

    fun moveFocus(dRow: Int, dCol: Int) {
        val state = _uiState.value
        val total = state.filteredSeries.size
        if (total == 0) return
        val rows = (total + POSTER_COLS - 1) / POSTER_COLS

        var newRow = (state.focusedRow + dRow).coerceIn(0, rows - 1)
        var newCol = (state.focusedCol + dCol).coerceIn(0, POSTER_COLS - 1)

        if (newRow * POSTER_COLS + newCol < total) {
            _uiState.value = state.copy(focusedRow = newRow, focusedCol = newCol)
        }
    }

    fun setFocus(row: Int, col: Int) {
        _uiState.value = _uiState.value.copy(focusedRow = row, focusedCol = col)
    }

    /** Open the series detail popup and load season/episode data. */
    fun openSeries(series: XtreamSeries) {
        _uiState.value = _uiState.value.copy(
            selectedSeries = series,
            seriesDetail = null,
            detailLoading = true,
            detailError = null,
            selectedSeason = 1,
            showPopup = true,
            resumeEpisode = null
        )
        viewModelScope.launch {
            // Fetch series detail first, then check resume position
            val resume = watchHistoryDao.getLastWatched(series.seriesId)
            val watchedHistory = watchHistoryDao.getForSeries(series.seriesId)
            val watchedIds = watchedHistory.filter { it.isWatched }.map { it.episodeId }.toSet()
            xtreamRepository.getSeriesInfo(series.seriesId).fold(
                onSuccess = { info ->
                    _uiState.value = _uiState.value.copy(
                        seriesDetail = info,
                        selectedSeason = firstSelectableSeasonNumber(info),
                        detailLoading = false,
                        resumeEpisode = resume,
                        watchedEpisodeIds = watchedIds
                    )
                },
                onFailure = { e ->
                    Timber.e(e, "Failed to load series info")
                    _uiState.value = _uiState.value.copy(
                        detailError = e.message ?: "Failed to load",
                        detailLoading = false
                    )
                }
            )
        }
    }

    fun selectSeason(seasonNumber: Int) {
        _uiState.value = _uiState.value.copy(selectedSeason = seasonNumber)
    }

    fun closePopup() {
        _uiState.value = _uiState.value.copy(showPopup = false, selectedSeries = null)
    }

    /** Returns the episodes for the currently selected season. */
    fun episodesForSeason(info: XtreamSeriesInfo, season: Int): List<Episode> =
        episodesForSeasonRaw(info, season)

    fun getSeriesStreamUrl(episodeId: String, extension: String): String =
        xtreamRepository.getSeriesStreamUrl(episodeId, extension)
}

data class SeriesUiState(
    val categories: List<XtreamCategory> = emptyList(),
    val selectedCategoryId: String = "ALL",
    val allSeries: List<XtreamSeries> = emptyList(),
    val filteredSeries: List<XtreamSeries> = emptyList(),
    val focusedRow: Int = 0,
    val focusedCol: Int = 0,
    val isLoading: Boolean = false,
    val error: String? = null,
    // Popup state
    val showPopup: Boolean = false,
    val selectedSeries: XtreamSeries? = null,
    val seriesDetail: XtreamSeriesInfo? = null,
    val selectedSeason: Int = 1,
    val detailLoading: Boolean = false,
    val detailError: String? = null,
    /** Last watched episode for this series — used to show "Resume from Ep X" button. */
    val resumeEpisode: WatchHistoryEntity? = null,
    /** Episode IDs that have been watched to completion (>85%). Used for checkmarks. */
    val watchedEpisodeIds: Set<String> = emptySet()
)
