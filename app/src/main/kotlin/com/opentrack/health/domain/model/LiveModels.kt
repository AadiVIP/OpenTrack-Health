package com.opentrack.health.domain.model

import androidx.compose.runtime.Immutable

/** The explicit live GPS state machine shown in the workout UI and notification. */
enum class LocationPhase {
    DISABLED,

    /**
     * Coarse location is granted but fine is not, which is what "Use precise location" switched
     * off looks like. GPS_PROVIDER then delivers nothing at all, forever, with no error — the
     * single most confusing failure mode on Android 12+.
     */
    PRECISE_LOCATION_OFF,
    ACQUIRING,
    LOCKED,
    WEAK_PEDOMETER_FALLBACK;

    val label: String
        get() = when (this) {
            DISABLED -> "Location disabled"
            PRECISE_LOCATION_OFF -> "Precise location disabled"
            ACQUIRING -> "Getting location"
            LOCKED -> "Location locked"
            WEAK_PEDOMETER_FALLBACK -> "Pedometer fallback"
        }
}

@Immutable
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
        phase == LocationPhase.PRECISE_LOCATION_OFF -> "Precise location disabled — tap to enable"
        // A weak fix is reported while acquiring instead of being swallowed. Seeing
        // "(±42m • 4/14 sats)" tells the user the chip is receiving indoor fixes; seeing nothing
        // at all looks identical to a completely dead receiver.
        phase == LocationPhase.ACQUIRING -> when {
            accuracyMeters != null && accuracyMeters.isFinite() ->
                "Acquiring (±${accuracyMeters.toInt()}m • ${satellitesLabel})"
            satellitesVisible > 0 -> "Acquiring (searching • ${satellitesLabel})"
            else -> "Acquiring (no satellites yet)"
        }
        phase == LocationPhase.LOCKED -> "Location locked (±${(accuracyMeters ?: 0f).toInt()}m)"
        else -> "Pedometer fallback"
    }

    /** True when the one-tap fix is a trip to App Location Settings. */
    val needsPreciseLocation: Boolean get() = phase == LocationPhase.PRECISE_LOCATION_OFF

    companion object {
        const val SOURCE_AWAITING_VISIBILITY = "waiting for the app to be opened"
    }
}

enum class DistanceSource {
    GPS,
    PEDOMETER,
    NONE,
    ESTIMATED_STEPS;

    /** Short, lowercase label for the "Distance • gps" line. */
    fun displayName(): String = when (this) {
        GPS -> "GPS"
        PEDOMETER -> "pedometer"
        ESTIMATED_STEPS -> "estimated steps"
        NONE -> "waiting"
    }
}

@Immutable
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
