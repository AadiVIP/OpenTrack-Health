package com.opentrack.health.data.repository

import com.opentrack.health.data.local.dao.WorkoutDao
import com.opentrack.health.data.local.entity.WorkoutSessionEntity
import com.opentrack.health.data.local.entity.WorkoutTrackPointEntity
import com.opentrack.health.data.prefs.UserPreferencesRepository
import com.opentrack.health.domain.engine.CalorieAndStrideCalculator
import com.opentrack.health.domain.engine.ElevationFilter
import com.opentrack.health.domain.engine.ElevationSource
import com.opentrack.health.domain.engine.RoutePointData
import com.opentrack.health.domain.engine.WorkoutAnalyzer
import com.opentrack.health.domain.model.ActivityKind
import com.opentrack.health.domain.model.CatalogWorkout
import com.opentrack.health.domain.model.ReliabilityTier
import com.opentrack.health.domain.model.RoutePointSummary
import com.opentrack.health.domain.model.WorkoutDetail
import com.opentrack.health.health.HealthSyncRevision
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToLong

data class ManualWorkoutInput(
    val workout: CatalogWorkout,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val distanceMeters: Double = 0.0,
    val steps: Long? = null,
    val activeCalories: Double? = null,
    val notes: String = "",
)

@Singleton
class WorkoutRepository @Inject constructor(
    private val workoutDao: WorkoutDao,
    private val prefs: UserPreferencesRepository,
    private val catalogRepository: CatalogRepository,
) {
    fun observeHistory(): Flow<List<WorkoutSessionEntity>> = workoutDao.observeAll()

    fun observeRecent(limit: Int = 10): Flow<List<WorkoutSessionEntity>> = workoutDao.observeRecent(limit)

    fun observeDetail(id: String): Flow<WorkoutDetail?> = combine(
        workoutDao.observeById(id),
        workoutDao.observePoints(id),
    ) { session, points ->
        session?.let {
            WorkoutDetail(
                session = it,
                route = points.map { point ->
                    RoutePointSummary(
                        timestampMs = point.timestampMs,
                        latitude = point.latitude,
                        longitude = point.longitude,
                        altitudeM = point.smoothedAltitudeM ?: point.altitudeM,
                        speedMps = point.speedMps,
                        cumulativeDistanceM = point.cumulativeDistanceM,
                        accuracyM = point.accuracyM,
                    )
                },
            )
        }
    }

    suspend fun getDetail(id: String): WorkoutDetail? {
        val session = workoutDao.getById(id) ?: return null
        val points = workoutDao.getPoints(id)
        return WorkoutDetail(
            session = session,
            route = points.map {
                RoutePointSummary(
                    timestampMs = it.timestampMs,
                    latitude = it.latitude,
                    longitude = it.longitude,
                    altitudeM = it.smoothedAltitudeM ?: it.altitudeM,
                    speedMps = it.speedMps,
                    cumulativeDistanceM = it.cumulativeDistanceM,
                    accuracyM = it.accuracyM,
                )
            },
        )
    }

    suspend fun getSession(id: String): WorkoutSessionEntity? = workoutDao.getById(id)

    suspend fun getPoints(id: String): List<WorkoutTrackPointEntity> = workoutDao.getPoints(id)

    fun observePoints(id: String): Flow<List<WorkoutTrackPointEntity>> = workoutDao.observePoints(id)

    suspend fun saveSession(session: WorkoutSessionEntity, points: List<WorkoutTrackPointEntity>) {
        workoutDao.replaceSession(session, points)
    }

    suspend fun appendPoints(points: List<WorkoutTrackPointEntity>) {
        if (points.isNotEmpty()) workoutDao.insertPoints(points)
    }

    suspend fun cleanupOrphanPoints() {
        workoutDao.deleteOrphanPoints()
    }

    /**
     * Saves notes and marks the workout for a Health Connect rewrite.
     *
     * The deterministic `clientRecordId` keeps the record identity stable, so the higher
     * `healthConnectVersion` turns this into an in-place update of the same exercise session
     * rather than a duplicate. Without the bump, Health Connect would keep the old notes forever
     * because it treats an unchanged version as "nothing to do".
     */
    suspend fun updateNotes(id: String, notes: String) {
        val session = workoutDao.getById(id) ?: return
        val trimmed = notes.trim()
        if (trimmed == session.notes) return
        workoutDao.updateSession(
            session.copy(
                notes = trimmed,
                updatedAt = System.currentTimeMillis(),
                healthConnectVersion = HealthSyncRevision.next(session.healthConnectVersion),
            ),
        )
    }

    suspend fun delete(id: String) = workoutDao.removeSession(id)

    suspend fun trim(id: String, requestedStartMs: Long, requestedEndMs: Long): Result<WorkoutSessionEntity> {
        val session = workoutDao.getById(id) ?: return Result.failure(NoSuchElementException("Workout not found"))
        val points = workoutDao.getPoints(id)
        if (points.size < 2) return Result.failure(IllegalStateException("This workout has no GPS track to trim"))
        val route = points.map {
            RoutePointData(
                timestampMs = it.timestampMs,
                latitude = it.latitude,
                longitude = it.longitude,
                altitudeM = it.smoothedAltitudeM ?: it.altitudeM,
                accuracyM = it.accuracyM,
                verticalAccuracyM = it.verticalAccuracyM,
                speedMps = it.speedMps,
                segmentDistanceM = it.segmentDistanceM,
                cumulativeDistanceM = it.cumulativeDistanceM,
                cumulativeSteps = it.cumulativeSteps,
                activeElapsedMs = it.activeElapsedMs,
            )
        }
        val minStart = maxOf(requestedStartMs, session.originalStartTimeMs ?: session.startTimeMs)
        val maxEnd = minOf(requestedEndMs, session.originalEndTimeMs ?: session.endTimeMs)
        val source = ElevationSource.fromStorage(session.elevationSource)
        val summary = WorkoutAnalyzer.trim(
            points = route,
            trimStartMs = minStart,
            trimEndMs = maxEnd,
            elevationSource = source,
        )
            ?: return Result.failure(IllegalArgumentException("Trim window is too short"))
        if (summary.activeDurationMs < WorkoutAnalyzer.MIN_TRIM_WINDOW_MS) {
            return Result.failure(IllegalArgumentException("Keep at least 15 seconds of activity"))
        }
        val catalog = catalogRepository.byId(session.workoutId)
        val settings = prefs.current()
        val calories = CalorieAndStrideCalculator.calories(
            profile = settings.profile,
            baseMet = catalog?.metValue ?: session.metValue,
            activity = activityKindFor(catalog, session.workoutId),
            speedMps = summary.avgSpeedMps,
            activeDurationMs = summary.activeDurationMs,
        )
        val keptPoints = points.filter { it.timestampMs in summary.startTimeMs..summary.endTimeMs }
        // Trimming to the window that is already in effect is a no-op. Writing it anyway would
        // bump healthConnectVersion and force a pointless Health Connect rewrite.
        if (summary.startTimeMs == session.startTimeMs && summary.endTimeMs == session.endTimeMs) {
            return Result.success(session)
        }
        val updated = session.copy(
            startTimeMs = summary.startTimeMs,
            endTimeMs = summary.endTimeMs,
            activeDurationMs = summary.activeDurationMs,
            distanceMeters = summary.distanceM,
            steps = summary.steps,
            elevationGainM = summary.elevationGainM,
            // Floors follow the trimmed gain, so a cropped walk cannot keep the stair count of
            // the part that was cut away. GPS-sourced sessions stay at zero.
            floorsClimbed = if (session.elevationSource == ElevationSource.BAROMETER.name) {
                ElevationFilter.floorsFromGain(summary.elevationGainM)
            } else {
                0.0
            },
            avgSpeedMps = summary.avgSpeedMps,
            avgPaceSecPerKm = summary.avgPaceSecPerKm,
            activeCalories = calories.activeCalories,
            totalCalories = calories.totalCalories,
            startLatitude = keptPoints.firstOrNull()?.latitude,
            startLongitude = keptPoints.firstOrNull()?.longitude,
            endLatitude = keptPoints.lastOrNull()?.latitude,
            endLongitude = keptPoints.lastOrNull()?.longitude,
            trimmed = true,
            originalStartTimeMs = session.originalStartTimeMs ?: session.startTimeMs,
            originalEndTimeMs = session.originalEndTimeMs ?: session.endTimeMs,
            healthConnectSyncedAt = null,
            healthConnectVersion = HealthSyncRevision.next(session.healthConnectVersion),
            updatedAt = System.currentTimeMillis(),
        )
        workoutDao.replaceSession(updated, keptPoints)
        return Result.success(updated)
    }

    suspend fun reassignType(id: String, workout: CatalogWorkout): Result<WorkoutSessionEntity> {
        val session = workoutDao.getById(id) ?: return Result.failure(NoSuchElementException("Workout not found"))
        val settings = prefs.current()
        val activity = activityKindFor(workout, workout.id)
        val steps = when {
            !workout.countsSteps -> 0L
            session.steps > 0 -> session.steps
            session.distanceMeters > 0 -> (session.distanceMeters / CalorieAndStrideCalculator.currentStride(settings.stride, activity)).roundToLong()
            else -> 0L
        }
        val calories = CalorieAndStrideCalculator.calories(
            profile = settings.profile,
            baseMet = workout.metValue,
            activity = activity,
            speedMps = session.avgSpeedMps,
            activeDurationMs = session.activeDurationMs,
        )
        val updated = session.copy(
            workoutId = workout.id,
            workoutName = workout.name,
            category = workout.category,
            metValue = workout.metValue,
            countsSteps = workout.countsSteps,
            usesGps = workout.usesGps,
            reliabilityTier = workout.reliabilityTier.name,
            steps = steps,
            activeCalories = calories.activeCalories,
            totalCalories = calories.totalCalories,
            healthConnectSyncedAt = null,
            healthConnectVersion = HealthSyncRevision.next(session.healthConnectVersion),
            updatedAt = System.currentTimeMillis(),
        )
        workoutDao.updateSession(updated)
        return Result.success(updated)
    }

    suspend fun manualEntry(input: ManualWorkoutInput): WorkoutSessionEntity {
        require(input.endTimeMs > input.startTimeMs) { "End time must be after start time" }
        require(input.distanceMeters.isFinite() && input.distanceMeters >= 0.0) {
            "Distance must be a non-negative number"
        }
        require(input.distanceMeters <= 1_000_000.0) { "That distance is not realistic" }
        require(input.endTimeMs - input.startTimeMs <= 7L * 24 * 3_600_000L) {
            "A single workout cannot span more than 7 days"
        }
        val settings = prefs.current()
        val duration = input.endTimeMs - input.startTimeMs
        val activity = activityKindFor(input.workout, input.workout.id)
        val avgSpeed = if (duration > 0) input.distanceMeters / (duration / 1000.0) else 0.0
        val stride = CalorieAndStrideCalculator.currentStride(settings.stride, activity)
        val steps = when {
            !input.workout.countsSteps -> 0L
            input.steps != null -> input.steps.coerceAtLeast(0L)
            // A stride below 0.4 m would turn a short distance into an absurd step count.
            else -> (input.distanceMeters / stride.coerceAtLeast(0.4)).roundToLong()
        }
        val calories = CalorieAndStrideCalculator.calories(
            profile = settings.profile,
            baseMet = input.workout.metValue,
            activity = activity,
            speedMps = avgSpeed,
            activeDurationMs = duration,
        )
        val now = System.currentTimeMillis()
        val entity = WorkoutSessionEntity(
            id = UUID.randomUUID().toString(),
            workoutId = input.workout.id,
            workoutName = input.workout.name,
            category = input.workout.category,
            startTimeMs = input.startTimeMs,
            endTimeMs = input.endTimeMs,
            activeDurationMs = duration,
            distanceMeters = input.distanceMeters,
            steps = steps,
            activeCalories = input.activeCalories ?: calories.activeCalories,
            totalCalories = (input.activeCalories ?: calories.activeCalories) + calories.restingCalories,
            elevationGainM = 0.0,
            avgSpeedMps = avgSpeed,
            avgPaceSecPerKm = WorkoutAnalyzer.pace(duration, input.distanceMeters),
            gpsEnabled = false,
            notes = input.notes,
            reliabilityTier = input.workout.reliabilityTier.name,
            metValue = input.workout.metValue,
            countsSteps = input.workout.countsSteps,
            usesGps = input.workout.usesGps,
            createdAt = now,
            updatedAt = now,
        )
        workoutDao.replaceSession(entity, emptyList())
        return entity
    }

    suspend fun saveFinalSession(session: WorkoutSessionEntity) {
        workoutDao.upsertSession(session)
    }

    suspend fun recordCompleted(session: WorkoutSessionEntity, points: List<WorkoutTrackPointEntity>) {
        workoutDao.replaceSession(session, points)
    }

    fun observeAllOnce(): Flow<List<WorkoutSessionEntity>> = workoutDao.observeAll()

    private fun activityKindFor(workout: CatalogWorkout?, id: String): ActivityKind {
        val category = workout?.category.orEmpty()
        return when {
            category == "Running" || id.contains("run") -> ActivityKind.RUN
            category == "Cycling" || id.contains("cycl") || id.contains("bik") -> ActivityKind.CYCLE
            category == "Walking" || id.contains("walk") || id.contains("hik") -> ActivityKind.WALK
            else -> ActivityKind.OTHER
        }
    }

    companion object {
        fun tierOf(session: WorkoutSessionEntity): ReliabilityTier =
            runCatching { ReliabilityTier.valueOf(session.reliabilityTier) }.getOrDefault(ReliabilityTier.LOW)
    }
}
