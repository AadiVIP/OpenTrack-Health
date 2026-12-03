package com.opentrack.health.tracking

import java.util.concurrent.atomic.AtomicBoolean

/**
 * Process-wide visibility flag.
 *
 * Android 14 forbids a service started from the background from claiming the `location`
 * foreground-service type: while-in-use location is only available to a foreground app when
 * the start itself came from the background. The tracking service needs to know whether the
 * process currently has a visible activity so it can decide, honestly, whether GNSS is legal
 * right now — and re-declare the correct FGS type once the user opens the app.
 */
object AppVisibility {
    private val visible = AtomicBoolean(false)

    val isVisible: Boolean get() = visible.get()

    fun onActivityStarted() { visible.set(true) }
    fun onActivityStopped() { visible.set(false) }
}
