package com.dylandos.iptv.ultimate.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.dylandos.iptv.ultimate.ui.theme.DylandosPalette

/**
 * NavigationSidebar — Vertical navigation rail for DYLANDOS TV.
 *
 * Layout & animation:
 * - Collapsed: 80 dp wide — shows icons only
 * - Expanded: 240 dp wide — shows icons + labels
 * - Width transition: spring animation (DampingRatioLowBouncy, StiffnessMedium)
 * - Collapses when focus moves to the main content area
 * - Expands when any nav item is focused via D-pad
 *
 * Visual design:
 * - Semi-transparent vertical gradient glass background
 * - "D" logo tile at top with Cyan gradient fill
 * - Active item: CyanAlpha20 background + cyan icon/text + right-edge indicator bar
 * - Focused item: GlassLight background + CyanLight icon + 1.1× scale pop
 * - Settings item pinned to bottom
 *
 * Usage:
 * ```kotlin
 * NavigationSidebar(
 *     currentRoute    = navController.currentDestination?.route ?: "home",
 *     onNavigate      = { route -> navController.navigate(route) },
 *     isExpanded      = sidebarExpanded,
 *     onExpandedChange = { sidebarExpanded = it },
 * )
 * ```
 *
 * @param currentRoute    Active route string (must match [NavItem.route])
 * @param onNavigate      Callback with the destination route
 * @param isExpanded      Whether the sidebar is currently expanded
 * @param onExpandedChange Called when a nav item receives focus (pass `true`)
 * @param modifier        Modifier chain — typically `Modifier.fillMaxHeight()`
 */
@Composable
fun NavigationSidebar(
    currentRoute: String,
    onNavigate: (String) -> Unit,
    isExpanded: Boolean = false,
    onExpandedChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    // Animated width: 80 dp collapsed ↔ 240 dp expanded
    val width by animateIntAsState(
        targetValue = if (isExpanded) 240 else 80,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness    = Spring.StiffnessMedium,
        ),
        label = "sidebarWidth",
    )

    Column(
        modifier = modifier
            .width(width.dp)
            .fillMaxHeight()
            .background(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        DylandosPalette.Surface1.copy(alpha = 0.95f),
                        DylandosPalette.Surface0.copy(alpha = 0.95f),
                    )
                )
            )
            .padding(vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        // ── Top section: Logo tile + main nav items ───────────────────────────
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // "D" brand logo tile
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        Brush.linearGradient(DylandosPalette.GradientPrimary)
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text  = "D",
                    style = MaterialTheme.typography.headlineMedium,
                    color = DylandosPalette.TextOnCyan,
                )
            }

            Spacer(modifier = Modifier.height(24.dp))

            // Main navigation items
            navItems.forEach { item ->
                SidebarItem(
                    icon       = item.icon,
                    selectedIcon = item.selectedIcon,
                    label      = item.label,
                    isSelected = currentRoute == item.route,
                    isExpanded = isExpanded,
                    onClick    = { onNavigate(item.route) },
                    onFocused  = { onExpandedChange(true) },
                )
            }
        }

        // ── Bottom: Settings ──────────────────────────────────────────────────
        SidebarItem(
            icon         = Icons.Outlined.Settings,
            selectedIcon = Icons.Filled.Settings,
            label        = "Settings",
            isSelected   = currentRoute == "settings",
            isExpanded   = isExpanded,
            onClick      = { onNavigate("settings") },
            onFocused    = { onExpandedChange(true) },
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Private: individual nav item row
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun SidebarItem(
    icon: ImageVector,
    selectedIcon: ImageVector,
    label: String,
    isSelected: Boolean,
    isExpanded: Boolean,
    onClick: () -> Unit,
    onFocused: () -> Unit,
) {
    var isFocused by remember { mutableStateOf(false) }

    // Background: transparent → GlassLight (focused) → CyanAlpha20 (selected)
    val bgColor by animateColorAsState(
        targetValue = when {
            isSelected -> DylandosPalette.CyanAlpha20
            isFocused  -> DylandosPalette.GlassLight
            else       -> Color.Transparent
        },
        label = "navItemBg",
    )

    // Icon / text colour
    val iconColor by animateColorAsState(
        targetValue = when {
            isSelected -> DylandosPalette.Cyan
            isFocused  -> DylandosPalette.CyanLight
            else       -> DylandosPalette.TextSecondary
        },
        label = "navItemIcon",
    )

    // Subtle scale pop on focus
    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.1f else 1.0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "navItemScale",
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .height(52.dp)
            .scale(scale)
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor)
            .onFocusChanged {
                isFocused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector        = if (isSelected) selectedIcon else icon,
            contentDescription = label,
            tint               = iconColor,
            modifier           = Modifier.size(24.dp),
        )

        // Label — only visible when expanded
        if (isExpanded) {
            Spacer(modifier = Modifier.width(16.dp))
            Text(
                text  = label,
                style = MaterialTheme.typography.titleSmall,
                color = iconColor,
            )
        }

        // Active indicator bar on the right edge
        if (isSelected) {
            Spacer(modifier = Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(24.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(DylandosPalette.Cyan)
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Nav item definitions
// ─────────────────────────────────────────────────────────────────────────────

private data class NavItem(
    val icon: ImageVector,
    val selectedIcon: ImageVector,
    val label: String,
    val route: String,
)

private val navItems = listOf(
    NavItem(Icons.Outlined.Home,          Icons.Filled.Home,          "Home",       "home"),
    NavItem(Icons.Outlined.Tv,            Icons.Filled.Tv,            "Live TV",    "live_tv"),
    NavItem(Icons.Outlined.CalendarMonth, Icons.Filled.CalendarMonth, "Guide",      "guide"),
    NavItem(Icons.Outlined.Movie,         Icons.Filled.Movie,         "Movies",     "movies"),
    NavItem(Icons.Outlined.VideoLibrary,  Icons.Filled.VideoLibrary,  "Series",     "series"),
    NavItem(Icons.Outlined.FiberDvr,      Icons.Filled.FiberDvr,      "DVR",        "dvr"),
    NavItem(Icons.Outlined.Favorite,      Icons.Filled.Favorite,      "Favorites",  "favorites"),
    NavItem(Icons.Outlined.Search,        Icons.Filled.Search,        "Search",     "search"),
)
