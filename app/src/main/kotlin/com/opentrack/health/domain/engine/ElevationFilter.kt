package com.opentrack.health.domain.engine

/**
 * GPS altitude, cleaned before anyone is allowed to call it "elevation gain".
 *
 * A flat 1.58 km city walk reported 241 m of climb, because the first fix carried a −105 m
 * altitude that snapped to 0 m a second later — 105 m of instant "climb" — and then the
 * remaining points jittered by a couple of metres each, which a naive delta accumulator counts
 * every single time.
 *
 * The fix is the same pipeline Strava and Garmin use, in this order:
 *  1. reject samples that cannot be trusted (bad accuracy, cold start, impossible vertical speed),
 *  2. median-filter the raw series so a single wild sample cannot move the signal,
 *  3. EMA-smooth the median series,
 *  4. accumulate gain only when the net move exceeds a hysteresis deadband.
 *
 * Pure Kotlin so the cold-start jump and the flat-ground jitter are both unit-testable, and so
 * live recording, the per-split breakdown and the trim preview can share one implementation.
 */
class ElevationFilter(
    /** Net climb must exceed this before any of it is credited. 3.5 m is the usual GPS value. */
    private val deadbandM: Double = 3.5,
    /** Altitude is ignored for this long after the first accepted fix. */
    private val warmUpMs: Long = 4_000L,
    /** A vertical move faster than this is a GPS artefact, not a hill. */
    private val maxVerticalSpeedMps: Double = 5.0,
    /** Horizontal accuracy worse than this means the altitude is guesswork. */
    private val maxHorizontalAccuracyM: Double = 30.0,
    /** When the fix reports vertical accuracy, it must be at least this good. */
    private val maxVerticalAccuracyM: Double = 25.0,
    /** Rolling median width. Five rejects a single spike without flattening real hills. */
    private val medianWindow: Int = 5,
) {
    private val window = ArrayDeque<Double>(medianWindow)
    private var ema: Double? = null
    private var referenceAltitude: Double? = null
    private var lastAcceptedAltitude: Double? = null
    private var lastAcceptedTimeMs: Long = 0L
    private var firstAcceptedTimeMs = 0L
    private var gainedM = 0.0
    private var accepted = false
    private var warmedUp = false
    /** A rejected altitude awaiting confirmation by the next sample. */
    private var pendingAltitude: Double? = null
    private var pendingTimeMs: Long = 0L

    val elevationGainM: Double get() = gainedM

    /** The smoothed altitude most recently produced, for the live altitude readout. */
    val smoothedAltitudeM: Double? get() = ema

    /** True when the last [add] sample survived the trust gates and advanced the filter. */
    val sampleAccepted: Boolean get() = accepted

    fun reset() {
        window.clear()
        ema = null
        referenceAltitude = null
        lastAcceptedAltitude = null
        lastAcceptedTimeMs = 0L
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
     */
    fun add(
        timestampMs: Long,
        altitudeM: Double?,
        horizontalAccuracyM: Double = 0.0,
        verticalAccuracyM: Double? = null,
    ): Double {
        accepted = false
        if (altitudeM == null || !altitudeM.isFinite() || altitudeM < -500.0 || altitudeM > 9000.0) {
            return gainedM
        }
        if (horizontalAccuracyM > 0.0 && horizontalAccuracyM > maxHorizontalAccuracyM) return gainedM
        if (verticalAccuracyM != null && verticalAccuracyM > maxVerticalAccuracyM) return gainedM

        // A re-lock that was proposed by a rejected sample is only honoured once the *next*
        // sample agrees with it. That is what separates the −105 m cold-start cliff (the whole
        // series really is at ground level afterwards, so the new altitude is confirmed) from a
        // one-off spike (the next sample snaps back, so the proposal is thrown away and nothing
        // is credited or plotted).
        val pending = pendingAltitude
        if (pending != null) {
            val dtSec = (timestampMs - pendingTimeMs) / 1000.0
            val agrees = dtSec > 0.0 &&
                kotlin.math.abs(altitudeM - pending) / dtSec <= maxVerticalSpeedMps
            pendingAltitude = null
            if (agrees) {
                rebase(timestampMs, altitudeM)
                return gainedM
            }
        }

        // Reject impossible vertical motion — the −105 m cold-start cliff is a sub-second
        // "climb" of a hundred metres. The sample is dropped rather than accepted, and proposed
        // as a new baseline for the next sample to confirm or discard.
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
        if (previousAltitude == null) firstAcceptedTimeMs = timestampMs
        lastAcceptedAltitude = altitudeM
        lastAcceptedTimeMs = timestampMs
        accepted = true

        // Median first: one outlier among five samples cannot move the median at all.
        window.addLast(altitudeM)
        while (window.size > medianWindow) window.removeFirst()
        val median = window.sorted()[window.size / 2]

        ema = ema?.let { it + EMA_ALPHA * (median - it) } ?: median
        val smoothed = ema ?: return gainedM

        // Warm-up: the first few seconds of any GPS track are the least trustworthy, and on this
        // hardware they were where the cliff lived. Gain is not accumulated, but the reference is
        // still tracked so the series is primed once the window closes.
        if (!warmedUp && timestampMs - firstAcceptedTimeMs < warmUpMs) {
            referenceAltitude = smoothed
            return gainedM
        }
        warmedUp = true

        val reference = referenceAltitude ?: smoothed.also { referenceAltitude = it }
        val delta = smoothed - reference
        if (delta >= deadbandM) {
            gainedM += delta
            referenceAltitude = smoothed
        } else if (delta <= -deadbandM) {
            referenceAltitude = smoothed
        }
        return gainedM
    }

    /**
     * Restarts the altitude series at a confirmed new sample.
     *
     * The running gain is kept — metres already climbed are real — but the baseline, the median
     * window and the EMA all move to the new altitude, so the jump itself contributes nothing and
     * does not poison the next few samples.
     */
    private fun rebase(timestampMs: Long, altitudeM: Double) {
        window.clear()
        window.addLast(altitudeM)
        ema = altitudeM
        referenceAltitude = altitudeM
        lastAcceptedAltitude = altitudeM
        lastAcceptedTimeMs = timestampMs
        accepted = true
        pendingAltitude = null
        // A re-lock inside the warm-up restarts the warm-up too; after it, the climb so far is
        // trusted and only the series is reset.
        if (!warmedUp) firstAcceptedTimeMs = timestampMs
    }

    companion object {
        /** EMA weight for the median series; 0.3 tracks a real hill within a few samples. */
        const val EMA_ALPHA = 0.3

        /**
         * Cleans a whole altitude series in one pass and returns the smoothed value per input
         * sample, or null where the sample was rejected or still inside the warm-up window.
         *
         * Used by the detail screen, the elevation chart and the trim preview so the plotted
         * profile and the reported gain come from exactly the same numbers. Warm-up samples are
         * reported as null on purpose: the chart then starts where the data becomes trustworthy,
         * instead of drawing the cliff that started this whole bug.
         */
        fun smooth(
            samples: List<ElevationSample>,
            deadbandM: Double = 3.5,
            warmUpMs: Long = 4_000L,
        ): List<Double?> {
            val filter = ElevationFilter(deadbandM = deadbandM, warmUpMs = warmUpMs)
            val out = ArrayList<Double?>(samples.size)
            samples.forEach { sample ->
                filter.add(
                    timestampMs = sample.timestampMs,
                    altitudeM = sample.altitudeM,
                    horizontalAccuracyM = sample.accuracyM,
                    verticalAccuracyM = sample.verticalAccuracyM,
                )
                out.add(if (filter.sampleAccepted && filter.warmedUp) filter.smoothedAltitudeM else null)
            }
            return out
        }

        /**
         * The authoritative batch computation: runs the streaming filter over the whole series
         * and returns the gain it produces.
         *
         * Deliberately not "smooth, then accumulate": the EMA converges from its first sample, and
         * re-accumulating over the already-smoothed series loses that convergence, which is worth
         * a few metres on a long climb. One filter, one answer, whether the caller is live or
         * replaying a stored track.
         */
        fun computeGain(
            samples: List<ElevationSample>,
            deadbandM: Double = 3.5,
            warmUpMs: Long = 4_000L,
        ): Double {
            val filter = ElevationFilter(deadbandM = deadbandM, warmUpMs = warmUpMs)
            samples.forEach { sample ->
                filter.add(
                    timestampMs = sample.timestampMs,
                    altitudeM = sample.altitudeM,
                    horizontalAccuracyM = sample.accuracyM,
                    verticalAccuracyM = sample.verticalAccuracyM,
                )
            }
            return filter.elevationGainM
        }

        /**
         * Accumulates gain from an already-smoothed series using the same hysteresis rule the
         * streaming filter uses. This is what keeps a split's climb consistent with the total.
         */
        fun accumulateGain(smoothed: List<Double?>, deadbandM: Double = 3.5): Double {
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
    }
}

/** One raw altitude observation, in the shape every caller already has. */
data class ElevationSample(
    val timestampMs: Long,
    val altitudeM: Double?,
    val accuracyM: Double = 0.0,
    val verticalAccuracyM: Double? = null,
)
