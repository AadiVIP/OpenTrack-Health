package com.opentrack.health.domain.engine

import com.google.common.truth.Truth.assertThat
import com.opentrack.health.domain.model.RoutePointSummary
import org.junit.Test
import kotlin.math.sin

/**
 * The 3 000-point / 50-minute track is the case that killed the detail screen on a 3 GB phone:
 * every point became a polyline vertex, rebuilt on each recomposition.
 */
class RouteGeometryTest {

    private fun track(
        points: Int = 3_000,
        durationMs: Long = 50 * 60 * 1000L,
        speedVariation: Boolean = true,
    ): List<RoutePointSummary> {
        val stepMs = durationMs / (points - 1)
        var distance = 0.0
        return (0 until points).map { i ->
            // ~1.4 m/s walk with a slow sinusoid so the pace bands are not all identical.
            val speed = if (speedVariation) 1.4 + 0.35 * sin(i / 40.0) else 1.4
            val segment = speed * (stepMs / 1000.0)
            distance += segment
            RoutePointSummary(
                timestampMs = i * stepMs,
                // 0.00001 degrees latitude ≈ 1.11 m, enough to keep coordinates distinct.
                latitude = 51.5 + distance / 111_320.0,
                longitude = -0.12,
                altitudeM = 30.0 + 8.0 * sin(i / 120.0),
                speedMps = speed,
                cumulativeDistanceM = distance,
            )
        }
    }

    @Test
    fun longTrackProducesFewPolylinesNotThousands() {
        val plan = RouteGeometry.buildPlan(track())
        assertThat(plan.rawPointCount).isEqualTo(3_000)
        // The whole point of the fix: a handful of overlays, not one per point.
        assertThat(plan.runs.size).isLessThan(100)
        assertThat(plan.renderedVertexCount)
            .isAtMost(RouteGeometry.MAX_RENDER_VERTICES + 2 * plan.runs.size)
        assertThat(plan.renderedVertexCount).isLessThan(plan.rawPointCount)
    }

    @Test
    fun everyRunHasAtLeastTwoVertices() {
        val plan = RouteGeometry.buildPlan(track())
        plan.runs.forEach { run ->
            assertThat(run.vertices.size).isAtLeast(2)
            assertThat(run.colorIndex).isIn(0 until RouteGeometry.PACE_BUCKETS)
        }
    }

    @Test
    fun runsJoinWithoutGaps() {
        val plan = RouteGeometry.buildPlan(track())
        // Consecutive polylines must share their boundary vertex or the route shows hairlines.
        for (i in 1 until plan.runs.size) {
            val previous = plan.runs[i - 1].vertices.last()
            val current = plan.runs[i].vertices.first()
            assertThat(current).isEqualTo(previous)
        }
    }

    @Test
    fun boundsCoverStartAndEnd() {
        val points = track(points = 200)
        val plan = RouteGeometry.buildPlan(points)
        val bounds = plan.bounds
        assertThat(bounds).isNotNull()
        bounds!!
        assertThat(bounds.hasSpan).isTrue()
        assertThat(bounds.minLatitude).isAtMost(points.first().latitude)
        assertThat(bounds.maxLatitude).isAtLeast(points.last().latitude)
    }

    @Test
    fun zeroDistanceTrackDoesNotProduceNaNBands() {
        // A treadmill-style recording: timestamps advance, coordinates never move.
        val points = (0 until 500).map { i ->
            RoutePointSummary(
                timestampMs = i * 1_000L,
                latitude = 48.85,
                longitude = 2.35,
                altitudeM = 40.0,
                speedMps = 0.0,
                cumulativeDistanceM = 0.0,
            )
        }
        val plan = RouteGeometry.buildPlan(points)
        assertThat(plan.rawPointCount).isEqualTo(500)
        assertThat(plan.bounds?.hasSpan).isFalse()
        plan.runs.forEach { run ->
            run.vertices.forEach { vertex ->
                assertThat(vertex.latitude.isFinite()).isTrue()
                assertThat(vertex.longitude.isFinite()).isTrue()
            }
        }
    }

    @Test
    fun nanAndInvalidCoordinatesAreDropped() {
        val points = listOf(
            RoutePointSummary(0, 51.5, -0.12, 10.0, 1.2, 0.0),
            RoutePointSummary(1_000, Double.NaN, -0.12, 10.0, 1.2, 1.2),
            RoutePointSummary(2_000, 51.5001, Double.POSITIVE_INFINITY, 10.0, 1.2, 2.4),
            RoutePointSummary(3_000, 51.5002, -0.12, 10.0, 1.2, 3.6),
        )
        val plan = RouteGeometry.buildPlan(points)
        assertThat(plan.rawPointCount).isEqualTo(4)
        plan.runs.forEach { run ->
            run.vertices.forEach { vertex ->
                assertThat(vertex.latitude.isFinite()).isTrue()
                assertThat(vertex.longitude.isFinite()).isTrue()
            }
        }
    }

    @Test
    fun singlePointTrackStillRendersAStart() {
        val plan = RouteGeometry.buildPlan(
            listOf(RoutePointSummary(0, 51.5, -0.12, 10.0, 0.0, 0.0)),
        )
        assertThat(plan.runs).isEmpty()
        assertThat(plan.start).isNotNull()
        assertThat(plan.end).isEqualTo(plan.start)
        assertThat(plan.renderedVertexCount).isEqualTo(1)
    }

    @Test
    fun emptyTrackIsEmpty() {
        val plan = RouteGeometry.buildPlan(emptyList())
        assertThat(plan).isEqualTo(MapRenderPlan.EMPTY)
        assertThat(plan.bounds).isNull()
    }

    @Test
    fun vertexCapIsRespected() {
        val plan = RouteGeometry.buildPlan(track(), maxVertices = 50)
        // Each run adds a bridging vertex plus its own tail, so allow two per run over the cap.
        assertThat(plan.renderedVertexCount).isAtMost(50 + 2 * plan.runs.size)
    }

    @Test
    fun signatureChangesWithGeometry() {
        val a = RouteGeometry.buildPlan(track(points = 100))
        val b = RouteGeometry.buildPlan(track(points = 120))
        assertThat(a.signature).isNotEqualTo(b.signature)
    }

    @Test
    fun elevationProfileIsThinnedAndFinite() {
        val profile = RouteGeometry.elevationProfile(track(), bins = 120)
        assertThat(profile.size).isAtMost(120)
        assertThat(profile.size).isAtLeast(2)
        profile.forEach { assertThat(it.isFinite()).isTrue() }
    }

    @Test
    fun elevationProfileIsEmptyWithoutAltitude() {
        val noAltitude = track().map { it.copy(altitudeM = null) }
        assertThat(RouteGeometry.elevationProfile(noAltitude)).isEmpty()
    }

    @Test
    fun paceBandsSpanAllBucketsInOrder() {
        val bands = RouteGeometry.paceBands(track())
        assertThat(bands.size).isEqualTo(RouteGeometry.PACE_BUCKETS)
        assertThat(bands.map { it.colorIndex }).isEqualTo((0 until RouteGeometry.PACE_BUCKETS).toList())
        for (i in 1 until bands.size) {
            assertThat(bands[i].minSecPerKm).isAtLeast(bands[i - 1].minSecPerKm)
            assertThat(bands[i].minSecPerKm).isAtMost(bands[i].maxSecPerKm)
        }
    }

    @Test
    fun paceBandsAreEmptyForDegenerateTracks() {
        assertThat(RouteGeometry.paceBands(emptyList())).isEmpty()
        assertThat(RouteGeometry.paceBands(track().take(1))).isEmpty()
        // A genuinely stationary track: same coordinate every sample, so no segment has a pace.
        val frozen = (0 until 100).map { i ->
            RoutePointSummary(
                timestampMs = i * 1_000L,
                latitude = 48.85,
                longitude = 2.35,
                altitudeM = 40.0,
                speedMps = 0.0,
                cumulativeDistanceM = 0.0,
            )
        }
        assertThat(RouteGeometry.paceBands(frozen)).isEmpty()
    }
}
