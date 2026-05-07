package com.dylandos.iptv.ultimate.ui.screens.search

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import com.dylandos.iptv.ultimate.data.model.XtreamChannel
import com.dylandos.iptv.ultimate.data.model.XtreamMovie
import com.dylandos.iptv.ultimate.data.model.XtreamSeries
import com.dylandos.iptv.ultimate.ui.navigation.Screen
import com.dylandos.iptv.ultimate.ui.theme.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    navController: NavController,
    viewModel: SearchViewModel = hiltViewModel()
) {
    val query by viewModel.query.collectAsState()
    val results by viewModel.results.collectAsState()
    var selectedTab by remember { mutableIntStateOf(0) }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val keyboardController = LocalSoftwareKeyboardController.current

    LaunchedEffect(Unit) { viewModel.loadContent() }

    val tabs = listOf(
        "All"    to (results.channels.size + results.movies.size + results.series.size),
        "Live"   to results.channels.size,
        "Movies" to results.movies.size,
        "Series" to results.series.size
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgBase)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            TopAppBar(
                title = {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { viewModel.setQuery(it) },
                        placeholder = { Text("Search channels, movies, series…", color = TextTertiary) },
                        leadingIcon = { Icon(Icons.Default.Search, null, tint = Accent) },
                        trailingIcon = {
                            if (query.isNotEmpty()) {
                                IconButton(onClick = { viewModel.setQuery("") }) {
                                    Icon(Icons.Default.Close, "Clear", tint = TextSecondary)
                                }
                            }
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { keyboardController?.hide() }),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Accent,
                            unfocusedBorderColor = BgSurface2,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary,
                            cursorColor = Accent,
                            focusedContainerColor = BgSurface,
                            unfocusedContainerColor = BgSurface
                        ),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onKeyEvent { event ->
                                if (event.type == KeyEventType.KeyDown &&
                                    (event.key == Key.Enter ||
                                     event.key == Key.DirectionCenter ||
                                     event.key == Key.MediaPlayPause)
                                ) {
                                    keyboardController?.hide()
                                    false // let the TextField process the key too
                                } else false
                            }
                    )
                },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Accent)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = BgSurface,
                    titleContentColor = TextPrimary
                )
            )

            if (query.isNotBlank()) {
                ScrollableTabRow(
                    selectedTabIndex = selectedTab,
                    containerColor = BgSurface2,
                    contentColor = Accent,
                    edgePadding = 0.dp
                ) {
                    tabs.forEachIndexed { idx, (label, count) ->
                        Tab(
                            selected = selectedTab == idx,
                            onClick = { selectedTab = idx },
                            text = {
                                Text(
                                    text = if (count > 0) "$label ($count)" else label,
                                    color = if (selectedTab == idx) Accent else TextSecondary,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selectedTab == idx) FontWeight.Bold else FontWeight.Normal
                                )
                            }
                        )
                    }
                }
            }

            when {
                results.isLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Accent) }
                query.isBlank() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Default.Search, null, tint = TextTertiary, modifier = Modifier.size(64.dp))
                        Spacer(Modifier.height(12.dp))
                        Text("Type to search", color = TextTertiary, style = MaterialTheme.typography.titleMedium)
                    }
                }
                results.channels.isEmpty() && results.movies.isEmpty() && results.series.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Default.SearchOff, null, tint = TextTertiary, modifier = Modifier.size(64.dp))
                        Spacer(Modifier.height(12.dp))
                        Text("No results for \"$query\"", color = TextTertiary, style = MaterialTheme.typography.titleMedium)
                    }
                }
                else -> {
                    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
                        val showChannels = selectedTab == 0 || selectedTab == 1
                        val showMovies   = selectedTab == 0 || selectedTab == 2
                        val showSeries   = selectedTab == 0 || selectedTab == 3

                        if (showChannels && results.channels.isNotEmpty()) {
                            item { SearchSectionHeader(label = "Live TV (${results.channels.size})", icon = Icons.Default.Tv, iconTint = Accent) }
                            items(results.channels, key = { "ch_${it.streamId}" }) { ch ->
                                ChannelResultRow(channel = ch) {
                                    viewModel.prepareChannelPlayback(ch)
                                    navController.navigate(
                                        Screen.Player.createRoute("live", ch.streamId.toString(), "ts")
                                    )
                                }
                            }
                        }
                        if (showMovies && results.movies.isNotEmpty()) {
                            item { SearchSectionHeader(label = "Movies (${results.movies.size})", icon = Icons.Default.Movie, iconTint = StatusSuccess) }
                            items(results.movies, key = { "mv_${it.streamId}" }) { movie ->
                                MovieResultRow(movie = movie) {
                                    navController.navigate(viewModel.playerRouteVod(movie))
                                }
                            }
                        }
                        if (showSeries && results.series.isNotEmpty()) {
                            item { SearchSectionHeader(label = "Series (${results.series.size})", icon = Icons.Default.Theaters, iconTint = StatusInfo) }
                            items(results.series, key = { "sr_${it.seriesId}" }) { s ->
                                SeriesResultRow(series = s) {
                                    viewModel.openSeriesInPlayer(
                                        s,
                                        onRoute = { navController.navigate(it) },
                                        onFailure = {
                                            scope.launch {
                                                snackbarHostState.showSnackbar("Could not open this series. Try from the TV Series section.")
                                            }
                                        }
                                    )
                                }
                            }
                        }
                        item { Spacer(Modifier.height(24.dp)) }
                    }
                }
            }
        }
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(16.dp)
        )
    }
}

@Composable
private fun SearchSectionHeader(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, iconTint: androidx.compose.ui.graphics.Color) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(icon, null, tint = iconTint, modifier = Modifier.size(16.dp))
        Text(label, color = TextSecondary, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
    }
    HorizontalDivider(color = BgSurface2, thickness = 1.dp, modifier = Modifier.padding(horizontal = 16.dp))
}

@Composable
private fun ChannelResultRow(channel: XtreamChannel, onClick: () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (isFocused) FocusBgStrong else Color.Transparent)
            .then(if (isFocused) Modifier.border(1.dp, Accent) else Modifier)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .focusable(interactionSource = interactionSource)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(modifier = Modifier.size(48.dp).clip(RoundedCornerShape(6.dp)).background(BgSurface2), contentAlignment = Alignment.Center) {
            if (!channel.streamIcon.isNullOrBlank()) {
                AsyncImage(model = channel.streamIcon, contentDescription = channel.name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(4.dp))
            } else {
                Icon(Icons.Default.Tv, null, tint = Accent, modifier = Modifier.size(24.dp))
            }
        }
        Column(Modifier.weight(1f)) {
            Text(channel.name, color = if (isFocused) AccentBright else TextPrimary, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Surface(color = Color(0xCCE53935), shape = RoundedCornerShape(4.dp)) {
                Text("LIVE", color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp))
            }
        }
        Icon(Icons.Default.PlayArrow, null, tint = if (isFocused) Accent else TextTertiary, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun MovieResultRow(movie: XtreamMovie, onClick: () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (isFocused) FocusBgStrong else Color.Transparent)
            .then(if (isFocused) Modifier.border(1.dp, Accent) else Modifier)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .focusable(interactionSource = interactionSource)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(modifier = Modifier.size(width = 48.dp, height = 68.dp).clip(RoundedCornerShape(6.dp)).background(BgSurface2)) {
            AsyncImage(model = movie.streamIcon, contentDescription = movie.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        Column(Modifier.weight(1f)) {
            Text(movie.name, color = if (isFocused) AccentBright else TextPrimary, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (movie.rating5Based > 0.0) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Icon(Icons.Default.Star, null, tint = Color(0xFFFFC107), modifier = Modifier.size(12.dp))
                    Text("%.1f".format(movie.rating5Based * 2), color = Color(0xFFFFC107), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        Icon(Icons.Default.PlayArrow, null, tint = if (isFocused) Accent else TextTertiary, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun SeriesResultRow(series: XtreamSeries, onClick: () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (isFocused) FocusBgStrong else Color.Transparent)
            .then(if (isFocused) Modifier.border(1.dp, Accent) else Modifier)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .focusable(interactionSource = interactionSource)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(modifier = Modifier.size(width = 48.dp, height = 68.dp).clip(RoundedCornerShape(6.dp)).background(BgSurface2)) {
            AsyncImage(model = series.cover, contentDescription = series.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        Column(Modifier.weight(1f)) {
            Text(series.name, color = if (isFocused) AccentBright else TextPrimary, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (series.genre != null) {
                Text(series.genre, color = TextTertiary, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Icon(Icons.Default.PlayArrow, null, tint = if (isFocused) Accent else TextTertiary, modifier = Modifier.size(20.dp))
    }
}

