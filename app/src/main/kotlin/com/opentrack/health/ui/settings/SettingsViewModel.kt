package com.opentrack.health.ui.settings

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.opentrack.health.data.export.BackupManager
import com.opentrack.health.data.export.RestoreSummary
import com.opentrack.health.data.prefs.SyncMeta
import com.opentrack.health.data.prefs.UserPreferencesRepository
import com.opentrack.health.domain.model.AppSettings
import com.opentrack.health.domain.model.AutoPauseDelay
import com.opentrack.health.domain.model.BiologicalSex
import com.opentrack.health.domain.model.DetectionMode
import com.opentrack.health.domain.model.SensorOverride
import com.opentrack.health.domain.model.StrideSettings
import com.opentrack.health.domain.model.ThemeMode
import com.opentrack.health.domain.model.UnitSystem
import com.opentrack.health.domain.model.UserProfile
import com.opentrack.health.health.HealthAvailability
import com.opentrack.health.health.HealthConnectRepository
import com.opentrack.health.health.HealthSyncScheduler
import com.opentrack.health.steps.PassiveStepTracker
import com.opentrack.health.steps.StepTrackerState
import com.opentrack.health.ui.common.Plural
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.osmdroid.config.Configuration
import java.io.File
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val prefs: UserPreferencesRepository,
    private val backupManager: BackupManager,
    private val scheduler: HealthSyncScheduler,
    private val passiveStepTracker: PassiveStepTracker,
    private val healthConnectRepository: HealthConnectRepository,
) : ViewModel() {

    val settings = prefs.settings.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        com.opentrack.health.domain.model.AppSettings(),
    )
    val syncMeta: StateFlow<SyncMeta> = prefs.syncMeta.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        SyncMeta(),
    )
    val stepState: StateFlow<StepTrackerState> = passiveStepTracker.trackerState
    val healthAvailability = MutableStateFlow(HealthAvailability.NOT_SUPPORTED)
    val message = MutableStateFlow<String?>(null)
    val busy = MutableStateFlow(false)
    val cacheBytes = MutableStateFlow(0L)
    val mapCacheFiles = MutableStateFlow(0)

    init {
        viewModelScope.launch {
            healthAvailability.value = healthConnectRepository.availability()
            refreshCacheStats()
        }
    }

    fun clearMessage() { message.value = null }

    fun updateProfile(profile: UserProfile) {
        viewModelScope.launch {
            val current = prefs.current().profile
            // Preserve the weight edit timestamp unless the weight itself is being changed here,
            // so editing height or units does not invalidate a Health Connect import decision.
            val weightChanged = kotlin.math.abs(current.weightKg - profile.weightKg) > 0.0001
            prefs.updateProfile(
                profile.copy(
                    weightUpdatedAtMs = if (weightChanged) System.currentTimeMillis()
                    else current.weightUpdatedAtMs,
                ),
            )
        }
    }

    fun updateProfileFields(name: String, heightCm: Double, weightKg: Double, age: Int, sex: BiologicalSex, units: UnitSystem) {
        viewModelScope.launch {
            val current = prefs.current().profile
            // Only stamp the weight edit time when the number actually changed; saving an
            // unrelated field must not make an old weigh-in look stale.
            val weightChanged = kotlin.math.abs(current.weightKg - weightKg) > 0.0001
            prefs.updateProfile(
                UserProfile(
                    displayName = name,
                    heightCm = heightCm,
                    weightKg = weightKg,
                    age = age,
                    sex = sex,
                    unitSystem = units,
                    weightUpdatedAtMs = if (weightChanged) System.currentTimeMillis()
                    else current.weightUpdatedAtMs,
                ),
            )
        }
    }

    fun updateGoals(goals: com.opentrack.health.domain.model.Goals) {
        viewModelScope.launch { prefs.update { it.copy(goals = goals) } }
    }

    fun setUnits(units: UnitSystem) {
        viewModelScope.launch { prefs.update { it.copy(profile = it.profile.copy(unitSystem = units)) } }
    }

    fun setTheme(mode: ThemeMode) {
        viewModelScope.launch { prefs.update { it.copy(themeMode = mode) } }
    }

    fun setDynamicColor(enabled: Boolean) {
        viewModelScope.launch { prefs.update { it.copy(dynamicColor = enabled) } }
    }

    fun setAutoDetection(enabled: Boolean) {
        viewModelScope.launch { prefs.update { it.copy(sensors = it.sensors.copy(autoDetectionEnabled = enabled)) } }
    }

    fun setPlayServicesDetection(enabled: Boolean) {
        viewModelScope.launch { prefs.update { it.copy(sensors = it.sensors.copy(usePlayServicesDetection = enabled)) } }
    }

    fun setDetectionMode(mode: DetectionMode) {
        viewModelScope.launch { prefs.update { it.copy(sensors = it.sensors.copy(detectionMode = mode)) } }
    }

    fun setAutoDetectWalking(enabled: Boolean) {
        viewModelScope.launch { prefs.update { it.copy(sensors = it.sensors.copy(autoDetectWalking = enabled)) } }
    }

    fun setAutoDetectRunning(enabled: Boolean) {
        viewModelScope.launch { prefs.update { it.copy(sensors = it.sensors.copy(autoDetectRunning = enabled)) } }
    }

    fun setAutoDetectCycling(enabled: Boolean) {
        viewModelScope.launch { prefs.update { it.copy(sensors = it.sensors.copy(autoDetectCycling = enabled)) } }
    }

    fun setMinimumSustained(minutes: Int) {
        viewModelScope.launch { prefs.update { it.copy(sensors = it.sensors.copy(minimumSustainedMinutes = minutes.coerceIn(1, 10))) } }
    }

    fun setAutoPause(enabled: Boolean) {
        viewModelScope.launch { prefs.update { it.copy(sensors = it.sensors.copy(autoPauseEnabled = enabled)) } }
    }

    /** Clamped, so an out-of-range value can never reach the store from the UI. */
    fun setAutoPauseDelay(seconds: Int) {
        val clamped = AutoPauseDelay.clamp(seconds)
        viewModelScope.launch {
            prefs.update { it.copy(sensors = it.sensors.copy(autoPauseDelaySeconds = clamped)) }
        }
    }

    fun setAutoEndMinutes(minutes: Int) {
        viewModelScope.launch { prefs.update { it.copy(sensors = it.sensors.copy(autoEndMinutes = minutes.coerceIn(0, 60))) } }
    }

    fun setSensorOverride(override: SensorOverride) {
        viewModelScope.launch { prefs.update { it.copy(sensors = it.sensors.copy(sensorOverride = override)) } }
    }

    fun setMaxGpsAccuracy(meters: Double) {
        viewModelScope.launch { prefs.update { it.copy(sensors = it.sensors.copy(maxGpsAccuracyM = meters.coerceIn(8.0, 60.0))) } }
    }

    fun setStride(walking: Double, running: Double, manual: Boolean) {
        viewModelScope.launch {
            prefs.setStride(
                StrideSettings(
                    walkingMeters = walking.coerceIn(0.4, 1.2),
                    runningMeters = running.coerceIn(0.7, 2.2),
                    manualOverride = manual,
                ),
            )
            message.value = "Stride saved"
        }
    }

    fun setAudioEnabled(enabled: Boolean) {
        viewModelScope.launch { prefs.update { it.copy(audio = it.audio.copy(enabled = enabled)) } }
    }

    fun setAudioDistance(meters: Int) {
        viewModelScope.launch { prefs.update { it.copy(audio = it.audio.copy(cueDistanceMeters = meters)) } }
    }

    fun setAudioInterval(minutes: Int) {
        viewModelScope.launch { prefs.update { it.copy(audio = it.audio.copy(cueIntervalMinutes = minutes)) } }
    }

    fun setWriteEnabled(enabled: Boolean) {
        viewModelScope.launch {
            prefs.update { it.copy(health = it.health.copy(writeEnabled = enabled)) }
            scheduler.schedulePeriodic(prefs.current())
        }
    }

    fun completeOnboarding() {
        viewModelScope.launch { prefs.completeOnboarding() }
    }

    fun replayOnboarding() {
        viewModelScope.launch { prefs.update { it.copy(onboardingComplete = false) } }
    }

    fun restartPedometer() {
        passiveStepTracker.restart()
        message.value = "Pedometer restarted"
    }

    fun refreshHealth() {
        viewModelScope.launch { healthAvailability.value = healthConnectRepository.availability() }
    }

    fun exportJson(uri: Uri) = export { backupManager.exportJson(uri) }
    fun exportCsvZip(uri: Uri) = export { backupManager.exportCsvZip(uri) }
    fun exportSqlite(uri: Uri) = export { backupManager.exportSqlite(uri) }

    private fun export(block: suspend () -> Result<String>) {
        viewModelScope.launch {
            busy.value = true
            block()
                .onSuccess { message.value = "Export complete: $it" }
                .onFailure { message.value = it.message ?: "Export failed" }
            busy.value = false
        }
    }

    fun restore(uri: Uri) {
        viewModelScope.launch {
            busy.value = true
            backupManager.restore(uri)
                .onSuccess { summary: RestoreSummary ->
                    message.value = "Restored ${Plural.workouts(summary.workouts)}, " +
                        "${Plural.trackPoints(summary.trackPoints)}, " +
                        "${Plural.days(summary.dailySteps)}, " +
                        "${summary.hydration} water logs, ${summary.weights} weights, " +
                        "${summary.sleep} sleep logs."
                    restartPedometer()
                    refreshCacheStats()
                }
                .onFailure { message.value = "Restore failed: ${it.message}" }
            busy.value = false
        }
    }

    fun refreshCacheStats() {
        viewModelScope.launch {
            val (bytes, files) = withContext(Dispatchers.IO) {
                val dir = Configuration.getInstance().osmdroidTileCache
                var total = 0L
                var count = 0
                if (dir != null && dir.exists()) {
                    dir.walkTopDown().forEach { file ->
                        if (file.isFile) {
                            total += file.length()
                            count++
                        }
                    }
                }
                total to count
            }
            cacheBytes.value = bytes
            mapCacheFiles.value = files
        }
    }

    fun clearMapCache() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                val dir = Configuration.getInstance().osmdroidTileCache
                if (dir != null && dir.exists()) {
                    dir.deleteRecursively()
                    File(dir.parentFile, dir.name).mkdirs()
                }
            }
            refreshCacheStats()
            message.value = "Offline map cache cleared"
        }
    }

    fun appVersion(): String = com.opentrack.health.BuildConfig.VERSION_NAME
}
