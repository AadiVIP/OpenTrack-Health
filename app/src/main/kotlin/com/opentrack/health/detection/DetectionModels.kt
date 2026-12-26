package com.opentrack.health.detection

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.opentrack.health.data.prefs.settingsDataStore
import com.opentrack.health.domain.detection.DetectedMovement
import com.opentrack.health.domain.detection.WeightedActivity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

data class RawActivityEvent(
    val movement: DetectedMovement,
    val entering: Boolean,
    val atMs: Long = System.currentTimeMillis(),
    val alreadySustained: Boolean = false,
    val measuredSteps: Long = 0L,
    /**
     * Play Services confidence batch. Non-empty for `requestActivityUpdates` deliveries; empty for
     * transition broadcasts and AOSP windows, which are wrapped into a single-entry batch by the
     * coordinator.
     */
    val batch: List<WeightedActivity> = emptyList(),
    /** Hardware step cadence measured by the AOSP fallback window, or null when unknown. */
    val stepCadenceSpm: Double? = null,
)

interface ActivityDetectionEngine {
    val engineName: String
    fun isAvailable(): Boolean
    fun ensureRunning(): Boolean
    fun stop()
}

@Singleton
class DetectionEventBus @Inject constructor() {
    val events = MutableSharedFlow<RawActivityEvent>(extraBufferCapacity = 16)
    suspend fun emit(event: RawActivityEvent) {
        events.emit(event)
    }
}

/**
 * Latest `IN_VEHICLE` confidence reported by Play Services. The detection coordinator writes it
 * on every confidence batch — including while a workout is already running — and the tracking
 * service reads it for the first-five-minutes auto-abort guard.
 */
@Singleton
class VehicleEvidenceTracker @Inject constructor() {
    @Volatile private var confidence: Int = 0
    @Volatile private var atMs: Long = 0L

    fun record(confidence: Int, atMs: Long) {
        this.confidence = confidence.coerceIn(0, 100)
        this.atMs = atMs
    }

    /**
     * The latest confidence while the report is fresh, or null when the last batch is older than
     * [EVIDENCE_TTL_MS]. A stale vehicle report must never abort a new workout.
     */
    fun freshConfidence(nowMs: Long, ttlMs: Long = EVIDENCE_TTL_MS): Int? {
        if (atMs == 0L) return null
        val age = nowMs - atMs
        return if (age in 0..ttlMs) confidence else null
    }

    fun reset() {
        confidence = 0
        atMs = 0L
    }

    companion object {
        /** Play Services reports roughly every 30 s; two missed batches still count as fresh. */
        const val EVIDENCE_TTL_MS = 90_000L
    }
}

@Serializable
data class DetectionCandidate(
    val movement: DetectedMovement,
    val startedAtMs: Long,
    val lastSeenAtMs: Long,
    val stepsAtStart: Long,
    val alreadySustained: Boolean = false,
    /** Wall-clock time the Suggest-mode prompt was posted, or 0 when not yet prompted. */
    val suggestedAtMs: Long = 0L,
)

@Singleton
class DetectionCandidateStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val key = stringPreferencesKey("detection_candidate_json")
    private val cooldownKey = longPreferencesKey("vehicle_cooldown_until_ms")

    suspend fun get(): DetectionCandidate? = runCatching {
        val raw = context.settingsDataStore.data.first()[key]
        if (raw.isNullOrBlank()) null else json.decodeFromString<DetectionCandidate>(raw)
    }.getOrNull()

    suspend fun put(candidate: DetectionCandidate) {
        context.settingsDataStore.edit { it[key] = json.encodeToString(candidate) }
    }

    suspend fun clear() {
        context.settingsDataStore.edit { it.remove(key) }
    }

    /** Wall-clock end of the persisted vehicle cooldown, or 0 when none has been set. */
    suspend fun getCooldownUntilMs(): Long = runCatching {
        context.settingsDataStore.data.first()[cooldownKey] ?: 0L
    }.getOrDefault(0L)

    suspend fun setCooldownUntilMs(untilMs: Long) {
        context.settingsDataStore.edit { it[cooldownKey] = untilMs }
    }
}
