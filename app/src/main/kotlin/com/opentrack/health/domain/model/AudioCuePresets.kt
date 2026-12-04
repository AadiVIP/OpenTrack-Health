package com.opentrack.health.domain.model

/**
 * The selectable presets for spoken cues during a workout.
 *
 * Kept out of the composable so the label list can be asserted in a plain JVM test: a duplicate
 * label (two presets both reading "1 km") is otherwise invisible until someone runs the app on a
 * narrow phone and cannot tell the options apart.
 */
object AudioCuePresets {

    /**
     * Metric presets in metres, imperial in metres too so the stored setting stays one unit.
     * A mile is 1 609.344 m; 402 m is a quarter mile, 805 m a half.
     */
    val metricDistancesMeters: List<Int> = listOf(500, 1_000, 1_500, 2_000, 5_000)
    val imperialDistancesMeters: List<Int> = listOf(402, 805, 1_609, 3_219, 8_047)

    val intervalMinutes: List<Int> = listOf(5, 10, 15, 30)

    fun distancePresets(imperial: Boolean): List<Int> =
        if (imperial) imperialDistancesMeters else metricDistancesMeters

    /**
     * The presets plus whatever value is actually stored.
     *
     * A saved 1 600 m predates this list, and a unit switch leaves a metric value in place while
     * the imperial list is on screen. Without this the selected chip simply vanishes from the
     * group and the user sees no selection at all, which reads as a bug. The stored value is
     * merged in order so the group still scans left to right.
     */
    fun distancePresets(imperial: Boolean, selectedMeters: Int): List<Int> {
        val presets = distancePresets(imperial)
        if (presets.contains(selectedMeters)) return presets
        return (presets + selectedMeters).sorted()
    }
}
