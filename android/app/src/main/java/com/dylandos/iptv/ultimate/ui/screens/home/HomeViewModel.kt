package com.dylandos.iptv.ultimate.ui.screens.home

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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

data class HomeStats(
    val liveChannels: Int = 0,
    val movies: Int = 0,
    val series: Int = 0,
    val isLoading: Boolean = true,
    val isLoaded: Boolean = false,
    val error: String? = null
)

/** Netflix-style home content for hero banner + content rails. */
data class HomeContent(
    val featured: List<XtreamMovie> = emptyList(),
    val liveNow: List<XtreamChannel> = emptyList(),
    val topMovies: List<XtreamMovie> = emptyList(),
    val topSeries: List<XtreamSeries> = emptyList(),
    val recentMovies: List<XtreamMovie> = emptyList(),
    val isLoaded: Boolean = false
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val xtreamRepository: XtreamRepository,
    private val contentFilterRepository: ContentFilterRepository,
    private val watchHistoryDao: WatchHistoryDao
) : ViewModel() {

    private val _stats = MutableStateFlow(HomeStats())
    val stats: StateFlow<HomeStats> = _stats.asStateFlow()

    private val _content = MutableStateFlow(HomeContent())
    val content: StateFlow<HomeContent> = _content.asStateFlow()

    /**
     * Single network pass: fetches live + VOD + series lists once, then
     * fills the stats bar and all content rails. Avoids the previous 6x duplicate fetches.
     */
    fun loadHomeData() {
        if (_stats.value.isLoaded && _content.value.isLoaded) return
        viewModelScope.launch {
            if (!xtreamRepository.isConnected) {
                _stats.value = HomeStats(
                    isLoading = false,
                    isLoaded = false,
                    error = "Not connected. Login from Settings to load Home content."
                )
                return@launch
            }
            _stats.value = HomeStats(isLoading = true)
            try {
                val liveD = async { runCatching { xtreamRepository.getLiveStreams().getOrDefault(emptyList()) }.getOrDefault(emptyList()) }
                val vodD = async { runCatching { xtreamRepository.getVodStreams().getOrDefault(emptyList()) }.getOrDefault(emptyList()) }
                val seriesD = async { runCatching { xtreamRepository.getSeries().getOrDefault(emptyList()) }.getOrDefault(emptyList()) }
                val allLive = contentFilterRepository.filterChannels(liveD.await())
                val allMovies = contentFilterRepository.filterMovies(vodD.await())
                val allSeries = contentFilterRepository.filterSeries(seriesD.await())

                _stats.value = HomeStats(
                    liveChannels = allLive.size,
                    movies = allMovies.size,
                    series = allSeries.size,
                    isLoading = false,
                    isLoaded = true
                )
                // Heavy sort/filter on Default dispatcher so first frame is faster on large M3U lists
                val built = withContext(Dispatchers.Default) {
                    val topMovies = allMovies.sortedByDescending { it.rating5Based }.take(30)
                    val topSeries = allSeries.sortedByDescending { it.rating5Based }.take(30)
                    val liveNow = allLive.sortedBy { it.num }.take(30)
                    val featured = topMovies.asSequence().filter { !it.streamIcon.isNullOrBlank() }.take(6).toList()
                    val recentMovies = allMovies.asSequence()
                        .filter { !it.added.isNullOrBlank() }
                        .sortedByDescending { it.added }
                        .take(30)
                        .toList()
                    HomeContent(
                        featured = featured,
                        liveNow = liveNow,
                        topMovies = topMovies,
                        topSeries = topSeries,
                        recentMovies = recentMovies,
                        isLoaded = true
                    )
                }
                _content.value = built
                Timber.d("Home data loaded: Live=%d Movies=%d Series=%d", allLive.size, allMovies.size, allSeries.size)
            } catch (e: Exception) {
                Timber.e(e, "HomeViewModel: failed to load home data")
                _stats.value = HomeStats(isLoading = false, isLoaded = false, error = "Could not load content: ${e.message}")
            }
        }
    }

    /**
     * Sets the channel zapping list for the player (same as Live TV before navigating to player).
     */
    fun setLiveZapForRail(channelsInRail: List<XtreamChannel>, selected: XtreamChannel) {
        val idx = channelsInRail.indexOfFirst { it.streamId == selected.streamId }
        xtreamRepository.liveChannelList = channelsInRail
        xtreamRepository.liveChannelIndex = if (idx >= 0) idx else 0
    }

    fun playMovieRoute(movie: XtreamMovie): String =
        Screen.Player.createRoute("vod", movie.streamId.toString(), movie.containerExtension ?: "mp4")

    /**
     * Async: fetches series info and returns a player route, or null on failure.
     */
    fun playSeriesFromRail(series: XtreamSeries, onRoute: (String) -> Unit, onFailure: (() -> Unit)? = null) {
        viewModelScope.launch {
            val route = buildSeriesPlayerRoute(series, xtreamRepository, watchHistoryDao)
            if (route != null) onRoute(route)
            else onFailure?.invoke()
        }
    }
}
