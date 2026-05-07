package com.dylandos.iptv.ultimate.ui.screens.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dylandos.iptv.ultimate.data.db.dao.WatchHistoryDao
import com.dylandos.iptv.ultimate.data.filter.ContentFilterRepository
import com.dylandos.iptv.ultimate.data.model.XtreamChannel
import com.dylandos.iptv.ultimate.data.model.XtreamMovie
import com.dylandos.iptv.ultimate.data.model.XtreamSeries
import com.dylandos.iptv.ultimate.data.network.XtreamRepository
import com.dylandos.iptv.ultimate.ui.navigation.Screen
import com.dylandos.iptv.ultimate.ui.navigation.buildSeriesPlayerRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SearchResults(
    val channels: List<XtreamChannel> = emptyList(),
    val movies: List<XtreamMovie> = emptyList(),
    val series: List<XtreamSeries> = emptyList(),
    val isLoading: Boolean = false,
    val error: String? = null
)

@HiltViewModel
class SearchViewModel @Inject constructor(
    private val xtreamRepository: XtreamRepository,
    private val contentFilterRepository: ContentFilterRepository,
    private val watchHistoryDao: WatchHistoryDao
) : ViewModel() {

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val _results = MutableStateFlow(SearchResults())
    val results: StateFlow<SearchResults> = _results.asStateFlow()

    // All content loaded once for instant search
    private var allChannels: List<XtreamChannel> = emptyList()
    private var allMovies: List<XtreamMovie> = emptyList()
    private var allSeries: List<XtreamSeries> = emptyList()
    private var contentLoaded = false

    init {
        @OptIn(FlowPreview::class)
        _query
            .debounce(300)
            .onEach { q -> performSearch(q.trim()) }
            .launchIn(viewModelScope)
    }

    fun setQuery(q: String) { _query.value = q }

    fun loadContent() {
        if (contentLoaded) return
        viewModelScope.launch {
            _results.value = _results.value.copy(isLoading = true)
            try {
                allChannels = contentFilterRepository
                    .filterChannels(xtreamRepository.getLiveStreams().getOrDefault(emptyList()))
                allMovies = contentFilterRepository
                    .filterMovies(xtreamRepository.getVodStreams().getOrDefault(emptyList()))
                allSeries = contentFilterRepository
                    .filterSeries(xtreamRepository.getSeries().getOrDefault(emptyList()))
                contentLoaded = true
                _results.value = _results.value.copy(isLoading = false)
                if (_query.value.isNotBlank()) performSearch(_query.value)
            } catch (e: Exception) {
                _results.value = _results.value.copy(isLoading = false, error = e.message)
            }
        }
    }

    private fun performSearch(query: String) {
        if (query.isBlank()) {
            _results.value = SearchResults()
            return
        }
        val q = query.lowercase()
        _results.value = SearchResults(
            channels = allChannels.filter { it.name.lowercase().contains(q) }.take(50),
            movies   = allMovies.filter { it.name.lowercase().contains(q) }.take(50),
            series   = allSeries.filter { it.name.lowercase().contains(q) }.take(50),
            isLoading = false
        )
    }

    /** Use full channel list for zapping (same as live TV + home rails). */
    fun prepareChannelPlayback(ch: XtreamChannel) {
        val idx = allChannels.indexOfFirst { it.streamId == ch.streamId }
        xtreamRepository.liveChannelList = allChannels
        xtreamRepository.liveChannelIndex = if (idx >= 0) idx else 0
    }

    fun playerRouteVod(movie: XtreamMovie): String =
        Screen.Player.createRoute("vod", movie.streamId.toString(), movie.containerExtension ?: "mp4")

    fun openSeriesInPlayer(series: XtreamSeries, onRoute: (String) -> Unit, onFailure: (() -> Unit)? = null) {
        viewModelScope.launch {
            val route = buildSeriesPlayerRoute(series, xtreamRepository, watchHistoryDao)
            if (route != null) onRoute(route)
            else onFailure?.invoke()
        }
    }
}
