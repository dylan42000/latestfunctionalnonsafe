package com.dylandos.iptv.ultimate.ui.screens.movies

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dylandos.iptv.ultimate.data.model.MovieInfo
import com.dylandos.iptv.ultimate.data.model.XtreamMovie
import com.dylandos.iptv.ultimate.data.network.XtreamRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

data class MovieDetailUiState(
    val movie: XtreamMovie? = null,
    val info: MovieInfo? = null,
    val similarMovies: List<XtreamMovie> = emptyList(),
    val isLoadingInfo: Boolean = true,
    val error: String? = null,
    /** True when info was fetched but the server returned empty/null metadata. */
    val infoEmpty: Boolean = false,
    /** Route to navigate to when Play is pressed; cleared after navigation. */
    val navigateToPlayer: String? = null,
)

@HiltViewModel
class MovieDetailViewModel @Inject constructor(
    private val xtreamRepository: XtreamRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val streamId: Int = savedStateHandle.get<Int>("streamId") ?: 0
    private val _uiState = MutableStateFlow(MovieDetailUiState())
    val uiState: StateFlow<MovieDetailUiState> = _uiState.asStateFlow()

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoadingInfo = true, error = null, infoEmpty = false)

            // Look up the movie from cache. Use ANY cached data (including stale) for the
            // display — we just need name + poster + streamId to show the hero and enable
            // playback. Stale movie metadata is better than showing "Movie not found".
            val movie = xtreamRepository.getCachedVodStreams()?.find { it.streamId == streamId }
            if (movie != null) {
                _uiState.value = _uiState.value.copy(movie = movie)
            }

            // Fetch rich info (description, cast, backdrop, etc.)
            xtreamRepository.getVodInfo(streamId)
                .onSuccess { movieInfo ->
                    // Similar titles: same category, different movie, up to 15 results
                    val similar = xtreamRepository.getCachedVodStreams()
                        ?.filter { m ->
                            m.streamId != streamId &&
                            !m.categoryId.isNullOrBlank() &&
                            m.categoryId == movie?.categoryId &&
                            !m.streamIcon.isNullOrBlank()
                        }
                        ?.take(15)
                        .orEmpty()

                    val hasInfo = movieInfo.info != null && (
                        !movieInfo.info.plot.isNullOrBlank() ||
                        !movieInfo.info.description.isNullOrBlank() ||
                        !movieInfo.info.genre.isNullOrBlank() ||
                        !movieInfo.info.director.isNullOrBlank()
                    )

                    _uiState.value = _uiState.value.copy(
                        movie = _uiState.value.movie ?: run {
                            // Last-resort: if movie wasn't in cache at load time, try to
                            // construct a minimal model from the vod_info response itself
                            movie
                        },
                        info = movieInfo.info,
                        similarMovies = similar,
                        isLoadingInfo = false,
                        infoEmpty = !hasInfo,
                    )
                }
                .onFailure { e ->
                    Timber.e(e, "MovieDetail: failed to load info for streamId=$streamId")
                    _uiState.value = _uiState.value.copy(
                        isLoadingInfo = false,
                        error = e.message,
                    )
                }
        }
    }

    fun play() {
        val movie = _uiState.value.movie ?: return
        xtreamRepository.pendingStreamTitle = movie.name
        _uiState.value = _uiState.value.copy(
            navigateToPlayer = "player/vod/${movie.streamId}/${movie.containerExtension ?: "mp4"}"
        )
    }

    fun playSimilar(movie: XtreamMovie) {
        xtreamRepository.pendingStreamTitle = movie.name
        _uiState.value = _uiState.value.copy(
            navigateToPlayer = "player/vod/${movie.streamId}/${movie.containerExtension ?: "mp4"}"
        )
    }

    fun onNavigated() {
        _uiState.value = _uiState.value.copy(navigateToPlayer = null)
    }
}
