package com.opentrack.health.ui.navigation

/**
 * What a tap on a bottom-bar tab should execute.
 *
 * This is the whole navigation decision, kept pure so it can be unit-tested without a
 * `NavController`. The host simply executes the returned plan.
 */
sealed interface TabPlan {

    /** The tab's root is already the top of the stack: nothing to do. */
    data object Stay : TabPlan

    /**
     * Pop the back stack down to [route] without navigating.
     *
     * Used for Today (the graph's start destination) and for a tab that owns the current screen
     * through a nested route such as Sync → Settings.
     */
    data class PopToRoot(val route: String) : TabPlan

    /** Replace the current tab with [route]: pop everything above the start destination, navigate. */
    data class Switch(val route: String) : TabPlan
}

/**
 * Which bottom-bar tab owns a route, and what tapping a tab should do.
 *
 * The dead-tap bug had two layers, and both had to be understood before either was fixed:
 *
 * 1. A cross-tab shortcut (Today's "Insights" / "All workouts", Settings' "Insights and records")
 *    pushed its target with a plain `navigate()`. The back stack became `[dashboard, insights]`,
 *    the bar highlighted Insights, and Today was no longer the top of anything.
 *
 * 2. Tapping Today then ran `navigate(dashboard) { popUpTo(start) { saveState = true }
 *    restoreState = true }`. Navigation's `popUpTo(..., saveState = true)` stores the popped
 *    entries under *the id of the destination you popped up to* — the start destination — and
 *    `restoreState = true` then looks up exactly that id and replays it
 *    (`NavControllerImpl.executePopOperations` → `backStackMap[foundDestination.id]` →
 *    `restoreStateInternal`). So tapping Today "restored" Insights. The tap looked dead because
 *    the app faithfully returned to the screen it had just been told to save.
 *
 * The rule that actually holds is therefore: **returning to the start destination is always a
 * pop, never a navigate**. Today sits at the bottom of every stack, so popping to it can never
 * fail, and it cannot replay another tab's saved state. Tapping a different tab replaces the
 * stack instead of growing it.
 */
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

    /** The graph's start destination, and the tab that must always be one tap away. */
    const val START = DASHBOARD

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
     * Every in-screen cross-tab shortcut must come through here too, so there is exactly one
     * answer to "what does tapping a tab do" in the whole app.
     */
    fun planFor(currentRoute: String?, targetTab: String): TabPlan {
        // A route that is not a tab is still navigated to; the caller just never gets a plan that
        // pops something unrelated. (No call site does this today, but it keeps the function total.)
        if (targetTab !in tabs) return TabPlan.Switch(targetTab)
        // The current route is unknown (first composition, a deep link before the graph resolves):
        // switching is the safe move — popping an unknown screen would be a guess.
        if (currentRoute == null) return TabPlan.Switch(targetTab)
        if (currentRoute == targetTab) return TabPlan.Stay
        // The start destination is the bottom of every stack. Always pop to it: a navigate would
        // re-enter whatever the last tab left saved under this id.
        if (targetTab == START) return TabPlan.PopToRoot(START)
        // Already inside this tab, on one of its nested screens (Sync, Sensors): pop to its root.
        if (owningTab(currentRoute) == targetTab) return TabPlan.PopToRoot(targetTab)
        return TabPlan.Switch(targetTab)
    }
}
