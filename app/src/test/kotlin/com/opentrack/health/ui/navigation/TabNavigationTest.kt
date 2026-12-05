package com.opentrack.health.ui.navigation

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * The dead bottom-nav tap had two layers, and these tests pin both.
 *
 * Layer one: from Today, the "Insights" / "All workouts" shortcuts pushed their target with a
 * plain `navigate()`, leaving `[dashboard, insights]` with the bar highlighting Insights.
 *
 * Layer two, the subtle one: tapping Today then ran `navigate(dashboard) { popUpTo(start)
 * { saveState = true } restoreState = true }`. Navigation stores the popped entries under the id
 * of the destination it popped up to — the start destination — and `restoreState` looks up that
 * same id. So tapping Today faithfully "restored" Insights. The fix is that returning to the
 * start destination is a pop, never a navigate.
 *
 * [FakeNav] models that mechanism (a back queue plus the saved-state map keyed by destination id)
 * so the rule is tested against behaviour rather than against a constant.
 */
class TabNavigationTest {

    /**
     * A faithful-enough model of `NavControllerImpl`'s tab-relevant behaviour.
     *
     * Only two details matter, and both mirror the real implementation:
     *  - `popUpTo(start, saveState = true)` records the popped stack under the *start*
     *    destination's id (`executePopOperations`);
     *  - `restoreState = true` replays whatever is recorded under the target's id
     *    (`navigate` → `restoreStateInternal`).
     */
    private class FakeNav(start: String = TabNavigation.START) {
        val stack = mutableListOf(start)
        /** destination id -> the stack that was saved under it. */
        val saved = mutableMapOf<String, List<String>>()

        val top: String get() = stack.last()

        fun push(route: String) {
            if (stack.lastOrNull() != route) stack.add(route)
        }

        /** The host's executor, minus the Compose plumbing. */
        fun apply(plan: TabPlan) {
            when (plan) {
                TabPlan.Stay -> Unit
                is TabPlan.PopToRoot -> {
                    if (!popTo(plan.route)) {
                        // Not on the stack: navigate instead (deep link into a nested screen).
                        switch(plan.route, restore = false)
                    }
                }
                is TabPlan.Switch -> switch(plan.route, restore = true)
            }
        }

        /** Pops everything above [route]; false when [route] is not on the stack. */
        private fun popTo(route: String): Boolean {
            val index = stack.indexOf(route)
            if (index < 0) return false
            stack.subList(index + 1, stack.size).clear()
            return true
        }

        /**
         * `navigate(route) { popUpTo(start) { saveState = true }; launchSingleTop; restoreState }`.
         */
        private fun switch(route: String, restore: Boolean) {
            // popUpTo(start, saveState = true): everything above start is saved under START's id.
            val startIndex = stack.indexOf(TabNavigation.START)
            if (startIndex >= 0 && startIndex < stack.lastIndex) {
                saved[TabNavigation.START] = stack.subList(startIndex + 1, stack.size).toList()
                stack.subList(startIndex + 1, stack.size).clear()
            }
            // restoreState: replay whatever was saved under the target's own id.
            val restored = if (restore) saved.remove(route) else null
            if (restored != null && restored.isNotEmpty() && restored.first() == route) {
                stack.addAll(restored)
                return
            }
            if (stack.lastOrNull() != route) stack.add(route)
        }
    }

    @Test
    fun everyTabOwnsItself() {
        TabNavigation.tabs.forEach { tab ->
            assertThat(TabNavigation.owningTab(tab)).isEqualTo(tab)
            assertThat(TabNavigation.showsBottomBar(tab)).isTrue()
        }
    }

    @Test
    fun thereAreExactlyFiveTabsInOrder() {
        assertThat(TabNavigation.tabs).containsExactly(
            TabNavigation.DASHBOARD,
            TabNavigation.CATALOG,
            TabNavigation.HISTORY,
            TabNavigation.INSIGHTS,
            TabNavigation.SETTINGS,
        ).inOrder()
    }

    @Test
    fun theStartDestinationIsATab() {
        // The whole "returning to Today is a pop" rule rests on this.
        assertThat(TabNavigation.START).isEqualTo(TabNavigation.DASHBOARD)
        assertThat(TabNavigation.tabs).contains(TabNavigation.START)
    }

    @Test
    fun nestedRoutesBelongToTheirTab() {
        assertThat(TabNavigation.owningTab(TabNavigation.WELLNESS)).isEqualTo(TabNavigation.DASHBOARD)
        assertThat(TabNavigation.owningTab(TabNavigation.SYNC)).isEqualTo(TabNavigation.SETTINGS)
        assertThat(TabNavigation.owningTab(TabNavigation.SENSORS)).isEqualTo(TabNavigation.SETTINGS)
    }

    @Test
    fun fullScreenRoutesHaveNoTab() {
        assertThat(TabNavigation.owningTab(TabNavigation.LIVE)).isNull()
        assertThat(TabNavigation.owningTab("detail/abc123")).isNull()
        assertThat(TabNavigation.showsBottomBar(TabNavigation.LIVE)).isFalse()
        assertThat(TabNavigation.showsBottomBar("detail/abc123")).isFalse()
    }

    @Test
    fun nullRouteOwnsNothing() {
        assertThat(TabNavigation.owningTab(null)).isNull()
        assertThat(TabNavigation.showsBottomBar(null)).isFalse()
    }

    // --- the reported bug, end to end -------------------------------------------------------

    @Test
    fun todayInsightsShortcutThenTodayTapLandsOnToday() {
        val nav = FakeNav()
        // The in-screen shortcut: goes through the same helper as a tab tap.
        nav.apply(TabNavigation.planFor(nav.top, TabNavigation.INSIGHTS))
        assertThat(nav.top).isEqualTo(TabNavigation.INSIGHTS)

        nav.apply(TabNavigation.planFor(nav.top, TabNavigation.DASHBOARD))
        assertThat(nav.top).isEqualTo(TabNavigation.DASHBOARD)
        // Today must be the only thing on the stack, not `[dashboard, insights]`.
        assertThat(nav.stack).containsExactly(TabNavigation.DASHBOARD)
    }

    @Test
    fun todayAllWorkoutsShortcutThenTodayTapLandsOnToday() {
        val nav = FakeNav()
        nav.apply(TabNavigation.planFor(nav.top, TabNavigation.CATALOG))
        assertThat(nav.top).isEqualTo(TabNavigation.CATALOG)

        nav.apply(TabNavigation.planFor(nav.top, TabNavigation.DASHBOARD))
        assertThat(nav.top).isEqualTo(TabNavigation.DASHBOARD)
        assertThat(nav.stack).containsExactly(TabNavigation.DASHBOARD)
    }

    @Test
    fun settingsInsightsShortcutThensTapsLandWhereverAsked() {
        val nav = FakeNav()
        nav.apply(TabNavigation.planFor(nav.top, TabNavigation.SETTINGS))
        assertThat(nav.top).isEqualTo(TabNavigation.SETTINGS)

        // Settings' "Insights and records" row.
        nav.apply(TabNavigation.planFor(nav.top, TabNavigation.INSIGHTS))
        assertThat(nav.top).isEqualTo(TabNavigation.INSIGHTS)

        nav.apply(TabNavigation.planFor(nav.top, TabNavigation.DASHBOARD))
        assertThat(nav.top).isEqualTo(TabNavigation.DASHBOARD)

        nav.apply(TabNavigation.planFor(nav.top, TabNavigation.SETTINGS))
        assertThat(nav.top).isEqualTo(TabNavigation.SETTINGS)
    }

    @Test
    fun settingsInsightsThenSettingsTapLandsBackOnSettings() {
        val nav = FakeNav()
        nav.apply(TabNavigation.planFor(nav.top, TabNavigation.SETTINGS))
        nav.apply(TabNavigation.planFor(nav.top, TabNavigation.INSIGHTS))
        nav.apply(TabNavigation.planFor(nav.top, TabNavigation.SETTINGS))
        assertThat(nav.top).isEqualTo(TabNavigation.SETTINGS)
        assertThat(nav.stack).containsExactly(TabNavigation.DASHBOARD, TabNavigation.SETTINGS)
    }

    @Test
    fun returningToTodayNeverReplaysTheTabWeCameFrom() {
        // The exact mechanism: after visiting every tab, going back to Today must not resurrect
        // whichever tab was saved under the start destination's id.
        TabNavigation.tabs.filter { it != TabNavigation.DASHBOARD }.forEach { tab ->
            val nav = FakeNav()
            nav.apply(TabNavigation.planFor(nav.top, tab))
            nav.apply(TabNavigation.planFor(nav.top, TabNavigation.DASHBOARD))
            assertThat(nav.top).isEqualTo(TabNavigation.DASHBOARD)
        }
    }

    // --- plan selection ---------------------------------------------------------------------

    @Test
    fun retappingTheCurrentTabRootStaysPut() {
        assertThat(TabNavigation.planFor(TabNavigation.DASHBOARD, TabNavigation.DASHBOARD))
            .isEqualTo(TabPlan.Stay)
        TabNavigation.tabs.forEach { tab ->
            assertThat(TabNavigation.planFor(tab, tab)).isEqualTo(TabPlan.Stay)
        }
    }

    @Test
    fun tappingTodayFromANestedTodayRoutePopsToRoot() {
        // Wellness is pushed from Today: the bar stays on Today, so the tap must pop.
        assertThat(TabNavigation.planFor(TabNavigation.WELLNESS, TabNavigation.DASHBOARD))
            .isEqualTo(TabPlan.PopToRoot(TabNavigation.DASHBOARD))
    }

    @Test
    fun tappingSettingsFromSyncPopsToRoot() {
        assertThat(TabNavigation.planFor(TabNavigation.SYNC, TabNavigation.SETTINGS))
            .isEqualTo(TabPlan.PopToRoot(TabNavigation.SETTINGS))
        assertThat(TabNavigation.planFor(TabNavigation.SENSORS, TabNavigation.SETTINGS))
            .isEqualTo(TabPlan.PopToRoot(TabNavigation.SETTINGS))
    }

    @Test
    fun nestedRouteIsPoppedNotRenavigated() {
        val nav = FakeNav()
        nav.push(TabNavigation.WELLNESS)
        nav.apply(TabNavigation.planFor(nav.top, TabNavigation.DASHBOARD))
        assertThat(nav.stack).containsExactly(TabNavigation.DASHBOARD)
    }

    @Test
    fun tappingADifferentTabSwitches() {
        TabNavigation.tabs.forEach { from ->
            TabNavigation.tabs.forEach { to ->
                if (from != to) {
                    val plan = TabNavigation.planFor(from, to)
                    if (to == TabNavigation.START) {
                        assertThat(plan).isEqualTo(TabPlan.PopToRoot(TabNavigation.START))
                    } else {
                        assertThat(plan).isEqualTo(TabPlan.Switch(to))
                    }
                }
            }
        }
    }

    @Test
    fun tappingATabFromAFullScreenRouteSwitches() {
        TabNavigation.tabs.forEach { tab ->
            val plan = TabNavigation.planFor(TabNavigation.LIVE, tab)
            val expected = if (tab == TabNavigation.START) {
                TabPlan.PopToRoot(TabNavigation.START)
            } else {
                TabPlan.Switch(tab)
            }
            assertThat(plan).isEqualTo(expected)
        }
    }

    @Test
    fun poppingToTodayFromAFullScreenRouteLandsOnToday() {
        // Live/detail hide the bar, but the same plan must still work if it is applied.
        val nav = FakeNav()
        nav.push(TabNavigation.LIVE)
        nav.apply(TabNavigation.planFor(nav.top, TabNavigation.DASHBOARD))
        assertThat(nav.top).isEqualTo(TabNavigation.DASHBOARD)
    }

    @Test
    fun anUnknownRouteSelectsRatherThanDeadEnds() {
        // A deep link or a renamed route must never leave the bar unresponsive.
        assertThat(TabNavigation.planFor("some/unknown/route", TabNavigation.HISTORY))
            .isEqualTo(TabPlan.Switch(TabNavigation.HISTORY))
    }

    @Test
    fun aNullCurrentRouteSwitches() {
        // Before the first back-stack entry resolves there is nothing to pop.
        TabNavigation.tabs.forEach { tab ->
            assertThat(TabNavigation.planFor(null, tab)).isEqualTo(TabPlan.Switch(tab))
        }
    }

    @Test
    fun aNonTabTargetIsTreatedAsASwitch() {
        assertThat(TabNavigation.planFor(TabNavigation.DASHBOARD, TabNavigation.WELLNESS))
            .isEqualTo(TabPlan.Switch(TabNavigation.WELLNESS))
    }

    @Test
    fun everyTabIsReachableFromEveryOtherTab() {
        // The property that makes the bar trustworthy: whatever tab you are on, one tap on any
        // other tab lands on that tab's root.
        TabNavigation.tabs.forEach { from ->
            TabNavigation.tabs.forEach { to ->
                val nav = FakeNav()
                nav.push(from)
                nav.apply(TabNavigation.planFor(from, to))
                assertThat(nav.top).isEqualTo(to)
            }
        }
    }

    @Test
    fun tabHoppingDoesNotGrowTheBackStack() {
        // Each tab replaces the last one, so the stack never becomes five tabs deep.
        val nav = FakeNav()
        TabNavigation.tabs.forEach { tab ->
            nav.apply(TabNavigation.planFor(nav.top, tab))
        }
        assertThat(nav.stack.size).isAtMost(2)
        assertThat(nav.top).isEqualTo(TabNavigation.SETTINGS)
    }
}
