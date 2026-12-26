package com.opentrack.health.health

import android.content.Context
import android.os.Build
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.ExerciseRoute
import androidx.health.connect.client.records.ExerciseLap
import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.FloorsClimbedRecord
import androidx.health.connect.client.records.HeightRecord
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.StepsCadenceRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Velocity
import androidx.health.connect.client.units.Volume
import com.opentrack.health.data.local.dao.DailyStepDao
import com.opentrack.health.data.local.dao.HydrationDao
import com.opentrack.health.data.local.dao.SleepDao
import com.opentrack.health.data.local.dao.SyncLogDao
import com.opentrack.health.data.local.dao.WeightDao
import com.opentrack.health.data.local.dao.WorkoutDao
import com.opentrack.health.data.local.entity.DailyStepBucketEntity
import com.opentrack.health.data.local.entity.SyncLogEntity
import com.opentrack.health.data.prefs.UserPreferencesRepository
import com.opentrack.health.data.repository.CatalogRepository
import com.opentrack.health.data.local.entity.WeightLogEntity
import com.opentrack.health.domain.engine.CalorieAndStrideCalculator
import com.opentrack.health.domain.engine.ElevationSource
import com.opentrack.health.domain.engine.ExternalWeightReading
import com.opentrack.health.domain.engine.RoutePointData
import com.opentrack.health.domain.engine.WorkoutAnalyzer
import com.opentrack.health.domain.engine.WeightAdoption
import com.opentrack.health.domain.engine.WeightImportPolicy
import com.opentrack.health.domain.model.AppSettings
import com.opentrack.health.domain.model.UnitSystem
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToLong
import kotlin.reflect.KClass

data class HealthPermissionState(
    val available: Boolean,
    val granted: Boolean,
    val missing: Set<String>,
    /** Every grant currently held, so callers can test one permission without a second IPC. */
    val grantedPermissions: Set<String> = emptySet(),
    /**
     * True when every core write permission is held but the optional exercise-route grant is
     * not. This is the "you are already connected, and there is one more thing" case: sync
     * keeps working, the Sync screen offers to add routes, and onboarding is not re-opened.
     */
    val needsRoutePermission: Boolean = false,
    /**
     * True when the optional floor-tracking grant is missing while every core write permission is
     * held. Same "you are already connected, here is one more thing" shape as the route prompt:
     * sync keeps working, and the Sync screen offers to add floors.
     */
    val needsFloorsPermission: Boolean = false,
)

data class ExternalWeightPullResult(
    val success: Boolean,
    val imported: Int,
    val profileUpdated: Boolean,
    val message: String,
)

data class HealthSyncResult(
    val success: Boolean,
    val pushed: Int,
    val pulled: Int,
    val message: String,
    val error: String = "",
    val finishedAtMs: Long = System.currentTimeMillis(),
)

@Singleton
class HealthConnectRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val prefs: UserPreferencesRepository,
    private val workoutDao: WorkoutDao,
    private val dailyStepDao: DailyStepDao,
    private val hydrationDao: HydrationDao,
    private val weightDao: WeightDao,
    private val sleepDao: SleepDao,
    private val syncLogDao: SyncLogDao,
    private val catalogRepository: CatalogRepository,
) {
    private val mutex = Mutex()

    /**
     * Separate from [mutex]: a throttled foreground pull fires on resume, while a periodic
     * worker may be mid-push. Serialising them against each other would make one wait for the
     * other for no reason, but two pulls must not race on the same unique index.
     */
    private val weightPullMutex = Mutex()

    /** Imports carry a unique index on the origin record, so repeats upsert rather than add. */
    private companion object {
        const val FIRST_PULL_DAYS = 30L

        /** Overlap so a weigh-in written just after a pull is not lost to clock skew. */
        const val INCREMENTAL_OVERLAP_DAYS = 1L
    }

    private fun clientOrNull(): HealthConnectClient? = runCatching {
        if (HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE) {
            HealthConnectClient.getOrCreate(context)
        } else null
    }.getOrNull()

    /**
     * Availability is asked with the explicit provider package on purpose.
     *
     * Without it the SDK infers the provider, and on Android 13 that inference is what failed on
     * the Samsung device: the package was simply not visible to us, so the call reported "not
     * installed" even when it was. Naming the package plus the manifest <queries> entry makes the
     * answer honest.
     */
    fun availability(): HealthAvailability {
        val status = runCatching {
            HealthConnectClient.getSdkStatus(context, HealthAvailabilityMapper.PROVIDER_PACKAGE)
        }.getOrNull()
        return HealthAvailabilityMapper.fromSdkStatusOrNotSupported(status)
    }

    fun permissionContract() = PermissionController.createRequestPermissionResultContract()

    val writePermissions: Set<String> = setOf(
        HealthPermission.getWritePermission(StepsRecord::class),
        HealthPermission.getWritePermission(DistanceRecord::class),
        HealthPermission.getWritePermission(ActiveCaloriesBurnedRecord::class),
        HealthPermission.getWritePermission(TotalCaloriesBurnedRecord::class),
        HealthPermission.getWritePermission(ExerciseSessionRecord::class),
        HealthPermission.getWritePermission(ElevationGainedRecord::class),
        HealthPermission.getWritePermission(FloorsClimbedRecord::class),
        HealthPermission.getWritePermission(SpeedRecord::class),
        HealthPermission.getWritePermission(HydrationRecord::class),
        HealthPermission.getWritePermission(WeightRecord::class),
        HealthPermission.getWritePermission(HeightRecord::class),
        HealthPermission.getWritePermission(SleepSessionRecord::class),
        HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE,
    )

    val readPermissions: Set<String> = setOf(
        HealthPermission.getReadPermission(StepsRecord::class),
        HealthPermission.getReadPermission(DistanceRecord::class),
        HealthPermission.getReadPermission(ActiveCaloriesBurnedRecord::class),
        HealthPermission.getReadPermission(TotalCaloriesBurnedRecord::class),
        HealthPermission.getReadPermission(ExerciseSessionRecord::class),
        HealthPermission.getReadPermission(ElevationGainedRecord::class),
        HealthPermission.getReadPermission(SpeedRecord::class),
        HealthPermission.getReadPermission(HydrationRecord::class),
        HealthPermission.getReadPermission(WeightRecord::class),
        HealthPermission.getReadPermission(HeightRecord::class),
        HealthPermission.getReadPermission(SleepSessionRecord::class),
        HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND,
    )

    /**
     * Route and floor permissions are optional: a user may refuse either and still expect their
     * workouts to sync. Requiring them would fail the entire sync for a cosmetic extra, and the
     * periodic worker would then fail silently forever for anyone who declined them.
     */
    val requiredWritePermissions: Set<String>
        get() = writePermissions - HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE - floorsPermission

    val routePermission: String get() = HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE

    /** The separately-prompted floor grant, for the "count flights of stairs" card. */
    val floorsPermission: String get() = HealthPermission.getWritePermission(FloorsClimbedRecord::class)

    val allPermissions: Set<String> get() = writePermissions + readPermissions

    /** Read-only grant set, used by the weight import which never writes. */
    val readOnlyPermissions: Set<String> get() = readPermissions

    val weightReadPermission: String get() = HealthPermission.getReadPermission(WeightRecord::class)

    suspend fun permissionState(twoWay: Boolean = true): HealthPermissionState {
        if (availability() != HealthAvailability.AVAILABLE) {
            return HealthPermissionState(false, false, allPermissions)
        }
        val client = clientOrNull() ?: return HealthPermissionState(false, false, allPermissions)
        val granted = runCatching { client.permissionController.getGrantedPermissions() }.getOrDefault(emptySet())
        val needed = if (twoWay) allPermissions else writePermissions
        val missing = needed - granted
        // `granted` deliberately reports the core set only. Route is a new, separately prompted
        // permission, and folding it in would flip an already-connected user back to
        // "not connected" and push them through onboarding again.
        val coreMissing = requiredWritePermissions - granted
        return HealthPermissionState(
            available = true,
            granted = coreMissing.isEmpty(),
            missing = missing,
            grantedPermissions = granted,
            needsRoutePermission = coreMissing.isEmpty() && routePermission !in granted,
            needsFloorsPermission = coreMissing.isEmpty() && floorsPermission !in granted,
        )
    }

    /**
     * Forces every stored workout through the sync pipeline again.
     *
     * Bumping `healthConnectVersion` is what makes the next push a real write rather than a
     * no-op, so a workout recorded before routes, laps, speed, cleaned elevation or floor counting
     * existed gains them retroactively. Because the payload is recomputed from the stored track
     * on every sync, the same bump also refreshes the title, the notes and the cleaned elevation
     * of workouts that already had those fields. Returns the number of workouts queued.
     */
    suspend fun markAllWorkoutsForResync(): Int = withContext(Dispatchers.IO) {
        workoutDao.bumpAllHealthConnectVersions(System.currentTimeMillis())
    }

    suspend fun grantedPermissions(): Set<String> {
        val client = clientOrNull() ?: return emptySet()
        return runCatching { client.permissionController.getGrantedPermissions() }.getOrDefault(emptySet())
    }

    /**
     * Deletes the Health Connect records previously written for [sessionId].
     *
     * Uses the same deterministic client record ids as [sync], so records that were never written
     * are simply not found. Gated on the same write grants that produced each record type, and
     * serialised with [mutex] so it cannot interleave with an in-flight sync. Fails soft: returns
     * false when Health Connect is unavailable, not connected, or a delete call fails — deleting
     * a local workout must never fail because of Health Connect.
     */
    suspend fun deleteWorkoutRecords(sessionId: String): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (availability() != HealthAvailability.AVAILABLE) return@withLock false
            val client = clientOrNull() ?: return@withLock false
            val granted = runCatching { client.permissionController.getGrantedPermissions() }
                .getOrDefault(emptySet())
            fun canWrite(record: KClass<out Record>): Boolean =
                HealthPermission.getWritePermission(record) in granted
            suspend fun delete(record: KClass<out Record>, clientId: String) {
                client.deleteRecords(record, emptyList(), listOf(clientId))
            }
            val deletions = buildList<suspend () -> Unit> {
                if (canWrite(ExerciseSessionRecord::class)) {
                    add { delete(ExerciseSessionRecord::class, HealthRecordIds.workout(sessionId)) }
                }
                if (canWrite(DistanceRecord::class)) {
                    add { delete(DistanceRecord::class, HealthRecordIds.workoutDistance(sessionId)) }
                }
                if (canWrite(ActiveCaloriesBurnedRecord::class)) {
                    add { delete(ActiveCaloriesBurnedRecord::class, HealthRecordIds.workoutActiveCalories(sessionId)) }
                }
                if (canWrite(TotalCaloriesBurnedRecord::class)) {
                    add { delete(TotalCaloriesBurnedRecord::class, HealthRecordIds.workoutTotalCalories(sessionId)) }
                }
                if (canWrite(ElevationGainedRecord::class)) {
                    add { delete(ElevationGainedRecord::class, HealthRecordIds.workoutElevation(sessionId)) }
                }
                if (canWrite(FloorsClimbedRecord::class)) {
                    add { delete(FloorsClimbedRecord::class, HealthRecordIds.workoutFloors(sessionId)) }
                }
                if (canWrite(SpeedRecord::class)) {
                    add { delete(SpeedRecord::class, HealthRecordIds.workoutSpeed(sessionId)) }
                }
                if (canWrite(StepsRecord::class)) {
                    add { delete(StepsRecord::class, HealthRecordIds.workoutSteps(sessionId)) }
                    add { delete(StepsCadenceRecord::class, HealthRecordIds.workoutCadence(sessionId)) }
                }
            }
            if (deletions.isEmpty()) return@withLock false
            var allDeleted = true
            for (deleteRecord in deletions) {
                if (runCatching { deleteRecord() }.isFailure) allDeleted = false
            }
            allDeleted
        }
    }

    /**
     * Idempotent Write (and optional Two-Way) sync. Serialised with a mutex so a manual tap and
     * a periodic worker can never interleave and produce duplicate logical records.
     */
    suspend fun sync(
        trigger: String,
        twoWay: Boolean = false,
        isForeground: Boolean = true,
    ): HealthSyncResult = mutex.withLock {
        val started = System.currentTimeMillis()
        val settings = prefs.current()
        val availability = availability()
        if (availability != HealthAvailability.AVAILABLE) {
            return fail(trigger, settings, "Health Connect is not available on this device", availability.name, started)
        }
        val client = clientOrNull()
            ?: return fail(trigger, settings, "Health Connect client could not be created", "client_null", started)
        val granted = runCatching { client.permissionController.getGrantedPermissions() }.getOrDefault(emptySet())
        if (requiredWritePermissions.any { it !in granted }) {
            return fail(
                trigger,
                settings,
                "Health Connect write permission is missing",
                "Grant permissions from the Sync screen before syncing.",
                started,
            )
        }

        var pushed = 0
        var pulled = 0
        var routeErrors = 0
        return try {
            withContext(Dispatchers.IO) {
                val now = Instant.now()
                val zone = ZoneId.systemDefault()
                val zoneOffset = now.atZone(zone).offset
                val workouts = workoutDao.getAll()
                val workoutsByDay = workouts.groupBy {
                    Instant.ofEpochMilli(it.startTimeMs).atZone(zone).toLocalDate().toEpochDay()
                }
                val buckets = dailyStepDao.getAll().associateBy { it.epochDay }
                val today = LocalDate.now()
                val fromDay = minOf(today.minusDays(89).toEpochDay(), buckets.keys.minOrNull() ?: today.toEpochDay())
                val stride = CalorieAndStrideCalculator.currentStride(settings.stride, com.opentrack.health.domain.model.ActivityKind.WALK)
                val bmr = CalorieAndStrideCalculator.bmr(settings.profile)

                val records = mutableListOf<androidx.health.connect.client.records.Record>()
                val publishedDays = mutableSetOf<Long>()
                for (epochDay in fromDay..today.toEpochDay()) {
                    val date = LocalDate.ofEpochDay(epochDay)
                    val dayStart = date.atStartOfDay(zone).toInstant()
                    val isToday = date == today
                    val dayEnd = if (isToday) now else date.plusDays(1).atStartOfDay(zone).toInstant()
                    val bucket = buckets[epochDay] ?: DailyStepBucketEntity(epochDay = epochDay)
                    val dayWorkouts = workoutsByDay[epochDay].orEmpty()
                    // A day with no local measurement and no workout is not ours to publish.
                    // Without this guard the pusher invents 90 days of BMR-only "total
                    // calories" for days that predate the install.
                    val hasLocalData = bucket.steps > 0 || bucket.distanceMeters > 0.0 ||
                        bucket.activeCalories > 0.0 || dayWorkouts.isNotEmpty()
                    if (!hasLocalData) continue
                    publishedDays += epochDay
                    val workoutSteps = dayWorkouts.filter { it.countsSteps }.sumOf { it.steps }
                    val ambientSteps = (bucket.steps - workoutSteps).coerceAtLeast(0)
                    val ambientDistance = ambientSteps * stride
                    val ambientCalories = ambientSteps * 0.04 * (settings.profile.weightKg / 70.0)
                    // Version is derived from the record content, so an unchanged day is a
                    // no-op instead of a rewrite on every sync, while any real change still
                    // bumps it. Distance is binned to 10 m and calories to 1 kcal: the stored
                    // doubles carry sub-unit noise that must not cause write churn.
                    val dayVersion = maxOf(
                        bucket.steps.toInt().toLong() * 1_000_000L +
                            (bucket.distanceMeters / 10.0).toLong() * 100L +
                            bucket.activeCalories.toLong().coerceIn(0L, 99L),
                        1L,
                    )

                    if (ambientDistance > 1.0) {
                        records += DistanceRecord(
                            startTime = dayStart,
                            startZoneOffset = zoneOffset,
                            endTime = dayEnd,
                            endZoneOffset = zoneOffset,
                            distance = Length.meters(ambientDistance),
                            metadata = Metadata.manualEntry(
                                clientRecordId = HealthRecordIds.ambientDistance(epochDay),
                                clientRecordVersion = dayVersion,
                            ),
                        )
                    }
                    if (ambientCalories > 0.05) {
                        records += ActiveCaloriesBurnedRecord(
                            startTime = dayStart,
                            startZoneOffset = zoneOffset,
                            endTime = dayEnd,
                            endZoneOffset = zoneOffset,
                            energy = Energy.kilocalories(ambientCalories),
                            metadata = Metadata.manualEntry(
                                clientRecordId = HealthRecordIds.ambientCalories(epochDay),
                                clientRecordVersion = dayVersion,
                            ),
                        )
                    }
                    if (!isToday) {
                        val total = bmr * (dayEnd.epochSecond - dayStart.epochSecond) / 86_400.0 + ambientCalories
                        if (total > 0.1) {
                            records += TotalCaloriesBurnedRecord(
                                startTime = dayStart,
                                startZoneOffset = zoneOffset,
                                endTime = dayEnd,
                                endZoneOffset = zoneOffset,
                                energy = Energy.kilocalories(total),
                                metadata = Metadata.manualEntry(
                                    clientRecordId = HealthRecordIds.totalCalories(epochDay),
                                    clientRecordVersion = dayVersion,
                                ),
                            )
                        }
                    }
                }

                // Every companion record is gated by its own permission. A user who granted
                // workouts but not routes still gets sessions, laps and calories; they just do
                // not get a polyline they never agreed to publish.
                val routeGranted = HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE in granted &&
                    settings.health.syncExerciseRoutes
                val stepsGranted = HealthPermission.getWritePermission(StepsRecord::class) in granted
                val cadenceGranted = HealthPermission.getWritePermission(StepsRecord::class) in granted
                val speedGranted = HealthPermission.getWritePermission(SpeedRecord::class) in granted
                val elevationGranted = HealthPermission.getWritePermission(ElevationGainedRecord::class) in granted
                val floorsGranted = HealthPermission.getWritePermission(FloorsClimbedRecord::class) in granted
                val device = Device(type = Device.TYPE_PHONE)
                // Workout windows per day, so the day's passive step bucket can be published
                // around them instead of over them. Sorted for a stable split.
                val stepWorkoutsByDay = workoutsByDay.mapValues { (_, list) ->
                    list.filter { it.countsSteps && it.steps > 0L && it.endTimeMs > it.startTimeMs }
                        .map { it.startTimeMs to it.endTimeMs }
                        .sortedBy { it.first }
                }

                for (session in workouts) {
                    val start = Instant.ofEpochMilli(session.startTimeMs)
                    val end = Instant.ofEpochMilli(session.endTimeMs)
                    if (session.endTimeMs <= session.startTimeMs) continue
                    val startOffset = start.atZone(zone).offset
                    val endOffset = end.atZone(zone).offset
                    val version = HealthSyncRevision.publishable(session.healthConnectVersion)
                    val points = workoutDao.getPoints(session.id)
                    val info = HealthSessionInfo(
                        startTimeMs = session.startTimeMs,
                        endTimeMs = session.endTimeMs,
                        activeDurationMs = session.activeDurationMs,
                        distanceM = session.distanceMeters,
                        steps = session.steps,
                        countsSteps = session.countsSteps,
                        usesGps = session.usesGps,
                        paused = session.autoPaused,
                        elevationGainM = session.elevationGainM,
                        elevationSource = ElevationSource.fromStorage(session.elevationSource),
                        floorsClimbed = session.floorsClimbed,
                    )
                    val splits = WorkoutAnalyzer.trim(
                        points = points.map {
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
                        },
                        trimStartMs = session.startTimeMs,
                        trimEndMs = session.endTimeMs,
                        splitMeters = if (settings.profile.unitSystem == UnitSystem.IMPERIAL) 1609.344 else 1_000.0,
                        elevationSource = ElevationSource.fromStorage(session.elevationSource),
                    )?.splits.orEmpty()
                    val payload = HealthWorkoutMapper.build(
                        session = info,
                        points = points.map {
                            HealthTrackPoint(
                                timestampMs = it.timestampMs,
                                latitude = it.latitude,
                                longitude = it.longitude,
                                altitudeM = it.smoothedAltitudeM ?: it.altitudeM,
                                accuracyM = it.accuracyM,
                                speedMps = it.speedMps,
                                cumulativeDistanceM = it.cumulativeDistanceM,
                                cumulativeSteps = it.cumulativeSteps,
                                activeElapsedMs = it.activeElapsedMs,
                                verticalAccuracyM = it.verticalAccuracyM,
                            )
                        },
                        splits = splits,
                        routeGranted = routeGranted,
                        stepsGranted = stepsGranted,
                        cadenceGranted = cadenceGranted,
                        speedGranted = speedGranted,
                    )

                    var route: ExerciseRoute? = null
                    if (payload.route.size >= 2) {
                        route = runCatching {
                            ExerciseRoute(
                                payload.route.map { location ->
                                    ExerciseRoute.Location(
                                        time = Instant.ofEpochMilli(location.timeMs),
                                        latitude = location.latitude,
                                        longitude = location.longitude,
                                        altitude = location.altitudeM?.let { Length.meters(it) },
                                        horizontalAccuracy = location.horizontalAccuracyM?.let { Length.meters(it) },
                                        verticalAccuracy = location.verticalAccuracyM?.let { Length.meters(it) },
                                    )
                                },
                            )
                        }.getOrNull()
                        if (route == null) routeErrors++
                    }

                    records += ExerciseSessionRecord(
                        startTime = start,
                        startZoneOffset = startOffset,
                        endTime = end,
                        endZoneOffset = endOffset,
                        exerciseType = HealthExerciseTypes.fromCatalog(
                            catalogRepository.byId(session.workoutId)?.healthConnectExerciseType ?: "OTHER_WORKOUT",
                        ),
                        // A title is always published: a session with a blank name is unnamed in
                        // every connected app, and Health Connect will not fall back to the
                        // exercise type on its own. Notes are published only when there is
                        // something to say, so an empty string does not create a blank note.
                        title = HealthSessionInfo.publishedTitle(session.workoutName),
                        notes = HealthSessionInfo.publishedNotes(session.notes),
                        // Segments are the active stretches only: a paused workout gets one per
                        // contiguous run of points, so the receiver can tell "paused" from
                        // "moving slowly".
                        segments = payload.segments.map {
                            ExerciseSegment(
                                startTime = Instant.ofEpochMilli(it.startTimeMs),
                                endTime = Instant.ofEpochMilli(it.endTimeMs),
                                segmentType = ExerciseSegment.EXERCISE_SEGMENT_TYPE_UNKNOWN,
                                repetitions = 0,
                            )
                        },
                        // Laps come from the same 1 km / 1 mi splits the detail screen shows.
                        laps = payload.laps.map {
                            ExerciseLap(
                                startTime = Instant.ofEpochMilli(it.startTimeMs),
                                endTime = Instant.ofEpochMilli(it.endTimeMs),
                                length = Length.meters(it.lengthM),
                            )
                        },
                        exerciseRoute = route,
                        metadata = Metadata.manualEntry(
                            clientRecordId = HealthRecordIds.workout(session.id),
                            clientRecordVersion = version,
                        ),
                    )
                    if (session.distanceMeters > 0.5) {
                        records += DistanceRecord(
                            startTime = start,
                            startZoneOffset = startOffset,
                            endTime = end,
                            endZoneOffset = endOffset,
                            distance = Length.meters(session.distanceMeters),
                            metadata = Metadata.manualEntry(
                                clientRecordId = HealthRecordIds.workoutDistance(session.id),
                                clientRecordVersion = version,
                            ),
                        )
                    }
                    if (session.activeCalories > 0.05) {
                        records += ActiveCaloriesBurnedRecord(
                            startTime = start,
                            startZoneOffset = startOffset,
                            endTime = end,
                            endZoneOffset = endOffset,
                            energy = Energy.kilocalories(session.activeCalories),
                            // Actively recorded, because this was a live session, not a
                            // post-hoc guess. The device tag lets Health Connect attribute it.
                            metadata = Metadata.activelyRecorded(
                                device = device,
                                clientRecordId = HealthRecordIds.workoutActiveCalories(session.id),
                                clientRecordVersion = version,
                            ),
                        )
                    }
                    if (session.totalCalories > 0.05) {
                        records += TotalCaloriesBurnedRecord(
                            startTime = start,
                            startZoneOffset = startOffset,
                            endTime = end,
                            endZoneOffset = endOffset,
                            energy = Energy.kilocalories(session.totalCalories),
                            metadata = Metadata.activelyRecorded(
                                device = device,
                                clientRecordId = HealthRecordIds.workoutTotalCalories(session.id),
                                clientRecordVersion = version,
                            ),
                        )
                    }
                    if (elevationGranted && payload.elevationGainM > 0.0) {
                        records += ElevationGainedRecord(
                            startTime = start,
                            startZoneOffset = startOffset,
                            endTime = end,
                            endZoneOffset = endOffset,
                            elevation = Length.meters(payload.elevationGainM),
                            metadata = Metadata.manualEntry(
                                clientRecordId = HealthRecordIds.workoutElevation(session.id),
                                clientRecordVersion = version,
                            ),
                        )
                    }
                    // Floors are barometer-only, on purpose. A GPS-only altitude series wanders
                    // enough on flat ground to invent staircases, and Health Connect folds floors
                    // into a daily total that people compare against their actual building — so a
                    // guess here is worse than nothing. The permission is also optional: users who
                    // connected before floor tracking existed simply do not get the record until
                    // they grant it, and nothing else about their sync changes.
                    if (floorsGranted) {
                        val floors = HealthWorkoutMapper.floorsClimbed(info)
                        if (floors >= HealthWorkoutMapper.MIN_FLOORS) {
                            records += FloorsClimbedRecord(
                                startTime = start,
                                startZoneOffset = startOffset,
                                endTime = end,
                                endZoneOffset = endOffset,
                                floors = floors,
                                metadata = Metadata.manualEntry(
                                    clientRecordId = HealthRecordIds.workoutFloors(session.id),
                                    clientRecordVersion = version,
                                ),
                            )
                        }
                    }
                    if (speedGranted && payload.speedSamples.isNotEmpty()) {
                        records += SpeedRecord(
                            startTime = start,
                            startZoneOffset = startOffset,
                            endTime = end,
                            endZoneOffset = endOffset,
                            samples = payload.speedSamples.map {
                                SpeedRecord.Sample(
                                    time = Instant.ofEpochMilli(it.timeMs),
                                    speed = Velocity.metersPerSecond(it.value),
                                )
                            },
                            metadata = Metadata.manualEntry(
                                clientRecordId = HealthRecordIds.workoutSpeed(session.id),
                                clientRecordVersion = version,
                            ),
                        )
                    }
                    if (cadenceGranted && payload.cadenceSamples.isNotEmpty()) {
                        records += StepsCadenceRecord(
                            startTime = start,
                            startZoneOffset = startOffset,
                            endTime = end,
                            endZoneOffset = endOffset,
                            samples = payload.cadenceSamples.map {
                                StepsCadenceRecord.Sample(
                                    time = Instant.ofEpochMilli(it.timeMs),
                                    rate = it.value,
                                )
                            },
                            metadata = Metadata.manualEntry(
                                clientRecordId = HealthRecordIds.workoutCadence(session.id),
                                clientRecordVersion = version,
                            ),
                        )
                    }
                    if (stepsGranted) {
                        payload.stepsWindows.forEach { window ->
                            if (window.count <= 0L) return@forEach
                            records += StepsRecord(
                                startTime = Instant.ofEpochMilli(window.startTimeMs),
                                startZoneOffset = Instant.ofEpochMilli(window.startTimeMs).atZone(zone).offset,
                                endTime = Instant.ofEpochMilli(window.endTimeMs),
                                endZoneOffset = Instant.ofEpochMilli(window.endTimeMs).atZone(zone).offset,
                                count = window.count,
                                metadata = Metadata.activelyRecorded(
                                    device = device,
                                    clientRecordId = HealthRecordIds.workoutSteps(session.id),
                                    clientRecordVersion = version,
                                ),
                            )
                        }
                    }
                }

                // The day's passive steps, published around every workout window so nothing is
                // counted twice: the workout owns its own window, and these records own the rest.
                for (epochDay in fromDay..today.toEpochDay()) {
                    val bucket = buckets[epochDay] ?: continue
                    if (bucket.steps <= 0L) continue
                    val windows = stepWorkoutsByDay[epochDay].orEmpty()
                    val date = LocalDate.ofEpochDay(epochDay)
                    val dayStart = date.atStartOfDay(zone).toInstant()
                    val dayEnd = if (date == today) now else date.plusDays(1).atStartOfDay(zone).toInstant()
                    val workoutStepTotal = workoutsByDay[epochDay].orEmpty()
                        .filter { it.countsSteps }
                        .sumOf { it.steps }
                    val ambientSteps = (bucket.steps - workoutStepTotal).coerceAtLeast(0L)
                    if (ambientSteps <= 0L) continue
                    val pieces = HealthWorkoutMapper.splitPassiveBucket(
                        bucketStartMs = dayStart.toEpochMilli(),
                        bucketEndMs = dayEnd.toEpochMilli(),
                        bucketSteps = ambientSteps,
                        workouts = windows,
                    )
                    pieces.forEachIndexed { index, piece ->
                        records += StepsRecord(
                            startTime = Instant.ofEpochMilli(piece.startTimeMs),
                            startZoneOffset = Instant.ofEpochMilli(piece.startTimeMs).atZone(zone).offset,
                            endTime = Instant.ofEpochMilli(piece.endTimeMs),
                            endZoneOffset = Instant.ofEpochMilli(piece.endTimeMs).atZone(zone).offset,
                            count = piece.count,
                            metadata = Metadata.manualEntry(
                                clientRecordId = HealthRecordIds.stepsWindow(epochDay, index),
                                clientRecordVersion = maxOf(piece.count, 1L),
                            ),
                        )
                    }
                }

                val hydration = hydrationDao.getAll().filter {
                    !HealthRecordIds.localOnly(it.id) && it.timestampMs > started - 90L * 86_400_000L
                }
                for (log in hydration) {
                    val instant = Instant.ofEpochMilli(log.timestampMs)
                    records += HydrationRecord(
                        startTime = instant,
                        startZoneOffset = instant.atZone(zone).offset,
                        endTime = instant,
                        endZoneOffset = instant.atZone(zone).offset,
                        volume = Volume.milliliters(log.volumeMl.toDouble()),
                        metadata = Metadata.manualEntry(
                            clientRecordId = HealthRecordIds.hydration(log.id),
                            clientRecordVersion = maxOf(log.healthConnectVersion, 1),
                        ),
                    )
                }

                // Defence in depth: imported weigh-ins already carry the hc_ prefix, and any
                // row with a recorded origin is by definition not ours to publish.
                val weights = weightDao.getAll().filter {
                    !HealthRecordIds.localOnly(it.id) &&
                        it.sourcePackage == null &&
                        it.timestampMs > started - 365L * 86_400_000L
                }
                for (log in weights) {
                    val instant = Instant.ofEpochMilli(log.timestampMs)
                    records += WeightRecord(
                        time = instant,
                        zoneOffset = instant.atZone(zone).offset,
                        weight = Mass.kilograms(log.weightKg),
                        metadata = Metadata.manualEntry(
                            clientRecordId = HealthRecordIds.weight(log.id),
                            clientRecordVersion = maxOf(log.healthConnectVersion, 1),
                        ),
                    )
                }
                if (settings.profile.heightCm > 0) {
                    val todayStart = today.atStartOfDay(zone).toInstant()
                    records += HeightRecord(
                        time = todayStart,
                        zoneOffset = zoneOffset,
                        height = Length.meters(settings.profile.heightCm / 100.0),
                        metadata = Metadata.manualEntry(
                            clientRecordId = HealthRecordIds.height(),
                            clientRecordVersion = (settings.profile.heightCm * 10).roundToLong().coerceAtLeast(1),
                        ),
                    )
                }

                if (settings.health.syncSleep) {
                    val sleeps = sleepDao.getAll().filter {
                        !HealthRecordIds.localOnly(it.id) && it.startTimeMs > started - 90L * 86_400_000L
                    }
                    for (log in sleeps) {
                        val start = Instant.ofEpochMilli(log.startTimeMs)
                        val end = Instant.ofEpochMilli(log.endTimeMs)
                        records += SleepSessionRecord(
                            startTime = start,
                            startZoneOffset = start.atZone(zone).offset,
                            endTime = end,
                            endZoneOffset = end.atZone(zone).offset,
                            title = "Sleep",
                            notes = log.note.ifBlank { null },
                            stages = emptyList(),
                            metadata = Metadata.manualEntry(
                                clientRecordId = HealthRecordIds.sleep(log.id),
                                clientRecordVersion = maxOf(log.healthConnectVersion, 1),
                            ),
                        )
                    }
                }

                // Chunk writes to keep binder transactions comfortably small.
                records.chunked(200).forEach { chunk ->
                    client.insertRecords(chunk)
                    pushed += chunk.size
                }

                val syncedAt = System.currentTimeMillis()
                workouts.forEach { workoutDao.updateSession(it.copy(healthConnectSyncedAt = syncedAt)) }
                buckets.keys.forEach { if (it in publishedDays) dailyStepDao.markSynced(it, syncedAt) }
                hydration.forEach { hydrationDao.upsert(it.copy(healthConnectSyncedAt = syncedAt)) }
                weights.forEach { weightDao.upsert(it.copy(healthConnectSyncedAt = syncedAt)) }
                if (settings.health.syncSleep) {
                    sleepDao.getAll().filter { !HealthRecordIds.localOnly(it.id) }.forEach {
                        sleepDao.upsert(it.copy(healthConnectSyncedAt = syncedAt))
                    }
                }

                if (twoWay) {
                    val canRead = readPermissions.all { it in granted } ||
                        (readPermissions - HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND).all { it in granted }
                    if (canRead) {
                        val pullStart = today.minusDays(13)
                        for (offset in 0..13) {
                            val date = pullStart.plusDays(offset.toLong())
                            if (offset > 0 && !isForeground) {
                                val bg = HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND in granted
                                if (!bg) break
                            }
                            val dayStart = date.atStartOfDay(zone).toInstant()
                            val dayEnd = if (date == today) now else date.plusDays(1).atStartOfDay(zone).toInstant()
                            val response = runCatching {
                                client.aggregate(
                                    AggregateRequest(
                                        metrics = setOf(
                                            StepsRecord.COUNT_TOTAL,
                                            DistanceRecord.DISTANCE_TOTAL,
                                            ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL,
                                        ),
                                        timeRangeFilter = TimeRangeFilter.between(dayStart, dayEnd),
                                    ),
                                )
                            }.getOrNull() ?: continue
                            val hcSteps = response[StepsRecord.COUNT_TOTAL] ?: 0L
                            val hcDistance = response[DistanceRecord.DISTANCE_TOTAL]?.inMeters ?: 0.0
                            val hcCalories = response[ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL]?.inKilocalories ?: 0.0
                            if (hcSteps <= 0 && hcDistance <= 0.0 && hcCalories <= 0.0) continue
                            val epoch = date.toEpochDay()
                            val existing = dailyStepDao.getByDay(epoch)
                            // Imported totals go into their own columns. Writing them into
                            // `steps` would republish another app's data as our own record on
                            // the next push and double count it everywhere.
                            val merged = (existing ?: DailyStepBucketEntity(epochDay = epoch)).copy(
                                importedSteps = hcSteps,
                                importedDistanceMeters = hcDistance,
                                importedCalories = hcCalories,
                                updatedAt = System.currentTimeMillis(),
                            )
                            if (existing == null ||
                                merged.importedSteps != existing.importedSteps ||
                                merged.importedDistanceMeters != existing.importedDistanceMeters ||
                                merged.importedCalories != existing.importedCalories
                            ) {
                                dailyStepDao.upsert(merged)
                                pulled++
                            }
                        }
                        pulled += pullSleepSessions(client, zone, zoneOffset, now)
                    }
                }

                val summary = "Pushed $pushed records, pulled $pulled aggregated days" +
                    if (routeErrors > 0) " ($routeErrors route(s) skipped)" else ""
                syncLogDao.insert(
                    SyncLogEntity(
                        timestampMs = System.currentTimeMillis(),
                        trigger = trigger,
                        mode = if (twoWay) "Two-way" else "Write-only",
                        recordsPushed = pushed,
                        recordsPulled = pulled,
                        success = true,
                        message = summary,
                    ),
                )
                prefs.recordSync(true, summary)
                HealthSyncResult(true, pushed, pulled, summary)
            }
        } catch (t: Throwable) {
            fail(trigger, settings, "Sync failed: ${t.message ?: t.javaClass.simpleName}", t.stackTraceToString(), started)
        }
    }

    private suspend fun pullSleepSessions(
        client: HealthConnectClient,
        zone: ZoneId,
        zoneOffset: ZoneOffset,
        now: Instant,
    ): Int {
        var count = 0
        val since = now.minusSeconds(90L * 86_400L)
        runCatching {
            client.readRecords(
                ReadRecordsRequest(
                    recordType = SleepSessionRecord::class,
                    timeRangeFilter = TimeRangeFilter.between(since, now),
                    ascendingOrder = true,
                ),
            )
        }.getOrNull()?.records?.forEach { record ->
            if (record.metadata.dataOrigin.packageName == context.packageName) return@forEach
            val id = "hc_sleep_${record.metadata.id}"
            val existing = sleepDao.getAll().find { it.id == id }
            if (existing == null) {
                sleepDao.upsert(
                    com.opentrack.health.data.local.entity.SleepLogEntity(
                        id = id,
                        startTimeMs = record.startTime.toEpochMilli(),
                        endTimeMs = record.endTime.toEpochMilli(),
                        note = "Imported from Health Connect",
                        autoDetected = true,
                        healthConnectSyncedAt = System.currentTimeMillis(),
                    ),
                )
                count++
            }
        }
        return count
    }

    /**
     * Pulls weigh-ins that other apps (typically smart scales) wrote into Health Connect.
     *
     * Deliberately independent of the write path and of [sync]: it needs only the WeightRecord
     * *read* permission, so a user who only wants their scale readings does not have to enable
     * the write switch. It never pushes anything back.
     *
     * Nothing written here is ever returned to Health Connect. Imported rows carry the `hc_`
     * id prefix, which [HealthRecordIds.localOnly] recognises, and the pusher skips them.
     */
    suspend fun pullExternalWeights(
        isForeground: Boolean = true,
        fullWindow: Boolean = false,
    ): ExternalWeightPullResult = weightPullMutex.withLock {
        val settings = prefs.current()
        if (!settings.health.syncWeightFromHealthConnect) {
            return@withLock ExternalWeightPullResult(
                success = false,
                imported = 0,
                profileUpdated = false,
                message = "Weight import from Health Connect is off",
            )
        }
        if (availability() != HealthAvailability.AVAILABLE) {
            return@withLock ExternalWeightPullResult(
                success = false,
                imported = 0,
                profileUpdated = false,
                message = "Health Connect is not available on this device",
            )
        }
        val client = clientOrNull() ?: return@withLock ExternalWeightPullResult(
            success = false,
            imported = 0,
            profileUpdated = false,
            message = "Health Connect client could not be created",
        )
        val granted = grantedPermissions()
        if (HealthPermission.getReadPermission(WeightRecord::class) !in granted) {
            return@withLock ExternalWeightPullResult(
                success = false,
                imported = 0,
                profileUpdated = false,
                message = "Weight read permission is not granted",
            )
        }
        // Only Android 15+ gates reads that happen while the app is not visible. On earlier
        // releases the permission is not grantable at all, so demanding it there would disable
        // a background pull that the OS would have allowed.
        val backgroundReadRequired = Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM
        val canReadInBackground =
            HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND in granted
        if (!isForeground && backgroundReadRequired && !canReadInBackground) {
            return@withLock ExternalWeightPullResult(
                success = false,
                imported = 0,
                profileUpdated = false,
                message = "Background Health Connect reads are not permitted",
            )
        }

        val now = Instant.now()
        val lastPullAt = prefs.lastWeightPullAt()
        // A first pull looks back the whole window. After that the window starts just before
        // the previous pull, so a scale that uploads late is still caught, while the read stays
        // small. Never look back further than the first-pull window.
        val floor = now.minus(Duration.ofDays(FIRST_PULL_DAYS))
        val from = when {
            fullWindow || lastPullAt <= 0L -> floor
            else -> maxOf(
                floor,
                Instant.ofEpochMilli(lastPullAt).minus(Duration.ofDays(INCREMENTAL_OVERLAP_DAYS)),
            )
        }
        val records = runCatching {
            client.readRecords(
                ReadRecordsRequest(
                    recordType = WeightRecord::class,
                    timeRangeFilter = TimeRangeFilter.between(from, now),
                    ascendingOrder = true,
                ),
            ).records
        }.getOrElse { throwable ->
            return@withLock ExternalWeightPullResult(
                success = false,
                imported = 0,
                profileUpdated = false,
                message = "Reading weight records failed: ${throwable.message ?: throwable.javaClass.simpleName}",
            )
        }

        val ownPackage = context.packageName
        val readings = records
            // Another app's record is the only kind we may adopt; our own would echo back.
            .filter { it.metadata.dataOrigin.packageName != ownPackage }
            .mapNotNull { record ->
                val origin = record.metadata.dataOrigin.packageName
                val recordId = record.metadata.id
                if (origin.isBlank() || recordId.isBlank()) return@mapNotNull null
                ExternalWeightReading(
                    sourcePackage = origin,
                    externalRecordId = recordId,
                    timestampMs = record.time.toEpochMilli(),
                    weightKg = record.weight.inKilograms,
                )
            }

        var inserted = 0
        var updated = 0
        for (reading in WeightImportPolicy.newestFirst(readings)) {
            if (!WeightImportPolicy.isPlausible(reading.weightKg)) continue
            val id = WeightImportPolicy.localIdFor(reading.sourcePackage, reading.externalRecordId)
            val existing = weightDao.findByExternal(reading.sourcePackage, reading.externalRecordId)
            val entity = WeightLogEntity(
                id = id,
                timestampMs = reading.timestampMs,
                weightKg = reading.weightKg,
                note = "Imported from ${appLabel(reading.sourcePackage)}",
                // Imported rows are already in Health Connect and must never be pushed back.
                healthConnectSyncedAt = System.currentTimeMillis(),
                healthConnectVersion = 0L,
                sourcePackage = reading.sourcePackage,
                externalRecordId = reading.externalRecordId,
            )
            if (existing == null) {
                weightDao.upsert(entity)
                inserted++
            } else if (existing.weightKg != entity.weightKg || existing.timestampMs != entity.timestampMs) {
                weightDao.upsert(entity)
                updated++
            }
        }

        val profileUpdated = adoptNewestWeightAsProfile(readings)

        prefs.recordWeightPull(now.toEpochMilli())
        val summary = buildString {
            append("Imported ")
            append(inserted)
            if (updated > 0) append(" and refreshed $updated")
            append(if (inserted == 1 && updated == 0) " weigh-in" else " weigh-ins")
            append(" from Health Connect")
            if (profileUpdated) append("; profile weight updated")
        }
        ExternalWeightPullResult(true, inserted + updated, profileUpdated, summary)
    }

    /** The writing app's display name, falling back to its package when it cannot be read. */
    private fun appLabel(packageName: String): String = runCatching {
        val info = context.packageManager.getApplicationInfo(packageName, 0)
        context.packageManager.getApplicationLabel(info).toString()
    }.getOrDefault(packageName)

    /**
     * Makes the newest external weigh-in the profile weight so BMR, active calories, BMI and the
     * 30 ml/kg hydration goal all follow the scale.
     *
     * Only ever moves forward in time, and never during onboarding, where the user is still
     * typing their own numbers.
     */
    private suspend fun adoptNewestWeightAsProfile(readings: List<ExternalWeightReading>): Boolean {
        val settings = prefs.current()
        if (!settings.onboardingComplete) return false
        val current = settings.profile
        val candidate = WeightImportPolicy.newestFirst(readings).firstOrNull { reading ->
            WeightImportPolicy.evaluate(
                reading = reading,
                ownPackageName = context.packageName,
                currentWeightUpdatedAtMs = current.weightUpdatedAtMs,
            ) is WeightAdoption.Adopt
        } ?: return false
        // Advance the stamp even when the weight is unchanged, so the same reading is not
        // re-evaluated on every resume.
        if (kotlin.math.abs(candidate.weightKg - current.weightKg) < 0.001) {
            prefs.updateProfile(current.copy(weightUpdatedAtMs = candidate.timestampMs))
            return false
        }
        prefs.updateProfile(
            current.copy(
                weightKg = candidate.weightKg,
                weightUpdatedAtMs = candidate.timestampMs,
            ),
        )
        return true
    }

    private suspend fun fail(
        trigger: String,
        settings: AppSettings,
        message: String,
        detail: String,
        startedAt: Long,
    ): HealthSyncResult {
        syncLogDao.insert(
            SyncLogEntity(
                timestampMs = System.currentTimeMillis(),
                trigger = trigger,
                mode = if (settings.health.twoWaySync) "Two-way" else "Write-only",
                success = false,
                message = message,
                errorDetail = detail,
            ),
        )
        prefs.recordSync(false, message)
        return HealthSyncResult(false, 0, 0, message, detail, startedAt)
    }
}
