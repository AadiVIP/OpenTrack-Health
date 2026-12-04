package com.opentrack.health.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

@Serializable
@Entity(tableName = "hydration_logs", indices = [Index("timestampMs")])
data class HydrationLogEntity(
    @PrimaryKey val id: String,
    val timestampMs: Long,
    val volumeMl: Int,
    val note: String = "",
    val healthConnectSyncedAt: Long? = null,
    val healthConnectVersion: Long = 0L,
)

@Serializable
@Entity(
    tableName = "weight_logs",
    indices = [
        Index("timestampMs"),
        // A weigh-in pulled from Health Connect is identified by the writing app plus that
        // app's record id. Unique so a repeated pull updates the row instead of duplicating it.
        Index(value = ["sourcePackage", "externalRecordId"], unique = true),
    ],
)
data class WeightLogEntity(
    @PrimaryKey val id: String,
    val timestampMs: Long,
    val weightKg: Double,
    val note: String = "",
    val healthConnectSyncedAt: Long? = null,
    val healthConnectVersion: Long = 0L,
    /** Null for entries the user typed; the writing app's package for imported weigh-ins. */
    val sourcePackage: String? = null,
    /** The other app's record id. Null for entries the user typed. */
    val externalRecordId: String? = null,
)

@Serializable
@Entity(tableName = "sleep_logs", indices = [Index("startTimeMs")])
data class SleepLogEntity(
    @PrimaryKey val id: String,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val note: String = "",
    val autoDetected: Boolean = false,
    val healthConnectSyncedAt: Long? = null,
    val healthConnectVersion: Long = 0L,
)

@Serializable
@Entity(tableName = "sync_logs", indices = [Index("timestampMs")])
data class SyncLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val timestampMs: Long,
    val trigger: String,
    val mode: String,
    val recordsPushed: Int = 0,
    val recordsPulled: Int = 0,
    val success: Boolean = true,
    val message: String = "",
    val errorDetail: String = "",
)

@Serializable
@Entity(tableName = "sensor_baselines")
data class SensorBaselineEntity(
    @PrimaryKey val key: String,
    val value: Long,
    val bootCount: Int = 0,
    val updatedAt: Long = System.currentTimeMillis(),
)
