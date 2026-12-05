package com.opentrack.health.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

@Serializable
@Entity(
    tableName = "workout_sessions",
    indices = [Index("startTimeMs"), Index("workoutId")],
)
data class WorkoutSessionEntity(
    @PrimaryKey val id: String,
    val workoutId: String,
    val workoutName: String,
    val category: String,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val activeDurationMs: Long,
    val distanceMeters: Double = 0.0,
    val steps: Long = 0L,
    val activeCalories: Double = 0.0,
    val totalCalories: Double = 0.0,
    val elevationGainM: Double = 0.0,
    val avgSpeedMps: Double = 0.0,
    val maxSpeedMps: Double = 0.0,
    val avgPaceSecPerKm: Double = 0.0,
    val startLatitude: Double? = null,
    val startLongitude: Double? = null,
    val endLatitude: Double? = null,
    val endLongitude: Double? = null,
    val gpsEnabled: Boolean = false,
    val autoDetected: Boolean = false,
    val autoPaused: Boolean = false,
    val notes: String = "",
    val reliabilityTier: String = "LOW",
    val metValue: Double = 3.0,
    val countsSteps: Boolean = true,
    val usesGps: Boolean = true,
    /**
     * Which sensor produced [elevationGainM]: `BAROMETER` or `GPS`.
     *
     * Persisted, not derived, because it is not recoverable from the stored track: a barometric
     * session still carries GPS altitude columns, and the only place the decision is known is
     * where the samples were fused. Floor counting depends on it — floors are never written from
     * GPS-only altitude, which is what would otherwise publish stair counts that never happened.
     */
    val elevationSource: String = "GPS",
    /**
     * Floors climbed, valid only when [elevationSource] is `BAROMETER`.
     *
     * Stored rather than recomputed so a trimmed workout keeps the number the barometer actually
     * produced, and so Health Connect does not have to re-derive it from a track that no longer
     * holds the pressure samples.
     */
    val floorsClimbed: Double = 0.0,
    val trimmed: Boolean = false,
    val originalStartTimeMs: Long? = null,
    val originalEndTimeMs: Long? = null,
    val healthConnectSyncedAt: Long? = null,
    val healthConnectVersion: Long = 0L,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Serializable
@Entity(
    tableName = "workout_track_points",
    indices = [Index(value = ["sessionId", "timestampMs"])],
)
data class WorkoutTrackPointEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val sessionId: String,
    val timestampMs: Long,
    val latitude: Double,
    val longitude: Double,
    val altitudeM: Double? = null,
    val smoothedAltitudeM: Double? = null,
    val accuracyM: Double = 0.0,
    /**
     * Reported vertical accuracy at capture, or 0 when the platform did not supply one.
     *
     * Stored so re-analysing a finished workout applies the same trust gate the live recording
     * did. Without it, the detail screen and the Health Connect push would silently accept an
     * altitude the recording already knew was guesswork.
     */
    val verticalAccuracyM: Double = 0.0,
    val speedMps: Double = 0.0,
    val bearingDegrees: Float = 0f,
    val satellitesUsed: Int = 0,
    val satellitesVisible: Int = 0,
    val segmentDistanceM: Double = 0.0,
    val cumulativeDistanceM: Double = 0.0,
    val cumulativeSteps: Long = 0L,
    val activeElapsedMs: Long = 0L,
    val source: String = "GPS",
)

/**
 * One day of passive activity. Locally measured values and values pulled from Health Connect
 * are stored in separate columns on purpose: if an imported ecosystem total were written into
 * [steps], the next sync would push another app's steps back to Health Connect as our own
 * record and every downstream reader would count them twice.
 */
@Serializable
@Entity(tableName = "daily_step_buckets")
data class DailyStepBucketEntity(
    @PrimaryKey val epochDay: Long,
    /** Steps measured on this device. This is the only value that is ever written to Health Connect. */
    val steps: Long = 0L,
    val distanceMeters: Double = 0.0,
    val activeCalories: Double = 0.0,
    val activeMinutes: Int = 0,
    /** Totals reported by other apps, read-only. Used for display, never re-published. */
    val importedSteps: Long = 0L,
    val importedDistanceMeters: Double = 0.0,
    val importedCalories: Double = 0.0,
    val updatedAt: Long = System.currentTimeMillis(),
    val healthConnectSyncedAt: Long? = null,
) {
    /** What the user should see: their own measurement, unless the ecosystem knows about more. */
    val displaySteps: Long get() = maxOf(steps, importedSteps)
    val displayDistanceMeters: Double get() = maxOf(distanceMeters, importedDistanceMeters)
    val displayCalories: Double get() = maxOf(activeCalories, importedCalories)
}
