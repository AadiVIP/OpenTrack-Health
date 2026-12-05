package com.opentrack.health.domain.engine

/**
 * Which sensor the elevation numbers came from.
 *
 * The distinction is not cosmetic: a barometer measures pressure changes with centimetre
 * resolution and no cold start, so it can be trusted almost raw. A GPS altitude fix arrives with
 * a wandering datum, a vertical error bar two to five times its horizontal one, and — on this
 * hardware — a −105 m first sample. Treating the two the same is what produced 75 m of climb on
 * a flat 1.73 km walk.
 */
enum class ElevationSource {
    /** Barometric altimeter. Narrow deadband, no warm-up, no distance gating. */
    BAROMETER,

    /** GPS altitude only. Heavy smoothing, distance gating and a wide deadband. */
    GPS,
    ;

    companion object {
        /** Parses a persisted source, falling back to [GPS] for rows written before this existed. */
        fun fromStorage(raw: String?): ElevationSource =
            entries.firstOrNull { it.name.equals(raw.orEmpty(), ignoreCase = true) } ?: GPS
    }
}

/**
 * Altitude, cleaned before anyone is allowed to call it "elevation gain".
 *
 * A flat 1.58 km city walk reported 241 m of climb, because the first fix carried a −105 m
 * altitude that snapped to 0 m a second later — 105 m of instant "climb" — and then the
 * remaining points jittered by a couple of metres each, which a naive delta accumulator counts
 * every single time. A later 1.73 km walk still reported 75 m, because ±12 m of slow multipath
 * wave survives a median filter and an EMA that both live in the time domain.
 *
 * The pipeline, in this order:
 *  1. reject samples that cannot be trusted — bad horizontal or vertical accuracy, impossible
 *     vertical speed, impossible terrain slope, and (GPS only) a cold-start cliff,
 *  2. wait until the wearer has moved [distanceGateM] horizontally, because a phone sitting
 *     still has an altitude that wanders while a walking one drifts in a direction,
 *  3. median-filter the raw series so a single wild sample cannot move the signal,
 *  4. smooth it **once**, with whichever smoother the data supports: a distance-domain low-pass
 *     when cumulative travel is known, or a time-domain EMA when it is not. Never both — chaining
 *     them compounds the lag, and a real 35 m climb then reads 24 m,
 *  5. accumulate gain only when the net move exceeds a hysteresis deadband.
 *
 * The low-pass is the step that actually kills a multipath wave: a 300 m oscillation is a wave, a
 * monotone 300 m climb is a hill, and only *frequency* separates them — the amplitude is
 * identical. Filtering in the distance domain puts the cut-off at a wavelength in metres, which is
 * the physical property of the artefact rather than an accident of how fast the wearer walked.
 *
 * The barometer path shares 3–5. It skips 1–2 because pressure does not care how far you walked,
 * and its samples carry no cumulative distance, so the low-pass is inert and the EMA carries the
 * series. That is deliberate — averaging a staircase as hard as a GPS track would flatten a real
 * flight of stairs into nothing.
 *
 * Pure Kotlin so the cold-start jump, the flat-ground wave and a real climb are all
 * unit-testable, and so live recording, per-split breakdown, the trim preview, the elevation
 * chart and the Health Connect payload share one implementation.
 */
class ElevationFilter(
    /** Sensor the series came from. Selects every default below. */
    val source: ElevationSource = ElevationSource.GPS,
    /**
     * Net climb must exceed this before any of it is credited.
     *
     * 3.0 m barometrically, roughly one floor, small enough that a staircase is not lost.
     * 8.0 m for GPS, which is what Strava and Garmin use without a barometric altimeter —
     * below that, multipath noise outweighs real terrain.
     */
    private val deadbandM: Double = if (source == ElevationSource.BAROMETER) BAROMETER_DEADBAND_M else GPS_DEADBAND_M,
    /** Altitude is ignored for this long after the first accepted fix. GPS only. */
    private val warmUpMs: Long = if (source == ElevationSource.BAROMETER) 0L else GPS_WARM_UP_MS,
    /** A vertical move faster than this is a GPS artefact, not a hill. */
    private val maxVerticalSpeedMps: Double =
        if (source == ElevationSource.BAROMETER) 1_000.0 else 5.0,
    /** Horizontal accuracy worse than this means the altitude is guesswork. */
    private val maxHorizontalAccuracyM: Double =
        if (source == ElevationSource.BAROMETER) 1_000.0 else 30.0,
    /** When the fix reports vertical accuracy, it must be at least this good. */
    private val maxVerticalAccuracyM: Double =
        if (source == ElevationSource.BAROMETER) 1_000.0 else 18.0,
    /**
     * Rolling median width on the **distance** path. Eleven samples flattens a multipath wave
     * without losing the shape of a hill. Unused when travel is unknown — that path has its own,
     * narrower window because the EMA is doing the smoothing there.
     */
    private val medianWindow: Int = GPS_MEDIAN_WINDOW,
    /** EMA weight for the median series, used only when travel is unknown. */
    private val emaAlpha: Double = if (source == ElevationSource.BAROMETER) 0.25 else EMA_ALPHA,
    /**
     * Altitude is only evaluated after this much horizontal travel. Zero disables the gate, which
     * is right for a barometer and also for a stored track with no distance column.
     */
    private val distanceGateM: Double =
        if (source == ElevationSource.BAROMETER) 0.0 else GPS_DISTANCE_GATE_M,
    /**
     * Low-pass length in **metres of travel**. An oscillation with a period near this is
     * attenuated; a climb spread over it is passed almost intact. Zero, or a sample with no
     * cumulative distance, disables it and hands the series to the EMA instead.
     */
    private val lowPassMeters: Double =
        if (source == ElevationSource.BAROMETER) 0.0 else GPS_LOW_PASS_M,
    /**
     * Terrain steeper than this gradient is a GPS artefact, not a hill. 0.35 is a 19° slope:
     * steeper than any route a phone records, well under the vertical cliffs multipath invents.
     */
    private val maxSlope: Double =
        if (source == ElevationSource.BAROMETER) Double.POSITIVE_INFINITY else 0.35,
) {
    private val window = ArrayDeque<Double>(medianWindow.coerceAtLeast(1))
    private var ema: Double? = null
    private var lowPass: Double? = null
    /** The value most recently handed to the gain accumulator, for the live readout. */
    private var lastSignalM: Double? = null
    private var lowPassDistanceM = 0.0
    private var referenceAltitude: Double? = null
    private var lastAcceptedAltitude: Double? = null
    private var lastAcceptedTimeMs: Long = 0L
    private var lastAcceptedDistanceM = -1.0
    private var lastEvaluatedDistanceM = -1.0
    private var firstAcceptedTimeMs = 0L
    private var gainedM = 0.0
    private var accepted = false
    private var warmedUp = false
    /** A rejected altitude awaiting confirmation by the next sample. */
    private var pendingAltitude: Double? = null
    private var pendingTimeMs = 0L

    val elevationGainM: Double get() = gainedM

    /** The smoothed altitude most recently produced, for the live altitude readout and the chart. */
    val smoothedAltitudeM: Double? get() = lastSignalM

    /** True when the last [add] sample survived the trust gates and advanced the filter. */
    val sampleAccepted: Boolean get() = accepted

    fun reset() {
        window.clear()
        ema = null
        lowPass = null
        lastSignalM = null
        lowPassDistanceM = 0.0
        referenceAltitude = null
        lastAcceptedAltitude = null
        lastAcceptedTimeMs = 0L
        lastAcceptedDistanceM = -1.0
        lastEvaluatedDistanceM = -1.0
        firstAcceptedTimeMs = 0L
        gainedM = 0.0
        accepted = false
        warmedUp = false
        pendingAltitude = null
        pendingTimeMs = 0L
    }

    /**
     * Feeds one sample and returns the running gain.
     *
     * @param horizontalAccuracyM GPS accuracy in metres; non-positive means "not reported", which
     *   is treated as usable because many devices omit it on the first fix.
     * @param verticalAccuracyM reported vertical accuracy, or null when the platform omits it.
     * @param distanceM cumulative horizontal distance at this sample. Zero means "unknown", which
     *   disables both the distance gate and the distance low-pass rather than rejecting anything.
     */
    fun add(
        timestampMs: Long,
        altitudeM: Double?,
        horizontalAccuracyM: Double = 0.0,
        verticalAccuracyM: Double? = null,
        distanceM: Double = 0.0,
    ): Double {
        accepted = false
        if (altitudeM == null || !altitudeM.isFinite() || altitudeM < -500.0 || altitudeM > 9000.0) {
            return gainedM
        }
        if (horizontalAccuracyM > 0.0 && horizontalAccuracyM > maxHorizontalAccuracyM) return gainedM
        if (verticalAccuracyM != null && verticalAccuracyM > maxVerticalAccuracyM) return gainedM

        val hasDistance = distanceM > 0.0

        // Stationary altitude wanders; walked altitude drifts one way. Waiting for real travel
        // before reading the altimeter is what stops a phone on a table from logging a climb.
        if (hasDistance && distanceGateM > 0.0 && lastEvaluatedDistanceM >= 0.0 &&
            distanceM - lastEvaluatedDistanceM < distanceGateM
        ) {
            return gainedM
        }

        // A re-lock proposed by a rejected sample is honoured only once the *next* sample agrees.
        // That is what separates the −105 m cold-start cliff (the whole series really is at ground
        // level afterwards, so the new altitude is confirmed) from a one-off spike (the next
        // sample snaps back, so the proposal is thrown away and nothing is credited or plotted).
        val pending = pendingAltitude
        if (pending != null) {
            val dtSec = (timestampMs - pendingTimeMs) / 1000.0
            val agrees = dtSec > 0.0 &&
                kotlin.math.abs(altitudeM - pending) / dtSec <= maxVerticalSpeedMps
            pendingAltitude = null
            if (agrees) {
                rebase(timestampMs, altitudeM, distanceM)
                return gainedM
            }
        }

        // Reject impossible vertical motion — the −105 m cold-start cliff is a sub-second
        // "climb" of a hundred metres. The sample is dropped, and proposed as a new baseline
        // for the next sample to confirm or discard.
        val previousAltitude = lastAcceptedAltitude
        val previousTime = lastAcceptedTimeMs
        if (previousAltitude != null && timestampMs > previousTime) {
            val dtSec = (timestampMs - previousTime) / 1000.0
            if (dtSec > 0.0 && kotlin.math.abs(altitudeM - previousAltitude) / dtSec > maxVerticalSpeedMps) {
                pendingAltitude = altitudeM
                pendingTimeMs = timestampMs
                return gainedM
            }
        }

        // Terrain gate: a genuine 35 m climb over 600 m is a 6 % grade, while multipath can invent
        // a 40 m step over 15 m. Rejecting the slope — rather than rebasing on it — keeps one bad
        // fix from becoming the datum for everything after it.
        if (maxSlope.isFinite() && hasDistance && previousAltitude != null && lastAcceptedDistanceM >= 0.0) {
            val horizontal = distanceM - lastAcceptedDistanceM
            if (horizontal > 1.0 &&
                kotlin.math.abs(altitudeM - previousAltitude) / horizontal > maxSlope
            ) {
                return gainedM
            }
        }

        if (previousAltitude == null) firstAcceptedTimeMs = timestampMs
        lastAcceptedAltitude = altitudeM
        lastAcceptedTimeMs = timestampMs
        lastAcceptedDistanceM = distanceM
        if (hasDistance) lastEvaluatedDistanceM = distanceM
        accepted = true

        // Median: enough width to flatten a multipath wave without losing the shape of a hill.
        // Without a distance column the median is deliberately narrower, because the EMA below is
        // then doing the heavy smoothing and a wide median would only add lag.
        val useLowPass = lowPassMeters > 0.0 && hasDistance
        val width = if (useLowPass) medianWindow else TIME_DOMAIN_MEDIAN_WINDOW
        window.addLast(altitudeM)
        while (window.size > width) window.removeFirst()
        val median = window.sorted()[window.size / 2]

        // Two smoothers, never both. The distance-domain low-pass is the right tool when travel is
        // known: it attenuates an oscillation by wavelength instead of by wall-clock time, which is
        // the only thing that separates a ±12 m multipath wave from a real climb. Where travel is
        // unknown (a barometer, or a stored track with no distance) the low-pass is inert and the
        // time-domain EMA carries the series, exactly as it did before distance gating existed.
        val signal = if (useLowPass) {
            val travel = (distanceM - lowPassDistanceM).coerceAtLeast(0.0)
            lowPassDistanceM = distanceM
            val weight = (travel / lowPassMeters).coerceAtMost(1.0)
            val previous = lowPass
            val next = if (previous == null) median else previous + weight * (median - previous)
            lowPass = next
            next
        } else {
            lowPass = null
            ema = ema?.let { it + emaAlpha * (median - it) } ?: median
            ema
        } ?: return gainedM
        lastSignalM = signal

        // Warm-up: the first few seconds of any GPS track are the least trustworthy, and on this
        // hardware they were where the cliff lived. Gain is not accumulated, but the reference is
        // still tracked so the series is primed once the window closes.
        if (!warmedUp && timestampMs - firstAcceptedTimeMs < warmUpMs) {
            referenceAltitude = signal
            return gainedM
        }
        warmedUp = true

        val reference = referenceAltitude ?: signal.also { referenceAltitude = it }
        val delta = signal - reference
        if (delta >= deadbandM) {
            gainedM += delta
            referenceAltitude = signal
        } else if (delta <= -deadbandM) {
            referenceAltitude = signal
        }
        return gainedM
    }

    /**
     * Restarts the altitude series at a confirmed new sample.
     *
     * The running gain is kept — metres already climbed are real — but the baseline, the median
     * window, the EMA and the low-pass all move to the new altitude, so the jump itself
     * contributes nothing and does not poison the next few samples.
     */
    private fun rebase(timestampMs: Long, altitudeM: Double, distanceM: Double) {
        window.clear()
        window.addLast(altitudeM)
        ema = altitudeM
        lowPass = altitudeM
        lastSignalM = altitudeM
        referenceAltitude = altitudeM
        lastAcceptedAltitude = altitudeM
        lastAcceptedTimeMs = timestampMs
        lastAcceptedDistanceM = distanceM
        lowPassDistanceM = distanceM
        if (distanceM > 0.0) lastEvaluatedDistanceM = distanceM
        accepted = true
        pendingAltitude = null
        // A re-lock inside the warm-up restarts the warm-up too; after it, the climb so far is
        // trusted and only the series is reset.
        if (!warmedUp) firstAcceptedTimeMs = timestampMs
    }

    companion object {
        /**
         * EMA weight for the median series on the distance-less path.
         *
         * A barometer series and a stored track with no distance column both land here. Chosen so
         * a staircase converges in a few samples instead of being flattened into nothing.
         */
        const val EMA_ALPHA = 0.3

        /** Distance to clear before the next altitude reading is evaluated. */
        const val GPS_DISTANCE_GATE_M = 15.0

        /** Low-pass length in metres of travel; waves near this period are attenuated. */
        const val GPS_LOW_PASS_M = 150.0

        /** Median width when travel is known. */
        const val GPS_MEDIAN_WINDOW = 11

        /**
         * Median width for a distance-less series.
         *
         * Five, because the EMA is the smoother in that path and a wide median would only add lag
         * to a series that already has none of the distance information a low-pass needs.
         */
        const val TIME_DOMAIN_MEDIAN_WINDOW = 5

        /** Hysteresis for a barometric series: one floor, roughly. */
        const val BAROMETER_DEADBAND_M = 3.0

        /** Hysteresis for a GPS-only series, matching non-barometric Strava/Garmin behaviour. */
        const val GPS_DEADBAND_M = 8.0

        /** GPS altitude is untrustworthy for the first few seconds after a cold fix. */
        const val GPS_WARM_UP_MS = 4_000L

        /** Metres of climb that count as one floor, for `FloorsClimbedRecord`. */
        const val METRES_PER_FLOOR = 3.0

        /**
         * Cleans a whole altitude series in one pass and returns the smoothed value per input
         * sample, or null where the sample was rejected or still inside the warm-up window.
         *
         * Used by the detail screen, the elevation chart and the trim preview so the plotted
         * profile and the reported gain come from exactly the same numbers. Warm-up samples are
         * reported as null on purpose: the chart then starts where the data becomes trustworthy,
         * instead of drawing the cliff that started this whole bug.
         *
         * The deadband and warm-up are taken from [source] rather than exposed as parameters — the
         * two profiles are not independently tunable without producing a chart that disagrees with
         * the number printed above it.
         */
        fun smooth(
            samples: List<ElevationSample>,
            source: ElevationSource = ElevationSource.GPS,
        ): List<Double?> {
            val filter = ElevationFilter(source = source)
            val out = ArrayList<Double?>(samples.size)
            samples.forEach { sample ->
                filter.add(
                    timestampMs = sample.timestampMs,
                    altitudeM = sample.altitudeM,
                    horizontalAccuracyM = sample.accuracyM,
                    verticalAccuracyM = sample.verticalAccuracyM,
                    distanceM = sample.distanceM,
                )
                out.add(if (filter.sampleAccepted && filter.warmedUp) filter.smoothedAltitudeM else null)
            }
            return out
        }

        /**
         * The authoritative batch computation: runs the streaming filter over the whole series
         * and returns the gain it produces.
         *
         * Deliberately not "smooth, then accumulate": the running filter already holds the
         * reference altitude and the hysteresis state, and re-accumulating over an
         * already-smoothed series loses that, which is worth a few metres on a long climb. One
         * filter, one answer, whether the caller is live or replaying a stored track.
         */
        fun computeGain(
            samples: List<ElevationSample>,
            source: ElevationSource = ElevationSource.GPS,
        ): Double {
            val filter = ElevationFilter(source = source)
            samples.forEach { sample ->
                filter.add(
                    timestampMs = sample.timestampMs,
                    altitudeM = sample.altitudeM,
                    horizontalAccuracyM = sample.accuracyM,
                    verticalAccuracyM = sample.verticalAccuracyM,
                    distanceM = sample.distanceM,
                )
            }
            return filter.elevationGainM
        }

        /**
         * Accumulates gain from an already-smoothed series using the same hysteresis rule the
         * streaming filter uses. This is what keeps a split's climb consistent with the total,
         * and what replays a barometric series that was filtered live.
         */
        fun accumulateGain(
            smoothed: List<Double?>,
            deadbandM: Double = GPS_DEADBAND_M,
        ): Double {
            var gained = 0.0
            var reference: Double? = null
            smoothed.forEach { value ->
                if (value == null || !value.isFinite()) return@forEach
                val current = reference
                if (current == null) {
                    reference = value
                    return@forEach
                }
                val delta = value - current
                if (delta >= deadbandM) {
                    gained += delta
                    reference = value
                } else if (delta <= -deadbandM) {
                    reference = value
                }
            }
            return gained
        }

        /** Floors climbed, from a barometric gain. Sub-floor noise credits nothing. */
        fun floorsFromGain(gainM: Double): Double =
            if (!gainM.isFinite() || gainM <= 0.0) 0.0 else gainM / METRES_PER_FLOOR
    }
}

/** One raw altitude observation, in the shape every caller already has. */
data class ElevationSample(
    val timestampMs: Long,
    val altitudeM: Double?,
    val accuracyM: Double = 0.0,
    val verticalAccuracyM: Double? = null,
    /** Cumulative horizontal distance at this sample; 0.0 disables distance gating. */
    val distanceM: Double = 0.0,
)
