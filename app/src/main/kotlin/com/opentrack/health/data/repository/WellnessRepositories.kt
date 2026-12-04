package com.opentrack.health.data.repository

import com.opentrack.health.data.local.dao.HydrationDao
import com.opentrack.health.data.local.dao.SleepDao
import com.opentrack.health.data.local.dao.WeightDao
import com.opentrack.health.data.local.entity.HydrationLogEntity
import com.opentrack.health.data.local.entity.SleepLogEntity
import com.opentrack.health.data.local.entity.WeightLogEntity
import com.opentrack.health.data.prefs.UserPreferencesRepository
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class HydrationRepository @Inject constructor(
    private val dao: HydrationDao,
) {
    fun observeToday(): Flow<Int> {
        val zone = ZoneId.systemDefault()
        val start = LocalDate.now().atStartOfDay(zone).toInstant().toEpochMilli()
        val end = LocalDate.now().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return dao.observeTotal(start, end)
    }

    fun observeRecent(limit: Int = 20): Flow<List<HydrationLogEntity>> = dao.observeRecent(limit)

    suspend fun add(volumeMl: Int, atMs: Long = System.currentTimeMillis(), note: String = ""): HydrationLogEntity {
        require(volumeMl in 1..5_000) { "Volume must be between 1 and 5000 ml" }
        val log = HydrationLogEntity(
            id = UUID.randomUUID().toString(),
            timestampMs = atMs,
            volumeMl = volumeMl,
            note = note,
        )
        dao.upsert(log)
        return log
    }

    suspend fun delete(id: String) = dao.delete(id)

    suspend fun all() = dao.getAll()
}

@Singleton
class WeightRepository @Inject constructor(
    private val dao: WeightDao,
    private val prefs: UserPreferencesRepository,
) {
    fun observeRecent(limit: Int = 30): Flow<List<WeightLogEntity>> = dao.observeRecent(limit)
    fun observeAll(): Flow<List<WeightLogEntity>> = dao.observeAll()

    suspend fun add(weightKg: Double, atMs: Long = System.currentTimeMillis(), note: String = ""): WeightLogEntity {
        require(weightKg in 25.0..350.0) { "Weight must be between 25 and 350 kg" }
        val log = WeightLogEntity(
            id = UUID.randomUUID().toString(),
            timestampMs = atMs,
            weightKg = weightKg,
            note = note,
        )
        dao.upsert(log)
        // Stamp the edit so a Health Connect import can tell this is newer than an old scale
        // reading and leave it alone.
        prefs.updateProfile(
            prefs.current().profile.copy(
                weightKg = weightKg,
                weightUpdatedAtMs = atMs,
            ),
        )
        return log
    }

    suspend fun delete(id: String) = dao.delete(id)
    suspend fun all() = dao.getAll()
    suspend fun latest() = dao.latest()
}

@Singleton
class SleepRepository @Inject constructor(
    private val dao: SleepDao,
) {
    fun observeRecent(limit: Int = 14): Flow<List<SleepLogEntity>> = dao.observeRecent(limit)

    suspend fun add(
        startTimeMs: Long,
        endTimeMs: Long,
        note: String = "",
        autoDetected: Boolean = false,
    ): SleepLogEntity {
        require(endTimeMs > startTimeMs) { "Wake time must be after bedtime" }
        require(endTimeMs - startTimeMs <= 24 * 3_600_000L) { "Sleep session cannot exceed 24 hours" }
        val log = SleepLogEntity(
            id = UUID.randomUUID().toString(),
            startTimeMs = startTimeMs,
            endTimeMs = endTimeMs,
            note = note,
            autoDetected = autoDetected,
        )
        dao.upsert(log)
        return log
    }

    suspend fun delete(id: String) = dao.delete(id)
    suspend fun all() = dao.getAll()
    suspend fun latest() = dao.latest()
}
