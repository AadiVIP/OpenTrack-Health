package com.opentrack.health.ui.sensors

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.location.LocationManager
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import com.opentrack.health.data.prefs.UserPreferencesRepository
import com.opentrack.health.detection.GmsActivityDetectionEngine
import com.opentrack.health.steps.PassiveStepTracker
import com.opentrack.health.steps.StepTrackerState
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

data class SensorLine(
    val name: String,
    val available: Boolean,
    val detail: String,
)

data class SensorSnapshot(
    val stepState: StepTrackerState = StepTrackerState(),
    val fineLocation: Boolean = false,
    val backgroundLocation: Boolean = false,
    val activityRecognition: Boolean = false,
    val notifications: Boolean = false,
    val batteryOptimized: Boolean = true,
    val gpsProvider: Boolean = false,
    val networkProvider: Boolean = false,
    val lastFixTimeMs: Long? = null,
    val lastFixAccuracy: Float? = null,
    val lastFixAgeMs: Long? = null,
    val sensors: List<SensorLine> = emptyList(),
    val gmsAvailable: Boolean = false,
    val autoDetectionEnabled: Boolean = true,
    val playServicesPreferred: Boolean = true,
    val sensorMode: String = "AUTO_FUSION",
    val minimumSustainedMinutes: Int = 2,
    val healthConnectStatus: String = "Unknown",
)

@HiltViewModel
class SensorsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val passiveStepTracker: PassiveStepTracker,
    private val gmsEngine: GmsActivityDetectionEngine,
    private val prefs: UserPreferencesRepository,
) : ViewModel() {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val powerManager = context.getSystemService(PowerManager::class.java)

    val state = MutableStateFlow(SensorSnapshot())
    val stepState: StateFlow<StepTrackerState> = passiveStepTracker.trackerState

    suspend fun refresh() {
        val settings = runCatching { prefs.current() }.getOrNull()
        val fine = granted(Manifest.permission.ACCESS_FINE_LOCATION)
        val background = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        } else {
            fine
        }
        val activity = granted(Manifest.permission.ACTIVITY_RECOGNITION)
        val notifications = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            granted(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            true
        }
        val lastFix = if (fine) {
            runCatching { locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER) }.getOrNull()
        } else {
            null
        }
        val sensors = listOf(
            "Step counter" to Sensor.TYPE_STEP_COUNTER,
            "Step detector" to Sensor.TYPE_STEP_DETECTOR,
            "Significant motion" to Sensor.TYPE_SIGNIFICANT_MOTION,
            "Accelerometer" to Sensor.TYPE_ACCELEROMETER,
            "Barometer" to Sensor.TYPE_PRESSURE,
            "Gyroscope" to Sensor.TYPE_GYROSCOPE,
            "Rotation vector" to Sensor.TYPE_ROTATION_VECTOR,
        ).map { (name, type) ->
            val sensor: Sensor? = sensorManager.getDefaultSensor(type)
            SensorLine(
                name = name,
                available = sensor != null,
                detail = sensor?.let { "${it.vendor} • %.2f mA".format(it.power) } ?: "Not present",
            )
        }
        state.value = SensorSnapshot(
            stepState = passiveStepTracker.trackerState.value,
            fineLocation = fine,
            backgroundLocation = background,
            activityRecognition = activity,
            notifications = notifications,
            batteryOptimized = !powerManager.isIgnoringBatteryOptimizations(context.packageName),
            gpsProvider = runCatching { locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false),
            networkProvider = runCatching { locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false),
            lastFixTimeMs = lastFix?.time,
            lastFixAccuracy = lastFix?.accuracy,
            lastFixAgeMs = lastFix?.let { System.currentTimeMillis() - it.time },
            sensors = sensors,
            gmsAvailable = gmsEngine.isAvailable(),
            autoDetectionEnabled = settings?.sensors?.autoDetectionEnabled ?: true,
            playServicesPreferred = settings?.sensors?.usePlayServicesDetection ?: true,
            sensorMode = settings?.sensors?.sensorOverride?.name ?: "AUTO_FUSION",
            minimumSustainedMinutes = settings?.sensors?.minimumSustainedMinutes ?: 2,
            healthConnectStatus = runCatching {
                when (androidx.health.connect.client.HealthConnectClient.getSdkStatus(context)) {
                    androidx.health.connect.client.HealthConnectClient.SDK_AVAILABLE -> "Available"
                    androidx.health.connect.client.HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> "Update required"
                    else -> "Not installed"
                }
            }.getOrDefault("Unknown"),
        )
    }

    fun restartPedometer() = passiveStepTracker.restart()

    private fun granted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}
