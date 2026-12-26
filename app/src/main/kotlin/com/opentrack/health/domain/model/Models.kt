package com.opentrack.health.domain.model

import androidx.compose.runtime.Immutable
import kotlin.math.roundToInt

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class ReliabilityTier {
    @SerialName("HIGH") HIGH,
    @SerialName("MEDIUM") MEDIUM,
    @SerialName("LOW") LOW;

    val badge: String
        get() = when (this) {
            HIGH -> "High reliability"
            MEDIUM -> "Medium reliability"
            LOW -> "Estimate only"
        }

    val explanation: String
        get() = when (this) {
            HIGH -> "GPS + motion — accurate route, distance, pace and calories."
            MEDIUM -> "Motion / barometer — estimated distance and cadence indoors."
            LOW -> "Timer + MET estimate only — your phone cannot measure reps, form, or water strokes."
        }
}

@Immutable
@Serializable
data class CatalogWorkout(
    val id: String,
    val name: String,
    val category: String,
    val searchKeywords: List<String> = emptyList(),
    val metValue: Double,
    val healthConnectExerciseType: String,
    val usesGps: Boolean,
    val countsSteps: Boolean,
    val reliabilityTier: ReliabilityTier,
    val reliabilityReason: String,
) {
    val searchHaystack: String by lazy {
        (name + " " + category + " " + searchKeywords.joinToString(" ")).lowercase()
    }
}

@Serializable
data class WorkoutCatalog(val version: Int, val workouts: List<CatalogWorkout>)

@Serializable
enum class ActivityKind {
    WALK, RUN, CYCLE, OTHER
}

@Serializable
enum class SensorOverride {
    AUTO_FUSION,
    PREFER_GPS,
    PREFER_PEDOMETER,
}

/**
 * What happens once sustained motion passes the auto-detection policy.
 *
 * [SUGGEST] posts a notification asking the user to confirm; [AUTO_START] begins recording
 * immediately, with a "Discard (Vehicle)" action on the ongoing notification and a five-minute
 * vehicle-motion abort guard.
 */
@Serializable
enum class DetectionMode { SUGGEST, AUTO_START }

@Serializable
enum class BiologicalSex { MALE, FEMALE, UNSPECIFIED }

@Serializable
enum class UnitSystem { METRIC, IMPERIAL }

@Serializable
enum class ThemeMode { SYSTEM, LIGHT, DARK }

@Serializable
data class UserProfile(
    val heightCm: Double = 170.0,
    val weightKg: Double = 70.0,
    val age: Int = 30,
    val sex: BiologicalSex = BiologicalSex.UNSPECIFIED,
    val unitSystem: UnitSystem = UnitSystem.METRIC,
    val displayName: String = "",
    /**
     * When [weightKg] last changed. Health Connect imports compare against this so an old
     * weigh-in from a smart scale can never overwrite a newer reading the user entered by hand.
     */
    val weightUpdatedAtMs: Long = 0L,
) {
    fun bmrMifflinStJeor(): Double = when (sex) {
        BiologicalSex.MALE -> 10 * weightKg + 6.25 * heightCm - 5 * age + 5
        BiologicalSex.FEMALE -> 10 * weightKg + 6.25 * heightCm - 5 * age - 161
        BiologicalSex.UNSPECIFIED -> {
            val male = 10 * weightKg + 6.25 * heightCm - 5 * age + 5
            val female = 10 * weightKg + 6.25 * heightCm - 5 * age - 161
            (male + female) / 2.0
        }
    }

    /**
     * Daily fluid target, rounded to 50 ml. The common 30 ml/kg rule, held to a sane band: a
     * fixed 2 500 ml reads as wrong to a 50 kg and a 110 kg user alike.
     */
    fun hydrationGoalMl(): Int = (weightKg * 30.0 / 50.0).roundToInt() * 50
}

@Serializable
data class Goals(
    val steps: Int = 10_000,
    val activeCalories: Int = 500,
    val distanceMeters: Int = 8_000,
    val activeMinutes: Int = 30,
)

@Serializable
data class StrideSettings(
    val walkingMeters: Double = 0.75,
    val runningMeters: Double = 1.15,
    val manualOverride: Boolean = false,
    val calibrationSamples: Int = 0,
)

@Serializable
data class SensorSettings(
    val usePlayServicesDetection: Boolean = true,
    val autoDetectionEnabled: Boolean = true,
    val minimumSustainedMinutes: Int = 2,
    val autoPauseEnabled: Boolean = true,
    /**
     * Standstill seconds before an automatic pause. Range and presets live in [AutoPauseDelay];
     * this is stored raw so a hand-edited backup with an out-of-range value is clamped on read
     * rather than rejected wholesale.
     */
    val autoPauseDelaySeconds: Int = AutoPauseDelay.DEFAULT_SECONDS,
    val autoEndMinutes: Int = 10,
    val sensorOverride: SensorOverride = SensorOverride.AUTO_FUSION,
    val pedometerEnabled: Boolean = true,
    val gpsMinTimeMs: Long = 1_000L,
    val gpsMinDistanceM: Float = 1.0f,
    /**
     * Accuracy ceiling for a recorded point. 35 m rather than 25 m: budget GNSS hardware on
     * Android 13 phones routinely sits between 25 and 35 m under tree cover, and a 25 m ceiling
     * produced workouts with no track at all rather than a slightly loose one.
     */
    val maxGpsAccuracyM: Double = 35.0,
    /** Defaults to [DetectionMode.AUTO_START] so existing installs keep their behaviour. */
    val detectionMode: DetectionMode = DetectionMode.AUTO_START,
    val autoDetectWalking: Boolean = true,
    val autoDetectRunning: Boolean = true,
    /**
     * Off by default: Play Services routinely reports slow city scooters and motorbikes as
     * `ON_BICYCLE`, so cycling opt-in is the safest default for two-wheeler riders.
     */
    val autoDetectCycling: Boolean = false,
)

@Serializable
data class AudioSettings(
    val enabled: Boolean = true,
    val cueDistanceMeters: Int = 1_000,
    val cueIntervalMinutes: Int = 5,
)

@Serializable
data class HealthSettings(
    val writeEnabled: Boolean = false,
    val twoWaySync: Boolean = false,
    val syncIntervalHours: Int = 6,
    val syncSleep: Boolean = true,
    val syncWeight: Boolean = true,
    val syncHydration: Boolean = true,
    val syncExerciseRoutes: Boolean = true,
    /**
     * Pull weigh-ins that other apps (smart scales) wrote into Health Connect and adopt the
     * newest one as the profile weight. Gated on the WeightRecord read permission at runtime.
     */
    val syncWeightFromHealthConnect: Boolean = true,
)

@Serializable
data class AppSettings(
    val profile: UserProfile = UserProfile(),
    val goals: Goals = Goals(),
    val stride: StrideSettings = StrideSettings(),
    val sensors: SensorSettings = SensorSettings(),
    val audio: AudioSettings = AudioSettings(),
    val health: HealthSettings = HealthSettings(),
    val dynamicColor: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val onboardingComplete: Boolean = false,
    val bedtimeEstimationEnabled: Boolean = false,
    val favoriteWorkoutIds: List<String> = emptyList(),
    val recentWorkoutIds: List<String> = emptyList(),
)
