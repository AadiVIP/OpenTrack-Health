package com.opentrack.health.domain.engine

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * The bug this covers: a flat 1.58 km walk reported 241 m of climb with "Low −105.2 • High 8.1".
 * A −105 m first fix snapped to 0 m one second later, and the remaining points jittered by a
 * couple of metres each — which a naive delta accumulator credits every single time.
 */
class ElevationFilterTest {

    @Test
    fun coldStartCliffIsNeverCounted() {
        val filter = ElevationFilter()
        // Point 0 carries the cliff, then the altitude settles at ground level.
        filter.add(timestampMs = 0L, altitudeM = -105.2, horizontalAccuracyM = 8.0)
        filter.add(timestampMs = 1_000L, altitudeM = 8.1, horizontalAccuracyM = 6.0)
        filter.add(timestampMs = 2_000L, altitudeM = 8.0, horizontalAccuracyM = 6.0)
        val gain = filter.add(timestampMs = 3_000L, altitudeM = 8.2, horizontalAccuracyM = 6.0)

        assertThat(gain).isEqualTo(0.0)
    }

    @Test
    fun flatWalkWithTwoMetreJitterDoesNotAccumulate() {
        val filter = ElevationFilter()
        var t = 0L
        // Ten minutes of flat ground with ±2 m noise, the shape of the reported walk.
        val jitter = listOf(0.0, 2.0, -1.5, 1.8, -2.0, 0.9, -1.2, 2.0, -1.7, 0.4)
        jitter.forEachIndexed { i, delta ->
            t = i * 1_000L
            filter.add(timestampMs = t, altitudeM = 30.0 + delta, horizontalAccuracyM = 5.0)
        }
        // Ten more minutes of the same, offset by one sample so the pattern does not repeat.
        for (i in 0 until 60) {
            t += 1_000L
            filter.add(timestampMs = t, altitudeM = 30.0 + jitter[(i + 3) % jitter.size], horizontalAccuracyM = 5.0)
        }

        // A 3.5 m deadband over ±2 m noise credits nothing, which is the whole point.
        assertThat(filter.elevationGainM).isLessThan(3.5)
    }

    @Test
    fun realMultiMetreClimbIsCounted() {
        val filter = ElevationFilter()
        var t = 0L
        // Warm up on flat ground, then climb 40 m steadily at ~1 m/s.
        repeat(6) {
            filter.add(timestampMs = t, altitudeM = 100.0, horizontalAccuracyM = 5.0)
            t += 1_000L
        }
        repeat(45) { i ->
            filter.add(timestampMs = t, altitudeM = 100.0 + i * 1.0, horizontalAccuracyM = 5.0)
            t += 1_000L
        }

        // The filter loses a few metres to the deadband and the EMA lag; 40 m of real climb must
        // still land in the high thirties rather than being swallowed.
        assertThat(filter.elevationGainM).isAtLeast(30.0)
        assertThat(filter.elevationGainM).isAtMost(45.0)
    }

    @Test
    fun impossibleVerticalJumpIsRejected() {
        val filter = ElevationFilter()
        filter.add(timestampMs = 0L, altitudeM = 100.0, horizontalAccuracyM = 5.0)
        // 200 m in one second is 200 m/s: a GPS artefact, not a hill.
        val gain = filter.add(timestampMs = 1_000L, altitudeM = 300.0, horizontalAccuracyM = 5.0)

        assertThat(gain).isEqualTo(0.0)
        // The wild sample must not have entered the median window either.
        assertThat(filter.smoothedAltitudeM!!).isLessThan(120.0)
    }

    @Test
    fun badHorizontalAccuracyIsIgnored() {
        val filter = ElevationFilter()
        filter.add(timestampMs = 0L, altitudeM = 100.0, horizontalAccuracyM = 5.0)
        val gain = filter.add(timestampMs = 1_000L, altitudeM = 160.0, horizontalAccuracyM = 90.0)

        assertThat(gain).isEqualTo(0.0)
        assertThat(filter.sampleAccepted).isFalse()
    }

    @Test
    fun poorVerticalAccuracyIsIgnoredWhenReported() {
        val filter = ElevationFilter()
        filter.add(timestampMs = 0L, altitudeM = 100.0, horizontalAccuracyM = 5.0, verticalAccuracyM = 8.0)
        val gain = filter.add(
            timestampMs = 1_000L,
            altitudeM = 140.0,
            horizontalAccuracyM = 5.0,
            verticalAccuracyM = 60.0,
        )

        assertThat(gain).isEqualTo(0.0)
    }

    @Test
    fun warmUpWindowIgnoresEarlyAltitude() {
        val filter = ElevationFilter(warmUpMs = 5_000L)
        // A 20 m jump inside the warm-up window must not be credited, even though it is slow
        // enough to pass the vertical-speed gate.
        filter.add(timestampMs = 0L, altitudeM = 100.0, horizontalAccuracyM = 5.0)
        filter.add(timestampMs = 2_000L, altitudeM = 110.0, horizontalAccuracyM = 5.0)
        val gain = filter.add(timestampMs = 4_000L, altitudeM = 120.0, horizontalAccuracyM = 5.0)

        assertThat(gain).isEqualTo(0.0)
    }

    @Test
    fun descentDoesNotSubtractFromGain() {
        val filter = ElevationFilter()
        var t = 0L
        repeat(6) {
            filter.add(timestampMs = t, altitudeM = 200.0, horizontalAccuracyM = 5.0)
            t += 1_000L
        }
        repeat(30) { i ->
            filter.add(timestampMs = t, altitudeM = 200.0 - i * 1.5, horizontalAccuracyM = 5.0)
            t += 1_000L
        }

        assertThat(filter.elevationGainM).isEqualTo(0.0)
    }

    @Test
    fun resetClearsEverything() {
        val filter = ElevationFilter()
        var t = 0L
        repeat(6) {
            filter.add(timestampMs = t, altitudeM = 100.0, horizontalAccuracyM = 5.0)
            t += 1_000L
        }
        // A gentle climb, slow enough to pass the vertical-speed gate.
        repeat(10) {
            filter.add(timestampMs = t, altitudeM = 100.0 + (t / 1_000L), horizontalAccuracyM = 5.0)
            t += 1_000L
        }
        assertThat(filter.elevationGainM).isGreaterThan(0.0)

        filter.reset()

        assertThat(filter.elevationGainM).isEqualTo(0.0)
        assertThat(filter.smoothedAltitudeM).isNull()
    }

    @Test
    fun batchSmoothingMatchesStreamingFilter() {
        val samples = (0 until 40).map { i ->
            ElevationSample(
                timestampMs = i * 1_000L,
                altitudeM = 100.0 + i * 0.8,
                accuracyM = 5.0,
            )
        }
        val smoothed = ElevationFilter.smooth(samples)
        val batchGain = ElevationFilter.computeGain(samples)

        val streaming = ElevationFilter()
        samples.forEach {
            streaming.add(
                timestampMs = it.timestampMs,
                altitudeM = it.altitudeM,
                horizontalAccuracyM = it.accuracyM,
            )
        }

        assertThat(smoothed).hasSize(samples.size)
        // The batch helper must reproduce the streaming filter exactly, not approximately: the
        // detail screen and the live recording have to agree on the number.
        assertThat(batchGain).isEqualTo(streaming.elevationGainM)
    }

    @Test
    fun accumulateGainUsesHysteresisOnASmoothedSeries() {
        // A flat series jittering by 1 m each side of 50 m must credit nothing.
        val flat = (0 until 50).map { 50.0 + if (it % 2 == 0) 1.0 else -1.0 }
        assertThat(ElevationFilter.accumulateGain(flat)).isEqualTo(0.0)

        // A genuine 12 m climb must be credited in full.
        val climb = (0 until 13).map { 50.0 + it }
        assertThat(ElevationFilter.accumulateGain(climb)).isWithin(0.01).of(12.0)
    }

    @Test
    fun legacyTrackerRoutesGpsThroughTheFilter() {
        val tracker = ElevationTracker()
        var t = 0L
        // The exact cold-start shape: -105 m, then ground level, then flat jitter.
        tracker.add(altitudeM = -105.2, fromBarometer = false, timestampMs = t)
        t += 1_000L
        repeat(60) { i ->
            tracker.add(
                altitudeM = 8.1 + if (i % 2 == 0) 1.2 else -0.9,
                fromBarometer = false,
                timestampMs = t,
                horizontalAccuracyM = 6.0,
            )
            t += 1_000L
        }

        // Under 10 m: the cliff is gone and the jitter no longer accumulates. Before the fix
        // this exact series produced 241 m.
        assertThat(tracker.elevationGainM).isLessThan(10.0)
    }
}
