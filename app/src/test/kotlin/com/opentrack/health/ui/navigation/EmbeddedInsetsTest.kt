package com.opentrack.health.ui.navigation

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.google.common.truth.Truth.assertThat
import com.opentrack.health.ui.components.EmbeddedInsets
import org.junit.Test

/**
 * The double status-bar inset was a layout bug with no test to catch it: `Settings` sat a status
 * bar's height below `Insights` because it wrapped itself in a second `Scaffold` and `TopAppBar`,
 * both of which re-applied the top inset the root `Scaffold` had already consumed.
 *
 * These assertions pin the contract that fixes it. They cannot see a rendered pixel, but they can
 * stop the two structural mistakes that produced the bug from coming back: a root tab that grows
 * app-bar chrome of its own, and inset values that stop resolving to zero.
 */
class EmbeddedInsetsTest {

    /** Resolves the insets at a few densities; a non-zero value would be non-zero at all of them. */
    private val densities = listOf(1f, 2f, 2.75f, 3.5f)

    @Test
    fun embeddedScaffoldConsumesNoInsetAtAnyDensity() {
        // The root Scaffold owns every edge. An inner Scaffold that consumed anything would
        // reintroduce the gap: on the top for the status bar, at the bottom for the nav bar.
        densities.forEach { scale ->
            val density = Density(scale)
            with(EmbeddedInsets.Scaffold) {
                assertThat(getLeft(density, LayoutDirection.Ltr)).isEqualTo(0)
                assertThat(getTop(density)).isEqualTo(0)
                assertThat(getRight(density, LayoutDirection.Ltr)).isEqualTo(0)
                assertThat(getBottom(density)).isEqualTo(0)
            }
        }
    }

    @Test
    fun embeddedTopAppBarConsumesNoInsetAtAnyDensity() {
        // TopAppBar's default windowInsets is WindowInsets.systemBars, which is precisely the
        // value that produced the duplicate padding.
        densities.forEach { scale ->
            val density = Density(scale)
            with(EmbeddedInsets.TopAppBar) {
                assertThat(getLeft(density, LayoutDirection.Ltr)).isEqualTo(0)
                assertThat(getTop(density)).isEqualTo(0)
                assertThat(getRight(density, LayoutDirection.Ltr)).isEqualTo(0)
                assertThat(getBottom(density)).isEqualTo(0)
            }
        }
    }

    @Test
    fun everyRootTabIsStillATab() {
        // Settings became a root tab (no back arrow, same header as the others). If it ever
        // regresses to a nested route, its header would sit below the tab bar's status-bar
        // inset again and the bottom bar would stop highlighting it.
        assertThat(TabNavigation.owningTab(TabNavigation.SETTINGS)).isEqualTo(TabNavigation.SETTINGS)
        assertThat(TabNavigation.tabs).contains(TabNavigation.SETTINGS)
    }

    @Test
    fun screensWithTheirOwnAppBarAreNestedScreens() {
        // The complement: the screens that legitimately keep a TopAppBar are all pushed on top
        // of a tab, which is why they keep the back arrow and must use EmbeddedInsets.
        val withAppBar = listOf(
            TabNavigation.WELLNESS,
            TabNavigation.SYNC,
            TabNavigation.SENSORS,
        )
        withAppBar.forEach { route ->
            assertThat(TabNavigation.owningTab(route)).isNotNull()
            assertThat(TabNavigation.tabs).doesNotContain(route)
        }
    }
}
