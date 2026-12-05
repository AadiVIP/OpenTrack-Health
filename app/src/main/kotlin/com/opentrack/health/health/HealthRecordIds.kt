package com.opentrack.health.health

import java.security.MessageDigest
import java.time.LocalDate

/**
 * Stable, deterministic Health Connect client record ids. Re-syncing a workout or day updates
 * the same logical record instead of creating a duplicate. Unit-tested.
 */
object HealthRecordIds {
    const val PREFIX = "opentrack_"

    fun steps(epochDay: Long): String = stepsWindow(epochDay, 0)

    /**
     * One piece of a day's passive step bucket.
     *
     * A day is published as one record when no workout interrupts it, and as several when a
     * workout owns part of the day — the pieces must not overlap, or Health Connect counts the
     * workout's steps twice. Index 0 keeps the original id so an existing single-record day is
     * updated in place rather than duplicated.
     */
    fun stepsWindow(epochDay: Long, index: Int): String =
        if (index == 0) compose("steps_$epochDay") else compose("steps_${epochDay}_$index")
    fun steps(date: LocalDate): String = steps(date.toEpochDay())
    fun ambientDistance(epochDay: Long): String = compose("distance_ambient_$epochDay")
    fun ambientCalories(epochDay: Long): String = compose("calories_active_ambient_$epochDay")
    fun totalCalories(epochDay: Long): String = compose("calories_total_$epochDay")
    fun workout(sessionId: String): String = compose("workout_${sanitize(sessionId)}")
    fun workoutDistance(sessionId: String): String = compose("workout_distance_${sanitize(sessionId)}")
    fun workoutActiveCalories(sessionId: String): String = compose("workout_active_calories_${sanitize(sessionId)}")
    fun workoutTotalCalories(sessionId: String): String = compose("workout_total_calories_${sanitize(sessionId)}")
    fun workoutElevation(sessionId: String): String = compose("workout_elevation_${sanitize(sessionId)}")
    fun workoutFloors(sessionId: String): String = compose("workout_floors_${sanitize(sessionId)}")
    fun workoutSpeed(sessionId: String): String = compose("workout_speed_${sanitize(sessionId)}")
    fun workoutSteps(sessionId: String): String = compose("workout_steps_${sanitize(sessionId)}")
    fun workoutCadence(sessionId: String): String = compose("workout_cadence_${sanitize(sessionId)}")
    fun hydration(localId: String): String = compose("hydration_${sanitize(localId)}")
    fun weight(localId: String): String = compose("weight_${sanitize(localId)}")
    fun height(): String = compose("height_profile")
    fun sleep(localId: String): String = compose("sleep_${sanitize(localId)}")

    private fun compose(suffix: String): String = requireLegal(PREFIX + suffix)

    /**
     * Health Connect caps client record IDs at 64 characters. The longest prefix here
     * (`opentrack_workout_active_calories_`, 34) plus a 30-character sanitised id fits exactly,
     * so this guard is a hard invariant rather than a nicety.
     */
    const val MAX_CLIENT_RECORD_ID = 64

    /** Health Connect limits ids to 64 chars. Keep a stable hash suffix when truncating. */
    fun sanitize(raw: String): String {
        val cleaned = raw.lowercase().replace(Regex("[^a-z0-9_]"), "_").trim('_')
        if (cleaned.length <= 30) return cleaned
        val digest = MessageDigest.getInstance("SHA-256").digest(cleaned.toByteArray())
        val hash = digest.take(8).joinToString("") { "%02x".format(it) }
        return cleaned.take(13) + "_" + hash
    }

    /** Asserts a fully composed id is legal for Health Connect. */
    internal fun requireLegal(id: String): String {
        require(id.length <= MAX_CLIENT_RECORD_ID) {
            "Health Connect client record id exceeds $MAX_CLIENT_RECORD_ID chars: ${id.length} for $id"
        }
        return id
    }

    fun localOnly(id: String): Boolean = id.startsWith("hc_")
}
