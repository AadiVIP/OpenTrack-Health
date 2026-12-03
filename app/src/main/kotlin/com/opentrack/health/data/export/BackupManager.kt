package com.opentrack.health.data.export

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.room.withTransaction
import com.opentrack.health.BuildConfig
import com.opentrack.health.data.local.AppDatabase
import com.opentrack.health.data.local.dao.DailyStepDao
import com.opentrack.health.data.local.dao.HydrationDao
import com.opentrack.health.data.local.dao.SleepDao
import com.opentrack.health.data.local.dao.SyncLogDao
import com.opentrack.health.data.local.dao.WeightDao
import com.opentrack.health.data.local.dao.WorkoutDao
import com.opentrack.health.data.local.entity.DailyStepBucketEntity
import com.opentrack.health.data.local.entity.HydrationLogEntity
import com.opentrack.health.data.local.entity.SleepLogEntity
import com.opentrack.health.data.local.entity.SyncLogEntity
import com.opentrack.health.data.local.entity.WeightLogEntity
import com.opentrack.health.data.local.entity.WorkoutSessionEntity
import com.opentrack.health.data.local.entity.WorkoutTrackPointEntity
import com.opentrack.health.data.prefs.UserPreferencesRepository
import com.opentrack.health.data.repository.WorkoutRepository
import com.opentrack.health.domain.model.AppSettings
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import java.time.Instant
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class BackupPayload(
    val version: Int = 1,
    val exportedAtMs: Long = System.currentTimeMillis(),
    val app: String = "OpenTrack Health",
    val settings: AppSettings = AppSettings(),
    val workouts: List<WorkoutSessionEntity> = emptyList(),
    val trackPoints: List<WorkoutTrackPointEntity> = emptyList(),
    val dailySteps: List<DailyStepBucketEntity> = emptyList(),
    val hydration: List<HydrationLogEntity> = emptyList(),
    val weights: List<WeightLogEntity> = emptyList(),
    val sleep: List<SleepLogEntity> = emptyList(),
    val syncLogs: List<SyncLogEntity> = emptyList(),
)

data class RestoreSummary(
    val workouts: Int,
    val trackPoints: Int,
    val dailySteps: Int,
    val hydration: Int,
    val weights: Int,
    val sleep: Int,
)

@Singleton
class BackupManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: AppDatabase,
    private val workoutRepository: WorkoutRepository,
    private val workoutDao: WorkoutDao,
    private val dailyStepDao: DailyStepDao,
    private val hydrationDao: HydrationDao,
    private val weightDao: WeightDao,
    private val sleepDao: SleepDao,
    private val syncLogDao: SyncLogDao,
    private val prefs: UserPreferencesRepository,
) {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    suspend fun exportGpx(uri: Uri, workoutId: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val detail = workoutRepository.getDetail(workoutId)
                ?: error("Workout not found")
            val points = workoutRepository.getPoints(workoutId)
            val gpx = GpxExporter.create(detail.session, points)
            context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(gpx) }
                ?: error("Could not open destination")
            GpxExporter.fileName(detail.session)
        }
    }

    suspend fun shareGpx(workoutId: String): Result<Uri> = withContext(Dispatchers.IO) {
        runCatching {
            val detail = workoutRepository.getDetail(workoutId) ?: error("Workout not found")
            val points = workoutRepository.getPoints(workoutId)
            val dir = File(context.cacheDir, "gpx").apply { mkdirs() }
            val file = File(dir, GpxExporter.fileName(detail.session))
            file.writeText(GpxExporter.create(detail.session, points))
            FileProvider.getUriForFile(context, "${BuildConfig.APPLICATION_ID}.files", file)
        }
    }

    suspend fun buildBackup(): BackupPayload = withContext(Dispatchers.IO) {
        BackupPayload(
            settings = prefs.current(),
            workouts = workoutDao.getAll(),
            trackPoints = db.query("SELECT * FROM workout_track_points ORDER BY sessionId, timestampMs", null)
                .use { cursor ->
                    val points = mutableListOf<WorkoutTrackPointEntity>()
                    while (cursor.moveToNext()) {
                        points += WorkoutTrackPointEntity(
                            id = cursor.getLong(cursor.getColumnIndexOrThrow("id")),
                            sessionId = cursor.getString(cursor.getColumnIndexOrThrow("sessionId")),
                            timestampMs = cursor.getLong(cursor.getColumnIndexOrThrow("timestampMs")),
                            latitude = cursor.getDouble(cursor.getColumnIndexOrThrow("latitude")),
                            longitude = cursor.getDouble(cursor.getColumnIndexOrThrow("longitude")),
                            altitudeM = cursor.getColumnIndexOrThrow("altitudeM").let { if (cursor.isNull(it)) null else cursor.getDouble(it) },
                            smoothedAltitudeM = cursor.getColumnIndexOrThrow("smoothedAltitudeM").let { if (cursor.isNull(it)) null else cursor.getDouble(it) },
                            accuracyM = cursor.getDouble(cursor.getColumnIndexOrThrow("accuracyM")),
                            speedMps = cursor.getDouble(cursor.getColumnIndexOrThrow("speedMps")),
                            bearingDegrees = cursor.getFloat(cursor.getColumnIndexOrThrow("bearingDegrees")),
                            satellitesUsed = cursor.getInt(cursor.getColumnIndexOrThrow("satellitesUsed")),
                            satellitesVisible = cursor.getInt(cursor.getColumnIndexOrThrow("satellitesVisible")),
                            segmentDistanceM = cursor.getDouble(cursor.getColumnIndexOrThrow("segmentDistanceM")),
                            cumulativeDistanceM = cursor.getDouble(cursor.getColumnIndexOrThrow("cumulativeDistanceM")),
                            cumulativeSteps = cursor.getLong(cursor.getColumnIndexOrThrow("cumulativeSteps")),
                            activeElapsedMs = cursor.getLong(cursor.getColumnIndexOrThrow("activeElapsedMs")),
                            source = cursor.getString(cursor.getColumnIndexOrThrow("source")),
                        )
                    }
                    points
                },
            dailySteps = dailyStepDao.getAll(),
            hydration = hydrationDao.getAll(),
            weights = weightDao.getAll(),
            sleep = sleepDao.getAll(),
            syncLogs = syncLogDao.getRecent(500),
        )
    }

    suspend fun exportJson(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = buildBackup()
            val out = context.contentResolver.openOutputStream(uri) ?: error("Could not open destination")
            out.bufferedWriter().use { it.write(json.encodeToString(payload)) }
            "opentrack-backup-${LocalDateStamp.now()}.json"
        }
    }

    suspend fun exportCsvZip(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = buildBackup()
            val raw = context.contentResolver.openOutputStream(uri) ?: error("Could not open destination")
            ZipOutputStream(raw.buffered()).use { zip ->
                fun entry(name: String, block: (java.io.Writer) -> Unit) {
                    zip.putNextEntry(ZipEntry(name))
                    val writer = zip.writer(Charsets.UTF_8)
                    block(writer)
                    writer.flush()
                    zip.closeEntry()
                }
                entry("workouts.csv") { writer -> writeWorkoutsCsv(writer, payload.workouts) }
                entry("daily_steps.csv") { writer -> writeDailyCsv(writer, payload.dailySteps) }
                entry("hydration.csv") { writer ->
                    writer.write("id,timestamp_iso,volume_ml,note\n")
                    payload.hydration.forEach {
                        writer.write("${csv(it.id)},${iso(it.timestampMs)},${it.volumeMl},${csv(it.note)}\n")
                    }
                }
                entry("weight.csv") { writer ->
                    writer.write("id,timestamp_iso,weight_kg,note\n")
                    payload.weights.forEach {
                        writer.write("${csv(it.id)},${iso(it.timestampMs)},${it.weightKg},${csv(it.note)}\n")
                    }
                }
                entry("sleep.csv") { writer ->
                    writer.write("id,start_iso,end_iso,hours,auto_detected,note\n")
                    payload.sleep.forEach {
                        val hours = (it.endTimeMs - it.startTimeMs) / 3_600_000.0
                        writer.write("${csv(it.id)},${iso(it.startTimeMs)},${iso(it.endTimeMs)},$hours,${it.autoDetected},${csv(it.note)}\n")
                    }
                }
                entry("README.txt") { writer ->
                    writer.write(
                        "OpenTrack Health offline export\n" +
                            "backup.json in this archive is a complete restorable backup.\n" +
                            "The CSV files are for spreadsheets and analysis.\n",
                    )
                }
                zip.putNextEntry(ZipEntry("backup.json"))
                zip.write(json.encodeToString(payload).toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            "opentrack-backup-${LocalDateStamp.now()}.zip"
        }
    }

    suspend fun exportSqlite(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            db.query("PRAGMA wal_checkpoint(TRUNCATE)", null).use { cursor -> while (cursor.moveToNext()) Unit }
            val source = context.getDatabasePath(AppDatabase.NAME)
            if (!source.exists()) error("Database file not found")
            context.contentResolver.openOutputStream(uri)?.use { output ->
                source.inputStream().use { input -> input.copyTo(output) }
            } ?: error("Could not open destination")
            "opentrack-raw-${LocalDateStamp.now()}.sqlite"
        }
    }

    suspend fun restore(uri: Uri): Result<RestoreSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("Could not open backup")
            val backupJson = if (bytes.size > 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
                extractBackupFromZip(bytes.inputStream()) ?: error("backup.json not found in archive")
            } else {
                bytes.toString(Charsets.UTF_8)
            }
            val payload = json.decodeFromString<BackupPayload>(backupJson)
            BackupValidation.validate(payload)
            db.withTransaction {
                workoutDao.clearPoints()
                workoutDao.clearSessions()
                workoutDao.insertSessions(payload.workouts)
                payload.trackPoints.chunked(500).forEach { workoutDao.insertPoints(it) }
                dailyStepDao.clear()
                dailyStepDao.upsertAll(payload.dailySteps)
                hydrationDao.clear()
                hydrationDao.upsertAll(payload.hydration)
                weightDao.clear()
                weightDao.upsertAll(payload.weights)
                sleepDao.clear()
                sleepDao.upsertAll(payload.sleep)
                syncLogDao.clear()
                syncLogDao.insertAll(payload.syncLogs)
            }
            // Restoring data must not trap the user back in onboarding, and must not let a
            // backup from another device overwrite the identity fields of this one.
            prefs.update { current ->
                payload.settings.copy(
                    onboardingComplete = true,
                    favoriteWorkoutIds = payload.settings.favoriteWorkoutIds,
                    recentWorkoutIds = current.recentWorkoutIds,
                    // Health Connect egress is a privacy switch belonging to this device, not to
                    // whichever device wrote the backup. A restore must never silently start
                    // uploading the user's data.
                    health = payload.settings.health.copy(writeEnabled = current.health.writeEnabled),
                )
            }
            RestoreSummary(
                workouts = payload.workouts.size,
                trackPoints = payload.trackPoints.size,
                dailySteps = payload.dailySteps.size,
                hydration = payload.hydration.size,
                weights = payload.weights.size,
                sleep = payload.sleep.size,
            )
        }
    }

    private fun extractBackupFromZip(input: InputStream): String? {
        ZipInputStream(input.buffered()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (entry.name == "backup.json") {
                    return zip.readBytes().toString(Charsets.UTF_8)
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        return null
    }

    private fun writeWorkoutsCsv(writer: java.io.Writer, workouts: List<WorkoutSessionEntity>) {
        writer.write(
            "id,type,category,start_iso,end_iso,active_seconds,distance_m,steps,active_calories,total_calories," +
                "elevation_m,avg_speed_mps,avg_pace_sec_km,auto_detected,notes\n",
        )
        workouts.sortedBy { it.startTimeMs }.forEach {
            writer.write(
                listOf(
                    csv(it.id), csv(it.workoutName), csv(it.category), iso(it.startTimeMs), iso(it.endTimeMs),
                    (it.activeDurationMs / 1000).toString(), it.distanceMeters.toString(), it.steps.toString(),
                    it.activeCalories.toString(), it.totalCalories.toString(), it.elevationGainM.toString(),
                    it.avgSpeedMps.toString(), it.avgPaceSecPerKm.toString(), it.autoDetected.toString(), csv(it.notes),
                ).joinToString(",") + "\n",
            )
        }
    }

    private fun writeDailyCsv(writer: java.io.Writer, days: List<DailyStepBucketEntity>) {
        writer.write("epoch_day,date,steps,distance_m,active_calories,active_minutes\n")
        days.sortedBy { it.epochDay }.forEach {
            writer.write(
                "${it.epochDay},${java.time.LocalDate.ofEpochDay(it.epochDay)},${it.steps}," +
                    "${it.distanceMeters},${it.activeCalories},${it.activeMinutes}\n",
            )
        }
    }

    private fun iso(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toOffsetDateTime().toString()
    private fun csv(value: String): String = "\"" + value.replace("\"", "\"\"") + "\""
}

object LocalDateStamp {
    fun now(): String = java.time.LocalDate.now().toString()
}

/**
 * Structural validation for a decoded backup. Extracted so it can be unit-tested without a
 * Context, a ContentResolver or a Room database, and so a malformed or hand-edited archive is
 * rejected *before* the destructive transaction clears the user's real data.
 */
object BackupValidation {
    const val MAX_VERSION = 1
    const val APP_TAG = "OpenTrack Health"

    fun validate(payload: BackupPayload) {
        require(payload.version in 1..MAX_VERSION) { "Unsupported backup version ${payload.version}" }
        require(payload.app == APP_TAG) { "Not an OpenTrack Health backup" }

        val sessionIds = payload.workouts.mapTo(HashSet()) { it.id }
        require(sessionIds.size == payload.workouts.size) { "Backup contains duplicate workout ids" }

        val blankSession = payload.workouts.firstOrNull { it.id.isBlank() }
        require(blankSession == null) { "Backup contains a workout with a blank id" }

        val backwards = payload.workouts.firstOrNull { it.endTimeMs <= it.startTimeMs }
        require(backwards == null) {
            "Backup workout ${backwards?.id} ends before it starts"
        }

        val orphanPoints = payload.trackPoints.count { it.sessionId !in sessionIds }
        require(orphanPoints == 0) {
            "Backup contains $orphanPoints track points with no matching workout"
        }

        val duplicateDays = payload.dailySteps.groupBy { it.epochDay }.filterValues { it.size > 1 }
        require(duplicateDays.isEmpty()) {
            "Backup contains duplicate daily step rows for ${duplicateDays.keys.take(5)}"
        }

        val badHydration = payload.hydration.firstOrNull { it.volumeMl !in 1..5_000 }
        require(badHydration == null) {
            "Backup hydration log ${badHydration?.id} has an impossible volume of ${badHydration?.volumeMl} ml"
        }

        val badWeight = payload.weights.firstOrNull { !it.weightKg.isFinite() || it.weightKg !in 25.0..350.0 }
        require(badWeight == null) {
            "Backup weight log ${badWeight?.id} has an impossible weight of ${badWeight?.weightKg} kg"
        }

        val badSleep = payload.sleep.firstOrNull { it.endTimeMs <= it.startTimeMs }
        require(badSleep == null) { "Backup sleep log ${badSleep?.id} ends before it starts" }

        val duplicateHydration = payload.hydration.groupBy { it.id }.filterValues { it.size > 1 }
        require(duplicateHydration.isEmpty()) {
            "Backup contains duplicate hydration ids for ${duplicateHydration.keys.take(5)}"
        }
        val duplicateWeights = payload.weights.groupBy { it.id }.filterValues { it.size > 1 }
        require(duplicateWeights.isEmpty()) {
            "Backup contains duplicate weight ids for ${duplicateWeights.keys.take(5)}"
        }
        val duplicateSleep = payload.sleep.groupBy { it.id }.filterValues { it.size > 1 }
        require(duplicateSleep.isEmpty()) {
            "Backup contains duplicate sleep ids for ${duplicateSleep.keys.take(5)}"
        }
    }
}
