package com.opentrack.health.data.repository

import com.opentrack.health.data.local.entity.DailyStepBucketEntity
import com.opentrack.health.data.local.entity.WorkoutSessionEntity
import com.opentrack.health.domain.model.DayTotals
import com.opentrack.health.domain.model.StrideSettings
import java.time.LocalDate
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Single source of truth for combining passive steps with workout records without
 * double counting the steps that happened inside a workout.
 */
object DailyMath {

    fun combine(
        epochDay: Long,
        bucket: DailyStepBucketEntity?,
        workouts: List<WorkoutSessionEntity>,
        stride: StrideSettings,
        weightKg: Double,
    ): DayTotals {
        val stepWorkouts = workouts.filter { it.countsSteps }
        val workoutSteps = stepWorkouts.sumOf { it.steps }.coerceAtLeast(0L)
        // Imported Health Connect totals count for display, but never for pushing back out.
        val localSteps = max(bucket?.steps ?: 0L, workoutSteps)
        val totalSteps = max(localSteps, bucket?.importedSteps ?: 0L)
        val ambientSteps = (totalSteps - workoutSteps).coerceAtLeast(0)
        val workoutDistance = workouts.sumOf { it.distanceMeters }.coerceAtLeast(0.0)
        val ambientDistance = max(
            ambientSteps * stride.walkingMeters,
            bucket?.importedDistanceMeters ?: 0.0,
        )
        val workoutCalories = workouts.sumOf { it.activeCalories }.coerceAtLeast(0.0)
        val ambientCalories = max(
            ambientSteps * 0.04 * (weightKg / 70.0),
            bucket?.importedCalories ?: 0.0,
        )
        val workoutMinutes = (workouts.sumOf { it.activeDurationMs } / 60_000.0).roundToInt()
        val ambientMinutes = (ambientSteps / 110.0).roundToInt()
        return DayTotals(
            epochDay = epochDay,
            date = LocalDate.ofEpochDay(epochDay),
            steps = totalSteps,
            distanceMeters = ambientDistance + workoutDistance,
            activeCalories = workoutCalories + ambientCalories,
            activeMinutes = (workoutMinutes + ambientMinutes).coerceAtMost(24 * 60),
            workoutDistanceMeters = workoutDistance,
            workoutSteps = workoutSteps,
            workoutCalories = workoutCalories,
            ambientSteps = ambientSteps,
            workoutCount = workouts.size,
        )
    }

    fun streak(stepsByDay: Map<Long, Long>, goal: Long, todayEpochDay: Long = LocalDate.now().toEpochDay()): Int {
        if (goal <= 0) return 0
        var cursor = todayEpochDay
        if ((stepsByDay[cursor] ?: 0L) < goal) cursor -= 1
        var count = 0
        while ((stepsByDay[cursor] ?: 0L) >= goal) {
            count++
            cursor--
        }
        return count
    }
}
