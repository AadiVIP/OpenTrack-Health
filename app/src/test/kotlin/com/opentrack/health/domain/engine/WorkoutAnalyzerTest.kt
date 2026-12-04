package com.opentrack.health.domain.engine

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class WorkoutAnalyzerTest {

    private fun point(
        index: Int,
        timestamp: Long,
        segment: Double,
        elevation: Double? = null,
        steps: Long = index * 100L,
    ) = RoutePointData(
        timestampMs = timestamp,
        latitude = 37.0 + index * 0.0005,
        longitude = -122.0,
        altitudeM = elevation,
        accuracyM = 5.0,
        speedMps = 1.4,
        segmentDistanceM = segment,
        cumulativeDistanceM = index * segment,
        cumulativeSteps = steps,
        activeElapsedMs = timestamp,
    )

    @Test
    fun trimDropsTailAndRecalculatesDistanceAndDuration() {
        val points = (0..10).map { point(it, it * 60_000L, 100.0, elevation = 10.0 + it) }
        // Keep 5 minutes in the middle only.
        val summary = WorkoutAnalyzer.trim(
            points = points,
            trimStartMs = 120_000L,
            trimEndMs = 300_000L,
            splitMeters = 500.0,
        )
        assertThat(summary).isNotNull()
        assertThat(summary!!.pointCount).isEqualTo(4)
        assertThat(summary.distanceM).isEqualTo(300.0)
        assertThat(summary.activeDurationMs).isEqualTo(180_000L)
        assertThat(summary.splits).isNotEmpty()
        assertThat(summary.avgPaceSecPerKm).isGreaterThan(0.0)
    }

    @Test
    fun trimProducesFullAndPartialSplits() {
        val points = (0..22).map { point(it, it * 60_000L, 100.0) }
        val summary = WorkoutAnalyzer.trim(points, 0L, 22 * 60_000L, splitMeters = 500.0)!!
        assertThat(summary.pointCount).isEqualTo(23)
        assertThat(summary.splits.count { !it.isPartial }).isEqualTo(4)
        assertThat(summary.splits.last().isPartial).isTrue()
    }

    @Test
    fun trimRejectsTooShortWindow() {
        val points = (0..3).map { point(it, it * 5_000L, 100.0) }
        // Ten seconds of activity is below the 15 second floor.
        assertThat(WorkoutAnalyzer.trim(points, 0L, 10_000L)).isNull()
        // Empty window.
        assertThat(WorkoutAnalyzer.trim(points, 120_000L, 120_000L)).isNull()
        // Exactly the floor is accepted.
        assertThat(WorkoutAnalyzer.trim(points, 0L, 15_000L)).isNotNull()
    }

    @Test
    fun elevationIgnoresNoiseBelowOneMetre() {
        val flat = listOf(
            point(0, 0, 0.0, elevation = 100.0),
            point(1, 30_000, 50.0, elevation = 100.4),
            point(2, 60_000, 50.0, elevation = 100.8),
            point(3, 90_000, 50.0, elevation = 101.0),
        )
        val summary = WorkoutAnalyzer.trim(flat, 0L, 90_000L)!!
        assertThat(summary.elevationGainM).isWithin(0.001).of(0.0)
    }

    @Test
    fun trimIgnoresTheColdStartAltitudeCliff() {
        // The reported walk: a -105 m first fix, then ground level, then flat jitter. Under the
        // old 1 m delta rule this produced 241 m of climb; the cleaned pipeline must produce
        // essentially none.
        val points = mutableListOf<RoutePointData>()
        points.add(point(0, 0L, 0.0, elevation = -105.2))
        for (i in 1..120) {
            points.add(
                point(
                    index = i,
                    timestamp = i * 2_000L,
                    segment = 2.8,
                    elevation = 8.1 + if (i % 2 == 0) 1.7 else -1.2,
                ),
            )
        }
        val summary = WorkoutAnalyzer.trim(points, 0L, 120 * 2_000L)!!

        assertThat(summary.elevationGainM).isLessThan(5.0)
    }

    @Test
    fun trimCountsARealClimb() {
        // 1 200 points climbing 0.1 m every two seconds: 120 m over 40 minutes.
        val points = (0..1_200).map { i ->
            point(i, i * 2_000L, 2.8, elevation = 50.0 + i * 0.1)
        }
        val summary = WorkoutAnalyzer.trim(points, 0L, 1_200 * 2_000L)!!

        assertThat(summary.elevationGainM).isAtLeast(80.0)
        assertThat(summary.elevationGainM).isAtMost(125.0)
    }

    @Test
    fun splitElevationSumsToTheTotal() {
        // The hysteresis reference is carried across splits, so the parts add up to the whole
        // instead of each split inventing a small climb of its own.
        val points = (0..600).map { i ->
            point(i, i * 2_000L, 5.0, elevation = 20.0 + i * 0.2)
        }
        val summary = WorkoutAnalyzer.trim(points, 0L, 600 * 2_000L, splitMeters = 1_000.0)!!

        val splitSum = summary.splits.sumOf { it.elevationDeltaM }
        assertThat(splitSum).isWithin(0.01).of(summary.elevationGainM)
    }

    @Test
    fun flatSplitShowsNoClimb() {
        val points = (0..300).map { i ->
            point(i, i * 2_000L, 5.0, elevation = 40.0 + if (i % 2 == 0) 1.9 else -1.4)
        }
        val summary = WorkoutAnalyzer.trim(points, 0L, 300 * 2_000L, splitMeters = 1_000.0)!!

        summary.splits.forEach { assertThat(it.elevationDeltaM).isLessThan(3.5) }
    }

    @Test
    fun paceFormatterHandlesZeroAndReasonableValues() {
        assertThat(WorkoutAnalyzer.formatDuration(3_725_000L)).isEqualTo("1:02:05")
        assertThat(WorkoutAnalyzer.formatDuration(65_000L)).isEqualTo("1:05")
        assertThat(WorkoutAnalyzer.pace(0L, 1_000.0)).isEqualTo(0.0)
        assertThat(WorkoutAnalyzer.pace(300_000L, 0.0)).isEqualTo(0.0)
        assertThat(WorkoutAnalyzer.pace(300_000L, 1_000.0)).isWithin(0.01).of(300.0)
    }
}
