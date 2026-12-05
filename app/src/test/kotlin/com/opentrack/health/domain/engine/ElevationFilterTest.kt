package com.opentrack.health.domain.engine

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

/**
 * The bugs this covers: a flat 1.58 km walk reported 241 m of climb with "Low −105.2 • High 8.1",
 * and a later flat 1.73 km walk still reported 75 m from slow ±12 m multipath waves. The first was
 * a cold-start cliff; the second was a wave that survives any time-domain filter.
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

        assertThat(filter.elevationGainM).isEqualTo(0.0)
    }

    /**
     * The exact reported failure: 1.73 km of flat ground with ±12 m waves that repeat slowly
     * enough to pass the vertical-speed gate and survive a median filter.
     */
    @Test
    fun flatWalkWithSlowTwelveMetreWavesCreditsNothing() {
        val filter = ElevationFilter()
        var t = 0L
        var distance = 0.0
        // 620 samples at 1.4 m/s and one sample per second: 868 m of walking per lap of the wave.
        repeat(620) { i ->
            distance += 1.4
            t = i * 1_000L
            val altitude = 50.0 + 12.0 * sin(2 * PI * distance / 340.0)
            filter.add(
                timestampMs = t,
                altitudeM = altitude,
                horizontalAccuracyM = 6.0,
                distanceM = distance,
            )
        }

        // Was 75 m. A distance-domain low-pass turns the wave into a slope of nearly zero.
        assertThat(filter.elevationGainM).isLessThan(1.0)
    }

    @Test
    fun sustainedThirtyFiveMetreClimbIsAccurate() {
        val filter = ElevationFilter()
        var distance = 0.0
        // 1.4 km of walking: 200 m flat, a 35 m climb over 580 m, then 560 m of flat summit. The
        // trailing flat stretch matters — a track that ends the instant the summit is reached has
        // not yet let the distance low-pass catch up, and no causal filter can know the climb is
        // over before it sees the ground level off.
        repeat(1_000) { i ->
            distance += 1.4
            val altitude = when {
                distance <= 200.0 -> 50.0
                distance < 780.0 -> 50.0 + 35.0 * (distance - 200.0) / 580.0
                else -> 85.0
            }
            filter.add(
                timestampMs = i * 1_000L,
                altitudeM = altitude,
                horizontalAccuracyM = 6.0,
                distanceM = distance,
            )
        }

        // The 8 m GPS deadband costs one chunk at the start; 33–35 m of a 35 m climb is correct.
        assertThat(filter.elevationGainM).isAtLeast(30.0)
        assertThat(filter.elevationGainM).isAtMost(36.0)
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
    fun verticalAccuracyWorseThanEighteenMetresIsIgnored() {
        val filter = ElevationFilter()
        filter.add(timestampMs = 0L, altitudeM = 100.0, horizontalAccuracyM = 5.0, verticalAccuracyM = 8.0)
        // 19 m of reported vertical error is worse than the 18 m gate, so the sample is dropped
        // even though its horizontal accuracy is perfect.
        val gain = filter.add(
            timestampMs = 1_000L,
            altitudeM = 140.0,
            horizontalAccuracyM = 5.0,
            verticalAccuracyM = 19.0,
        )

        assertThat(gain).isEqualTo(0.0)
        assertThat(filter.sampleAccepted).isFalse()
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
        var distance = 0.0
        // A 20 m climb over 300 m of travel, then 400 m of flat summit so the low-pass converges.
        repeat(500) { i ->
            distance += 1.4
            t = i * 1_000L
            val altitude = if (distance <= 300.0) 100.0 + 20.0 * (distance / 300.0) else 120.0
            filter.add(
                timestampMs = t,
                altitudeM = altitude,
                horizontalAccuracyM = 5.0,
                distanceM = distance,
            )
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

        // A series that jumps 12 m in one step clears the 8 m GPS deadband and is credited in full.
        assertThat(ElevationFilter.accumulateGain(listOf(50.0, 62.0))).isWithin(0.01).of(12.0)

        // A 1 m-per-sample ramp moves 12 m in total but never more than 1 m from the last credited
        // reference, so the 8 m hysteresis — correctly — refuses the whole thing. This is the
        // documented trade-off of a wide deadband: a long, very gentle grade is invisible to it.
        val slowRamp = (50..62).map { it.toDouble() }
        assertThat(ElevationFilter.accumulateGain(slowRamp)).isWithin(0.01).of(8.0)

        // With the barometric deadband the same gentle ramp is credited in full: each 3 m of
        // accumulated move clears the gate, so all 12 m lands.
        assertThat(ElevationFilter.accumulateGain(slowRamp, ElevationFilter.BAROMETER_DEADBAND_M))
            .isWithin(0.01).of(12.0)
    }

    // ---- Barometer path -------------------------------------------------------------------

    @Test
    fun barometerUsesThreeMetreDeadband() {
        val filter = ElevationFilter(source = ElevationSource.BAROMETER)
        assertThat(filter.elevationGainM).isEqualTo(0.0)

        // A 2.5 m rise is below one floor and must not be credited.
        var level = 100.0
        repeat(20) {
            filter.add(timestampMs = it * 1_000L, altitudeM = level)
        }
        level += 2.5
        repeat(20) {
            filter.add(timestampMs = (20 + it) * 1_000L, altitudeM = level)
        }
        assertThat(filter.elevationGainM).isEqualTo(0.0)

        // Crossing a whole floor does credit.
        level += 3.5
        repeat(20) {
            filter.add(timestampMs = (40 + it) * 1_000L, altitudeM = level)
        }
        assertThat(filter.elevationGainM).isGreaterThan(0.0)
    }

    @Test
    fun barometerIgnoresGpsOnlyGates() {
        // A barometer sample carries no horizontal accuracy and no distance. The GPS gates must
        // not reject it just because those fields are absent.
        val filter = ElevationFilter(source = ElevationSource.BAROMETER)
        var level = 100.0
        repeat(10) {
            filter.add(timestampMs = it * 1_000L, altitudeM = level)
        }
        level += 10.0
        repeat(10) {
            filter.add(timestampMs = (10 + it) * 1_000L, altitudeM = level)
        }
        assertThat(filter.elevationGainM).isGreaterThan(5.0)
    }

    @Test
    fun floorsComeFromBarometricGainDividedByThree() {
        val filter = ElevationFilter(source = ElevationSource.BAROMETER)
        var level = 100.0
        repeat(6) {
            filter.add(timestampMs = it * 1_000L, altitudeM = level)
        }
        // Three whole floors, climbed one at a time.
        repeat(3) {
            level += 3.0
            repeat(6) { step ->
                filter.add(timestampMs = (1_000L * (6 + it * 6 + step)), altitudeM = level)
            }
        }

        val floors = ElevationFilter.floorsFromGain(filter.elevationGainM)
        assertThat(floors).isAtLeast(1.0)
        assertThat(floors).isAtMost(3.0)
        // And the arithmetic is exactly gain / 3.
        assertThat(floors).isWithin(0.001).of(filter.elevationGainM / 3.0)
    }

    @Test
    fun floorsAreZeroForZeroGain() {
        assertThat(ElevationFilter.floorsFromGain(0.0)).isEqualTo(0.0)
        assertThat(ElevationFilter.floorsFromGain(-5.0)).isEqualTo(0.0)
        assertThat(ElevationFilter.floorsFromGain(Double.NaN)).isEqualTo(0.0)
    }

    @Test
    fun trackerReportsGpsSourceUntilABarometerArrives() {
        val tracker = ElevationTracker()
        tracker.add(altitudeM = 100.0, fromBarometer = false, timestampMs = 0L)
        assertThat(tracker.elevationSource).isEqualTo(ElevationSource.GPS)
        assertThat(tracker.floorsClimbed).isEqualTo(0.0)

        tracker.add(altitudeM = 100.0, fromBarometer = true, timestampMs = 1_000L)
        assertThat(tracker.elevationSource).isEqualTo(ElevationSource.BAROMETER)
    }

    @Test
    fun gpsOnlyTrackerNeverReportsFloors() {
        val tracker = ElevationTracker()
        var distance = 0.0
        repeat(400) { i ->
            distance += 1.4
            // A genuine climb, but through GPS only: floors must stay at zero because the number
            // is not trustworthy enough to publish as a stair count.
            tracker.add(
                altitudeM = 50.0 + i * 0.1,
                fromBarometer = false,
                timestampMs = i * 1_000L,
                horizontalAccuracyM = 6.0,
                distanceM = distance,
            )
        }

        assertThat(tracker.elevationGainM).isGreaterThan(0.0)
        assertThat(tracker.floorsClimbed).isEqualTo(0.0)
        assertThat(tracker.elevationSource).isEqualTo(ElevationSource.GPS)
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

    @Test
    fun sourceRoundTripsThroughStorage() {
        assertThat(ElevationSource.fromStorage("BAROMETER")).isEqualTo(ElevationSource.BAROMETER)
        assertThat(ElevationSource.fromStorage("barometer")).isEqualTo(ElevationSource.BAROMETER)
        assertThat(ElevationSource.fromStorage("GPS")).isEqualTo(ElevationSource.GPS)
        // Rows written before this column existed have no value at all.
        assertThat(ElevationSource.fromStorage(null)).isEqualTo(ElevationSource.GPS)
        assertThat(ElevationSource.fromStorage("nonsense")).isEqualTo(ElevationSource.GPS)
    }
}
