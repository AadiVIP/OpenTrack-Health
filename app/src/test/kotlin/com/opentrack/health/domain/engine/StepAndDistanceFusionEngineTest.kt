package com.opentrack.health.domain.engine

import com.google.common.truth.Truth.assertThat
import com.opentrack.health.domain.model.ActivityKind
import com.opentrack.health.domain.model.DistanceSource
import com.opentrack.health.domain.model.LocationPhase
import org.junit.Test

class StepAndDistanceFusionEngineTest {

    @Test
    fun pedometerFallbackAccumulatesStepsAndDistance() {
        val engine = StepAndDistanceFusionEngine()
        engine.tick(
            FusionInput(
                nowMs = 0,
                sensorStepTotal = 100,
                gpsDistanceDeltaM = 0.0,
                locationPhase = LocationPhase.ACQUIRING,
                strideLengthM = 0.8,
            ),
        )
        val first = engine.tick(
            FusionInput(
                nowMs = 1_000,
                sensorStepTotal = 150,
                gpsDistanceDeltaM = 0.0,
                locationPhase = LocationPhase.ACQUIRING,
                strideLengthM = 0.8,
            ),
        )
        assertThat(first.totalSteps).isEqualTo(50)
        assertThat(first.totalDistanceM).isEqualTo(40.0)
        assertThat(first.distanceSource).isEqualTo(DistanceSource.PEDOMETER)
        assertThat(first.stepsEstimated).isFalse()
    }

    @Test
    fun rebootRolloverNeverProducesNegativeSteps() {
        val engine = StepAndDistanceFusionEngine()
        engine.tick(
            FusionInput(0, 1_000, 0.0, LocationPhase.ACQUIRING, strideLengthM = 0.75),
        )
        engine.tick(
            FusionInput(1_000, 1_050, 0.0, LocationPhase.ACQUIRING, strideLengthM = 0.75),
        )
        val afterReboot = engine.tick(
            FusionInput(2_000, 10, 0.0, LocationPhase.ACQUIRING, strideLengthM = 0.75),
        )
        assertThat(afterReboot.totalSteps).isEqualTo(50)
        val resumed = engine.tick(
            FusionInput(3_000, 30, 0.0, LocationPhase.ACQUIRING, strideLengthM = 0.75),
        )
        assertThat(resumed.totalSteps).isEqualTo(70)
    }

    @Test
    fun gpsLockedDistanceIsUsedWhenThereAreNoSteps() {
        val engine = StepAndDistanceFusionEngine()
        engine.tick(
            FusionInput(
                nowMs = 0,
                sensorStepTotal = null,
                gpsDistanceDeltaM = 100.0,
                locationPhase = LocationPhase.ACQUIRING,
                countsSteps = false,
                hasPedometer = false,
            ),
        )
        val locked = engine.tick(
            FusionInput(
                nowMs = 1_000,
                sensorStepTotal = null,
                gpsDistanceDeltaM = 100.0,
                locationPhase = LocationPhase.LOCKED,
                countsSteps = false,
                hasPedometer = false,
            ),
        )
        assertThat(locked.totalDistanceM).isEqualTo(100.0)
        assertThat(locked.distanceSource).isEqualTo(DistanceSource.GPS)
    }

    @Test
    fun seedInflatesBackdatedWorkoutBaseline() {
        val engine = StepAndDistanceFusionEngine()
        engine.seed(stepsAlreadyTaken = 320, distanceAlreadyCoveredM = 250.0)
        val output = engine.tick(
            FusionInput(
                nowMs = 1_000,
                sensorStepTotal = 400,
                gpsDistanceDeltaM = 0.0,
                locationPhase = LocationPhase.ACQUIRING,
                strideLengthM = 0.8,
            ),
        )
        assertThat(output.totalSteps).isAtLeast(320)
        assertThat(output.totalDistanceM).isAtLeast(250.0)
    }

    @Test
    fun frozenSessionObservesMovementWithoutCreditingIt() {
        val engine = StepAndDistanceFusionEngine()
        engine.tick(FusionInput(0, 1_000, 0.0, LocationPhase.LOCKED, strideLengthM = 0.8))
        engine.tick(FusionInput(1_000, 1_010, 0.0, LocationPhase.LOCKED, strideLengthM = 0.8))
        val stepsBefore = engine.currentSteps
        val distanceBefore = engine.currentDistanceM

        val frozen = engine.tick(
            FusionInput(2_000, 1_040, 25.0, LocationPhase.LOCKED, strideLengthM = 0.8),
            frozen = true,
        )
        // Movement is visible so an auto-paused session can wake itself…
        assertThat(frozen.movedWhileFrozen).isTrue()
        // …but nothing was credited while stopped.
        assertThat(engine.currentSteps).isEqualTo(stepsBefore)
        assertThat(engine.currentDistanceM).isEqualTo(distanceBefore)
        assertThat(frozen.totalSteps).isEqualTo(stepsBefore)
        assertThat(frozen.totalDistanceM).isEqualTo(distanceBefore)

        val resumed = engine.tick(FusionInput(3_000, 1_045, 10.0, LocationPhase.LOCKED, strideLengthM = 0.8))
        assertThat(resumed.totalSteps).isEqualTo(stepsBefore + 5)
        assertThat(resumed.totalDistanceM).isGreaterThan(distanceBefore)
    }

    @Test
    fun rebaseDiscardsStepsTakenWhilePaused() {
        val engine = StepAndDistanceFusionEngine()
        engine.tick(FusionInput(0, 2_000, 0.0, LocationPhase.LOCKED, strideLengthM = 0.75))
        engine.tick(FusionInput(1_000, 2_100, 0.0, LocationPhase.LOCKED, strideLengthM = 0.75))
        val stepsBefore = engine.currentSteps
        engine.rebaseSensorBaseline()
        // The counter kept climbing while paused; only movement after the resume counts.
        val afterResume = engine.tick(FusionInput(2_000, 2_180, 0.0, LocationPhase.LOCKED, strideLengthM = 0.75))
        assertThat(afterResume.totalSteps).isEqualTo(stepsBefore)
        val later = engine.tick(FusionInput(3_000, 2_200, 0.0, LocationPhase.LOCKED, strideLengthM = 0.75))
        assertThat(later.totalSteps).isEqualTo(stepsBefore + 20)
    }

    @Test
    fun cyclingNeverFabricatesSteps() {
        val engine = StepAndDistanceFusionEngine()
        engine.tick(
            FusionInput(
                nowMs = 0,
                sensorStepTotal = 0,
                gpsDistanceDeltaM = 0.0,
                locationPhase = LocationPhase.LOCKED,
                countsSteps = false,
            ),
        )
        val output = engine.tick(
            FusionInput(
                nowMs = 1_000,
                sensorStepTotal = 500,
                gpsDistanceDeltaM = 12.0,
                locationPhase = LocationPhase.LOCKED,
                countsSteps = false,
            ),
        )
        assertThat(output.totalSteps).isEqualTo(0)
        assertThat(output.distanceSource).isEqualTo(DistanceSource.GPS)
        assertThat(output.totalDistanceM).isEqualTo(12.0)
    }
}
