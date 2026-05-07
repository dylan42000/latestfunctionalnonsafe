package com.dylandos.iptv.ultimate.ui.screens.favorites

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import com.dylandos.iptv.ultimate.data.db.dao.FavoriteDao
import com.dylandos.iptv.ultimate.data.db.entity.FavoriteEntity
import com.dylandos.iptv.ultimate.ui.focus.dylandosFocusable
import com.dylandos.iptv.ultimate.ui.navigation.Screen
import com.dylandos.iptv.ultimate.ui.theme.*
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

// ── ViewModel ────────────────────────────────────────────────────────────────

@HiltViewModel
class FavoritesViewModel @Inject constructor(
    private val favoriteDao: FavoriteDao
) : ViewModel() {

    /** All favorites streamed live from Room — updates automatically on add/remove. */
    val favorites: StateFlow<List<FavoriteEntity>> = favoriteDao.getAllFavorites()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val liveFavorites: StateFlow<List<FavoriteEntity>> = favorites
        .map { list -> list.filter { it.streamType == "live" } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val vodFavorites: StateFlow<List<FavoriteEntity>> = favorites
        .map { list -> list.filter { it.streamType == "vod" } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val seriesFavorites: StateFlow<List<FavoriteEntity>> = favorites
        .map { list -> list.filter { it.streamType == "series" } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun removeFavorite(streamId: Int, streamType: String) {
        viewModelScope.launch {
            favoriteDao.deleteByStreamId(streamId, streamType)
        }
    }
}

// ── Screen ───────────────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FavoritesScreen(
    navController: NavController,
    viewModel: FavoritesViewModel = hiltViewModel()
) {
    val liveList   by viewModel.liveFavorites.collectAsState()
    val vodList    by viewModel.vodFavorites.collectAsState()
    val seriesList by viewModel.seriesFavorites.collectAsState()

    // Section tabs: All | Live TV | Movies | Series
    val tabs = listOf("All", "Live TV", "Movies", "Series")
    var selectedTab by remember { mutableIntStateOf(0) }

    val displayList = when (selectedTab) {
        1    -> liveList
        2    -> vodList
        3    -> seriesList
        else -> (liveList + vodList + seriesList).sortedByDescending { it.addedAt }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgBase)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // ── App Bar ──────────────────────────────────────────────────────
            TopAppBar(
                title = {
                    Text(
                        "Favorites",
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary
                    )
                },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = Accent
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = BgSurface,
                    titleContentColor = TextPrimary,
                    navigationIconContentColor = Accent
                )
            )

            // ── Section Tabs ─────────────────────────────────────────────────
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(BgSurface)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                tabs.forEachIndexed { index, label ->
                    val selected = selectedTab == index
                    Box(
                        modifier = Modifier
                            .dylandosFocusable(onClick = { selectedTab = index })
                            .background(
                                if (selected) AccentSurface else BgSurface2,
                                RoundedCornerShape(8.dp)
                            )
                            .border(
                                width = if (selected) 1.dp else 0.dp,
                                color = if (selected) Accent else Color.Transparent,
                                shape = RoundedCornerShape(8.dp)
                            )
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Text(
                            label,
                            color = if (selected) Accent else TextSecondary,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                        )
                    }
                }
            }

            // ── List content ─────────────────────────────────────────────────
            if (displayList.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            Icons.Default.FavoriteBorder,
                            contentDescription = null,
                            tint = TextTertiary,
                            modifier = Modifier.size(64.dp)
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = "No favorites yet",
                            style = MaterialTheme.typography.titleMedium,
                            color = TextSecondary
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Long-press any channel, movie, or series\nto add it here.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextTertiary
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    state = rememberLazyListState()
                ) {
                    items(displayList, key = { "${it.streamId}_${it.streamType}" }) { fav ->
                        FavoriteRow(
                            favorite    = fav,
                            onPlay      = {
                                when (fav.streamType) {
                                    "live"   -> navController.navigate(
                                        Screen.Player.createRoute(
                                            streamType = "live",
                                            streamId   = fav.streamId.toString(),
                                            extension  = "ts"
                                        )
                                    )
                                    "vod"    -> navController.navigate(
                                        Screen.Player.createRoute(
                                            streamType = "vod",
                                            streamId   = fav.streamId.toString(),
                                            extension  = "mp4"
                                        )
                                    )
                                    "series" -> { /* navigate to series detail */ }
                                }
                            },
                            onRemove    = {
                                viewModel.removeFavorite(fav.streamId, fav.streamType)
                            }
                        )
                    }
                }
            }
        }
    }
}

// ── Row item ──────────────────────────────────────────────────────────────────

@Composable
private fun FavoriteRow(
    favorite: FavoriteEntity,
    onPlay: () -> Unit,
    onRemove: () -> Unit
) {
    var isFocused by remember { mutableStateOf(false) }
    val bgColor by animateColorAsState(
        targetValue = if (isFocused) FocusBgStrong else BgElevated,
        animationSpec = tween(120),
        label = "fav_bg"
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(bgColor)
            .border(
                width = if (isFocused) 2.dp else 0.dp,
                color = if (isFocused) Accent else Color.Transparent,
                shape = RoundedCornerShape(10.dp)
            )
            .dylandosFocusable(onClick = onPlay)
            .onFocusChanged { isFocused = it.isFocused || it.hasFocus }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Type icon
        val typeIcon = when (favorite.streamType) {
            "live"   -> Icons.Default.Tv
            "vod"    -> Icons.Default.Movie
            "series" -> Icons.Default.VideoLibrary
            else     -> Icons.Default.PlayCircle
        }
        Icon(
            imageVector = typeIcon,
            contentDescription = null,
            tint = AccentBlue,
            modifier = Modifier.size(28.dp)
        )

        // Title + type label
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Stream #${favorite.streamId}",
                color = TextPrimary,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = when (favorite.streamType) {
                    "live"   -> "Live TV"
                    "vod"    -> "Movie"
                    "series" -> "TV Series"
                    else     -> favorite.streamType
                },
                color = TextSecondary,
                style = MaterialTheme.typography.bodySmall
            )
        }

        // Remove button
        Box(
            modifier = Modifier
                .dylandosFocusable(onClick = onRemove)
                .padding(4.dp)
        ) {
            Icon(
                imageVector = Icons.Default.FavoriteBorder,
                contentDescription = "Remove from Favorites",
                tint = StatusError,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}
