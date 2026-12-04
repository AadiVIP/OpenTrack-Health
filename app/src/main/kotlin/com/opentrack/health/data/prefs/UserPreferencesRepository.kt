package com.opentrack.health.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.opentrack.health.domain.model.AppSettings
import com.opentrack.health.domain.model.StrideSettings
import com.opentrack.health.domain.model.UserProfile
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "opentrack_settings")

data class SyncMeta(
    val lastSyncAt: Long? = null,
    val lastSuccessAt: Long? = null,
    val lastMessage: String = "",
    val lastSuccess: Boolean = true,
    val lastWeightPullAt: Long? = null,
)

@Singleton
class UserPreferencesRepository @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val store = context.settingsDataStore
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    val settings: Flow<AppSettings> = store.data
        .map { prefs -> decode(prefs[KEY_SETTINGS]) }
        .distinctUntilChanged()

    val syncMeta: Flow<SyncMeta> = store.data.map { prefs ->
        SyncMeta(
            lastSyncAt = prefs[KEY_LAST_SYNC_AT],
            lastSuccessAt = prefs[KEY_LAST_SUCCESS_AT],
            lastMessage = prefs[KEY_LAST_SYNC_MESSAGE].orEmpty(),
            lastSuccess = prefs[KEY_LAST_SYNC_SUCCESS] ?: true,
            lastWeightPullAt = prefs[KEY_LAST_WEIGHT_PULL],
        )
    }.distinctUntilChanged()

    val profile: Flow<UserProfile> = settings.map { it.profile }.distinctUntilChanged()

    suspend fun current(): AppSettings = settings.first()

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        store.edit { prefs ->
            val current = decode(prefs[KEY_SETTINGS])
            prefs[KEY_SETTINGS] = json.encodeToString(transform(current))
        }
    }

    suspend fun updateProfile(profile: UserProfile) = update { it.copy(profile = profile) }

    suspend fun setStride(stride: StrideSettings) = update { it.copy(stride = stride) }

    suspend fun completeOnboarding() = update { it.copy(onboardingComplete = true) }

    suspend fun toggleFavorite(workoutId: String) = update { current ->
        val favorites = current.favoriteWorkoutIds.toMutableList()
        if (!favorites.remove(workoutId)) favorites.add(workoutId)
        current.copy(favoriteWorkoutIds = favorites)
    }

    suspend fun addRecentWorkout(workoutId: String) = update { current ->
        val recent = current.recentWorkoutIds.toMutableList().apply { remove(workoutId) }
        recent.add(0, workoutId)
        current.copy(recentWorkoutIds = recent.take(10))
    }

    /** Wall-clock time of the last successful external weigh-in pull, used for throttling. */
    suspend fun lastWeightPullAt(): Long = syncMeta.first().lastWeightPullAt ?: 0L

    suspend fun recordWeightPull(atMs: Long = System.currentTimeMillis()) {
        store.edit { prefs -> prefs[KEY_LAST_WEIGHT_PULL] = atMs }
    }

    suspend fun recordSync(success: Boolean, message: String, atMs: Long = System.currentTimeMillis()) {
        store.edit { prefs ->
            prefs[KEY_LAST_SYNC_AT] = atMs
            if (success) prefs[KEY_LAST_SUCCESS_AT] = atMs
            prefs[KEY_LAST_SYNC_MESSAGE] = message
            prefs[KEY_LAST_SYNC_SUCCESS] = success
        }
    }

    private fun decode(raw: String?): AppSettings {
        if (raw.isNullOrBlank()) return AppSettings()
        return runCatching { json.decodeFromString<AppSettings>(raw) }.getOrDefault(AppSettings())
    }

    private companion object {
        val KEY_SETTINGS = stringPreferencesKey("app_settings_json")
        val KEY_LAST_SYNC_AT = longPreferencesKey("last_sync_at")
        val KEY_LAST_SUCCESS_AT = longPreferencesKey("last_sync_success_at")
        val KEY_LAST_SYNC_MESSAGE = stringPreferencesKey("last_sync_message")
        val KEY_LAST_SYNC_SUCCESS = booleanPreferencesKey("last_sync_success")
        val KEY_LAST_WEIGHT_PULL = longPreferencesKey("last_weight_pull_at")
    }
}
