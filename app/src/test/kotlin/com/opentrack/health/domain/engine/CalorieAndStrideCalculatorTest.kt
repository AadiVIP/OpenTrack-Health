package com.opentrack.health.domain.engine

import com.google.common.truth.Truth.assertThat
import com.opentrack.health.domain.model.ActivityKind
import com.opentrack.health.domain.model.BiologicalSex
import com.opentrack.health.domain.model.StrideSettings
import com.opentrack.health.domain.model.UserProfile
import org.junit.Test

class CalorieAndStrideCalculatorTest {

    private val profile = UserProfile(
        heightCm = 178.0,
        weightKg = 74.0,
        age = 34,
        sex = BiologicalSex.MALE,
    )

    @Test
    fun bmrUsesMifflinStJeorAndSexAdjustment() {
        val male = CalorieAndStrideCalculator.bmrMifflinStJeor(74.0, 178.0, 34, BiologicalSex.MALE)
        val female = CalorieAndStrideCalculator.bmrMifflinStJeor(74.0, 178.0, 34, BiologicalSex.FEMALE)
        val unspecified = CalorieAndStrideCalculator.bmrMifflinStJeor(74.0, 178.0, 34, BiologicalSex.UNSPECIFIED)
        assertThat(male).isWithin(0.01).of(10 * 74.0 + 6.25 * 178.0 - 5 * 34 + 5)
        assertThat(female).isLessThan(male)
        assertThat(unspecified).isWithin(0.01).of((male + female) / 2.0)
    }

    @Test
    fun activeCaloriesScaleWithDurationAndMet() {
        val oneHour = CalorieAndStrideCalculator.activeCalories(
            weightKg = 70.0,
            baseMet = 8.0,
            activity = ActivityKind.RUN,
            speedMps = 3.0,
            activeDurationMs = 3_600_000L,
        )
        val halfHour = CalorieAndStrideCalculator.activeCalories(
            weightKg = 70.0,
            baseMet = 8.0,
            activity = ActivityKind.RUN,
            speedMps = 3.0,
            activeDurationMs = 1_800_000L,
        )
        assertThat(halfHour).isWithin(0.01).of(oneHour / 2.0)
        assertThat(oneHour).isGreaterThan(0.0)
    }

    @Test
    fun fasterRunBurnsMoreThanSlowWalkAtSameMetBase() {
        val walking = CalorieAndStrideCalculator.adjustedMet(ActivityKind.WALK, 3.5, 1.2)
        val running = CalorieAndStrideCalculator.adjustedMet(ActivityKind.RUN, 9.8, 3.2)
        assertThat(running).isGreaterThan(walking)
    }

    @Test
    fun strideCalibrationUsesOnlyPlausibleGpsSegments() {
        val current = StrideSettings(walkingMeters = 0.75, runningMeters = 1.1)
        val updated = CalorieAndStrideCalculator.calibrateStride(
            current = current,
            activity = ActivityKind.WALK,
            gpsDistanceM = 1_000.0,
            steps = 1_250,
            avgAccuracyM = 8.0,
        )
        assertThat(updated).isNotNull()
        assertThat(updated!!.walkingMeters).isGreaterThan(0.75)
        assertThat(updated.calibrationSamples).isEqualTo(1)

        val rejected = CalorieAndStrideCalculator.calibrateStride(
            current = current,
            activity = ActivityKind.WALK,
            gpsDistanceM = 120.0,
            steps = 150,
            avgAccuracyM = 8.0,
        )
        assertThat(rejected).isNull()
    }

    @Test
    fun manualStrideIsNeverOverwritten() {
        val manual = StrideSettings(walkingMeters = 0.8, runningMeters = 1.2, manualOverride = true)
        val updated = CalorieAndStrideCalculator.calibrateStride(
            current = manual,
            activity = ActivityKind.RUN,
            gpsDistanceM = 5_000.0,
            steps = 4_000,
            avgAccuracyM = 5.0,
        )
        assertThat(updated).isNull()
    }

    @Test
    fun calorieResultKeepsRestingAndTotalConsistent() {
        val result = CalorieAndStrideCalculator.calories(
            profile = profile,
            baseMet = 6.0,
            activity = ActivityKind.WALK,
            speedMps = 1.4,
            activeDurationMs = 2_700_000L,
        )
        assertThat(result.activeCalories).isGreaterThan(0.0)
        assertThat(result.restingCalories).isGreaterThan(0.0)
        assertThat(result.totalCalories)
            .isWithin(0.01)
            .of(result.activeCalories + result.restingCalories)
    }
}
