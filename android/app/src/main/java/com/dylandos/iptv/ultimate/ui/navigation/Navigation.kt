package com.dylandos.iptv.ultimate.ui.navigation

import androidx.compose.runtime.Composable
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.dylandos.iptv.ultimate.ui.screens.home.HomeScreen
import com.dylandos.iptv.ultimate.ui.screens.livetv.LiveTvScreen
import com.dylandos.iptv.ultimate.ui.screens.guide.GuideScreen
import androidx.hilt.navigation.compose.hiltViewModel
import com.dylandos.iptv.ultimate.ui.screens.movies.MoviesScreen
import com.dylandos.iptv.ultimate.ui.screens.movies.MovieDetailScreen
import com.dylandos.iptv.ultimate.ui.screens.series.SeriesScreen
import com.dylandos.iptv.ultimate.ui.screens.favorites.FavoritesScreen
import com.dylandos.iptv.ultimate.ui.screens.search.SearchScreen
import com.dylandos.iptv.ultimate.ui.screens.settings.SettingsScreen
import com.dylandos.iptv.ultimate.ui.screens.dvr.DvrScreen
import com.dylandos.iptv.ultimate.ui.screens.player.PlayerScreen
import com.dylandos.iptv.ultimate.ui.screens.login.LoginScreen
import com.dylandos.iptv.ultimate.ui.screens.splash.SplashScreen

/**
 * DYLANDOS IPTV - Navigation Graph
 *
 * Start destination is always "login".
 * LoginScreen auto-skips to "home" if credentials are already saved in DataStore.
 */
sealed class Screen(val route: String) {
    object Splash   : Screen("splash")
    object Login    : Screen("login")
    object Home     : Screen("home")
    object LiveTV   : Screen("live_tv")
    object Guide    : Screen("guide")
    object Movies   : Screen("movies")
    object Series   : Screen("series")
    object Dvr      : Screen("dvr")
    object Favorites: Screen("favorites")
    object Search   : Screen("search")
    object Settings : Screen("settings")
    object MovieDetail : Screen("movie_detail/{streamId}") {
        fun createRoute(streamId: Int) = "movie_detail/$streamId"
    }
    object Player   : Screen("player/{streamType}/{streamId}/{extension}") {
        /**
         * @param streamType  "live", "vod", or "series"
         * @param streamId    Channel/movie ID (Int) or episode ID (String) — kept as String
         *                    so non-numeric Xtream series IDs route correctly (#6 fix)
         * @param extension   Container extension: "ts" for live, "mp4"/"mkv"/etc for VOD/series (#7 fix)
         */
        fun createRoute(streamType: String, streamId: String, extension: String) =
            "player/$streamType/$streamId/$extension"
    }
}

@Composable
fun DylandosNavGraph(navController: NavHostController) {
    NavHost(
        navController = navController,
        startDestination = Screen.Splash.route   // Splash plays intro video, then goes to Login
    ) {
        composable(Screen.Splash.route) {
            SplashScreen(navController)
        }

        composable(Screen.Login.route) {
            LoginScreen(navController)
        }

        composable(Screen.Home.route) {
            HomeScreen(navController)
        }

        composable(Screen.LiveTV.route) {
            LiveTvScreen(navController)
        }

        composable(Screen.Guide.route) {
            GuideScreen(navController)
        }

        composable(Screen.Movies.route) {
            MoviesScreen(navController)
        }

        composable(
            route = Screen.MovieDetail.route,
            arguments = listOf(
                navArgument("streamId") { type = NavType.IntType }
            )
        ) {
            MovieDetailScreen(navController)
        }

        composable(Screen.Series.route) {
            SeriesScreen(navController)
        }

        composable(Screen.Dvr.route) {
            DvrScreen(navController)
        }

        composable(Screen.Favorites.route) {
            FavoritesScreen(navController)
        }

        composable(Screen.Search.route) {
            SearchScreen(navController)
        }

        composable(Screen.Settings.route) {
            SettingsScreen(navController)
        }

        composable(
            route = Screen.Player.route,
            arguments = listOf(
                navArgument("streamType") { type = NavType.StringType },
                navArgument("streamId")   { type = NavType.StringType },  // String: handles non-numeric series IDs
                navArgument("extension")  { type = NavType.StringType }   // Container extension (ts/mp4/mkv/etc)
            )
        ) { backStackEntry ->
            val streamType = backStackEntry.arguments?.getString("streamType") ?: "live"
            val streamId   = backStackEntry.arguments?.getString("streamId")   ?: "0"
            val extension  = backStackEntry.arguments?.getString("extension")  ?: "ts"
            PlayerScreen(navController = navController, streamType = streamType, streamId = streamId, extension = extension)
        }
    }
}
