package com.opentrack.health.domain.model

/** The explicit live GPS state machine shown in the workout UI and notification. */
enum class LocationPhase {
    DISABLED,
    ACQUIRING,
    LOCKED,
    WEAK_PEDOMETER_FALLBACK;

    val label: String
        get() = when (this) {
            DISABLED -> "Location disabled"
            ACQUIRING -> "Getting location"
            LOCKED -> "Location locked"
            WEAK_PEDOMETER_FALLBACK -> "Pedometer fallback"
        }
}

data class LocationState(
    val phase: LocationPhase = LocationPhase.DISABLED,
    val satellitesUsed: Int = 0,
    val satellitesVisible: Int = 0,
    val accuracyMeters: Float? = null,
    val source: String = "none",
    val lastFixAgeMs: Long? = null,
    val providerEnabled: Boolean = false,
    val permissionGranted: Boolean = false,
) {
    val satellitesLabel: String get() = "$satellitesUsed/$satellitesVisible sats"

    /**
     * Android 14 will not grant while-in-use location to a service whose start came from the
     * background, so a detected workout runs on the pedometer until the app is opened.
     */
    val awaitingVisibility: Boolean get() = source == SOURCE_AWAITING_VISIBILITY

    fun displayLabel(nowMs: Long = System.currentTimeMillis()): String = when {
        awaitingVisibility && phase == LocationPhase.DISABLED ->
            "Steps only until the app is opened"
        phase == LocationPhase.DISABLED -> "Location disabled"
        phase == LocationPhase.ACQUIRING -> "Getting location (${satellitesLabel})"
        phase == LocationPhase.LOCKED -> "Location locked (±${(accuracyMeters ?: 0f).toInt()}m)"
        else -> "Pedometer fallback"
    }

    companion object {
        const val SOURCE_AWAITING_VISIBILITY = "waiting for the app to be opened"
    }
}

enum class DistanceSource { GPS, PEDOMETER, NONE, ESTIMATED_STEPS }

data class LiveWorkoutState(
    val sessionId: String? = null,
    val workoutId: String = "",
    val workoutName: String = "",
    val reliabilityTier: ReliabilityTier = ReliabilityTier.LOW,
    val running: Boolean = false,
    val paused: Boolean = false,
    val autoStarted: Boolean = false,
    val startTimeMs: Long = 0L,
    val activeDurationMs: Long = 0L,
    val distanceMeters: Double = 0.0,
    val steps: Long = 0L,
    val cadenceSpm: Double = 0.0,
    val speedMps: Double = 0.0,
    val paceSecPerKm: Double = 0.0,
    val activeCalories: Double = 0.0,
    val totalCalories: Double = 0.0,
    val elevationGainM: Double = 0.0,
    val currentAltitudeM: Double? = null,
    val location: LocationState = LocationState(),
    val distanceSource: DistanceSource = DistanceSource.NONE,
    val stepsEstimated: Boolean = false,
    val autoPaused: Boolean = false,
    val gpsPoints: Int = 0,
    val sensorMessage: String? = null,
)
