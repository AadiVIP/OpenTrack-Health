package com.opentrack.health.domain.engine

import kotlin.math.pow

/**
 * Elevation gain for a live recording, barometer first and GPS as the fallback.
 *
 * Both paths run through [ElevationFilter] — the barometer one with
 * [ElevationSource.BAROMETER], the GPS one with [ElevationSource.GPS]. The two filters are kept
 * as separate instances rather than blended, because moving a reference altitude from a
 * barometric reading to a GPS one manufactures a climb out of the offset between the two datums.
 *
 * The barometer filter is trusted almost raw (3 m deadband, no warm-up, no distance gate): pressure
 * has centimetre resolution and no cold-start cliff. The GPS filter gets the full treatment — 8 m
 * deadband, distance gate, distance low-pass — because raw GPS altitude produced 75 m of climb on a
 * flat 1.73 km walk.
 *
 * Once a barometer sample has been accepted the source latches to [ElevationSource.BAROMETER] for
 * the rest of the session. That latch is what keeps Health Connect floor counting honest: floors
 * are only ever published when the number genuinely came from pressure.
 */
class ElevationTracker {
    /** GPS-only pipeline, with the cold-start, wave and jitter guards raw deltas never had. */
    private val gpsFilter = ElevationFilter(source = ElevationSource.GPS)

    /** Barometric pipeline. Same class, different profile — one implementation, two tunings. */
    private val barometerFilter = ElevationFilter(source = ElevationSource.BAROMETER)

    private var barometerSeen = false

    /** The sensor the reported gain actually came from. */
    val elevationSource: ElevationSource
        get() = if (barometerSeen) ElevationSource.BAROMETER else ElevationSource.GPS

    /** True once a pressure sample has been accepted, which gates floor counting. */
    val barometerActive: Boolean get() = barometerSeen

    val elevationGainM: Double
        get() = if (barometerSeen) barometerFilter.elevationGainM else gpsFilter.elevationGainM

    /** Floors climbed from the barometric gain; zero whenever the source is GPS. */
    val floorsClimbed: Double
        get() = if (barometerSeen) ElevationFilter.floorsFromGain(barometerFilter.elevationGainM) else 0.0

    /** Altitude for the live readout, from whichever filter is driving the session. */
    val currentAltitudeM: Double?
        get() = if (barometerSeen) {
            barometerFilter.smoothedAltitudeM ?: gpsFilter.smoothedAltitudeM
        } else {
            gpsFilter.smoothedAltitudeM
        }

    fun reset() {
        gpsFilter.reset()
        barometerFilter.reset()
        barometerSeen = false
    }

    /**
     * Feeds one altitude sample.
     *
     * @param timestampMs wall-clock time of the sample. The GPS filter needs it for its warm-up,
     *   vertical-speed and slope gates; the barometer profile ignores it.
     * @param distanceM cumulative horizontal distance, used by the GPS distance gate and the
     *   distance low-pass. Pass 0.0 when it is unknown.
     * @param verticalAccuracyM reported vertical accuracy, or null when the platform omits it.
     */
    fun add(
        altitudeM: Double?,
        fromBarometer: Boolean,
        timestampMs: Long = System.currentTimeMillis(),
        horizontalAccuracyM: Double = 0.0,
        verticalAccuracyM: Double? = null,
        distanceM: Double = 0.0,
    ): Double {
        if (fromBarometer) {
            // Only latch once a sample actually advanced the barometer series. A registered
            // listener that never fires must not claim the session, or elevation would be lost.
            barometerFilter.add(
                timestampMs = timestampMs,
                altitudeM = altitudeM,
                horizontalAccuracyM = horizontalAccuracyM,
                verticalAccuracyM = verticalAccuracyM,
                distanceM = distanceM,
            )
            if (barometerFilter.sampleAccepted) barometerSeen = true
            return elevationGainM
        }
        gpsFilter.add(
            timestampMs = timestampMs,
            altitudeM = altitudeM,
            horizontalAccuracyM = horizontalAccuracyM,
            verticalAccuracyM = verticalAccuracyM,
            distanceM = distanceM,
        )
        return elevationGainM
    }

    companion object {
        /**
         * Barometric formula. Sea-level pressure is passed in hPa.
         *
         * The same equation `SensorManager.getAltitude` implements, kept here so the conversion is
         * pure and unit-testable rather than requiring an Android stub in the test.
         */
        fun pressureToAltitudeMeters(pressureHpa: Float, seaLevelHpa: Double = 1013.25): Double {
            if (pressureHpa <= 0f) return 0.0
            return 44_330.0 * (1.0 - (pressureHpa / seaLevelHpa).pow(0.1903))
        }
    }
}
