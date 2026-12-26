package com.opentrack.health.domain.detection

import com.opentrack.health.domain.model.ActivityKind
import com.opentrack.health.domain.model.DetectionMode
import com.opentrack.health.domain.model.SensorSettings

/**
 * Movements the auto-detection pipeline can reason about.
 *
 * Lives in the pure domain layer so the decision logic — Play Services activity batches, the
 * AOSP fallback and the live auto-abort guard — all share one vocabulary and can be unit tested
 * without Android.
 */
enum class DetectedMovement { WALKING, RUNNING, CYCLING, STILL, IN_VEHICLE, UNKNOWN }

/** One activity confidence entry from a Play Services `DetectedActivity` batch (0..100). */
data class WeightedActivity(
    val movement: DetectedMovement,
    val confidence: Int,
)

/**
 * Sensor evidence available when a movement is being considered as a candidate.
 *
 * Every field is optional on purpose: background detection runs without GPS, and a phone with no
 * hardware pedometer has no cadence. A missing input never rejects a candidate; only a present
 * input that fails its sanity rule does.
 */
data class CandidateKinematics(
    val gpsSpeedMps: Double? = null,
    val gpsAccuracyM: Double? = null,
    val stepCadenceSpm: Double? = null,
    val sustainedAccelerationMps2: Double? = null,
)

/** Why a movement frame was refused before it could open or sustain a candidate. */
enum class CandidateRejection {
    ACTIVITY_DISABLED,
    VEHICLE_COOLDOWN,
    BICYCLE_NOT_CONFIDENT,
    LOW_CADENCE,
    SPEED_TOO_HIGH,
    ACCELERATION_TOO_HIGH,
}

/** A timestamped GPS speed observation, used to derive sustained acceleration. */
data class SpeedSample(
    val atMs: Long,
    val speedMps: Double,
)

/** Terrain gradient over the recent track window. */
enum class MotionGrade { DOWNHILL, FLAT, UPHILL, UNKNOWN }

enum class AutoAbortReason { VEHICLE, VEHICLE_SPEED, WALKING_SPEED }

/** Everything the first-five-minutes auto-abort guard needs for one evaluation. */
data class AutoAbortInput(
    val nowMs: Long,
    val autoStarted: Boolean,
    /** Wall-clock time recording began for the auto-started session. */
    val workoutStartMs: Long,
    val activityKind: ActivityKind,
    /** Latest `IN_VEHICLE` confidence (0..100), or null when no Play Services report arrived. */
    val vehicleConfidence: Int?,
    /** Current GPS speed in m/s, or null when no fresh fix exists. */
    val gpsSpeedMps: Double?,
    val grade: MotionGrade = MotionGrade.UNKNOWN,
)

/**
 * Cross-tick memory for the auto-abort guard: when each sustained over-speed condition began.
 * Immutable so a unit test can step it through a timeline without touching Android.
 */
data class AutoAbortState(
    val monitoring: Boolean = true,
    val highSpeedSinceMs: Long? = null,
    val walkingSpeedSinceMs: Long? = null,
)

data class AutoAbortResult(
    val abortReason: AutoAbortReason?,
    val state: AutoAbortState,
)

/** What a reached sustained-motion threshold should do next. */
enum class CandidateAction { SUGGEST, START }

/** The outcome of feeding one Play Services confidence batch into the vehicle veto. */
data class BatchEvaluation(
    /** True when the batch carried an `IN_VEHICLE` report and started a cooldown. */
    val vehicleReport: Boolean,
    /** The movement the batch supports as a candidate frame, if any. */
    val candidate: DetectedMovement?,
    /** When the current vehicle cooldown ends, in wall-clock milliseconds. */
    val cooldownUntilMs: Long,
)

/**
 * Pure, unit-testable rules for automatic workout detection.
 *
 * The original detection path trusted Play Services' activity labels blindly, so a phone in a
 * pocket on a scooter — which Play Services happily calls `ON_BICYCLE` — started a cycling
 * workout. This policy adds the missing scepticism:
 *
 *  - any `IN_VEHICLE` report vetoes and starts a five-minute vehicle cooldown,
 *  - `ON_BICYCLE` only counts with high confidence and negligible `IN_VEHICLE` evidence,
 *  - candidates must survive speed, cadence and acceleration sanity checks,
 *  - an auto-started session is aborted within its first five minutes if vehicle or impossible
 *    speed evidence shows up, while a manually started session is never auto-aborted.
 */
object AutoDetectionPolicy {

    /** Cooldown after a vehicle report during which no auto-detection can start. */
    const val VEHICLE_COOLDOWN_MS = 5 * 60_000L

    /** `IN_VEHICLE` at or above this confidence is a vehicle report (batch or transition). */
    const val VEHICLE_REPORT_CONFIDENCE = 25

    /** `ON_BICYCLE` is only trusted at or above this confidence... */
    const val BICYCLE_MIN_CONFIDENCE = 75

    /** ...and only when `IN_VEHICLE` stays strictly below this in the same batch. */
    const val BICYCLE_MAX_VEHICLE_CONFIDENCE = 15

    /** GPS speed is only trusted when the fix carries an accuracy at or below this. */
    const val GPS_SPEED_MAX_ACCURACY_M = 30.0

    const val WALK_MAX_SPEED_MPS = 2.5
    const val WALK_MIN_CADENCE_SPM = 55.0
    const val RUN_MAX_SPEED_MPS = 6.0
    const val RUN_MIN_CADENCE_SPM = 120.0
    const val CYCLE_MAX_SPEED_MPS = 11.0
    const val CYCLE_MAX_ACCELERATION_MPS2 = 2.2

    /** Acceleration is averaged over at least this span to count as sustained. */
    const val ACCELERATION_WINDOW_MS = 2_000L

    /** An auto-started workout is watched for vehicle motion for this long. */
    const val AUTO_ABORT_WINDOW_MS = 5 * 60_000L

    const val ABORT_VEHICLE_CONFIDENCE = 60
    const val ABORT_SPEED_MPS = 11.5
    const val ABORT_WALK_SPEED_MPS = 4.0
    const val ABORT_SUSTAINED_MS = 8_000L

    const val MIN_GRADE_DISTANCE_M = 5.0
    const val GRADE_SLOPE_THRESHOLD = 0.02

    const val CANCELLED_NOTIFICATION_TEXT =
        "Cancelled auto-detected workout (vehicle motion detected)"

    /** True when a single `IN_VEHICLE` confidence entry is enough to trigger the veto. */
    fun isVehicleReport(confidence: Int): Boolean = confidence >= VEHICLE_REPORT_CONFIDENCE

    /** True when any activity in a Play Services confidence batch is an `IN_VEHICLE` report. */
    fun hasVehicleReport(activities: List<WeightedActivity>): Boolean =
        activities.any { it.movement == DetectedMovement.IN_VEHICLE && isVehicleReport(it.confidence) }

    /** Highest `IN_VEHICLE` confidence in the batch, or 0 when it is absent. */
    fun inVehicleConfidence(activities: List<WeightedActivity>): Int =
        activities.filter { it.movement == DetectedMovement.IN_VEHICLE }
            .maxOfOrNull { it.confidence }
            ?: 0

    /**
     * The movement, if any, that a Play Services confidence batch supports as a candidate frame.
     *
     * A vehicle report always wins: the batch is refused outright so the caller can start its
     * cooldown. Otherwise the highest-confidence activity must be an eligible movement, with
     * cycling held to its confidence and vehicle-ambiguity gates.
     */
    fun candidateFromBatch(activities: List<WeightedActivity>): DetectedMovement? {
        if (activities.isEmpty() || hasVehicleReport(activities)) return null
        val top = activities.maxByOrNull { it.confidence } ?: return null
        if (top.confidence <= 0) return null
        return when (top.movement) {
            DetectedMovement.WALKING, DetectedMovement.RUNNING -> top.movement
            DetectedMovement.CYCLING ->
                if (top.confidence >= BICYCLE_MIN_CONFIDENCE &&
                    inVehicleConfidence(activities) < BICYCLE_MAX_VEHICLE_CONFIDENCE
                ) {
                    DetectedMovement.CYCLING
                } else {
                    null
                }
            else -> null
        }
    }

    /**
     * Applies one confidence batch to the running cooldown state.
     *
     * A vehicle report clears the candidate and restarts the five-minute cooldown from [nowMs];
     * any other batch only nominates a candidate and leaves the cooldown untouched. Callers must
     * still pass the returned [BatchEvaluation.candidate] through [gateRejection] before opening
     * or refreshing a candidate, so a bicycle report arriving during the cooldown stays blocked.
     */
    fun evaluateBatch(
        activities: List<WeightedActivity>,
        nowMs: Long,
        cooldownUntilMs: Long,
    ): BatchEvaluation {
        if (hasVehicleReport(activities)) {
            return BatchEvaluation(
                vehicleReport = true,
                candidate = null,
                cooldownUntilMs = maxOf(cooldownUntilMs, startVehicleCooldown(nowMs)),
            )
        }
        return BatchEvaluation(
            vehicleReport = false,
            candidate = candidateFromBatch(activities),
            cooldownUntilMs = cooldownUntilMs,
        )
    }

    /** Wall-clock instant a vehicle report observed at [nowMs] blocks detection until. */
    fun startVehicleCooldown(nowMs: Long): Long = nowMs + VEHICLE_COOLDOWN_MS

    /** True while [nowMs] falls inside the five minutes that follow a vehicle report. */
    fun isInVehicleCooldown(cooldownUntilMs: Long, nowMs: Long): Boolean = nowMs < cooldownUntilMs

    /** True when the user has left the given activity kind enabled for auto-detection. */
    fun isActivityEnabled(movement: DetectedMovement, sensors: SensorSettings): Boolean = when (movement) {
        DetectedMovement.WALKING -> sensors.autoDetectWalking
        DetectedMovement.RUNNING -> sensors.autoDetectRunning
        DetectedMovement.CYCLING -> sensors.autoDetectCycling
        else -> false
    }

    /** Settings/cooldown gate for opening or refreshing a candidate for [movement]. */
    fun gateRejection(
        movement: DetectedMovement,
        sensors: SensorSettings,
        cooldownUntilMs: Long,
        nowMs: Long,
    ): CandidateRejection? = when {
        !isActivityEnabled(movement, sensors) -> CandidateRejection.ACTIVITY_DISABLED
        isInVehicleCooldown(cooldownUntilMs, nowMs) -> CandidateRejection.VEHICLE_COOLDOWN
        else -> null
    }

    /** GPS speed used for sanity checks, or null when absent or too inaccurate to trust. */
    private fun usableGpsSpeed(kinematics: CandidateKinematics): Double? {
        val speed = kinematics.gpsSpeedMps ?: return null
        val accuracy = kinematics.gpsAccuracyM ?: return null
        if (!speed.isFinite() || !accuracy.isFinite()) return null
        if (accuracy !in 0.0..GPS_SPEED_MAX_ACCURACY_M) return null
        return speed.coerceAtLeast(0.0)
    }

    /** The kinematic rule a movement frame breaks, or null when it passes every available check. */
    fun kinematicsRejection(
        movement: DetectedMovement,
        kinematics: CandidateKinematics,
    ): CandidateRejection? {
        val speed = usableGpsSpeed(kinematics)
        val cadence = kinematics.stepCadenceSpm?.takeIf { it.isFinite() }
        val acceleration = kinematics.sustainedAccelerationMps2?.takeIf { it.isFinite() }
        return when (movement) {
            DetectedMovement.WALKING -> when {
                speed != null && speed > WALK_MAX_SPEED_MPS -> CandidateRejection.SPEED_TOO_HIGH
                cadence != null && cadence < WALK_MIN_CADENCE_SPM -> CandidateRejection.LOW_CADENCE
                else -> null
            }
            DetectedMovement.RUNNING -> when {
                speed != null && speed > RUN_MAX_SPEED_MPS -> CandidateRejection.SPEED_TOO_HIGH
                cadence != null && cadence < RUN_MIN_CADENCE_SPM -> CandidateRejection.LOW_CADENCE
                else -> null
            }
            DetectedMovement.CYCLING -> when {
                speed != null && speed > CYCLE_MAX_SPEED_MPS -> CandidateRejection.SPEED_TOO_HIGH
                acceleration != null && acceleration > CYCLE_MAX_ACCELERATION_MPS2 ->
                    CandidateRejection.ACCELERATION_TOO_HIGH
                else -> null
            }
            else -> null
        }
    }

    /** True when [movement] passes the speed/cadence/acceleration checks in [kinematics]. */
    fun isCandidateAllowed(movement: DetectedMovement, kinematics: CandidateKinematics): Boolean =
        kinematicsRejection(movement, kinematics) == null

    /**
     * Average acceleration across the supplied window, or null when the samples do not span at
     * least [ACCELERATION_WINDOW_MS] — a single noisy pair of fixes is not sustained acceleration.
     */
    fun sustainedAccelerationMps2(samples: List<SpeedSample>): Double? {
        val sorted = samples.filter { it.speedMps.isFinite() }.sortedBy { it.atMs }
        if (sorted.size < 2) return null
        val first = sorted.first()
        val last = sorted.last()
        val spanMs = last.atMs - first.atMs
        if (spanMs < ACCELERATION_WINDOW_MS) return null
        return (last.speedMps - first.speedMps) / (spanMs / 1000.0)
    }

    /** Classify terrain from an altitude change over a horizontal distance. */
    fun gradeOf(altitudeDeltaM: Double?, horizontalDistanceM: Double?): MotionGrade {
        if (altitudeDeltaM == null || horizontalDistanceM == null) return MotionGrade.UNKNOWN
        if (!altitudeDeltaM.isFinite() || !horizontalDistanceM.isFinite()) return MotionGrade.UNKNOWN
        if (horizontalDistanceM < MIN_GRADE_DISTANCE_M) return MotionGrade.UNKNOWN
        val slope = altitudeDeltaM / horizontalDistanceM
        return when {
            slope <= -GRADE_SLOPE_THRESHOLD -> MotionGrade.DOWNHILL
            slope >= GRADE_SLOPE_THRESHOLD -> MotionGrade.UPHILL
            else -> MotionGrade.FLAT
        }
    }

    /**
     * One step of the first-five-minutes guard for auto-started sessions.
     *
     * Aborts immediately on `IN_VEHICLE >= 60%`, or after at least eight continuous seconds above
     * 11.5 m/s outside a downhill grade, or — for walking sessions — above 4.0 m/s. A manual
     * session ([AutoAbortInput.autoStarted] false) never aborts, and monitoring closes itself
     * once the five-minute window has passed.
     */
    fun evaluateAutoAbort(
        input: AutoAbortInput,
        state: AutoAbortState = AutoAbortState(),
    ): AutoAbortResult {
        if (!input.autoStarted || !state.monitoring) {
            return AutoAbortResult(null, state.copy(monitoring = false))
        }
        val elapsed = (input.nowMs - input.workoutStartMs).coerceAtLeast(0L)
        if (elapsed > AUTO_ABORT_WINDOW_MS) {
            return AutoAbortResult(null, AutoAbortState(monitoring = false))
        }
        val vehicle = input.vehicleConfidence ?: 0
        if (vehicle >= ABORT_VEHICLE_CONFIDENCE) {
            return AutoAbortResult(AutoAbortReason.VEHICLE, state)
        }
        val speed = input.gpsSpeedMps?.takeIf { it.isFinite() }
        val highSpeed = speed != null && speed > ABORT_SPEED_MPS && input.grade != MotionGrade.DOWNHILL
        val highSpeedSince = if (highSpeed) state.highSpeedSinceMs ?: input.nowMs else null
        val walkingHighSpeed = speed != null &&
            input.activityKind == ActivityKind.WALK &&
            speed > ABORT_WALK_SPEED_MPS
        val walkingSince = if (walkingHighSpeed) state.walkingSpeedSinceMs ?: input.nowMs else null
        val next = state.copy(
            highSpeedSinceMs = highSpeedSince,
            walkingSpeedSinceMs = walkingSince,
        )
        val reason = when {
            highSpeedSince != null && input.nowMs - highSpeedSince >= ABORT_SUSTAINED_MS ->
                AutoAbortReason.VEHICLE_SPEED
            walkingSince != null && input.nowMs - walkingSince >= ABORT_SUSTAINED_MS ->
                AutoAbortReason.WALKING_SPEED
            else -> null
        }
        return AutoAbortResult(reason, next)
    }

    /** Whether reaching the sustained threshold should notify first or start recording. */
    fun promptAction(mode: DetectionMode, confirmed: Boolean): CandidateAction =
        if (!confirmed && mode == DetectionMode.SUGGEST) CandidateAction.SUGGEST else CandidateAction.START

    /** Notification title for a suggest-mode prompt, e.g. "Looks like you're cycling — Start?". */
    fun suggestionText(movement: DetectedMovement): String =
        "Looks like you're ${movement.name.lowercase()} — Start?"
}
