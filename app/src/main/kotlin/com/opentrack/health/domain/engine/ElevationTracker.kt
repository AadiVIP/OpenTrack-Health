package com.opentrack.health.domain.engine

import kotlin.math.pow

/**
 * Barometer-first elevation gain with hysteresis. A 3 m threshold removes stair/pipe noise
 * while still crediting every real climb. GPS altitude is used only as a fallback.
 */
class ElevationTracker(
    private val hysteresisM: Double = 3.0,
) {
    private var referenceAltitude: Double? = null
    private var smoothedAltitude: Double? = null
    private var gainedM: Double = 0.0
    private var lastSourceWasBarometer = false

    val elevationGainM: Double get() = gainedM
    val currentAltitudeM: Double? get() = smoothedAltitude

    fun reset() {
        referenceAltitude = null
        smoothedAltitude = null
        gainedM = 0.0
        lastSourceWasBarometer = false
    }

    fun add(altitudeM: Double?, fromBarometer: Boolean): Double {
        if (altitudeM == null || !altitudeM.isFinite() || altitudeM < -500.0 || altitudeM > 9000.0) {
            return gainedM
        }
        // Do not mix barometric and GPS altitude in one reference series.
        if (smoothedAltitude != null && fromBarometer != lastSourceWasBarometer) {
            smoothedAltitude = altitudeM
            referenceAltitude = altitudeM
            lastSourceWasBarometer = fromBarometer
            return gainedM
        }
        lastSourceWasBarometer = fromBarometer
        smoothedAltitude = smoothedAltitude?.let { it + 0.25 * (altitudeM - it) } ?: altitudeM
        val reference = referenceAltitude ?: smoothedAltitude!!.also { referenceAltitude = it }
        val delta = smoothedAltitude!! - reference
        if (delta >= hysteresisM) {
            gainedM += delta
            referenceAltitude = smoothedAltitude
        } else if (delta <= -hysteresisM) {
            referenceAltitude = smoothedAltitude
        }
        return gainedM
    }

    companion object {
        /** International barometric formula. Sea-level pressure is passed in hPa. */
        fun pressureToAltitudeMeters(pressureHpa: Float, seaLevelHpa: Double = 1013.25): Double {
            if (pressureHpa <= 0f) return 0.0
            return 44_330.0 * (1.0 - (pressureHpa / seaLevelHpa).pow(0.1903))
        }
    }
}
