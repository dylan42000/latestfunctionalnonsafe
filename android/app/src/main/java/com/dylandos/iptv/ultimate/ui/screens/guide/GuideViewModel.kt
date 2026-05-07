package com.dylandos.iptv.ultimate.ui.screens.guide

import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.edit
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dylandos.iptv.ultimate.data.db.dao.EpgProgramDao
import com.dylandos.iptv.ultimate.data.db.entity.EpgProgramEntity
import com.dylandos.iptv.ultimate.data.filter.ContentFilterRepository
import com.dylandos.iptv.ultimate.data.model.XtreamCategory
import com.dylandos.iptv.ultimate.data.model.XtreamChannel
import com.dylandos.iptv.ultimate.data.model.XtreamEpgProgram
import com.dylandos.iptv.ultimate.data.network.XtreamRepository
import com.dylandos.iptv.ultimate.ui.screens.settings.SettingsViewModel
import com.dylandos.iptv.ultimate.ui.screens.settings.dataStore
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import com.dylandos.iptv.ultimate.data.util.sortCategories
import timber.log.Timber
import java.util.Date
import javax.inject.Inject

/**
 * DYLANDOS IPTV ULTIMATE — Guide (EPG) ViewModel
 *
 * Provides the data for the cable-style EPG grid:
 *   - Category list for the left rail
 *   - Channels + programs for the main grid
 *   - Current time window (starts at the top of the hour)
 *   - Window hours read from Settings DataStore (2/4/6/8h)
 *   - EPG row height mode read from Settings DataStore (Compact/Normal/Large)
 *   - EPG preloaded for first N rows (configurable, default 30)
 *   - D-pad channel navigation (zapUp / zapDown / setFocusedChannel)
 */
@HiltViewModel
class GuideViewModel @Inject constructor(
    private val xtreamRepository: XtreamRepository,
    private val contentFilterRepository: ContentFilterRepository,
    private val epgProgramDao: EpgProgramDao,
    @ApplicationContext private val context: Context
) : ViewModel() {

    private fun normalizeCategoryId(raw: String?): String = raw?.trim().orEmpty()

    private val _uiState = MutableStateFlow(GuideUiState())
    val uiState: StateFlow<GuideUiState> = _uiState.asStateFlow()

    private var epgLoadJob: Job? = null

    // ── D-pad channel navigation ──────────────────────────────────────────────

    fun setFocusedChannel(index: Int) {
        val state = _uiState.value
        if (state.filteredChannels.isEmpty()) {
            _uiState.value = state.copy(focusedChannelIndex = 0)
            return
        }
        val bounded = index.coerceIn(0, state.filteredChannels.lastIndex)
        _uiState.value = state.copy(focusedChannelIndex = bounded)
    }

    fun focusChannelByStreamId(streamId: Int) {
        val state = _uiState.value
        val idx = state.filteredChannels.indexOfFirst { it.streamId == streamId }
        if (idx >= 0) {
            _uiState.value = state.copy(focusedChannelIndex = idx)
        }
    }

    fun zapUp() {
        val state = _uiState.value
        if (state.filteredChannels.isEmpty()) return
        val newIndex = if (state.focusedChannelIndex <= 0)
            0 else state.focusedChannelIndex - 1
        _uiState.value = state.copy(focusedChannelIndex = newIndex)
        onVisibleChannelsChanged(newIndex, (newIndex + 15).coerceAtMost(state.filteredChannels.size - 1))
    }

    fun zapDown() {
        val state = _uiState.value
        if (state.filteredChannels.isEmpty()) return
        val newIndex = if (state.focusedChannelIndex >= state.filteredChannels.size - 1)
            state.filteredChannels.size - 1 else state.focusedChannelIndex + 1
        _uiState.value = state.copy(focusedChannelIndex = newIndex)
        onVisibleChannelsChanged(newIndex, (newIndex + 15).coerceAtMost(state.filteredChannels.size - 1))
    }

    /** Called by the Guide composable when the user scrolls. Loads EPG only for visible range. */
    fun onVisibleChannelsChanged(firstVisible: Int, lastVisible: Int) {
        val state = _uiState.value
        val channels = state.filteredChannels
        if (channels.isEmpty()) return
        // Expand viewport by 8 rows above and below for smooth pre-load
        val from = (firstVisible - 8).coerceAtLeast(0)
        val to   = (lastVisible  + 8).coerceAtMost(channels.size - 1)
        val viewportChannels = channels.subList(from, to + 1)
        // Only load EPG for channels we don't already have data for
        val missing = viewportChannels.filter { it.streamId !in state.epgData }
        if (missing.isEmpty()) return
        epgLoadJob?.cancel()
        epgLoadJob = viewModelScope.launch { loadEpg(missing) }
    }

    init {
        viewModelScope.launch {
            val prefs = context.dataStore.data.first()
            val hoursToShow = prefs[SettingsViewModel.KEY_GUIDE_HOURS] ?: 4
            val rowHeightMode = prefs[SettingsViewModel.KEY_GUIDE_ROW_HEIGHT] ?: "Normal"
            val epgPreload = prefs[SettingsViewModel.KEY_GUIDE_EPG_PRELOAD] ?: 30
            val showChNumbers = prefs[SettingsViewModel.KEY_GUIDE_SHOW_CH_NUM] ?: true
            val autoScroll = prefs[SettingsViewModel.KEY_GUIDE_AUTO_SCROLL] ?: true

            val now = System.currentTimeMillis()
            val hourStart = (now / 3_600_000L) * 3_600_000L
            _uiState.value = _uiState.value.copy(
                windowStartMs = hourStart,
                windowEndMs   = hourStart + hoursToShow * 3_600_000L,
                hoursToShow   = hoursToShow,
                rowHeightMode = rowHeightMode,
                epgPreloadRows = epgPreload,
                showChannelNumbers = showChNumbers,
                autoScrollToNow = autoScroll
            )
        }
    }

    /** Only loads if no channels are cached in memory. Preserves selected category on re-entry. */
    fun loadIfNeeded() {
        if (_uiState.value.channels.isNotEmpty() && !_uiState.value.isLoading) return
        load()
    }

    fun load() {
        if (!xtreamRepository.isConnected) {
            _uiState.value = _uiState.value.copy(
                error = "Not connected. Configure credentials in Settings."
            )
            return
        }
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, error = null)
            try {
                val categories = contentFilterRepository
                    .filterCategories(xtreamRepository.getLiveCategories().getOrDefault(emptyList()))
                val allCat = XtreamCategory("ALL", "All Channels", 0)
                val catList = listOf(allCat) + sortCategories(categories)

                val channels = contentFilterRepository
                    .filterChannels(xtreamRepository.getLiveStreams().getOrDefault(emptyList()))

                // Preserve the user’s selected category when doing a background refresh.
                // Only reset to ALL on the very first load (no channels loaded yet).
                val wasLoaded = _uiState.value.channels.isNotEmpty()
                val requestedCat = if (wasLoaded) _uiState.value.selectedCategoryId else "ALL"
                val normalizedRequested = normalizeCategoryId(requestedCat)
                val keepCatId = when {
                    normalizedRequested.isBlank() -> "ALL"
                    normalizedRequested == "ALL" -> "ALL"
                    catList.any { normalizeCategoryId(it.categoryId) == normalizedRequested } -> normalizedRequested
                    else -> "ALL"
                }
                val filtered  = if (keepCatId == "ALL") channels
                                 else channels.filter { normalizeCategoryId(it.categoryId) == keepCatId }

                val boundedFocusedIndex = if (filtered.isEmpty()) 0
                    else _uiState.value.focusedChannelIndex.coerceIn(0, filtered.lastIndex)

                _uiState.value = _uiState.value.copy(
                    categories = catList,
                    selectedCategoryId = keepCatId,
                    channels = channels,
                    filteredChannels = filtered,
                    focusedChannelIndex = boundedFocusedIndex,
                    isLoading = false
                )

                // Pre-warm EPG for the first configurable batch (default 30 rows)
                val preload = _uiState.value.epgPreloadRows.coerceAtLeast(20)
                loadEpg(channels.take(preload))

                // Kick off XMLTV background refresh (fills Room for 7-day data)
                viewModelScope.launch(Dispatchers.IO) { refreshXmltvIfNeeded() }

            } catch (e: Exception) {
                Timber.e(e, "Guide load failed")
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
        val filtered = if (activeCategoryId == "ALL") state.channels
                       else state.channels.filter { normalizeCategoryId(it.categoryId) == activeCategoryId }
        _uiState.value = state.copy(
            selectedCategoryId = activeCategoryId,
            filteredChannels = filtered,
            focusedChannelIndex = 0,
            epgData = emptyMap()  // clear so viewport reload will fetch fresh data
        )
        epgLoadJob?.cancel()
        val preload = state.epgPreloadRows.coerceAtLeast(20)
        epgLoadJob = viewModelScope.launch { loadEpg(filtered.take(preload)) }
    }

    /** Shift guide window forward by N hours (based on hoursToShow). */
    fun shiftForward() {
        val state = _uiState.value
        val shift = (state.hoursToShow / 2).coerceAtLeast(2).toLong() * 3_600_000L
        val newStart = state.windowStartMs + shift
        _uiState.value = state.copy(
            windowStartMs = newStart,
            windowEndMs   = newStart + state.hoursToShow * 3_600_000L
        )
    }

    /** Shift guide window back (not before current hour). */
    fun shiftBack() {
        val now = System.currentTimeMillis()
        val hourStart = (now / 3_600_000L) * 3_600_000L
        val state = _uiState.value
        val shift = (state.hoursToShow / 2).coerceAtLeast(2).toLong() * 3_600_000L
        val newStart = maxOf(hourStart, state.windowStartMs - shift)
        _uiState.value = state.copy(
            windowStartMs = newStart,
            windowEndMs   = newStart + state.hoursToShow * 3_600_000L
        )
    }

    /** Jump directly to NOW in the time window. */
    fun jumpToNow() {
        val state = _uiState.value
        val now = System.currentTimeMillis()
        val hourStart = (now / 3_600_000L) * 3_600_000L
        _uiState.value = state.copy(
            windowStartMs = hourStart,
            windowEndMs   = hourStart + state.hoursToShow * 3_600_000L
        )
    }

    private suspend fun loadEpg(channels: List<XtreamChannel>) {
        if (channels.isEmpty()) return
        try {
            val state       = _uiState.value
            val windowStart = state.windowStartMs
            val windowEnd   = state.windowEndMs

            // ── Try Room XMLTV data first (7-day, zero extra HTTP requests) ─────
            val roomMap     = mutableMapOf<Int, List<XtreamEpgProgram>>()
            val needsApiIds = mutableListOf<Int>()

            channels.forEach { channel ->
                val epgId = channel.epgChannelId
                if (!epgId.isNullOrBlank()) {
                    // Exact match first
                    var roomPrograms = epgProgramDao.getProgramsForWindow(epgId, windowStart, windowEnd)

                    // Fuzzy fallback: try lowercase, try without domain suffix, try with .us suffix
                    if (roomPrograms.isEmpty()) {
                        val fuzzyIds = buildFuzzyEpgIds(epgId)
                        for (fuzzyId in fuzzyIds) {
                            roomPrograms = epgProgramDao.getProgramsForWindow(fuzzyId, windowStart, windowEnd)
                            if (roomPrograms.isNotEmpty()) break
                        }
                    }

                    if (roomPrograms.isNotEmpty()) {
                        roomMap[channel.streamId] = roomPrograms.map { it.toXtreamEpgProgram() }
                        return@forEach
                    }
                }
                needsApiIds.add(channel.streamId)
            }

            // ── Channels with no Room data fall back to short EPG API ─────────
            val apiMap = if (needsApiIds.isNotEmpty()) {
                val limit = (state.hoursToShow * 4).coerceAtLeast(16)
                xtreamRepository.batchShortEpg(needsApiIds, limit = limit)
            } else emptyMap()

            val combined = roomMap + apiMap
            val current  = _uiState.value
            _uiState.value = current.copy(epgData = current.epgData + combined)
        } catch (e: Exception) {
            Timber.w("Guide EPG load failed: ${e.message}")
        }
    }

    /**
     * Build fuzzy fallback EPG channel ID candidates for matching against XMLTV data.
     * Handles common mismatches: "CNN" vs "CNN.us", "BBC ONE" vs "bbcone.uk", etc.
     */
    private fun buildFuzzyEpgIds(epgId: String): List<String> {
        val lower = epgId.lowercase()
        val noSuffix = lower.substringBefore(".").substringBefore(" ")
        return listOf(
            lower,
            noSuffix,
            "$noSuffix.us",
            "$noSuffix.uk",
            epgId.replace(" ", "").lowercase(),
            epgId.replace(" ", "_").lowercase()
        ).distinct()
    }

    /**
     * Fetch full XMLTV EPG using a time-based freshness check (4-hour TTL).
     * Falls back to short EPG API for channels without Room data.
     * Runs entirely on IO dispatcher. Called after initial channel load.
     */
    private suspend fun refreshXmltvIfNeeded() {
        val now = System.currentTimeMillis()
        val fourHoursAgo = now - 4 * 3_600_000L

        // Prune programs that ended >1 hour ago to keep DB lean
        epgProgramDao.deleteOlderThan(now - 3_600_000L)

        // Time-based freshness: skip if we already have a large amount of fresh data
        // "fresh" = more than 1000 programs AND the oldest future program was inserted recently
        val programCount = epgProgramDao.count()
        val lastFetch = context.dataStore.data.first()[KEY_XMLTV_LAST_FETCH_MS] ?: 0L
        val fetchIsStale = (now - lastFetch) > 4 * 3_600_000L

        if (programCount > 1000 && !fetchIsStale) {
            Timber.d("XMLTV EPG: Room has $programCount fresh programs, skipping fetch (lastFetch=${lastFetch})")
            return
        }
        Timber.d("XMLTV EPG: fetching… (count=$programCount, stale=$fetchIsStale)")
        val programs = xtreamRepository.fetchXmltvEpg()
        if (programs.isNotEmpty()) {
            epgProgramDao.insertAll(programs)
            // Record fetch timestamp in DataStore so freshness check works across restarts
            context.dataStore.edit { prefs ->
                prefs[KEY_XMLTV_LAST_FETCH_MS] = System.currentTimeMillis()
            }
            Timber.i("XMLTV EPG stored: ${programs.size} programs")
            // Reload EPG for all visible channels with fresh Room data
            val state   = _uiState.value
            val preload = state.epgPreloadRows.coerceAtLeast(20)
            // Clear cached EPG data so fresh data is displayed
            _uiState.value = state.copy(epgData = emptyMap())
            loadEpg(state.filteredChannels.take(preload))
        } else {
            // XMLTV failed (large file timeout, server issue) — aggressively fall back to short EPG API
            // for ALL channels in the filtered list, not just first 30
            Timber.w("XMLTV EPG: fetch returned 0 programs, falling back to batchShortEpg for all channels")
            val state = _uiState.value
            val allIds = state.filteredChannels.map { it.streamId }
            val epgMap = xtreamRepository.batchShortEpg(allIds, limit = 8)
            val current = _uiState.value
            _uiState.value = current.copy(epgData = current.epgData + epgMap)
        }
    }

    /**
     * Force a full XMLTV EPG re-fetch (e.g. called from Guide toolbar refresh button).
     * Clears Room first so refreshXmltvIfNeeded() will always re-fetch.
     */
    fun refreshXmltvEpg() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                epgProgramDao.deleteOlderThan(Long.MAX_VALUE) // clear all
                // Reset the freshness timestamp so the fetch is always triggered
                context.dataStore.edit { prefs -> prefs[KEY_XMLTV_LAST_FETCH_MS] = 0L }
                refreshXmltvIfNeeded()
            } catch (e: Exception) {
                Timber.e(e, "XMLTV EPG refresh failed")
            }
        }
    }

    companion object {
        val KEY_XMLTV_LAST_FETCH_MS = androidx.datastore.preferences.core.longPreferencesKey("xmltv_last_fetch_ms")
    }
}

// ── Extension: EpgProgramEntity → XtreamEpgProgram (compatible format for UI) ──

private fun EpgProgramEntity.toXtreamEpgProgram() = XtreamEpgProgram(
    id             = this.id.toString(),
    epgId          = this.channelId,
    title          = this.title,
    lang           = null,
    start          = "",
    end            = "",
    description    = this.description,
    channelId      = this.channelId,
    startTimestamp = this.startTime / 1000L,
    stopTimestamp  = this.endTime  / 1000L,
    nowPlaying     = 0,
    hasArchive     = 0
)

data class GuideUiState(
    val categories: List<XtreamCategory> = emptyList(),
    val selectedCategoryId: String = "ALL",
    val channels: List<XtreamChannel> = emptyList(),
    val filteredChannels: List<XtreamChannel> = emptyList(),
    val epgData: Map<Int, List<XtreamEpgProgram>> = emptyMap(),
    val windowStartMs: Long = 0L,
    val windowEndMs: Long = 0L,
    /** Currently D-pad-focused channel row index (0-based into filteredChannels). */
    val focusedChannelIndex: Int = 0,
    // Settings-driven display config
    val hoursToShow: Int = 4,
    val rowHeightMode: String = "Normal",        // "Compact" | "Normal" | "Large"
    val epgPreloadRows: Int = 30,
    val showChannelNumbers: Boolean = true,
    val autoScrollToNow: Boolean = true,
    val isLoading: Boolean = false,
    val error: String? = null
)
