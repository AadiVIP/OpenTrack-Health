package com.opentrack.health.ui.onboarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.opentrack.health.data.prefs.UserPreferencesRepository
import com.opentrack.health.detection.ActivityDetectionCoordinator
import com.opentrack.health.health.HealthAvailability
import com.opentrack.health.health.HealthConnectRepository
import com.opentrack.health.health.HealthSyncScheduler
import com.opentrack.health.steps.PassiveStepTracker
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class OnboardingViewModel @Inject constructor(
    private val prefs: UserPreferencesRepository,
    private val healthConnectRepository: HealthConnectRepository,
    private val passiveStepTracker: PassiveStepTracker,
    private val detectionCoordinator: ActivityDetectionCoordinator,
    private val syncScheduler: HealthSyncScheduler,
) : ViewModel() {

    val step = MutableStateFlow(0)
    val healthAvailability = MutableStateFlow(HealthAvailability.NOT_SUPPORTED)
    val healthGranted = MutableStateFlow(false)
    val finishing = MutableStateFlow(false)

    init {
        viewModelScope.launch {
            healthAvailability.value = healthConnectRepository.availability()
            healthGranted.value = healthConnectRepository.permissionState(twoWay = false).granted
        }
    }

    fun next() {
        step.value = (step.value + 1).coerceAtMost(2)
    }

    fun back() {
        step.value = (step.value - 1).coerceAtLeast(0)
    }

    fun saveProfile(
        name: String,
        heightCm: Double,
        weightKg: Double,
        age: Int,
        sex: com.opentrack.health.domain.model.BiologicalSex,
        units: com.opentrack.health.domain.model.UnitSystem,
    ) {
        viewModelScope.launch {
            prefs.updateProfile(
                com.opentrack.health.domain.model.UserProfile(
                    displayName = name,
                    heightCm = heightCm,
                    weightKg = weightKg,
                    age = age,
                    sex = sex,
                    unitSystem = units,
                    // The user typed this weight moments ago. Without the stamp it would look
                    // infinitely old, and the first Health Connect pull would replace it with
                    // whatever stale reading the scale last wrote.
                    weightUpdatedAtMs = System.currentTimeMillis(),
                ),
            )
        }
    }

    fun setAutoDetection(enabled: Boolean) {
        viewModelScope.launch {
            prefs.update { it.copy(sensors = it.sensors.copy(autoDetectionEnabled = enabled)) }
        }
    }

    fun setPlayServices(enabled: Boolean) {
        viewModelScope.launch {
            prefs.update { it.copy(sensors = it.sensors.copy(usePlayServicesDetection = enabled)) }
        }
    }

    fun setHealthWrite(enabled: Boolean) {
        viewModelScope.launch {
            prefs.update { it.copy(health = it.health.copy(writeEnabled = enabled)) }
            if (enabled) {
                healthAvailability.value = healthConnectRepository.availability()
                healthGranted.value = healthConnectRepository.permissionState(twoWay = false).granted
            }
        }
    }

    fun onHealthPermissions(granted: Set<String>) {
        healthGranted.value = granted.isNotEmpty()
    }

    fun finish(onDone: () -> Unit) {
        if (finishing.value) return
        viewModelScope.launch {
            finishing.value = true
            prefs.completeOnboarding()
            runCatching {
                passiveStepTracker.start()
                syncScheduler.scheduleDailyRollup()
                syncScheduler.schedulePeriodic(prefs.current())
                detectionCoordinator.ensureRunning()
            }
            finishing.value = false
            onDone()
        }
    }

    fun requiredHealthPermissions(): Set<String> = healthConnectRepository.allPermissions
}
