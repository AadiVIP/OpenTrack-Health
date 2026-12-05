package com.opentrack.health.domain.engine

import com.opentrack.health.domain.model.ActivityKind
import com.opentrack.health.domain.model.AutoPauseDelay

/**
 * The standstill rule a running session applies once per tick.
 *
 * Extracted from `WorkoutTrackingService.tick()` for one reason: the threshold used to be a bare
 * `10_000L` inside a private method on a `Service`, so "does a 45-second delay actually wait 45
 * seconds?" could only be answered by walking around for forty-five seconds. Here it is a pure
 * function of the elapsed clocks, which is both the production code path and a unit test.
 */
object AutoPausePolicy {

    /**
     * True when [activityKind] should pause itself right now.
     *
     * Only step- and distance-driven activities auto-pause. A strength or mobility session is
     * *supposed* to be still for long stretches — pausing one would end the workout while the
     * user is holding a plank — so [ActivityKind.OTHER] is never auto-paused.
     *
     * The comparison is strict (`>`), matching the previous behaviour: a threshold of exactly
     * 10 s fires on the first tick strictly after 10 s of stillness, not on the tick at 10 s.
     */
    fun shouldPause(
        enabled: Boolean,
        nowElapsedMs: Long,
        lastMovementAtElapsedMs: Long,
        activityKind: ActivityKind,
        delay: AutoPauseDelay,
    ): Boolean {
        if (!enabled) return false
        if (!isMovementActivity(activityKind)) return false
        val standstillMs = nowElapsedMs - lastMovementAtElapsedMs
        return standstillMs > delay.millis
    }

    /** Activities where standing still genuinely means "not exercising". */
    fun isMovementActivity(activityKind: ActivityKind): Boolean = when (activityKind) {
        ActivityKind.WALK, ActivityKind.RUN, ActivityKind.CYCLE -> true
        ActivityKind.OTHER -> false
    }
}
