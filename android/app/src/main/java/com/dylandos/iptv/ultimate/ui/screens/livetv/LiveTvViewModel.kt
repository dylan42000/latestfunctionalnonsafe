package com.dylandos.iptv.ultimate.ui.screens.livetv

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dylandos.iptv.ultimate.data.db.dao.ChannelDao
import com.dylandos.iptv.ultimate.data.db.entity.ChannelEntity
import com.dylandos.iptv.ultimate.data.filter.ContentFilterRepository
import com.dylandos.iptv.ultimate.data.model.XtreamCategory
import com.dylandos.iptv.ultimate.data.model.XtreamChannel
import com.dylandos.iptv.ultimate.data.model.XtreamEpgProgram
import com.dylandos.iptv.ultimate.data.network.XtreamRepository
import com.dylandos.iptv.ultimate.data.util.sortCategories
import com.dylandos.iptv.ultimate.ui.screens.settings.dataStore
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

/**
 * DYLANDOS IPTV ULTIMATE — Live TV ViewModel
 *
 * Loads categories, channels, and short EPG (now/next) for each channel.
 * Room DB persistence: channels cached to disk so app starts instantly even offline.
 * Background refresh: if cache is older than ROOM_CACHE_TTL_MS the network is hit
 *   while Room data is shown immediately — a subtle "Refreshing…" badge is shown.
 */
@HiltViewModel
class LiveTvViewModel @Inject constructor(
    private val xtreamRepository: XtreamRepository,
    private val contentFilterRepository: ContentFilterRepository,
    private val channelDao: ChannelDao,
    @ApplicationContext private val context: Context
) : ViewModel() {

    private fun normalizeCategoryId(raw: String?): String = raw?.trim().orEmpty()

    private fun categoryMatches(channelCategoryId: String?, selectedCategoryId: String): Boolean {
        return normalizeCategoryId(channelCategoryId) == normalizeCategoryId(selectedCategoryId)
    }

    private val KEY_HIDDEN_LIVE  = stringSetPreferencesKey("hidden_live_categories")
    private val KEY_US_FIRST_LIVE = booleanPreferencesKey("us_en_first_live")

    /** 30-minute Room cache TTL — short enough to stay fresh, long enough to skip network on re-entry */
    private val ROOM_CACHE_TTL_MS = 30 * 60 * 1_000L

    private val _uiState = MutableStateFlow(LiveTvUiState())
    val uiState: StateFlow<LiveTvUiState> = _uiState.asStateFlow()

    // ── Category-name resolution via combined flows ───────────────────────────
    // _rawChannels: updated each time channels are loaded (Room or network)
    // _serverCats:  updated each time category names are fetched from the server
    // The combine collector rebuilds _uiState.categories whenever either changes,
    // guaranteeing real display names — never raw numeric IDs — on every entry.
    private val _rawChannels = MutableStateFlow<List<XtreamChannel>>(emptyList())
    private val _serverCats  = MutableStateFlow<List<XtreamCategory>>(emptyList())

    init {
        viewModelScope.launch {
            combine(_rawChannels, _serverCats) { ch, cats -> ch to cats }
                .collect { (channels, serverCats) ->
                    if (channels.isEmpty()) return@collect
                    val prefs     = context.dataStore.data.first()
                    val hiddenIds = prefs[KEY_HIDDEN_LIVE]     ?: emptySet()
                    val usFirst   = prefs[KEY_US_FIRST_LIVE] ?: true
                    val updated   = buildCategoryList(channels, hiddenIds, usFirst, serverCats)
                    _uiState.update { it.copy(categories = updated) }
                }
        }
    }

    private var epgJob: Job? = null
    private var viewportEpgJob: Job? = null

    fun loadChannels(forceRefresh: Boolean = false) {
        // Skip if already loaded and data is fresh (in-memory cache + ViewModel not cleared)
        if (!forceRefresh && _uiState.value.channels.isNotEmpty() && !_uiState.value.isLoading) return
        if (!xtreamRepository.isConnected) {
            _uiState.value = _uiState.value.copy(
                error = "Not connected. Configure Xtream credentials in Settings."
            )
            return
        }
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, error = null)
            val prefs = context.dataStore.data.first()
            val hiddenIds = prefs[KEY_HIDDEN_LIVE] ?: emptySet()
            val usFirst   = prefs[KEY_US_FIRST_LIVE] ?: true

            // Track whether we already have data (re-entry vs first load)
            val wasLoaded = _uiState.value.channels.isNotEmpty()
            val keepCatId = _uiState.value.selectedCategoryId

            // ── Step 1: show Room cached channels instantly ─────────────────────
            val lastFetchedAt = channelDao.getLastFetchedAt()
            val cachedRows    = channelDao.getAllChannelsOnce()
            val cacheIsStale  = System.currentTimeMillis() - lastFetchedAt > ROOM_CACHE_TTL_MS

            if (cachedRows.isNotEmpty()) {
                val cachedChannels = contentFilterRepository.filterChannels(cachedRows.map { it.toModel() })
                // Use _serverCats (populated on previous visits) for immediate correct names.
                // On first load _serverCats is empty -> raw IDs briefly -> corrected below.
                val categories = buildCategoryList(cachedChannels, hiddenIds, usFirst, _serverCats.value)
                // Preserve selected category if re-entering screen; only reset on very first load
                val requestedCat = if (wasLoaded) normalizeCategoryId(keepCatId) else "ALL"
                val catId = when {
                    requestedCat.isBlank() -> "ALL"
                    requestedCat == "ALL" -> "ALL"
                    categories.any { normalizeCategoryId(it.categoryId) == requestedCat } -> requestedCat
                    else -> "ALL"
                }
                val filtered = if (catId == "ALL") cachedChannels
                               else cachedChannels.filter { categoryMatches(it.categoryId, catId) }
                val boundedFocused = if (filtered.isEmpty()) 0
                    else _uiState.value.focusedChannelIndex.coerceIn(0, filtered.lastIndex)
                _uiState.value = _uiState.value.copy(
                    categories = categories,
                    selectedCategoryId = catId,
                    channels = cachedChannels,
                    filteredChannels = filtered,
                    focusedChannelIndex = boundedFocused,
                    isLoading = false,
                    isRefreshing = cacheIsStale
                )
                // Emit to combine so the collector applies correct names once _serverCats arrives.
                _rawChannels.value = cachedChannels
                // Cap initial EPG at 40 channels — onVisibleChannelsChanged handles the rest
                loadEpgForChannels(filtered.take(40))
            }

            // Always fetch category names — lightweight call, ensures combine has real names
            // even when the channel cache is fresh. _serverCats is reused on re-entry.
            try {
                val serverCats = contentFilterRepository
                    .filterCategories(xtreamRepository.getLiveCategories().getOrDefault(emptyList()))
                if (serverCats.isNotEmpty()) {
                    _serverCats.value = serverCats  // triggers combine -> _uiState.categories updated
                }
            } catch (e: Exception) {
                Timber.w("Category name refresh failed: ${e.message}")
            }

            if (!cacheIsStale && cachedRows.isNotEmpty()) return@launch
            

            // ── Step 2: fetch from network (cold start or stale cache) ──────────
            try {
                val freshChannels = contentFilterRepository
                    .filterChannels(xtreamRepository.getLiveStreams().getOrDefault(emptyList()))
                if (freshChannels.isNotEmpty()) {
                    val now = System.currentTimeMillis()
                    channelDao.insertAll(freshChannels.map { it.toEntity(now) })

                    // Emit to combine - _serverCats already populated above, so combine
                    // fires immediately with correct category names.
                    _rawChannels.value = freshChannels
                    // Preserve user's current category when refreshing stale cache
                    val categories = buildCategoryList(freshChannels, hiddenIds, usFirst, _serverCats.value)
                    val requestedCat = normalizeCategoryId(_uiState.value.selectedCategoryId)
                    val catId = when {
                        requestedCat.isBlank() -> "ALL"
                        requestedCat == "ALL" -> "ALL"
                        categories.any { normalizeCategoryId(it.categoryId) == requestedCat } -> requestedCat
                        else -> "ALL"
                    }
                    val filtered = if (catId == "ALL") freshChannels
                                   else freshChannels.filter { categoryMatches(it.categoryId, catId) }
                    val boundedFocused = if (filtered.isEmpty()) 0
                        else _uiState.value.focusedChannelIndex.coerceIn(0, filtered.lastIndex)
                    _uiState.value = _uiState.value.copy(
                        categories = categories,
                        selectedCategoryId = catId,
                        channels = freshChannels,
                        filteredChannels = filtered,
                        focusedChannelIndex = boundedFocused,
                        isLoading = false,
                        isRefreshing = false
                    )
                    epgJob?.cancel()
                    // Cap fresh-network EPG load to first 40 channels; viewport scroll handles rest
                    loadEpgForChannels(filtered.take(40))
                }
            } catch (e: Exception) {
                Timber.e(e, "Failed to fetch live channels from network")
                // Only show error if we had no cached data at all
                if (cachedRows.isEmpty()) {
                    _uiState.value = _uiState.value.copy(
                        error = e.message ?: "Unknown error",
                        isLoading = false,
                        isRefreshing = false
                    )
                } else {
                    _uiState.value = _uiState.value.copy(isRefreshing = false)
                }
            }
        }
    }

    private fun buildCategoryList(
        channels: List<XtreamChannel>,
        hiddenIds: Set<String>,
        usFirst: Boolean,
        serverCategories: List<XtreamCategory> = emptyList()
    ): List<XtreamCategory> {
        // Use server-provided category names when available; fall back to categoryId as name.
        // IMPORTANT: Do NOT filter out numeric names — many providers use numeric category names.
        val nameMap = serverCategories.associate { normalizeCategoryId(it.categoryId) to it.categoryName }
        val rawCategories = channels
            .mapNotNull { ch ->
                val id = normalizeCategoryId(ch.categoryId).takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                // Use server name if non-blank, otherwise display the raw category ID
                val name = nameMap[id]?.takeIf { it.isNotBlank() } ?: id
                XtreamCategory(id, name, 0)
            }
            .distinctBy { normalizeCategoryId(it.categoryId) }
        val allCat = XtreamCategory("ALL", "All Channels", 0)
        return listOf(allCat) + sortCategories(rawCategories, hiddenIds, usFirst)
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
                       else state.channels.filter { categoryMatches(it.categoryId, activeCategoryId) }
        _uiState.value = state.copy(
            selectedCategoryId = activeCategoryId,
            filteredChannels = filtered,
            focusedChannelIndex = 0,
            epgData = emptyMap()
        )
        epgJob?.cancel()
        // Cap initial EPG load to 40 channels — prevents sending 500+ concurrent requests
        // when switching to a large category. onVisibleChannelsChanged() handles the rest
        // incrementally as the user scrolls, keeping the server load manageable.
        epgJob = viewModelScope.launch { loadEpgForChannels(filtered.take(40)) }
    }

    fun onVisibleChannelsChanged(firstVisible: Int, lastVisible: Int) {
        val state = _uiState.value
        val channels = state.filteredChannels
        if (channels.isEmpty()) return
        val from = (firstVisible - 5).coerceAtLeast(0)
        val to   = (lastVisible  + 5).coerceAtMost(channels.size - 1)
        val viewportChannels = channels.subList(from, to + 1)
        // Only fetch EPG for channels not already in the map
        val missing = viewportChannels.filter { !state.epgData.containsKey(it.streamId) }
        if (missing.isEmpty()) return
        viewportEpgJob?.cancel()
        viewportEpgJob = viewModelScope.launch {
            try {
                val ids = missing.map { it.streamId }
                val epgMap = xtreamRepository.batchShortEpg(ids, limit = 2)
                val cur = _uiState.value
                _uiState.value = cur.copy(epgData = cur.epgData + epgMap)
            } catch (e: Exception) {
                Timber.w("Viewport EPG load failed: ${e.message}")
            }
        }
    }

    private suspend fun loadEpgForChannels(channels: List<XtreamChannel>) {
        try {
            val existing = _uiState.value.epgData.keys
            val ids = channels.map { it.streamId }.filterNot { it in existing }
            if (ids.isEmpty()) return
            val epgMap = xtreamRepository.batchShortEpg(ids, limit = 2)
            val current = _uiState.value
            _uiState.value = current.copy(epgData = current.epgData + epgMap)
        } catch (e: Exception) {
            Timber.w("EPG batch load failed: ${e.message}")
        }
    }

    fun zapUp() {
        val state = _uiState.value
        if (state.filteredChannels.isEmpty()) return
        val newIndex = if (state.focusedChannelIndex <= 0)
            state.filteredChannels.size - 1 else state.focusedChannelIndex - 1
        _uiState.value = state.copy(focusedChannelIndex = newIndex)
    }

    fun zapDown() {
        val state = _uiState.value
        if (state.filteredChannels.isEmpty()) return
        val newIndex = if (state.focusedChannelIndex >= state.filteredChannels.size - 1)
            0 else state.focusedChannelIndex + 1
        _uiState.value = state.copy(focusedChannelIndex = newIndex)
    }

    fun setFocusedChannel(index: Int) {
        val state = _uiState.value
        if (state.filteredChannels.isEmpty()) {
            _uiState.value = state.copy(focusedChannelIndex = 0)
            return
        }
        _uiState.value = state.copy(
            focusedChannelIndex = index.coerceIn(0, state.filteredChannels.lastIndex)
        )
    }

    /**
     * Called before navigating to PlayerScreen so the player can zap channels.
     * Stores the current filtered list and the selected index in XtreamRepository.
     */
    fun setActiveChannel(index: Int) {
        val state = _uiState.value
        xtreamRepository.liveChannelList  = state.filteredChannels
        xtreamRepository.liveChannelIndex = index
    }

    // ── Channel Number Jump ───────────────────────────────────────────────────

    private var numberJumpJob: Job? = null

    /**
     * Called when a numeric key (0-9) is pressed on the TV remote.
     * Accumulates digits (max 4) and shows the channel-number overlay.
     * After 1.5 s of no new input the channel list scrolls to the matching channel.
     */
    fun onNumberKeyPressed(digit: Char) {
        val newInput = (_uiState.value.channelNumberInput + digit).takeLast(4)
        _uiState.value = _uiState.value.copy(
            channelNumberInput = newInput,
            showChannelJumpOverlay = true
        )
        numberJumpJob?.cancel()
        numberJumpJob = viewModelScope.launch {
            delay(1_500)
            jumpToChannelNumber(newInput.toIntOrNull() ?: return@launch)
            _uiState.value = _uiState.value.copy(
                channelNumberInput = "",
                showChannelJumpOverlay = false
            )
        }
    }

    private fun jumpToChannelNumber(num: Int) {
        val state = _uiState.value
        // Exact match first
        var targetIdx = state.filteredChannels.indexOfFirst { it.num == num }
        if (targetIdx < 0) {
            // Fuzzy: nearest channel number
            val closest = state.filteredChannels.minByOrNull { kotlin.math.abs(it.num - num) }
            targetIdx = state.filteredChannels.indexOf(closest)
        }
        if (targetIdx >= 0) {
            _uiState.value = state.copy(focusedChannelIndex = targetIdx)
            Timber.d("Channel jump: typed $num → index $targetIdx (ch ${state.filteredChannels[targetIdx].num})")
        }
    }
}

data class LiveTvUiState(
    val categories: List<XtreamCategory> = emptyList(),
    val selectedCategoryId: String = "ALL",
    val channels: List<XtreamChannel> = emptyList(),
    val filteredChannels: List<XtreamChannel> = emptyList(),
    val epgData: Map<Int, List<XtreamEpgProgram>> = emptyMap(),
    val focusedChannelIndex: Int = 0,
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,  // true when Room cache is showing but network refresh is running
    val error: String? = null,
    /** Digits typed on the remote number pad — shown in the channel-jump overlay. */
    val channelNumberInput: String = "",
    /** True while the user is typing a channel number (overlay visible). */
    val showChannelJumpOverlay: Boolean = false
)

// ── Extension helpers ─────────────────────────────────────────────────────────

private fun ChannelEntity.toModel() = XtreamChannel(
    num          = streamId,
    name         = name,
    streamType   = streamType,
    streamId     = streamId,
    streamIcon   = icon,
    epgChannelId = epgChannelId,
    added        = null,
    categoryId   = categoryId,
    customSid    = null,
    tvArchive    = if (hasArchive) 1 else 0,
    directSource = null
)

private fun XtreamChannel.toEntity(fetchedAt: Long) = ChannelEntity(
    streamId      = streamId,
    name          = name,
    categoryId    = categoryId ?: "ALL",
    icon          = streamIcon,
    epgChannelId  = epgChannelId,
    streamType    = streamType,
    hasArchive    = tvArchive > 0,
    lastFetchedAt = fetchedAt
)
