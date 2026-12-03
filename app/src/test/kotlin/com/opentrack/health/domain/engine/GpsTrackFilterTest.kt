package com.opentrack.health.domain.engine

import com.google.common.truth.Truth.assertThat
import com.opentrack.health.domain.model.ActivityKind
import org.junit.Test

class GpsTrackFilterTest {

    private fun sample(
        t: Long,
        lat: Double = 37.0,
        lon: Double = -122.0,
        accuracy: Float = 5f,
        speed: Double? = 1.2,
        steps: Int? = 10,
    ) = GpsSample(
        timestampMs = t,
        latitude = lat,
        longitude = lon,
        altitudeM = 10.0,
        speedMps = speed,
        accuracyM = accuracy,
        stepsInLastFiveSeconds = steps,
    )

    @Test
    fun rejectsInaccurateFix() {
        val filter = GpsTrackFilter(GpsFilterConfig(activity = ActivityKind.WALK, maxAccuracyM = 20.0))
        val decision = filter.process(sample(0, accuracy = 45f), nowMs = 0)
        assertThat(decision.accepted).isFalse()
        assertThat(decision.rejectReason).isEqualTo(GpsRejectReason.INACCURATE)
    }

    @Test
    fun rejectsInvalidAndOutOfOrderFixes() {
        val filter = GpsTrackFilter()
        assertThat(filter.process(sample(0, lat = 0.0, lon = 0.0), 0).rejectReason)
            .isEqualTo(GpsRejectReason.INVALID_COORDINATE)
        assertThat(filter.process(sample(10_000), 10_000).accepted).isTrue()
        assertThat(filter.process(sample(9_000), 10_000).rejectReason)
            .isEqualTo(GpsRejectReason.OUT_OF_ORDER)
    }

    @Test
    fun rejectsImpossibleTeleport() {
        val filter = GpsTrackFilter(GpsFilterConfig(activity = ActivityKind.WALK))
        assertThat(filter.process(sample(0, speed = 1.2), 0).accepted).isTrue()
        val jump = sample(1_000, lat = 37.001, speed = 1.2)
        val decision = filter.process(jump, 1_000)
        assertThat(decision.accepted).isFalse()
        assertThat(decision.rejectReason).isEqualTo(GpsRejectReason.TELEPORT_SPIKE)
    }

    @Test
    fun zeroVelocityLockFreezesDriftUntilStepsProveMovement() {
        val filter = GpsTrackFilter(
            GpsFilterConfig(
                activity = ActivityKind.WALK,
                zeroVelocityArmAfterMs = 3_000,
            ),
        )
        assertThat(filter.process(sample(0, speed = 0.0, steps = 0), 0).accepted).isTrue()
        filter.process(sample(1_000, speed = 0.0, steps = 0), 1_000)
        filter.process(sample(2_000, speed = 0.0, steps = 0), 2_000)
        filter.process(sample(3_000, speed = 0.0, steps = 0), 3_000)
        assertThat(filter.process(sample(4_000, speed = 0.0, steps = 0), 4_000).zeroVelocityLocked)
            .isTrue()

        // Jitter while standing still must not accumulate distance.
        val drift = sample(5_000, lat = 37.00003, speed = 0.0, steps = 0)
        val locked = filter.process(drift, 5_000)
        assertThat(locked.accepted).isFalse()
        assertThat(locked.rejectReason).isEqualTo(GpsRejectReason.ZERO_VELOCITY_LOCK)
        assertThat(filter.totalDistanceM).isEqualTo(0.0)

        // Real steps unlock the filter and the next fix is accepted.
        val moving = sample(6_000, lat = 37.00009, speed = 1.0, steps = 12)
        val unlocked = filter.process(moving, 6_000)
        assertThat(unlocked.accepted).isTrue()
        assertThat(filter.totalDistanceM).isGreaterThan(0.0)
    }

    @Test
    fun staleFixRejected() {
        val filter = GpsTrackFilter(GpsFilterConfig(maxStaleMs = 5_000))
        val decision = filter.process(sample(0), nowMs = 30_000)
        assertThat(decision.rejectReason).isEqualTo(GpsRejectReason.STALE)
    }
}
