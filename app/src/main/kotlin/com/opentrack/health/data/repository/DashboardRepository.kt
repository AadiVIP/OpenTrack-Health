package com.opentrack.health.data.repository

import com.opentrack.health.data.local.dao.DailyStepDao
import com.opentrack.health.data.local.dao.HydrationDao
import com.opentrack.health.data.local.dao.SleepDao
import com.opentrack.health.data.local.dao.WeightDao
import com.opentrack.health.data.local.dao.WorkoutDao
import com.opentrack.health.data.local.entity.DailyStepBucketEntity
import com.opentrack.health.data.local.entity.WorkoutSessionEntity
import com.opentrack.health.data.prefs.UserPreferencesRepository
import com.opentrack.health.domain.model.AppSettings
import com.opentrack.health.domain.model.ChartPoint
import com.opentrack.health.domain.model.PersonalRecords
import com.opentrack.health.domain.model.TodaySummary
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DashboardRepository @Inject constructor(
    private val prefs: UserPreferencesRepository,
    private val dailyStepDao: DailyStepDao,
    private val workoutDao: WorkoutDao,
    private val hydrationDao: HydrationDao,
    private val weightDao: WeightDao,
    private val sleepDao: SleepDao,
) {
    private val ticker = flow {
        while (true) {
            emit(System.currentTimeMillis())
            delay(30_000L)
        }
    }

    private data class Core(
        val settings: AppSettings,
        val buckets: List<DailyStepBucketEntity>,
        val workouts: List<WorkoutSessionEntity>,
    )

    val todaySummary: Flow<TodaySummary> = combine(
        combine(
            prefs.settings,
            dailyStepDao.observeRange(0, Long.MAX_VALUE),
            workoutDao.observeAll(),
        ) { settings, buckets, workouts -> Core(settings, buckets, workouts) },
        hydrationDao.observeRecent(200),
        weightDao.observeRecent(1),
        ticker,
    ) { core, hydration, weight, nowMs ->
        val today = LocalDate.now()
        val epochDay = today.toEpochDay()
        val zone = ZoneId.systemDefault()
        val startMs = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val endMs = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val todayWorkouts = core.workouts.filter { it.startTimeMs in startMs until endMs }
        val bucket = core.buckets.find { it.epochDay == epochDay }
        val totals = DailyMath.combine(
            epochDay = epochDay,
            bucket = bucket,
            workouts = todayWorkouts,
            stride = core.settings.stride,
            weightKg = core.settings.profile.weightKg,
        )
        val stepsByDay = core.buckets.associate { it.epochDay to it.displaySteps }
        val caloriesByDay = core.workouts.groupBy {
            Instant.ofEpochMilli(it.startTimeMs).atZone(zone).toLocalDate().toEpochDay()
        }.mapValues { (_, workouts) -> workouts.sumOf { it.activeCalories } }
        val goals = core.settings.goals
        val stepStreak = DailyMath.streak(stepsByDay, goals.steps.toLong(), epochDay)
        val activeStreak = DailyMath.streak(
            caloriesByDay.mapValues { it.value.toLong() },
            goals.activeCalories.toLong(),
            epochDay,
        )
        val hydrationToday = hydration.filter { it.timestampMs in startMs until endMs }.sumOf { it.volumeMl }
        TodaySummary(
            totals = totals,
            goals = goals,
            hydrationMl = hydrationToday,
            hydrationGoalMl = core.settings.profile.hydrationGoalMl(),
            latestWeightKg = weight.firstOrNull()?.weightKg,
            lastSleepHours = null,
            stepStreak = stepStreak,
            activeStreak = activeStreak,
            stepsGoalReached = totals.steps >= goals.steps,
            caloriesGoalReached = totals.activeCalories >= goals.activeCalories,
            distanceGoalReached = totals.distanceMeters >= goals.distanceMeters,
            minutesGoalReached = totals.activeMinutes >= goals.activeMinutes,
        )
    }.combine(sleepDao.observeRecent(1)) { summary, sleep ->
        val latest = sleep.firstOrNull()
        if (latest == null) summary else summary.copy(
            lastSleepHours = ((latest.endTimeMs - latest.startTimeMs) / 3_600_000.0).coerceAtLeast(0.0),
        )
    }

    fun observeCharts(days: Int): Flow<List<ChartPoint>> = combine(
        prefs.settings,
        dailyStepDao.observeRange(LocalDate.now().minusDays(days.toLong()).toEpochDay(), LocalDate.now().toEpochDay()),
        workoutDao.observeAll(),
    ) { settings, buckets, workouts ->
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now()
        val bucketMap = buckets.associateBy { it.epochDay }
        val workoutsByDay = workouts.groupBy {
            Instant.ofEpochMilli(it.startTimeMs).atZone(zone).toLocalDate().toEpochDay()
        }
        (days - 1 downTo 0).map { offset ->
            val date = today.minusDays(offset.toLong())
            val epoch = date.toEpochDay()
            val totals = DailyMath.combine(
                epoch,
                bucketMap[epoch],
                workoutsByDay[epoch].orEmpty(),
                settings.stride,
                settings.profile.weightKg,
            )
            ChartPoint(
                epochDay = epoch,
                label = date.format(if (days > 10) DateTimeFormatter.ofPattern("d MMM") else DateTimeFormatter.ofPattern("EEE")),
                steps = totals.steps,
                distanceMeters = totals.distanceMeters,
                activeCalories = totals.activeCalories,
                activeMinutes = totals.activeMinutes,
            )
        }
    }

    val personalRecords: Flow<PersonalRecords> = workoutDao.observeAll().combine(prefs.settings) { workouts, settings ->
        val running = workouts.filter { it.category == "Running" || it.category == "Walking" }
        val fastest = running.filter { it.distanceMeters >= 5_000.0 && it.avgPaceSecPerKm > 0 }
            .minOfOrNull { it.avgPaceSecPerKm } ?: 0.0
        PersonalRecords(
            longestDistanceM = workouts.maxOfOrNull { it.distanceMeters } ?: 0.0,
            longestDurationMs = workouts.maxOfOrNull { it.activeDurationMs } ?: 0L,
            mostSteps = workouts.maxOfOrNull { it.steps } ?: 0L,
            fastest5kPaceSecPerKm = fastest,
            highestElevationM = workouts.maxOfOrNull { it.elevationGainM } ?: 0.0,
            totalWorkouts = workouts.size,
        )
    }

    suspend fun ensureSettings(): AppSettings = prefs.current()
}
