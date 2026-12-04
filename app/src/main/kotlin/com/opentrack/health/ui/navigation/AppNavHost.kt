package com.opentrack.health.ui.navigation

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SportsGymnastics
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.opentrack.health.ui.catalog.CatalogScreen
import com.opentrack.health.ui.dashboard.DashboardScreen
import com.opentrack.health.ui.detail.DetailScreen
import com.opentrack.health.ui.history.HistoryScreen
import com.opentrack.health.ui.insights.InsightsScreen
import com.opentrack.health.ui.live.LiveWorkoutScreen
import com.opentrack.health.ui.sensors.SensorsScreen
import com.opentrack.health.ui.settings.SettingsScreen
import com.opentrack.health.ui.sync.SyncScreen
import com.opentrack.health.ui.wellness.WellnessScreen

object Routes {
    const val DASHBOARD = "dashboard"
    const val CATALOG = "catalog"
    const val HISTORY = "history"
    const val INSIGHTS = "insights"
    const val SETTINGS = "settings"
    const val LIVE = "live"
    const val DETAIL = "detail/{id}"
    const val WELLNESS = "wellness"
    const val SYNC = "sync"
    const val SENSORS = "sensors"

    fun detail(id: String): String = "detail/$id"
}

private data class TopLevelDestination(
    val route: String,
    val label: String,
    val icon: ImageVector,
)

private val topLevelDestinations = listOf(
    TopLevelDestination(Routes.DASHBOARD, "Today", Icons.Rounded.Home),
    TopLevelDestination(Routes.CATALOG, "Workouts", Icons.Rounded.SportsGymnastics),
    TopLevelDestination(Routes.HISTORY, "History", Icons.Rounded.History),
    TopLevelDestination(Routes.INSIGHTS, "Insights", Icons.Rounded.Insights),
    TopLevelDestination(Routes.SETTINGS, "Settings", Icons.Rounded.Settings),
)

@Composable
fun AppNavHost(
    openLive: Boolean,
    onOpenLiveHandled: () -> Unit,
    navController: NavHostController = rememberNavController(),
) {
    LaunchedEffect(openLive) {
        if (openLive) {
            navController.navigate(Routes.LIVE) { launchSingleTop = true }
            onOpenLiveHandled()
        }
    }

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val showBottomBar = topLevelDestinations.any { it.route == currentRoute }

    Scaffold(
        bottomBar = {
            if (showBottomBar) {
                NavigationBar {
                    topLevelDestinations.forEach { destination ->
                        NavigationBarItem(
                            selected = currentRoute == destination.route,
                            onClick = {
                                navController.navigate(destination.route) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(destination.icon, contentDescription = null) },
                            label = {
                                // Five tabs on a 360 dp screen at a raised font scale is tight.
                                // Letting a label wrap split "Workouts" into "Workou/ts", so it
                                // is pinned to one line with tighter tracking instead.
                                Text(
                                    text = destination.label,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        letterSpacing = 0.sp,
                                        fontSize = 11.sp,
                                    ),
                                )
                            },
                        )
                    }
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = Routes.DASHBOARD,
            modifier = Modifier.padding(padding),
        ) {
            composable(Routes.DASHBOARD) {
                DashboardScreen(
                    onOpenCatalog = { navController.navigate(Routes.CATALOG) },
                    onOpenHistory = { navController.navigate(Routes.HISTORY) },
                    onOpenWellness = { navController.navigate(Routes.WELLNESS) },
                    onOpenInsights = { navController.navigate(Routes.INSIGHTS) },
                    onOpenLive = { navController.navigate(Routes.LIVE) },
                    onOpenWorkout = { navController.navigate(Routes.LIVE) },
                    onOpenDetail = { id -> navController.navigate(Routes.detail(id)) },
                )
            }
            composable(Routes.CATALOG) {
                CatalogScreen(
                    onStarted = { navController.navigate(Routes.LIVE) },
                )
            }
            composable(Routes.HISTORY) {
                HistoryScreen(
                    onOpenDetail = { id -> navController.navigate(Routes.detail(id)) },
                )
            }
            composable(Routes.INSIGHTS) {
                InsightsScreen(
                    onOpenHistory = { navController.navigate(Routes.HISTORY) },
                )
            }
            composable(Routes.SETTINGS) {
                SettingsScreen(
                    onBack = { navController.navigate(Routes.DASHBOARD) },
                    onOpenSensors = { navController.navigate(Routes.SENSORS) },
                    onOpenSync = { navController.navigate(Routes.SYNC) },
                    onOpenWellness = { navController.navigate(Routes.WELLNESS) },
                    onOpenInsights = { navController.navigate(Routes.INSIGHTS) },
                    onReplayOnboarding = {
                        navController.popBackStack(Routes.DASHBOARD, inclusive = false)
                    },
                )
            }
            composable(Routes.LIVE) {
                LiveWorkoutScreen(
                    onClose = { navController.popBackStack() },
                    onFinished = { id ->
                        // popBackStack() followed by navigate() leaves the live screen on the
                        // back stack for a frame, so the crossfade ran between two full screens
                        // and the summary appeared behind a dimmed leftover. A single navigate
                        // with popUpTo(LIVE, inclusive) removes it atomically.
                        navController.navigate(Routes.detail(id)) {
                            popUpTo(Routes.LIVE) { inclusive = true }
                            launchSingleTop = true
                        }
                    },
                )
            }
            composable(
                route = Routes.DETAIL,
                arguments = listOf(navArgument("id") { type = NavType.StringType }),
            ) {
                DetailScreen(
                    onBack = { navController.popBackStack() },
                    onDeleted = { navController.popBackStack() },
                )
            }
            composable(Routes.WELLNESS) {
                WellnessScreen(onBack = { navController.popBackStack() })
            }
            composable(Routes.SYNC) {
                SyncScreen(onBack = { navController.popBackStack() })
            }
            composable(Routes.SENSORS) {
                SensorsScreen(onBack = { navController.popBackStack() })
            }
        }
    }
}
