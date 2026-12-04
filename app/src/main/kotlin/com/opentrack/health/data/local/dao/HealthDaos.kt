package com.opentrack.health.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.opentrack.health.data.local.entity.DailyStepBucketEntity
import com.opentrack.health.data.local.entity.HydrationLogEntity
import com.opentrack.health.data.local.entity.SensorBaselineEntity
import com.opentrack.health.data.local.entity.SleepLogEntity
import com.opentrack.health.data.local.entity.SyncLogEntity
import com.opentrack.health.data.local.entity.WeightLogEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface DailyStepDao {
    @Query("SELECT * FROM daily_step_buckets WHERE epochDay BETWEEN :fromDay AND :toDay ORDER BY epochDay ASC")
    fun observeRange(fromDay: Long, toDay: Long): Flow<List<DailyStepBucketEntity>>

    @Query("SELECT * FROM daily_step_buckets WHERE epochDay BETWEEN :fromDay AND :toDay ORDER BY epochDay ASC")
    suspend fun getRange(fromDay: Long, toDay: Long): List<DailyStepBucketEntity>

    @Query("SELECT * FROM daily_step_buckets WHERE epochDay = :epochDay")
    suspend fun getByDay(epochDay: Long): DailyStepBucketEntity?

    @Query("SELECT * FROM daily_step_buckets WHERE epochDay = :epochDay")
    fun observeByDay(epochDay: Long): Flow<DailyStepBucketEntity?>

    @Query("SELECT * FROM daily_step_buckets ORDER BY epochDay ASC")
    suspend fun getAll(): List<DailyStepBucketEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(bucket: DailyStepBucketEntity)

    @Query("UPDATE daily_step_buckets SET healthConnectSyncedAt = :syncedAt WHERE epochDay = :epochDay")
    suspend fun markSynced(epochDay: Long, syncedAt: Long)

    @Query("DELETE FROM daily_step_buckets")
    suspend fun clear()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(buckets: List<DailyStepBucketEntity>)
}

@Dao
interface HydrationDao {
    @Query("SELECT * FROM hydration_logs ORDER BY timestampMs DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<HydrationLogEntity>>

    @Query("SELECT * FROM hydration_logs WHERE timestampMs >= :fromMs AND timestampMs < :toMs ORDER BY timestampMs DESC")
    fun observeRange(fromMs: Long, toMs: Long): Flow<List<HydrationLogEntity>>

    @Query("SELECT COALESCE(SUM(volumeMl), 0) FROM hydration_logs WHERE timestampMs >= :fromMs AND timestampMs < :toMs")
    fun observeTotal(fromMs: Long, toMs: Long): Flow<Int>

    @Query("SELECT * FROM hydration_logs ORDER BY timestampMs ASC")
    suspend fun getAll(): List<HydrationLogEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(log: HydrationLogEntity)

    @Query("DELETE FROM hydration_logs WHERE id = :id")
    suspend fun delete(id: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(logs: List<HydrationLogEntity>)

    @Query("DELETE FROM hydration_logs")
    suspend fun clear()
}

@Dao
interface WeightDao {
    @Query("SELECT * FROM weight_logs ORDER BY timestampMs DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<WeightLogEntity>>

    @Query("SELECT * FROM weight_logs ORDER BY timestampMs ASC")
    fun observeAll(): Flow<List<WeightLogEntity>>

    @Query("SELECT * FROM weight_logs ORDER BY timestampMs ASC")
    suspend fun getAll(): List<WeightLogEntity>

    @Query("SELECT * FROM weight_logs ORDER BY timestampMs DESC LIMIT 1")
    suspend fun latest(): WeightLogEntity?

    @Query("SELECT * FROM weight_logs WHERE sourcePackage IS NOT NULL ORDER BY timestampMs DESC")
    suspend fun imported(): List<WeightLogEntity>

    @Query("SELECT * FROM weight_logs ORDER BY timestampMs ASC")
    suspend fun allAscending(): List<WeightLogEntity>

    @Query("SELECT * FROM weight_logs WHERE sourcePackage = :sourcePackage AND externalRecordId = :recordId LIMIT 1")
    suspend fun findByExternal(sourcePackage: String, recordId: String): WeightLogEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(log: WeightLogEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(logs: List<WeightLogEntity>): List<Long>

    @Query("DELETE FROM weight_logs WHERE id = :id")
    suspend fun delete(id: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(logs: List<WeightLogEntity>)

    @Query("DELETE FROM weight_logs")
    suspend fun clear()
}

@Dao
interface SleepDao {
    @Query("SELECT * FROM sleep_logs ORDER BY startTimeMs DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<SleepLogEntity>>

    @Query("SELECT * FROM sleep_logs ORDER BY startTimeMs ASC")
    suspend fun getAll(): List<SleepLogEntity>

    @Query("SELECT * FROM sleep_logs WHERE endTimeMs > :afterMs ORDER BY startTimeMs ASC")
    suspend fun getAfter(afterMs: Long): List<SleepLogEntity>

    @Query("SELECT * FROM sleep_logs ORDER BY startTimeMs DESC LIMIT 1")
    suspend fun latest(): SleepLogEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(log: SleepLogEntity)

    @Query("DELETE FROM sleep_logs WHERE id = :id")
    suspend fun delete(id: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(logs: List<SleepLogEntity>)

    @Query("DELETE FROM sleep_logs")
    suspend fun clear()
}

@Dao
interface SyncLogDao {
    @Query("SELECT * FROM sync_logs ORDER BY timestampMs DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<SyncLogEntity>>

    @Query("SELECT * FROM sync_logs ORDER BY timestampMs DESC LIMIT :limit")
    suspend fun getRecent(limit: Int): List<SyncLogEntity>

    @Insert
    suspend fun insert(log: SyncLogEntity)

    @Query("DELETE FROM sync_logs WHERE timestampMs < :olderThanMs")
    suspend fun prune(olderThanMs: Long)

    @Query("DELETE FROM sync_logs")
    suspend fun clear()

    @Insert
    suspend fun insertAll(logs: List<SyncLogEntity>)
}

@Dao
interface SensorBaselineDao {
    @Query("SELECT * FROM sensor_baselines WHERE `key` = :key")
    suspend fun get(key: String): SensorBaselineEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(entity: SensorBaselineEntity)

    @Query("DELETE FROM sensor_baselines")
    suspend fun clear()
}
