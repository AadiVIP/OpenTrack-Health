package com.opentrack.health.domain.engine

import kotlin.math.pow

/**
 * Elevation gain for a live recording, barometer first and GPS as the fallback.
 *
 * The barometer is trusted directly: it has centimetre resolution and no cold-start cliff, so a
 * simple hysteresis deadband is all it needs. GPS altitude is a different animal — it can arrive
 * with a −105 m first fix and then jitter by metres — so it is routed through [ElevationFilter],
 * which rejects impossible vertical jumps, warms up, median-smooths and only then accumulates.
 *
 * The two series are kept apart instead of being blended into one reference, because switching
 * a reference altitude between a barometer and a GPS reading manufactures a climb out of the
 * offset between them.
 */
class ElevationTracker(
    private val hysteresisM: Double = 3.0,
) {
    private var referenceAltitude: Double? = null
    private var smoothedAltitude: Double? = null
    private var gainedM = 0.0
    private var lastSourceWasBarometer = false
    private var barometerSeen = false

    /** GPS-only pipeline, with the cold-start and jitter guards the raw deltas never had. */
    private val gpsFilter = ElevationFilter(deadbandM = maxOf(hysteresisM, 3.5))

    val elevationGainM: Double
        get() = if (barometerSeen) gainedM else gpsFilter.elevationGainM

    /** Altitude shown in the live readout; the GPS filter is smoother when no barometer exists. */
    val currentAltitudeM: Double?
        get() = if (barometerSeen) smoothedAltitude else gpsFilter.smoothedAltitudeM ?: smoothedAltitude

    fun reset() {
        referenceAltitude = null
        smoothedAltitude = null
        gainedM = 0.0
        lastSourceWasBarometer = false
        barometerSeen = false
        gpsFilter.reset()
    }

    /**
     * Feeds one altitude sample.
     *
     * @param timestampMs wall-clock time of the sample. GPS samples need it for the warm-up and
     *   vertical-speed gates; barometer samples ignore it.
     */
    fun add(
        altitudeM: Double?,
        fromBarometer: Boolean,
        timestampMs: Long = System.currentTimeMillis(),
        horizontalAccuracyM: Double = 0.0,
    ): Double {
        if (!fromBarometer) {
            // GPS path: the filter owns trust, smoothing and hysteresis.
            gpsFilter.add(
                timestampMs = timestampMs,
                altitudeM = altitudeM,
                horizontalAccuracyM = horizontalAccuracyM,
            )
            return elevationGainM
        }
        if (altitudeM == null || !altitudeM.isFinite() || altitudeM < -500.0 || altitudeM > 9000.0) {
            return elevationGainM
        }
        // Do not mix barometric and GPS altitude in one reference series.
        if (smoothedAltitude != null && !lastSourceWasBarometer) {
            smoothedAltitude = altitudeM
            referenceAltitude = altitudeM
            lastSourceWasBarometer = true
            barometerSeen = true
            return elevationGainM
        }
        lastSourceWasBarometer = true
        barometerSeen = true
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
