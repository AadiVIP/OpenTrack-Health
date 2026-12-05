package com.opentrack.health.domain.model

import androidx.compose.runtime.Immutable

import com.opentrack.health.data.local.entity.WorkoutSessionEntity
import java.time.LocalDate

@Immutable
data class DayTotals(
    val epochDay: Long,
    val date: LocalDate,
    val steps: Long,
    val distanceMeters: Double,
    val activeCalories: Double,
    val activeMinutes: Int,
    val workoutDistanceMeters: Double,
    val workoutSteps: Long,
    val workoutCalories: Double,
    val ambientSteps: Long,
    val workoutCount: Int,
)

@Immutable
data class TodaySummary(
    val totals: DayTotals = DayTotals(
        epochDay = LocalDate.now().toEpochDay(),
        date = LocalDate.now(),
        steps = 0,
        distanceMeters = 0.0,
        activeCalories = 0.0,
        activeMinutes = 0,
        workoutDistanceMeters = 0.0,
        workoutSteps = 0,
        workoutCalories = 0.0,
        ambientSteps = 0,
        workoutCount = 0,
    ),
    val goals: Goals = Goals(),
    val hydrationMl: Int = 0,
    val hydrationGoalMl: Int = 2_500,
    val latestWeightKg: Double? = null,
    val lastSleepHours: Double? = null,
    val stepStreak: Int = 0,
    val activeStreak: Int = 0,
    val stepsGoalReached: Boolean = false,
    val caloriesGoalReached: Boolean = false,
    val distanceGoalReached: Boolean = false,
    val minutesGoalReached: Boolean = false,
) {
    val allGoalsReached: Boolean
        get() = stepsGoalReached && caloriesGoalReached

    fun progress(value: Double, goal: Double): Float =
        if (goal <= 0) 0f else (value / goal).toFloat().coerceIn(0f, 1.25f)
}

data class WorkoutDetail(
    val session: WorkoutSessionEntity,
    val route: List<RoutePointSummary>,
)

@Immutable
data class RoutePointSummary(
    val timestampMs: Long,
    val latitude: Double,
    val longitude: Double,
    val altitudeM: Double?,
    val speedMps: Double,
    val cumulativeDistanceM: Double,
    /** Horizontal GPS accuracy in metres, used to decide whether the altitude is trustworthy. */
    val accuracyM: Double = 0.0,
    /** Reported vertical accuracy at capture, or 0 when the platform did not supply one. */
    val verticalAccuracyM: Double = 0.0,
)

@Immutable
data class ChartPoint(
    val epochDay: Long,
    val label: String,
    val steps: Long,
    val distanceMeters: Double,
    val activeCalories: Double,
    val activeMinutes: Int,
)

@Immutable
data class PersonalRecords(
    val longestDistanceM: Double = 0.0,
    val longestDurationMs: Long = 0,
    val mostSteps: Long = 0,
    val fastest5kPaceSecPerKm: Double = 0.0,
    val highestElevationM: Double = 0.0,
    val totalWorkouts: Int = 0,
)
