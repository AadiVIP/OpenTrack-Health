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
    const val DASHBOARD = TabNavigation.DASHBOARD
    const val CATALOG = TabNavigation.CATALOG
    const val HISTORY = TabNavigation.HISTORY
    const val INSIGHTS = TabNavigation.INSIGHTS
    const val SETTINGS = TabNavigation.SETTINGS
    const val LIVE = TabNavigation.LIVE
    const val DETAIL = TabNavigation.DETAIL
    const val WELLNESS = TabNavigation.WELLNESS
    const val SYNC = TabNavigation.SYNC
    const val SENSORS = TabNavigation.SENSORS

    fun detail(id: String): String = "detail/$id"
}

private data class TopLevelDestination(
    val route: String,
    val label: String,
    val icon: ImageVector,
)

private val topLevelDestinations = listOf(
    TopLevelDestination(TabNavigation.DASHBOARD, "Today", Icons.Rounded.Home),
    TopLevelDestination(TabNavigation.CATALOG, "Workouts", Icons.Rounded.SportsGymnastics),
    TopLevelDestination(TabNavigation.HISTORY, "History", Icons.Rounded.History),
    TopLevelDestination(TabNavigation.INSIGHTS, "Insights", Icons.Rounded.Insights),
    TopLevelDestination(TabNavigation.SETTINGS, "Settings", Icons.Rounded.Settings),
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
    // A nested route still belongs to a tab (Wellness to Today, Sync to Settings), so the bar
    // stays visible and the owning tab stays highlighted. Otherwise tapping the tab you were
    // already in did nothing at all, which is the bug this fixes.
    val currentTab = TabNavigation.owningTab(currentRoute)
    val showBottomBar = currentTab != null

    // This is the only Scaffold that owns the system-bar insets. Its inner padding carries the
    // status bar at the top and the navigation bar (or the bottom bar, when shown) at the bottom,
    // and the NavHost applies it. Screens inside must therefore not inset again — nested ones
    // pass [EmbeddedInsets] to their own Scaffold and TopAppBar. Getting this wrong is what put
    // Settings a status bar's height below the other tabs.
    Scaffold(
        bottomBar = {
            if (showBottomBar) {
                NavigationBar {
                    topLevelDestinations.forEach { destination ->
                        NavigationBarItem(
                            selected = currentTab == destination.route,
                            onClick = {
                                when (TabNavigation.actionFor(currentRoute, destination.route)) {
                                    // Already in this tab, possibly on a nested screen: pop back
                                    // to the tab root. Without this the tap was a no-op and the
                                    // only escape was the system back gesture.
                                    TabAction.POP_TO_ROOT -> {
                                        // Already at the tab root: nothing to pop, and calling
                                        // navigate() here would rebuild the screen for no reason.
                                        if (currentRoute != destination.route) {
                                            val popped = navController.popBackStack(
                                                destination.route,
                                                inclusive = false,
                                            )
                                            // A tab root that was never on the stack (deep link)
                                            // still needs a real navigation, otherwise the tap
                                            // does nothing at all.
                                            if (!popped) {
                                                navController.navigate(destination.route) {
                                                    popUpTo(navController.graph.findStartDestination().id) {
                                                        saveState = true
                                                    }
                                                    launchSingleTop = true
                                                    restoreState = true
                                                }
                                            }
                                        }
                                    }
                                    TabAction.SELECT -> {
                                        navController.navigate(destination.route) {
                                            popUpTo(navController.graph.findStartDestination().id) {
                                                saveState = true
                                            }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    }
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
                    // The top-right "Workout" button switches to the Workouts tab rather than
                    // pushing the picker on top of Today. Pushing it left the back stack with
                    // [dashboard, catalog] while the bar highlighted Workouts, so tapping Today
                    // afterwards was a no-op; switching tabs keeps the bar and the screen in
                    // agreement and makes Today reachable again with one tap.
                    onOpenCatalog = { navController.navigateToTab(Routes.CATALOG) },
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
                    onOpenHistory = { navController.navigateToTab(Routes.HISTORY) },
                )
            }
            composable(Routes.SETTINGS) {
                SettingsScreen(
                    onOpenSensors = { navController.navigate(Routes.SENSORS) },
                    onOpenSync = { navController.navigate(Routes.SYNC) },
                    onOpenWellness = { navController.navigate(Routes.WELLNESS) },
                    onOpenInsights = { navController.navigateToTab(Routes.INSIGHTS) },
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

/**
 * Cross-tab navigation that keeps the bottom bar honest.
 *
 * Switching tabs from inside another tab must replace the stack rather than stack tabs on top of
 * each other, otherwise a few hops leave five tabs' worth of screens behind one back press.
 */
private fun NavHostController.navigateToTab(route: String) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
