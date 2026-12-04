package com.opentrack.health.ui.navigation

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * The dead bottom-nav tap: from Today, the top-right Workout shortcut pushed the picker on top of
 * Today, the bar highlighted Workouts, and tapping Today did nothing because `navigate(dashboard)`
 * from `[dashboard, catalog]` is a no-op. The rule that fixes it is "tapping the tab you are
 * already in pops to its root", and it is tested here rather than on a phone.
 */
class TabNavigationTest {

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
        assertThat(TabNavigation.actionFor(null, TabNavigation.DASHBOARD)).isEqualTo(TabAction.SELECT)
    }

    @Test
    fun retappingTheCurrentTabRootPopsToRoot() {
        // Already on Today: the action is still POP_TO_ROOT; the caller skips the pop when the
        // route already matches, which is what stops a pointless rebuild.
        assertThat(TabNavigation.actionFor(TabNavigation.DASHBOARD, TabNavigation.DASHBOARD))
            .isEqualTo(TabAction.POP_TO_ROOT)
    }

    @Test
    fun tappingTodayFromANestedTodayRoutePopsToRoot() {
        // The exact reported case: Wellness is pushed from Today.
        assertThat(TabNavigation.actionFor(TabNavigation.WELLNESS, TabNavigation.DASHBOARD))
            .isEqualTo(TabAction.POP_TO_ROOT)
    }

    @Test
    fun tappingSettingsFromSyncPopsToRoot() {
        assertThat(TabNavigation.actionFor(TabNavigation.SYNC, TabNavigation.SETTINGS))
            .isEqualTo(TabAction.POP_TO_ROOT)
        assertThat(TabNavigation.actionFor(TabNavigation.SENSORS, TabNavigation.SETTINGS))
            .isEqualTo(TabAction.POP_TO_ROOT)
    }

    @Test
    fun tappingADifferentTabSelectsIt() {
        TabNavigation.tabs.forEach { from ->
            TabNavigation.tabs.forEach { to ->
                if (from != to) {
                    assertThat(TabNavigation.actionFor(from, to)).isEqualTo(TabAction.SELECT)
                }
            }
        }
    }

    @Test
    fun tappingATabFromAFullScreenRouteSelectsIt() {
        TabNavigation.tabs.forEach { tab ->
            assertThat(TabNavigation.actionFor(TabNavigation.LIVE, tab)).isEqualTo(TabAction.SELECT)
            assertThat(TabNavigation.actionFor("detail/xyz", tab)).isEqualTo(TabAction.SELECT)
        }
    }

    @Test
    fun anUnknownRouteSelectsRatherThanDeadEnds() {
        // A deep link or a renamed route must never leave the bar unresponsive.
        assertThat(TabNavigation.actionFor("some/unknown/route", TabNavigation.HISTORY))
            .isEqualTo(TabAction.SELECT)
    }

    @Test
    fun aNonTabTargetIsTreatedAsASelect() {
        assertThat(TabNavigation.actionFor(TabNavigation.DASHBOARD, TabNavigation.WELLNESS))
            .isEqualTo(TabAction.SELECT)
    }

    @Test
    fun everyTabIsReachableFromEveryOtherTab() {
        // The property that makes the bar trustworthy: whatever tab you are on, one tap on any
        // other tab lands on that tab's root.
        TabNavigation.tabs.forEach { from ->
            TabNavigation.tabs.forEach { to ->
                val action = TabNavigation.actionFor(from, to)
                val landsOnRoot = when (action) {
                    TabAction.SELECT -> true
                    TabAction.POP_TO_ROOT -> from == to
                }
                assertThat(landsOnRoot).isTrue()
            }
        }
    }
}
