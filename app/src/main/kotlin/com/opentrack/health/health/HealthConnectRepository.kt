package com.opentrack.health.health

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.ExerciseRoute
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeightRecord
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.WeightRecord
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
import com.opentrack.health.domain.engine.CalorieAndStrideCalculator
import com.opentrack.health.domain.model.AppSettings
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToLong

enum class HealthAvailability { AVAILABLE, UPDATE_REQUIRED, NOT_SUPPORTED }
data class HealthPermissionState(val available: Boolean, val granted: Boolean, val missing: Set<String>)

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

    private fun clientOrNull(): HealthConnectClient? = runCatching {
        if (HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE) {
            HealthConnectClient.getOrCreate(context)
        } else null
    }.getOrNull()

    fun availability(): HealthAvailability {
        val status = runCatching { HealthConnectClient.getSdkStatus(context) }
            .getOrDefault(HealthConnectClient.SDK_UNAVAILABLE)
        return when (status) {
            HealthConnectClient.SDK_AVAILABLE -> HealthAvailability.AVAILABLE
            HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> HealthAvailability.UPDATE_REQUIRED
            else -> HealthAvailability.NOT_SUPPORTED
        }
    }

    fun permissionContract() = PermissionController.createRequestPermissionResultContract()

    val writePermissions: Set<String> = setOf(
        HealthPermission.getWritePermission(StepsRecord::class),
        HealthPermission.getWritePermission(DistanceRecord::class),
        HealthPermission.getWritePermission(ActiveCaloriesBurnedRecord::class),
        HealthPermission.getWritePermission(TotalCaloriesBurnedRecord::class),
        HealthPermission.getWritePermission(ExerciseSessionRecord::class),
        HealthPermission.getWritePermission(ElevationGainedRecord::class),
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
     * Route permission is optional: a user may refuse it and still expect their workouts to
     * sync. Requiring it would fail the entire sync for a cosmetic extra.
     */
    val requiredWritePermissions: Set<String> get() = writePermissions - HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE

    val allPermissions: Set<String> get() = writePermissions + readPermissions

    suspend fun permissionState(twoWay: Boolean = true): HealthPermissionState {
        if (availability() != HealthAvailability.AVAILABLE) {
            return HealthPermissionState(false, false, allPermissions)
        }
        val client = clientOrNull() ?: return HealthPermissionState(false, false, allPermissions)
        val granted = runCatching { client.permissionController.getGrantedPermissions() }.getOrDefault(emptySet())
        val needed = if (twoWay) allPermissions else requiredWritePermissions
        val missing = needed - granted
        return HealthPermissionState(true, missing.isEmpty(), missing)
    }

    suspend fun grantedPermissions(): Set<String> {
        val client = clientOrNull() ?: return emptySet()
        return runCatching { client.permissionController.getGrantedPermissions() }.getOrDefault(emptySet())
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

                    if (bucket.steps > 0) {
                        records += StepsRecord(
                            startTime = dayStart,
                            startZoneOffset = zoneOffset,
                            endTime = dayEnd,
                            endZoneOffset = zoneOffset,
                            count = bucket.steps,
                            metadata = Metadata.manualEntry(
                                clientRecordId = HealthRecordIds.steps(epochDay),
                                clientRecordVersion = dayVersion,
                            ),
                        )
                    }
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

                val routeGranted = HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE in granted &&
                    settings.health.syncExerciseRoutes
                for (session in workouts) {
                    val start = Instant.ofEpochMilli(session.startTimeMs)
                    val end = Instant.ofEpochMilli(session.endTimeMs)
                    val startOffset = start.atZone(zone).offset
                    val endOffset = end.atZone(zone).offset
                    val version = maxOf(session.healthConnectVersion, 1L)
                    var route: ExerciseRoute? = null
                    if (routeGranted && session.usesGps) {
                        val points = workoutDao.getPoints(session.id)
                            .filter { it.timestampMs in session.startTimeMs..session.endTimeMs }
                        if (points.size >= 2) {
                            route = runCatching {
                                ExerciseRoute(
                                    points.map { p ->
                                        ExerciseRoute.Location(
                                            time = Instant.ofEpochMilli(p.timestampMs),
                                            latitude = p.latitude,
                                            longitude = p.longitude,
                                            altitude = p.altitudeM?.let { Length.meters(it) },
                                            horizontalAccuracy = Length.meters(p.accuracyM.toDouble()),
                                            verticalAccuracy = null,
                                        )
                                    },
                                )
                            }.getOrNull()
                            if (route == null) routeErrors++
                        }
                    }
                    records += ExerciseSessionRecord(
                        startTime = start,
                        startZoneOffset = startOffset,
                        endTime = end,
                        endZoneOffset = endOffset,
                        exerciseType = HealthExerciseTypes.fromCatalog(
                            catalogRepository.byId(session.workoutId)?.healthConnectExerciseType ?: "OTHER_WORKOUT",
                        ),
                        title = session.workoutName,
                        notes = session.notes.ifBlank { null },
                        segments = emptyList(),
                        laps = emptyList(),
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
                            metadata = Metadata.manualEntry(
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
                            metadata = Metadata.manualEntry(
                                clientRecordId = HealthRecordIds.workoutTotalCalories(session.id),
                                clientRecordVersion = version,
                            ),
                        )
                    }
                    if (session.elevationGainM > 0.5) {
                        records += ElevationGainedRecord(
                            startTime = start,
                            startZoneOffset = startOffset,
                            endTime = end,
                            endZoneOffset = endOffset,
                            elevation = Length.meters(session.elevationGainM),
                            metadata = Metadata.manualEntry(
                                clientRecordId = HealthRecordIds.workoutElevation(session.id),
                                clientRecordVersion = version,
                            ),
                        )
                    }
                    if (session.avgSpeedMps > 0.05) {
                        records += SpeedRecord(
                            startTime = start,
                            startZoneOffset = startOffset,
                            endTime = end,
                            endZoneOffset = endOffset,
                            samples = listOf(
                                SpeedRecord.Sample(
                                    time = end,
                                    speed = Velocity.metersPerSecond(session.avgSpeedMps),
                                ),
                            ),
                            metadata = Metadata.manualEntry(
                                clientRecordId = HealthRecordIds.workoutSpeed(session.id),
                                clientRecordVersion = version,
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

                val weights = weightDao.getAll().filter {
                    !HealthRecordIds.localOnly(it.id) && it.timestampMs > started - 365L * 86_400_000L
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
                        pulled += pullWeightAndSleep(client, zone, zoneOffset, now)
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

    private suspend fun pullWeightAndSleep(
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
                    recordType = WeightRecord::class,
                    timeRangeFilter = TimeRangeFilter.between(since, now),
                    ascendingOrder = true,
                ),
            )
        }.getOrNull()?.records?.forEach { record ->
            if (record.metadata.dataOrigin.packageName == context.packageName) return@forEach
            val id = "hc_weight_${record.metadata.id}"
            val instant = record.time
            val timeMs = instant.toEpochMilli()
            val existing = weightDao.getAll().find { it.id == id }
            if (existing == null) {
                weightDao.upsert(
                    com.opentrack.health.data.local.entity.WeightLogEntity(
                        id = id,
                        timestampMs = timeMs,
                        weightKg = record.weight.inKilograms,
                        note = "Imported from Health Connect",
                        healthConnectSyncedAt = System.currentTimeMillis(),
                    ),
                )
                count++
            }
        }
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
