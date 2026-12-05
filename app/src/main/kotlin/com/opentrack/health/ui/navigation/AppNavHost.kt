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
    // Every tab tap and every in-screen cross-tab shortcut runs through this one function, so
    // there is a single definition of "go to a tab" in the app.
    val openTab: (String) -> Unit = { route -> navController.execute(TabNavigation.planFor(currentRoute, route)) }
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
                            onClick = { openTab(destination.route) },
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
                    onOpenCatalog = { openTab(Routes.CATALOG) },
                    onOpenHistory = { openTab(Routes.HISTORY) },
                    onOpenWellness = { navController.navigate(Routes.WELLNESS) },
                    onOpenInsights = { openTab(Routes.INSIGHTS) },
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
                    onOpenHistory = { openTab(Routes.HISTORY) },
                )
            }
            composable(Routes.SETTINGS) {
                SettingsScreen(
                    onOpenSensors = { navController.navigate(Routes.SENSORS) },
                    onOpenSync = { navController.navigate(Routes.SYNC) },
                    onOpenWellness = { navController.navigate(Routes.WELLNESS) },
                    onOpenInsights = { openTab(Routes.INSIGHTS) },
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
 * Executes a [TabPlan] on the live back stack.
 *
 * `Stay` deliberately does nothing: re-navigating to the screen you are on rebuilt it for no
 * reason, which is what made a tap on the current tab feel like a flicker.
 *
 * `PopToRoot` is always a pop and never a navigate. For the start destination that is not merely
 * an optimisation — `navigate(start) { restoreState = true }` replays whatever the last tab saved
 * under the start destination's id, which is exactly how tapping Today used to land on Insights.
 *
 * `Switch` keeps the canonical tab-replacement options, so hopping between tabs replaces the
 * stack rather than growing it, while each tab keeps its own scroll position via `saveState`.
 * `restoreState` is safe here because the target is never the start destination (that case is
 * handled as a pop above), so it can only restore its own tab's stack.
 */
private fun NavHostController.execute(plan: TabPlan) {
    when (plan) {
        TabPlan.Stay -> Unit
        is TabPlan.PopToRoot -> {
            // Already at that root: nothing to pop. `popBackStack` returns false for an empty
            // pop, so without this guard the fallback below would rebuild the screen.
            if (currentDestination?.route == plan.route) return
            if (!popBackStack(plan.route, inclusive = false)) {
                // The route is not on the stack at all — a deep link straight into a nested
                // screen. Repair the stack with a plain navigation; deliberately no
                // `restoreState`, since the whole point of this path is that there is no saved
                // state worth replaying.
                navigate(plan.route) {
                    popUpTo(graph.findStartDestination().id) { inclusive = false }
                    launchSingleTop = true
                }
            }
        }
        is TabPlan.Switch -> navigate(plan.route) {
            popUpTo(graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }
}
