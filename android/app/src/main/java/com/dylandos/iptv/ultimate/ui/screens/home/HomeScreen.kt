package com.dylandos.iptv.ultimate.ui.screens.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import coil.compose.AsyncImage
import com.dylandos.iptv.ultimate.R
import com.dylandos.iptv.ultimate.data.model.XtreamChannel
import com.dylandos.iptv.ultimate.data.model.XtreamMovie
import com.dylandos.iptv.ultimate.data.model.XtreamSeries
import com.dylandos.iptv.ultimate.ui.navigation.Screen
import com.dylandos.iptv.ultimate.ui.screens.settings.SettingsViewModel
import com.dylandos.iptv.ultimate.ui.theme.*
import com.dylandos.iptv.ultimate.ui.components.tvCardFocusable
import com.dylandos.iptv.ultimate.BuildConfig
import kotlinx.coroutines.delay

/**
 * DYLANDOS IPTV ULTIMATE — Home Screen
 *
 * Shows:
 *  • Brand header with logo
 *  • Live stats bar (Live Channels / Movies / Series) — loaded async, shows spinner while loading
 *  • Top nav row — quick jump to any section (D-pad friendly)
 *  • Quick Access grid — all 8 major sections as cards (4 columns, 2 rows)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    navController: NavController,
    viewModel: HomeViewModel = hiltViewModel(),
    settingsViewModel: SettingsViewModel = hiltViewModel()
) {
    val stats by viewModel.stats.collectAsState()
    val content by viewModel.content.collectAsState()
    val settingsState by settingsViewModel.state.collectAsState()

    LaunchedEffect(Unit) {
        viewModel.loadHomeData()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgBase)
    ) {
        LazyColumn(modifier = Modifier.fillMaxSize()) {

            // ── Header ───────────────────────────────────────────────────────
            item {
                val activeAccount = settingsState.savedAccounts.find { it.id == settingsState.activeAccountId }
                HomeHeader(
                    activeAccountName = activeAccount?.nickname?.ifBlank { settingsState.username }
                        ?: settingsState.username.ifBlank { null },
                    navController = navController
                )
            }

            // ── Stats bar ────────────────────────────────────────────────────
            item { HomeStatsRow(stats = stats) }

            // ── Top Navigation ───────────────────────────────────────────────
            item { HomeTopNav(navController = navController) }

            item { Spacer(modifier = Modifier.height(8.dp)) }

            // ── Hero Banner (Netflix-style featured movies) ───────────────────
            if (content.featured.isNotEmpty()) {
                item {
                    HeroBanner(
                        movies = content.featured,
                        onPlay = { movie ->
                            navController.navigate(viewModel.playMovieRoute(movie))
                        }
                    )
                }
                item { Spacer(modifier = Modifier.height(16.dp)) }
            }

            // ── Content Rails ────────────────────────────────────────────────
            if (content.topMovies.isNotEmpty()) {
                item {
                    ContentRailLabel(label = "🎬 Top Rated Movies")
                    MovieRail(
                        movies = content.topMovies,
                        onPlay = { navController.navigate(viewModel.playMovieRoute(it)) }
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }

            if (content.liveNow.isNotEmpty()) {
                item {
                    ContentRailLabel(label = "📡 Live Now")
                    LiveRail(
                        channels = content.liveNow,
                        onPlay = { ch ->
                            viewModel.setLiveZapForRail(content.liveNow, ch)
                            navController.navigate(
                                Screen.Player.createRoute("live", ch.streamId.toString(), "ts")
                            )
                        }
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }

            if (content.topSeries.isNotEmpty()) {
                item {
                    ContentRailLabel(label = "📺 Top Series")
                    SeriesRail(
                        series = content.topSeries,
                        onPlay = { s ->
                            viewModel.playSeriesFromRail(
                                s,
                                onRoute = { navController.navigate(it) }
                            )
                        }
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }

            if (content.recentMovies.isNotEmpty()) {
                item {
                    ContentRailLabel(label = "🆕 Recently Added")
                    MovieRail(
                        movies = content.recentMovies,
                        onPlay = { navController.navigate(viewModel.playMovieRoute(it)) }
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }

            // ── Quick Access Grid ─────────────────────────────────────────────
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = "Quick Access",
                        style = MaterialTheme.typography.titleMedium,
                        color = TextSecondary,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(bottom = 12.dp)
                    )
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(4),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(300.dp),   // 2 full rows of Quick Access cards (was 200; bottom row clipped on TV)
                        userScrollEnabled = false
                    ) {
                        items(quickAccessItems) { item ->
                            QuickAccessCard(item = item, onClick = { navController.navigate(item.route) })
                        }
                    }
                }
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }
}

// ── Hero Banner ─────────────────────────────────────────────────────────────────

@Composable
private fun HeroBanner(
    movies: List<XtreamMovie>,
    onPlay: (XtreamMovie) -> Unit
) {
    var currentIndex by remember { mutableIntStateOf(0) }
    val pagerState = rememberLazyListState()

    // Auto-scroll every 5 seconds
    LaunchedEffect(movies.size) {
        while (movies.size > 1) {
            delay(5000)
            currentIndex = (currentIndex + 1) % movies.size
            pagerState.animateScrollToItem(currentIndex)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(240.dp)
    ) {
        // Featured movie poster as background
        val movie = movies.getOrElse(currentIndex) { movies.first() }
        AsyncImage(
            model = movie.streamIcon,
            contentDescription = movie.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
        // Gradient scrim
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, BgBase.copy(alpha = 0.92f)),
                        startY = 80f
                    )
                )
        )
        // Content
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(horizontal = 24.dp, vertical = 16.dp)
        ) {
            Text(
                text = movie.name,
                style = MaterialTheme.typography.headlineSmall,
                color = TextPrimary,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (movie.rating5Based > 0.0) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(top = 4.dp)
                ) {
                    Icon(Icons.Default.Star, null, tint = Color(0xFFFFC107), modifier = Modifier.size(14.dp))
                    Text(
                        text = "%.1f".format(movie.rating5Based * 2),
                        color = Color(0xFFFFC107),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            val interactionSource = remember { MutableInteractionSource() }
            val isFocused by interactionSource.collectIsFocusedAsState()
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = if (isFocused) Accent else AccentSurface,
                modifier = Modifier
                    .focusable(interactionSource = interactionSource)
                    .clickable(interactionSource = interactionSource, indication = null) { onPlay(movie) }
                    .then(if (isFocused) Modifier.border(2.dp, AccentBright, RoundedCornerShape(6.dp)) else Modifier)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Default.PlayArrow, null, tint = if (isFocused) Color.Black else AccentBright, modifier = Modifier.size(16.dp))
                    Text("Watch Now", color = if (isFocused) Color.Black else AccentBright, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                }
            }
        }
        // Dot indicators
        Row(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            movies.forEachIndexed { idx, _ ->
                Box(
                    modifier = Modifier
                        .size(if (idx == currentIndex) 8.dp else 5.dp)
                        .clip(RoundedCornerShape(50))
                        .background(if (idx == currentIndex) Accent else TextTertiary)
                )
            }
        }
    }
}

// ── Content Rail helpers ────────────────────────────────────────────────────────

@Composable
private fun ContentRailLabel(label: String) {
    Text(
        text = label,
        style = MaterialTheme.typography.titleSmall,
        color = TextPrimary,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(start = 24.dp, bottom = 8.dp)
    )
}

@Composable
private fun MovieRail(movies: List<XtreamMovie>, onPlay: (XtreamMovie) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(movies, key = { it.streamId }) { movie ->
            MoviePosterCard(
                name = movie.name,
                posterUrl = movie.streamIcon,
                rating = if (movie.rating5Based > 0.0) "%.1f".format(movie.rating5Based * 2) else null,
                onClick = { onPlay(movie) }
            )
        }
    }
}

@Composable
private fun LiveRail(channels: List<XtreamChannel>, onPlay: (XtreamChannel) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(channels, key = { it.streamId }) { ch ->
            ChannelCard(
                name = ch.name,
                logoUrl = ch.streamIcon,
                onClick = { onPlay(ch) }
            )
        }
    }
}

@Composable
private fun SeriesRail(series: List<XtreamSeries>, onPlay: (XtreamSeries) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(series, key = { it.seriesId }) { s ->
            MoviePosterCard(
                name = s.name,
                posterUrl = s.cover,
                rating = if (s.rating5Based > 0.0) "%.1f".format(s.rating5Based * 2) else null,
                onClick = { onPlay(s) }
            )
        }
    }
}

@Composable
private fun MoviePosterCard(
    name: String,
    posterUrl: String?,
    rating: String?,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (isFocused) 1.08f else 1f, animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy), label = "scale")
    Column(
        modifier = Modifier
            .width(110.dp)
            .scale(scale)
            .focusable(interactionSource = interactionSource)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .then(if (isFocused) Modifier.border(2.dp, Accent, RoundedCornerShape(8.dp)) else Modifier)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(155.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(BgSurface2)
        ) {
            AsyncImage(
                model = posterUrl,
                contentDescription = name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            if (rating != null) {
                Surface(
                    color = Color(0xCC000000),
                    shape = RoundedCornerShape(bottomEnd = 8.dp),
                    modifier = Modifier.align(Alignment.TopStart)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Icon(Icons.Default.Star, null, tint = Color(0xFFFFC107), modifier = Modifier.size(10.dp))
                        Text(rating, color = Color(0xFFFFC107), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = name,
            color = if (isFocused) AccentBright else TextSecondary,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp)
        )
    }
}

@Composable
private fun ChannelCard(name: String, logoUrl: String?, onClick: () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (isFocused) 1.08f else 1f, animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy), label = "scale")
    Column(
        modifier = Modifier
            .width(90.dp)
            .scale(scale)
            .focusable(interactionSource = interactionSource)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .then(if (isFocused) Modifier.border(2.dp, Accent, RoundedCornerShape(8.dp)) else Modifier),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(80.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(BgSurface2),
            contentAlignment = Alignment.Center
        ) {
            if (!logoUrl.isNullOrBlank()) {
                AsyncImage(
                    model = logoUrl,
                    contentDescription = name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(8.dp)
                )
            } else {
                Icon(Icons.Default.Tv, null, tint = Accent, modifier = Modifier.size(32.dp))
            }
            // LIVE badge
            Surface(
                color = Color(0xCCE53935),
                shape = RoundedCornerShape(bottomEnd = 6.dp),
                modifier = Modifier.align(Alignment.TopStart)
            ) {
                Text("LIVE", color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp))
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = name,
            color = if (isFocused) AccentBright else TextSecondary,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

// ── Header ─────────────────────────────────────────────────────────────────────

@Composable
private fun HomeHeader(
    activeAccountName: String?,
    navController: NavController
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(80.dp)
            .background(
                Brush.verticalGradient(colors = listOf(BgSurface2, BgBase))
            )
            .padding(horizontal = 24.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            // Logo + app name
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                // Brand emblem (drawable-nodpi/ic_brand_emblem.png + vector launcher)
                Image(
                    painter = painterResource(id = R.drawable.ic_brand_emblem),
                    contentDescription = "DYLANDOS IPTV Logo",
                    modifier = Modifier.size(44.dp)
                )
                Column {
                    Text(
                        text = "DYLANDOS",
                        style = MaterialTheme.typography.titleLarge,
                        color = Accent,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 2.sp
                    )
                    Text(
                        text = "IPTV ULTIMATE",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                        letterSpacing = 1.sp
                    )
                }
            }
            // Right side: account chip + version badge
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Account switcher chip — tap to go to Settings > Account
                if (activeAccountName != null) {
                    val interactionSource = remember { MutableInteractionSource() }
                    val isFocused by interactionSource.collectIsFocusedAsState()
                    Surface(
                        color = if (isFocused) AccentSurface else Color(0x18FFFFFF),
                        shape = RoundedCornerShape(6.dp),
                        border = if (isFocused) BorderStroke(1.5.dp, Accent) else null,
                        modifier = Modifier
                            .focusable(interactionSource = interactionSource)
                            .clickable(interactionSource = interactionSource, indication = null) {
                                navController.navigate(Screen.Settings.route)
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Default.AccountCircle, null, tint = Accent, modifier = Modifier.size(14.dp))
                            Text(
                                text = activeAccountName,
                                style = MaterialTheme.typography.labelSmall,
                                color = Accent,
                                maxLines = 1
                            )
                        }
                    }
                }
                Surface(
                    color = AccentSurface,
                    shape = RoundedCornerShape(4.dp)
                ) {
                    Text(
                        text = "v${BuildConfig.VERSION_NAME}",
                        style = MaterialTheme.typography.labelSmall,
                        color = Accent,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}

// ── Stats Bar ──────────────────────────────────────────────────────────────────

@Composable
private fun HomeStatsRow(stats: HomeStats) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(BgSurface)
            .padding(horizontal = 24.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(32.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        StatItem(
            icon = Icons.Default.Tv,
            label = "LIVE CHANNELS",
            count = stats.liveChannels,
            isLoading = stats.isLoading,
            color = Accent
        )
        StatItem(
            icon = Icons.Default.Movie,
            label = "MOVIES",
            count = stats.movies,
            isLoading = stats.isLoading,
            color = StatusSuccess
        )
        StatItem(
            icon = Icons.Default.Theaters,
            label = "TV SERIES",
            count = stats.series,
            isLoading = stats.isLoading,
            color = StatusInfo
        )
        // Show error hint if stats failed (non-intrusive)
        if (stats.error != null) {
            Text(
                text = "⚠ ${stats.error}",
                color = StatusWarning,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun StatItem(
    icon: ImageVector,
    label: String,
    count: Int,
    isLoading: Boolean,
    color: Color
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(imageVector = icon, contentDescription = label, tint = color, modifier = Modifier.size(18.dp))
        Column {
            if (isLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    color = color,
                    strokeWidth = 2.dp
                )
            } else {
                Text(
                    text = "%,d".format(count),
                    color = color,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleMedium
                )
            }
            Text(
                text = label,
                color = TextTertiary,
                style = MaterialTheme.typography.labelSmall,
                letterSpacing = 0.5.sp
            )
        }
    }
}

// ── Top Navigation Row ─────────────────────────────────────────────────────────

@Composable
private fun HomeTopNav(navController: NavController) {
    val navItems = remember {
        listOf(
            QuickAccessItem("Live TV",    Icons.Default.Tv,                  Screen.LiveTV.route),
            QuickAccessItem("Guide",      Icons.Default.GridView,            Screen.Guide.route),
            QuickAccessItem("Movies",     Icons.Default.Movie,               Screen.Movies.route),
            QuickAccessItem("Series",     Icons.Default.Theaters,            Screen.Series.route),
            QuickAccessItem("DVR",        Icons.Default.RadioButtonChecked,  Screen.Dvr.route),
            QuickAccessItem("Favorites",  Icons.Default.Favorite,            Screen.Favorites.route),
            QuickAccessItem("Search",     Icons.Default.Search,              Screen.Search.route),
            QuickAccessItem("Settings",   Icons.Default.Settings,            Screen.Settings.route)
        )
    }
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .background(BgSurface2)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        items(navItems) { item ->
            TopNavButton(item = item, onClick = { navController.navigate(item.route) })
        }
    }
}

@Composable
private fun TopNavButton(item: QuickAccessItem, onClick: () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.12f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "navScale"
    )
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = if (isFocused) FocusBgStrong else Color.Transparent,
        modifier = Modifier
            .scale(scale)
            .then(
                if (isFocused) Modifier.border(2.5.dp, Accent, RoundedCornerShape(6.dp))
                else Modifier
            )
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .focusable(interactionSource = interactionSource)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = item.icon,
                contentDescription = item.title,
                tint = if (isFocused) AccentBright else TextSecondary,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = item.title,
                color = if (isFocused) AccentBright else TextSecondary,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (isFocused) FontWeight.ExtraBold else FontWeight.Normal
            )
        }
    }
}

// ── Quick Access Grid ──────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuickAccessCard(item: QuickAccessItem, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier
            .aspectRatio(1.6f)
            .tvCardFocusable(),
        colors = CardDefaults.cardColors(containerColor = BgSurface2),
        shape = RoundedCornerShape(10.dp),
        border = CardDefaults.outlinedCardBorder().copy(width = 0.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp)
        ) {
            Column(
                verticalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxSize()
            ) {
                Icon(
                    imageVector = item.icon,
                    contentDescription = item.title,
                    tint = Accent,
                    modifier = Modifier.size(28.dp)
                )
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

// ── Data ───────────────────────────────────────────────────────────────────────

data class QuickAccessItem(
    val title: String,
    val icon: ImageVector,
    val route: String
)

private val quickAccessItems = listOf(
    QuickAccessItem("Live TV",   Icons.Default.Tv,                 Screen.LiveTV.route),
    QuickAccessItem("Guide",     Icons.Default.GridView,           Screen.Guide.route),
    QuickAccessItem("Movies",    Icons.Default.Movie,              Screen.Movies.route),
    QuickAccessItem("Series",    Icons.Default.Theaters,           Screen.Series.route),
    QuickAccessItem("DVR",       Icons.Default.RadioButtonChecked, Screen.Dvr.route),
    QuickAccessItem("Favorites", Icons.Default.Favorite,          Screen.Favorites.route),
    QuickAccessItem("Search",    Icons.Default.Search,             Screen.Search.route),
    QuickAccessItem("Settings",  Icons.Default.Settings,           Screen.Settings.route)
)
