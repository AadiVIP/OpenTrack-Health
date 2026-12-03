package com.opentrack.health.data.repository

import com.google.common.truth.Truth.assertThat
import com.opentrack.health.data.local.entity.DailyStepBucketEntity
import com.opentrack.health.data.local.entity.WorkoutSessionEntity
import com.opentrack.health.domain.model.StrideSettings
import org.junit.Test
import java.time.LocalDate

class DailyMathTest {

    private val stride = StrideSettings(walkingMeters = 0.75, runningMeters = 1.1, manualOverride = true)
    private val epochDay = LocalDate.of(2024, 6, 1).toEpochDay()

    private fun workout(
        id: String = "w1",
        steps: Long = 0,
        distance: Double = 0.0,
        calories: Double = 0.0,
        minutes: Long = 0,
        countsSteps: Boolean = true,
    ) = WorkoutSessionEntity(
        id = id,
        workoutId = "walking",
        workoutName = "Walking",
        category = "Walking",
        startTimeMs = 1_717_200_000_000L,
        endTimeMs = 1_717_200_000_000L + minutes * 60_000L,
        activeDurationMs = minutes * 60_000L,
        distanceMeters = distance,
        steps = steps,
        activeCalories = calories,
        countsSteps = countsSteps,
    )

    @Test
    fun emptyDayIsAllZero() {
        val totals = DailyMath.combine(epochDay, null, emptyList(), stride, 70.0)
        assertThat(totals.steps).isEqualTo(0L)
        assertThat(totals.distanceMeters).isEqualTo(0.0)
        assertThat(totals.activeCalories).isEqualTo(0.0)
        assertThat(totals.ambientSteps).isEqualTo(0L)
        assertThat(totals.workoutCount).isEqualTo(0)
    }

    @Test
    fun workoutStepsAreNotDoubleCountedAgainstPassiveBucket() {
        // Hardware pedometer already counted the workout steps into the bucket.
        val bucket = DailyStepBucketEntity(epochDay = epochDay, steps = 10_000L)
        val totals = DailyMath.combine(
            epochDay,
            bucket,
            listOf(workout(steps = 4_000L, distance = 3_000.0, calories = 180.0, minutes = 40)),
            stride,
            70.0,
        )
        assertThat(totals.steps).isEqualTo(10_000L)
        assertThat(totals.workoutSteps).isEqualTo(4_000L)
        assertThat(totals.ambientSteps).isEqualTo(6_000L)
        assertThat(totals.workoutDistanceMeters).isEqualTo(3_000.0)
        // Ambient distance is derived from the 6k leftover steps only.
        assertThat(totals.distanceMeters).isEqualTo(3_000.0 + 6_000L * 0.75)
    }

    @Test
    fun workoutStepsLargerThanBucketWin() {
        // Pedometer was not running; the workout itself is the only step evidence.
        val bucket = DailyStepBucketEntity(epochDay = epochDay, steps = 500L)
        val totals = DailyMath.combine(
            epochDay,
            bucket,
            listOf(workout(steps = 8_000L, distance = 6_000.0, minutes = 60)),
            stride,
            70.0,
        )
        assertThat(totals.steps).isEqualTo(8_000L)
        assertThat(totals.ambientSteps).isEqualTo(0L)
        assertThat(totals.distanceMeters).isEqualTo(6_000.0)
    }

    @Test
    fun importedHealthConnectTotalsRaiseDisplayButNeverAmbientCredit() {
        // Another app reported 14k steps. Our own passive count is 9k, no workouts.
        val bucket = DailyStepBucketEntity(
            epochDay = epochDay,
            steps = 9_000L,
            importedSteps = 14_000L,
            importedDistanceMeters = 10_500.0,
            importedCalories = 420.0,
        )
        val totals = DailyMath.combine(epochDay, bucket, emptyList(), stride, 70.0)
        assertThat(totals.steps).isEqualTo(14_000L)
        // Ambient steps are the imported total minus workout steps (none here).
        assertThat(totals.ambientSteps).isEqualTo(14_000L)
        // Ambient distance is larger than 14k * 0.75, so the imported figure is used.
        assertThat(totals.distanceMeters).isEqualTo(10_500.0)
        // 14k steps at 0.04 kcal/step for a 70 kg body beats the lower imported 420 kcal.
        assertThat(totals.activeCalories).isEqualTo(14_000L * 0.04)
    }

    @Test
    fun importedTotalsAreIgnoredWhenLocalIsHigher() {
        val bucket = DailyStepBucketEntity(
            epochDay = epochDay,
            steps = 12_000L,
            importedSteps = 3_000L,
            importedDistanceMeters = 100.0,
            importedCalories = 10.0,
        )
        val totals = DailyMath.combine(epochDay, bucket, emptyList(), stride, 70.0)
        assertThat(totals.steps).isEqualTo(12_000L)
        assertThat(totals.ambientSteps).isEqualTo(12_000L)
        assertThat(totals.distanceMeters).isEqualTo(12_000L * 0.75)
        assertThat(totals.activeCalories).isGreaterThan(10.0)
    }

    @Test
    fun nonSteppingWorkoutsContributeDistanceAndCaloriesOnly() {
        val totals = DailyMath.combine(
            epochDay,
            DailyStepBucketEntity(epochDay = epochDay, steps = 2_000L),
            listOf(workout(id = "ride", steps = 0, distance = 20_000.0, calories = 400.0, minutes = 55, countsSteps = false)),
            stride,
            70.0,
        )
        assertThat(totals.workoutSteps).isEqualTo(0L)
        assertThat(totals.steps).isEqualTo(2_000L)
        assertThat(totals.workoutDistanceMeters).isEqualTo(20_000.0)
        assertThat(totals.distanceMeters).isEqualTo(20_000.0 + 2_000L * 0.75)
        assertThat(totals.workoutCalories).isEqualTo(400.0)
    }

    @Test
    fun ambientMinutesNeverExceedADay() {
        val bucket = DailyStepBucketEntity(epochDay = epochDay, steps = 500_000L)
        val totals = DailyMath.combine(
            epochDay,
            bucket,
            listOf(workout(minutes = 3_000)),
            stride,
            70.0,
        )
        assertThat(totals.activeMinutes).isEqualTo(24 * 60)
    }

    @Test
    fun calorieScalingFollowsBodyWeight() {
        val bucket = DailyStepBucketEntity(epochDay = epochDay, steps = 10_000L)
        val light = DailyMath.combine(epochDay, bucket, emptyList(), stride, 55.0)
        val heavy = DailyMath.combine(epochDay, bucket, emptyList(), stride, 110.0)
        assertThat(heavy.activeCalories).isGreaterThan(light.activeCalories)
    }

    @Test
    fun negativeBucketValuesCannotProduceNegativeTotals() {
        val bucket = DailyStepBucketEntity(epochDay = epochDay, steps = -50L)
        val totals = DailyMath.combine(epochDay, bucket, emptyList(), stride, 70.0)
        assertThat(totals.steps).isEqualTo(0L)
        assertThat(totals.distanceMeters).isAtLeast(0.0)
        assertThat(totals.activeCalories).isAtLeast(0.0)
    }

    @Test
    fun streakCountsConsecutiveDaysEndingToday() {
        val today = 20_000L
        val steps = mapOf(
            today to 10_000L,
            today - 1 to 10_000L,
            today - 2 to 10_000L,
            today - 4 to 10_000L,
        )
        assertThat(DailyMath.streak(steps, 8_000L, today)).isEqualTo(3)
    }

    @Test
    fun streakSurvivesATodayThatHasNotReachedTheGoalYet() {
        val today = 20_000L
        val steps = mapOf(
            today to 200L,
            today - 1 to 12_000L,
            today - 2 to 12_000L,
        )
        // The current day is still in progress, so the streak counts back from yesterday.
        assertThat(DailyMath.streak(steps, 8_000L, today)).isEqualTo(2)
    }

    @Test
    fun streakIsZeroForANonPositiveGoal() {
        assertThat(DailyMath.streak(mapOf(20_000L to 50_000L), 0L, 20_000L)).isEqualTo(0)
        assertThat(DailyMath.streak(mapOf(20_000L to 50_000L), -5L, 20_000L)).isEqualTo(0)
    }

    @Test
    fun streakIsZeroWhenYesterdayMissedTheGoal() {
        val today = 20_000L
        val steps = mapOf(today to 100L, today - 1 to 100L, today - 2 to 50_000L)
        assertThat(DailyMath.streak(steps, 8_000L, today)).isEqualTo(0)
    }
}
