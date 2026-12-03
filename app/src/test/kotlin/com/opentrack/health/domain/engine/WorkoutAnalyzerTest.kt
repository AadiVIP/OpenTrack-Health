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
    fun paceFormatterHandlesZeroAndReasonableValues() {
        assertThat(WorkoutAnalyzer.formatDuration(3_725_000L)).isEqualTo("1:02:05")
        assertThat(WorkoutAnalyzer.formatDuration(65_000L)).isEqualTo("1:05")
        assertThat(WorkoutAnalyzer.pace(0L, 1_000.0)).isEqualTo(0.0)
        assertThat(WorkoutAnalyzer.pace(300_000L, 0.0)).isEqualTo(0.0)
        assertThat(WorkoutAnalyzer.pace(300_000L, 1_000.0)).isWithin(0.01).of(300.0)
    }
}
