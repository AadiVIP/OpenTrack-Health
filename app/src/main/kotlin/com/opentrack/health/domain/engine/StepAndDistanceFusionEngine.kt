package com.opentrack.health.domain.engine

import com.opentrack.health.domain.model.ActivityKind
import com.opentrack.health.domain.model.DistanceSource
import com.opentrack.health.domain.model.LocationPhase
import com.opentrack.health.domain.model.SensorOverride

data class FusionInput(
    val nowMs: Long,
    val sensorStepTotal: Long?,
    val gpsDistanceDeltaM: Double,
    val locationPhase: LocationPhase,
    val countsSteps: Boolean = true,
    val override: SensorOverride = SensorOverride.AUTO_FUSION,
    val hasPedometer: Boolean = true,
    val pedometerEnabled: Boolean = true,
    val gpsDistanceM: Double = 0.0,
    val strideLengthM: Double = 0.75,
    val activity: ActivityKind = ActivityKind.WALK,
)

data class FusionOutput(
    val totalSteps: Long,
    val totalDistanceM: Double,
    val cadenceSpm: Double,
    val distanceSource: DistanceSource,
    val stepsEstimated: Boolean,
    val pedometerHealthy: Boolean,
    val sensorStepTotal: Long?,
    /** True when steps arrived while the session was frozen (paused). */
    val movedWhileFrozen: Boolean = false,
)

/**
 * Fuses GPS distance and hardware step counts using the rules in the product spec.
 * Sensor totals are cumulative-since-boot; a decreasing value is treated as a reboot/reset
 * and never produces negative steps or distance.
 */
class StepAndDistanceFusionEngine {

    private var lastSensorTotal: Long? = null
    private var steps: Long = 0
    private var distanceM: Double = 0.0
    private var lastTickMs: Long = 0
    private var lastStepTickAtMs: Long = 0
    private var lastCadence = 0.0
    private var pedometerHealthy = true
    private var frozenStepAccumulator = 0L

    fun reset() {
        lastSensorTotal = null
        steps = 0
        distanceM = 0.0
        lastTickMs = 0
        lastStepTickAtMs = 0
        lastCadence = 0.0
        pedometerHealthy = true
        frozenStepAccumulator = 0L
    }

    /**
     * Forgets the last hardware counter value so the next tick starts a fresh delta. Used when
     * the session resumes after a pause, where steps taken while paused must not be credited.
     */
    fun rebaseSensorBaseline() {
        lastSensorTotal = null
        lastStepTickAtMs = 0L
        lastCadence = 0.0
        frozenStepAccumulator = 0L
    }

    /** Seeds a backdated auto-detected workout with steps already taken during detection. */
    fun seed(stepsAlreadyTaken: Long, distanceAlreadyCoveredM: Double) {
        steps = (steps + stepsAlreadyTaken).coerceAtLeast(0)
        distanceM = (distanceM + distanceAlreadyCoveredM).coerceAtLeast(0.0)
    }

    fun tick(input: FusionInput, frozen: Boolean = false): FusionOutput {
        val dtMs = if (lastTickMs == 0L) 1L else (input.nowMs - lastTickMs).coerceAtLeast(1L)
        lastTickMs = input.nowMs

        val usePedometer = input.countsSteps && input.pedometerEnabled &&
            input.override != SensorOverride.PREFER_GPS

        var stepDelta = 0L
        val currentTotal = input.sensorStepTotal
        if (usePedometer && input.hasPedometer && currentTotal != null) {
            val previous = lastSensorTotal
            stepDelta = when {
                previous == null -> 0L
                currentTotal < previous -> 0L // hardware counter reset / reboot: restart baseline
                else -> currentTotal - previous
            }
            lastSensorTotal = currentTotal
            pedometerHealthy = stepDelta in 0..500
            if (frozen) {
                // Track movement so an auto-paused session can wake itself, but credit nothing.
                frozenStepAccumulator += stepDelta
                return output(DistanceSource.NONE, stepsEstimated = !input.hasPedometer)
                    .copy(movedWhileFrozen = frozenStepAccumulator > 0)
            }
            steps += stepDelta
            if (stepDelta > 0) {
                val stepDtMs = if (lastStepTickAtMs == 0L) dtMs else (input.nowMs - lastStepTickAtMs).coerceAtLeast(1L)
                val instantCadence = stepDelta * 60_000.0 / stepDtMs
                lastCadence = if (lastCadence == 0.0) instantCadence else lastCadence + 0.25 * (instantCadence - lastCadence)
                lastStepTickAtMs = input.nowMs
            }
        } else if (!input.hasPedometer || !input.pedometerEnabled) {
            pedometerHealthy = false
        }
        if (frozen) {
            return output(DistanceSource.NONE, stepsEstimated = !input.hasPedometer)
                .copy(movedWhileFrozen = false)
        }
        if (!input.countsSteps) {
            // Cycling etc. never fabricate a step count.
            val gpsStepDistance = if (input.locationPhase == LocationPhase.LOCKED &&
                input.override != SensorOverride.PREFER_PEDOMETER
            ) input.gpsDistanceDeltaM.coerceAtLeast(0.0) else 0.0
            distanceM += gpsStepDistance
            return output(DistanceSource.GPS, stepsEstimated = false)
        }

        val gpsHealthy = input.locationPhase == LocationPhase.LOCKED
        val canUseGps = gpsHealthy && input.override != SensorOverride.PREFER_PEDOMETER
        val canUsePedometer = usePedometer && input.hasPedometer && pedometerHealthy

        val source = when {
            canUseGps -> DistanceSource.GPS
            canUsePedometer -> DistanceSource.PEDOMETER
            else -> DistanceSource.NONE
        }

        when (source) {
            DistanceSource.GPS -> {
                distanceM += input.gpsDistanceDeltaM.coerceAtLeast(0.0)
                if (!canUsePedometer) {
                    val estimatedTotal = (distanceM / input.strideLengthM.coerceAtLeast(0.3)).toLong()
                    if (estimatedTotal > steps) steps = estimatedTotal
                }
            }
            DistanceSource.PEDOMETER -> {
                distanceM += stepDelta * input.strideLengthM
            }
            else -> Unit
        }

        val stepsEstimated = !canUsePedometer
        return output(
            source = source,
            stepsEstimated = stepsEstimated,
            cadence = if (canUsePedometer) lastCadence else if (source == DistanceSource.GPS) {
                val speed = input.gpsDistanceDeltaM / (dtMs / 1000.0)
                speed * 60.0 / input.strideLengthM.coerceAtLeast(0.3)
            } else 0.0,
        )
    }

    private fun output(
        source: DistanceSource,
        stepsEstimated: Boolean,
        cadence: Double = lastCadence,
    ) = FusionOutput(
        totalSteps = steps,
        totalDistanceM = distanceM,
        cadenceSpm = if (cadence.isFinite()) cadence.coerceIn(0.0, 300.0) else 0.0,
        distanceSource = source,
        stepsEstimated = stepsEstimated,
        pedometerHealthy = pedometerHealthy,
        sensorStepTotal = lastSensorTotal,
    )

    val frozenMovementDetected: Boolean get() = frozenStepAccumulator > 0

    val currentSteps: Long get() = steps
    val currentDistanceM: Double get() = distanceM
}
