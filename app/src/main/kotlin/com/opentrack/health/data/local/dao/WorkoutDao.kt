package com.opentrack.health.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.opentrack.health.data.local.entity.WorkoutSessionEntity
import com.opentrack.health.data.local.entity.WorkoutTrackPointEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface WorkoutDao {
    @Query("SELECT * FROM workout_sessions ORDER BY startTimeMs DESC")
    fun observeAll(): Flow<List<WorkoutSessionEntity>>

    @Query("SELECT * FROM workout_sessions ORDER BY startTimeMs DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<WorkoutSessionEntity>>

    @Query("SELECT * FROM workout_sessions WHERE startTimeMs >= :fromMs AND startTimeMs < :toMs ORDER BY startTimeMs DESC")
    fun observeInRange(fromMs: Long, toMs: Long): Flow<List<WorkoutSessionEntity>>

    @Query("SELECT * FROM workout_sessions WHERE startTimeMs >= :fromMs AND startTimeMs < :toMs ORDER BY startTimeMs DESC")
    suspend fun getInRange(fromMs: Long, toMs: Long): List<WorkoutSessionEntity>

    @Query("SELECT * FROM workout_sessions ORDER BY startTimeMs DESC")
    suspend fun getAll(): List<WorkoutSessionEntity>

    @Query("SELECT * FROM workout_sessions WHERE id = :id")
    suspend fun getById(id: String): WorkoutSessionEntity?

    @Query("SELECT * FROM workout_sessions WHERE id = :id")
    fun observeById(id: String): Flow<WorkoutSessionEntity?>

    @Query("SELECT * FROM workout_sessions WHERE healthConnectVersion >= 0 ORDER BY updatedAt ASC")
    suspend fun getUnsynced(): List<WorkoutSessionEntity>

    /**
     * Marks every session for a rewrite on the next sync, for "re-sync all workouts".
     *
     * The `max(..., 2)` is not decoration: a session that has never been pushed stores revision
     * 0, and its first push publishes revision 1. A plain `+ 1` would leave it at 1, which is the
     * revision Health Connect already holds — so the "re-sync" would silently do nothing. Jumping
     * to at least 2 guarantees the published version actually changes.
     */
    @Query("UPDATE workout_sessions SET healthConnectVersion = max(healthConnectVersion + 1, 2), updatedAt = :nowMs")
    suspend fun bumpAllHealthConnectVersions(nowMs: Long): Int

    /**
     * Bumps one workout's sync revision so the next push is a real write rather than a no-op.
     *
     * This is the single mechanism behind "editing notes updates Health Connect in place": the
     * deterministic `clientRecordId` keeps the record identity stable, and a higher
     * `clientRecordVersion` is what Health Connect requires before it accepts new content for
     * that identity. Same `max(..., 2)` reasoning as above — see [bumpAllHealthConnectVersions].
     */
    @Query("UPDATE workout_sessions SET healthConnectVersion = max(healthConnectVersion + 1, 2), updatedAt = :nowMs WHERE id = :id")
    suspend fun bumpHealthConnectVersion(id: String, nowMs: Long): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSession(session: WorkoutSessionEntity)

    @Update
    suspend fun updateSession(session: WorkoutSessionEntity)

    @Query("DELETE FROM workout_sessions WHERE id = :id")
    suspend fun deleteSession(id: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPoints(points: List<WorkoutTrackPointEntity>)

    @Query("SELECT * FROM workout_track_points WHERE sessionId = :sessionId ORDER BY timestampMs ASC")
    suspend fun getPoints(sessionId: String): List<WorkoutTrackPointEntity>

    @Query("SELECT * FROM workout_track_points WHERE sessionId = :sessionId ORDER BY timestampMs ASC")
    fun observePoints(sessionId: String): Flow<List<WorkoutTrackPointEntity>>

    @Query("DELETE FROM workout_track_points WHERE sessionId = :sessionId")
    suspend fun deletePoints(sessionId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSessions(sessions: List<WorkoutSessionEntity>)

    @Query("DELETE FROM workout_sessions")
    suspend fun clearSessions()

    @Query("DELETE FROM workout_track_points")
    suspend fun clearPoints()

    @Query("SELECT COALESCE(MAX(endTimeMs), 0) FROM workout_sessions")
    suspend fun latestWorkoutEndMs(): Long

    @Query("DELETE FROM workout_track_points WHERE sessionId NOT IN (SELECT id FROM workout_sessions)")
    suspend fun deleteOrphanPoints()

    @Query("SELECT COUNT(*) FROM workout_sessions")
    suspend fun count(): Int

    @Transaction
    suspend fun replaceSession(session: WorkoutSessionEntity, points: List<WorkoutTrackPointEntity>) {
        deletePoints(session.id)
        upsertSession(session)
        if (points.isNotEmpty()) insertPoints(points)
    }

    @Transaction
    suspend fun removeSession(id: String) {
        deletePoints(id)
        deleteSession(id)
    }
}
