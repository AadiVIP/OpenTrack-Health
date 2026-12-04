package com.opentrack.health.ui.components

import androidx.compose.foundation.layout.WindowInsets

/**
 * Window insets for a screen that is already inside the app's root `Scaffold`.
 *
 * `AppNavHost` wraps the whole `NavHost` in one `Scaffold`, and that Scaffold consumes the
 * system-bar insets once: its `innerPadding` carries the status-bar height at the top and the
 * navigation-bar (or bottom-bar) height at the bottom, and the `NavHost` applies it.
 *
 * Every screen inside therefore starts *already* below the status bar. A screen that adds its own
 * `Scaffold` and `TopAppBar` — the nested ones do, because they need a back arrow and actions —
 * would otherwise inset a second time: `TopAppBar`'s default `windowInsets` re-applies
 * `statusBars`, and the inner `Scaffold`'s default `contentWindowInsets` re-applies `systemBars`.
 * That is a status bar's worth of dead space at the top of the screen, which is exactly the
 * "Settings sits much lower than Insights" bug.
 *
 * The fix is to make the inner chrome inset-free and let the root Scaffold own the edges. Both
 * values below are that contract, named so a new nested screen can adopt it in two lines instead
 * of rediscovering the bug.
 */
object EmbeddedInsets {

    /**
     * Pass to a nested `Scaffold`'s `contentWindowInsets`.
     *
     * Zero on every edge, not just the top: the root Scaffold has already reserved the bottom for
     * the navigation bar and the bottom nav bar, so an inner Scaffold adding its own bottom inset
     * would leave a matching gap above the tab bar.
     */
    val Scaffold: WindowInsets = WindowInsets(0, 0, 0, 0)

    /**
     * Pass to a nested `TopAppBar`'s `windowInsets`.
     *
     * A `TopAppBar` only ever consumes the top inset, but zeroing the whole thing is clearer than
     * picking one side and leaves no doubt about the contract.
     */
    val TopAppBar: WindowInsets = WindowInsets(0, 0, 0, 0)
}
