package com.opentrack.health.ui.navigation

/**
 * Which bottom-bar tab owns a route, and what tapping a tab should do.
 *
 * The dead-tap bug was structural: the Today screen's Workout shortcut pushed the picker with a
 * plain `navigate()`, so the back stack held `[dashboard, catalog]` while the bottom bar reported
 * `catalog`. Tapping Today then ran a `navigate(dashboard)` that Navigation treated as a no-op,
 * and the only way out was the system back gesture.
 *
 * Keeping the decision here — pure, with no NavController — means the "re-tap pops to root" rule
 * is unit-tested rather than discovered on a phone.
 */
enum class TabAction {
    /** A different tab (or a full-screen route) is showing: navigate to the tab. */
    SELECT,

    /** This tab is already showing, possibly with something pushed on top: pop back to its root. */
    POP_TO_ROOT,
}

object TabNavigation {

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

    /** The five tabs, in bottom-bar order. */
    val tabs: List<String> = listOf(DASHBOARD, CATALOG, HISTORY, INSIGHTS, SETTINGS)

    /**
     * Routes that belong to a tab even though they are not the tab's root.
     *
     * Wellness is reached from both Today and Settings; it is treated as part of Today because
     * that is where the primary entry point lives, and a wrong guess here only costs one extra
     * back press — whereas not knowing the route at all leaves the bar unable to pop it.
     */
    private val nestedOwners: Map<String, String> = mapOf(
        WELLNESS to DASHBOARD,
        SYNC to SETTINGS,
        SENSORS to SETTINGS,
    )

    /** Full-screen routes with no tab of their own; the bottom bar is hidden on these. */
    private val fullScreenRoutes: Set<String> = setOf(LIVE, DETAIL)

    /** The tab that owns [route], or null when the route is full-screen or unknown. */
    fun owningTab(route: String?): String? {
        if (route == null) return null
        if (route in tabs) return route
        nestedOwners[route]?.let { return it }
        // Detail carries its id in the path, so match on the prefix rather than equality.
        if (route.startsWith("detail/")) return null
        if (route in fullScreenRoutes) return null
        return null
    }

    /** True when the bottom bar should be visible for [route]. */
    fun showsBottomBar(route: String?): Boolean = owningTab(route) != null

    /**
     * What a tap on [targetTab] should do while [currentRoute] is showing.
     *
     * Re-tapping the tab you are already in always pops to its root, which is what makes the bar
     * feel alive instead of dead when a nested screen is open.
     */
    fun actionFor(currentRoute: String?, targetTab: String): TabAction {
        if (targetTab !in tabs) return TabAction.SELECT
        val owner = owningTab(currentRoute) ?: return TabAction.SELECT
        return if (owner == targetTab) TabAction.POP_TO_ROOT else TabAction.SELECT
    }
}
