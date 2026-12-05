package com.opentrack.health.domain.engine

import com.google.common.truth.Truth.assertThat
import com.opentrack.health.domain.model.ActivityKind
import com.opentrack.health.domain.model.AutoPauseDelay
import org.junit.Test

/**
 * The engine-level half of the auto-pause delay: a session configured for 5 s and one configured
 * for 45 s must actually behave differently, rather than both firing at the old hard-coded 10 s.
 *
 * Everything is expressed as a standstill clock, so "does 45 s mean 45 s?" is answered here
 * instead of by walking around for forty-five seconds with a phone in a pocket.
 */
class AutoPausePolicyTest {

    private val lastMovement = 1_000_000L

    /** Standstill at [seconds] into a session whose last movement was at [lastMovement]. */
    private fun at(seconds: Int): Long = lastMovement + seconds * 1_000L

    private fun shouldPause(
        delaySeconds: Int,
        standstillSeconds: Long,
        kind: ActivityKind = ActivityKind.WALK,
        enabled: Boolean = true,
    ): Boolean = AutoPausePolicy.shouldPause(
        enabled = enabled,
        nowElapsedMs = lastMovement + standstillSeconds * 1_000L,
        lastMovementAtElapsedMs = lastMovement,
        activityKind = kind,
        delay = AutoPauseDelay.of(delaySeconds),
    )

    @Test
    fun aFiveSecondDelayFiresBeforeTheOldTenSecondThreshold() {
        // The bug being fixed: these all used to be false because the threshold was 10_000L.
        assertThat(shouldPause(5, 6)).isTrue()
        assertThat(shouldPause(5, 9)).isTrue()
        assertThat(shouldPause(5, 10)).isTrue()
    }

    @Test
    fun aFiveSecondDelayDoesNotFireEarly() {
        assertThat(shouldPause(5, 0)).isFalse()
        assertThat(shouldPause(5, 4)).isFalse()
        // Strictly greater than, so exactly 5 s is still moving.
        assertThat(shouldPause(5, 5)).isFalse()
        assertThat(shouldPause(5, 5)).isFalse()
    }

    @Test
    fun aFortyFiveSecondDelayWaitsFortyFiveSeconds() {
        // Every one of these used to fire, because ten seconds had already elapsed.
        assertThat(shouldPause(45, 10)).isFalse()
        assertThat(shouldPause(45, 30)).isFalse()
        assertThat(shouldPause(45, 44)).isFalse()
        assertThat(shouldPause(45, 45)).isFalse()
        assertThat(shouldPause(45, 46)).isTrue()
    }

    @Test
    fun theDefaultStillMatchesTheOldHardCodedBehaviour() {
        // 10 s was the literal in the service; the default must not silently change it.
        assertThat(shouldPause(10, 10)).isFalse()
        assertThat(shouldPause(10, 11)).isTrue()
    }

    @Test
    fun aLongerDelayNeverFiresBeforeAShorterOne() {
        val delays = listOf(3, 5, 10, 15, 30, 60, 300)
        for (standstill in 0..320L) {
            val firing = delays.filter { shouldPause(it, standstill) }
            // Whatever fires at a longer delay must already have fired at every shorter one.
            val longestFiring = firing.maxOrNull()
            delays.forEach { delay ->
                if (delay <= (longestFiring ?: -1)) {
                    assertThat(shouldPause(delay, standstill)).isTrue()
                }
            }
        }
    }

    @Test
    fun aDisabledAutoPauseNeverFires() {
        assertThat(shouldPause(5, 10_000, enabled = false)).isFalse()
        assertThat(shouldPause(3, 300, enabled = false)).isFalse()
    }

    @Test
    fun strengthAndMobilitySessionsNeverAutoPause() {
        // OTHER covers strength and mobility work, which is still on purpose.
        assertThat(shouldPause(3, 600, kind = ActivityKind.OTHER)).isFalse()
        assertThat(shouldPause(5, 10_000, kind = ActivityKind.OTHER)).isFalse()
    }

    @Test
    fun walkingRunningAndCyclingAllAutoPause() {
        listOf(ActivityKind.WALK, ActivityKind.RUN, ActivityKind.CYCLE).forEach { kind ->
            assertThat(shouldPause(5, 10, kind = kind)).isTrue()
            assertThat(AutoPausePolicy.isMovementActivity(kind)).isTrue()
        }
    }

    @Test
    fun everyClampedValueBehavesLikeItsClampedSelf() {
        // The service stores a clamped value, but a raw blob could still say 0 or 9999. The plan
        // is that the engine reads the same clamped value the settings screen shows.
        assertThat(shouldPause(0, 3)).isFalse()
        assertThat(shouldPause(0, 4)).isTrue()
        assertThat(shouldPause(9_999, 299)).isFalse()
        assertThat(shouldPause(9_999, 301)).isTrue()
    }

    @Test
    fun exactlyAtTheThresholdIsStillMoving() {
        // Pinned because it is the one-tick difference between "responds instantly" and
        // "pauses while the user is mid-stride at a crossing".
        listOf(3, 5, 10, 15, 30, 60).forEach { delay ->
            assertThat(shouldPause(delay, delay.toLong())).isFalse()
            assertThat(shouldPause(delay, delay.toLong() + 1)).isTrue()
        }
    }

    @Test
    fun aClockThatHasNotAdvancedDoesNotPause() {
        assertThat(
            AutoPausePolicy.shouldPause(
                enabled = true,
                nowElapsedMs = lastMovement,
                lastMovementAtElapsedMs = lastMovement,
                activityKind = ActivityKind.RUN,
                delay = AutoPauseDelay.of(3),
            ),
        ).isFalse()
    }

    @Test
    fun theCustomDialogValueReachesTheEngine() {
        // End to end for a custom 45 s: what the dialog saves is what the engine honours.
        val typed = AutoPauseDelay.parse("45")
        assertThat(typed).isNotNull()
        val delay = AutoPauseDelay.of(typed!!)
        assertThat(delay.seconds).isEqualTo(45)
        assertThat(
            AutoPausePolicy.shouldPause(
                enabled = true,
                nowElapsedMs = at(44),
                lastMovementAtElapsedMs = lastMovement,
                activityKind = ActivityKind.CYCLE,
                delay = delay,
            ),
        ).isFalse()
        assertThat(
            AutoPausePolicy.shouldPause(
                enabled = true,
                nowElapsedMs = at(46),
                lastMovementAtElapsedMs = lastMovement,
                activityKind = ActivityKind.CYCLE,
                delay = delay,
            ),
        ).isTrue()
    }
}
