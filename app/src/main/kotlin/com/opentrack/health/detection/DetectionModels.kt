package com.opentrack.health.detection

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.opentrack.health.data.prefs.settingsDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

enum class DetectedMovement { WALKING, RUNNING, CYCLING, STILL, IN_VEHICLE, UNKNOWN }

data class RawActivityEvent(
    val movement: DetectedMovement,
    val entering: Boolean,
    val atMs: Long = System.currentTimeMillis(),
    val alreadySustained: Boolean = false,
    val measuredSteps: Long = 0L,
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

@Serializable
data class DetectionCandidate(
    val movement: DetectedMovement,
    val startedAtMs: Long,
    val lastSeenAtMs: Long,
    val stepsAtStart: Long,
    val alreadySustained: Boolean = false,
)

@Singleton
class DetectionCandidateStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val key = stringPreferencesKey("detection_candidate_json")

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
}
