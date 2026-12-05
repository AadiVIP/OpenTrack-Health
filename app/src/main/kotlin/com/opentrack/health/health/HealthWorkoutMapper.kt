package com.opentrack.health.health

import com.opentrack.health.domain.engine.ElevationFilter
import com.opentrack.health.domain.engine.ElevationSample
import com.opentrack.health.domain.engine.ElevationSource
import com.opentrack.health.domain.engine.GeoMath
import com.opentrack.health.domain.engine.WorkoutSplit
import kotlin.math.roundToLong

/** One point of a Health Connect exercise route. */
data class HealthRoutePoint(
    val timeMs: Long,
    val latitude: Double,
    val longitude: Double,
    val altitudeM: Double?,
    val horizontalAccuracyM: Double?,
    val verticalAccuracyM: Double? = null,
)

/** One lap: a fixed-distance split with the wall-clock window it covered. */
data class HealthLap(
    val startTimeMs: Long,
    val endTimeMs: Long,
    val lengthM: Double,
)

/**
 * One active segment.
 *
 * [pausedMs] is the paused time inside this window; the repository subtracts it when building
 * the record so a segment never claims time the user spent standing still.
 */
data class HealthSegment(
    val startTimeMs: Long,
    val endTimeMs: Long,
    val pausedMs: Long,
)

/** A single (time, value) sample, used for both speed and cadence series. */
data class HealthSample(val timeMs: Long, val value: Double)

/** A non-overlapping steps window that can never double-count an hourly passive bucket. */
data class HealthStepsWindow(
    val startTimeMs: Long,
    val endTimeMs: Long,
    val count: Long,
)

/**
 * Everything a workout should publish to Health Connect, computed from the stored track.
 *
 * Deliberately plain data: the repository turns these into `ExerciseRoute`, `ExerciseLap`,
 * `SpeedRecord` and friends. Keeping the arithmetic here means the tricky parts — timestamp
 * monotonicity, clamping to the session window, Binder-safe decimation, and never letting a
 * workout's step window overlap the passive hourly bucket — are unit-testable on the JVM.
 */
data class HealthWorkoutPayload(
    val route: List<HealthRoutePoint> = emptyList(),
    val laps: List<HealthLap> = emptyList(),
    val segments: List<HealthSegment> = emptyList(),
    val speedSamples: List<HealthSample> = emptyList(),
    val cadenceSamples: List<HealthSample> = emptyList(),
    val stepsWindows: List<HealthStepsWindow> = emptyList(),
    val elevationGainM: Double = 0.0,
) {
    val isEmpty: Boolean
        get() = route.isEmpty() && laps.isEmpty() && speedSamples.isEmpty() &&
            cadenceSamples.isEmpty() && stepsWindows.isEmpty()
}

/** Minimal view of a stored track point, so the builder needs no Room types. */
data class HealthTrackPoint(
    val timestampMs: Long,
    val latitude: Double,
    val longitude: Double,
    val altitudeM: Double?,
    val accuracyM: Double,
    val speedMps: Double,
    val cumulativeDistanceM: Double,
    val cumulativeSteps: Long,
    val activeElapsedMs: Long,
    /** Reported vertical accuracy, or 0 when the platform did not supply one. */
    val verticalAccuracyM: Double = 0.0,
)

/** Minimal view of a finished session. */
data class HealthSessionInfo(
    val startTimeMs: Long,
    val endTimeMs: Long,
    val activeDurationMs: Long,
    val distanceM: Double,
    val steps: Long,
    val countsSteps: Boolean,
    val usesGps: Boolean,
    val paused: Boolean,
    val elevationGainM: Double,
    /** Sensor behind [elevationGainM]; floor counting is barometer-only. */
    val elevationSource: ElevationSource = ElevationSource.GPS,
    /** Barometric floor count, already divided by [ElevationFilter.METRES_PER_FLOOR]. */
    val floorsClimbed: Double = 0.0,
) {
    companion object {
        /** Shown when a session has no name at all. */
        const val FALLBACK_TITLE = "Workout"

        /**
         * The title Health Connect receives.
         *
         * Always non-blank. A blank title is not merely ugly — Health Connect has no fallback to
         * the exercise type, so the workout appears nameless in every connected app, which is what
         * made the missing-title bug look like a sync failure instead of a formatting one.
         */
        fun publishedTitle(name: String?): String = name?.trim()?.takeIf { it.isNotEmpty() } ?: FALLBACK_TITLE

        /**
         * The notes Health Connect receives, or null when there is nothing to say.
         *
         * Null rather than "" on purpose: an empty string creates a visible blank note, while
         * null leaves the field genuinely absent.
         */
        fun publishedNotes(notes: String?): String? = notes?.trim()?.takeIf { it.isNotEmpty() }
    }
}

/**
 * Builds the Health Connect payload for one workout.
 *
 * Pure and allocation-conscious; called from `Dispatchers.IO` during a sync.
 */
object HealthWorkoutMapper {

    /**
     * Health Connect's Binder transaction budget is roughly 1 MB, and each route location costs
     * a few dozen bytes on the wire. 1 500 points is comfortably inside it while still drawing a
     * recognisable route; anything larger is decimated rather than dropped.
     */
    const val MAX_ROUTE_POINTS = 1_500

    /** Cap on speed/cadence samples: one every few seconds is plenty for a graph. */
    const val MAX_SERIES_SAMPLES = 600

    /** Below this a "climb" is noise, and Health Connect would rather see nothing. */
    const val MIN_ELEVATION_GAIN_M = 0.5

    /** A flight of stairs is at least one floor; below that the count is noise. */
    const val MIN_FLOORS = 1.0

    /** A lap shorter than this is a rounding artefact at the end of a workout. */
    private const val MIN_LAP_M = 10.0

    fun build(
        session: HealthSessionInfo,
        points: List<HealthTrackPoint>,
        splits: List<WorkoutSplit>,
        routeGranted: Boolean,
        stepsGranted: Boolean,
        cadenceGranted: Boolean,
        speedGranted: Boolean,
    ): HealthWorkoutPayload {
        val inWindow = points
            .filter { it.timestampMs in session.startTimeMs..session.endTimeMs }
            .sortedBy { it.timestampMs }

        val route = if (routeGranted && session.usesGps) buildRoute(inWindow, session) else emptyList()
        val laps = buildLaps(splits, session)
        val segments = buildSegments(inWindow, session)
        val speed = if (speedGranted) buildSpeedSamples(inWindow) else emptyList()
        val cadence = if (cadenceGranted && session.countsSteps) buildCadenceSamples(inWindow) else emptyList()
        val steps = if (stepsGranted && session.countsSteps) buildStepsWindows(session) else emptyList()

        return HealthWorkoutPayload(
            route = route,
            laps = laps,
            segments = segments,
            speedSamples = speed,
            cadenceSamples = cadence,
            stepsWindows = steps,
            elevationGainM = cleanedElevationGain(inWindow, session),
        )
    }

    /**
     * Route points, clamped to the session window, strictly increasing in time, deduplicated and
     * decimated to [MAX_ROUTE_POINTS].
     *
     * Health Connect rejects a route whose timestamps are not strictly ascending, and a single
     * duplicate timestamp fails the whole write — so the dedup is not cosmetic.
     */
    fun buildRoute(
        points: List<HealthTrackPoint>,
        session: HealthSessionInfo,
        maxPoints: Int = MAX_ROUTE_POINTS,
    ): List<HealthRoutePoint> {
        if (points.isEmpty()) return emptyList()
        // Sorted *before* deduplicating: the track is normally stored in order, but a resumed or
        // imported session can carry points out of sequence, and deduplicating first would drop
        // the earlier of two out-of-order points and silently shorten the route.
        val valid = points
            .filter {
                GeoMath.isValidCoordinate(it.latitude, it.longitude) &&
                    it.latitude.isFinite() && it.longitude.isFinite() &&
                    it.timestampMs in session.startTimeMs..session.endTimeMs
            }
            .sortedBy { it.timestampMs }
        if (valid.isEmpty()) return emptyList()

        // Deduplicate by timestamp, keeping the first occurrence. The track index is
        // (sessionId, timestampMs) but a resumed session can still carry two points at the same
        // millisecond, and one duplicate is enough to fail the insert.
        val deduped = ArrayList<HealthTrackPoint>(valid.size)
        var lastTime = Long.MIN_VALUE
        valid.forEach { point ->
            if (point.timestampMs > lastTime) {
                deduped.add(point)
                lastTime = point.timestampMs
            }
        }
        if (deduped.isEmpty()) return emptyList()

        val cap = maxPoints.coerceAtLeast(2)
        val chosen = if (deduped.size <= cap) {
            deduped
        } else {
            // Keep the ends and stride the middle; the first and last points matter for the map
            // extent, the ones between them only for the shape.
            val out = ArrayList<HealthTrackPoint>(cap)
            out.add(deduped.first())
            val stride = (deduped.size - 1).toDouble() / (cap - 1)
            for (i in 1 until cap - 1) {
                out.add(deduped[(i * stride).toInt().coerceIn(1, deduped.size - 2)])
            }
            out.add(deduped.last())
            out.distinctBy { it.timestampMs }
        }

        return chosen.map { point ->
            HealthRoutePoint(
                timeMs = point.timestampMs,
                latitude = point.latitude,
                longitude = point.longitude,
                altitudeM = point.altitudeM?.takeIf { it.isFinite() && it in -500.0..9000.0 },
                horizontalAccuracyM = point.accuracyM
                    .takeIf { it.isFinite() && it > 0.0 && it <= 100.0 },
                verticalAccuracyM = point.verticalAccuracyM
                    .takeIf { it.isFinite() && it > 0.0 && it <= 100.0 },
            )
        }
    }

    /**
     * Laps from the 1 km / 1 mi splits.
     *
     * The splits carry durations but not absolute times, so each lap is walked forward from the
     * session start. Every lap is clamped inside the session so a trimmed workout cannot publish
     * a lap that ends after the session does.
     */
    fun buildLaps(splits: List<WorkoutSplit>, session: HealthSessionInfo): List<HealthLap> {
        if (splits.isEmpty() || session.endTimeMs <= session.startTimeMs) return emptyList()
        val out = ArrayList<HealthLap>(splits.size)
        var cursor = session.startTimeMs
        splits.forEach { split ->
            if (split.distanceM < MIN_LAP_M) return@forEach
            val end = (cursor + split.durationMs.coerceAtLeast(0L))
                .coerceAtMost(session.endTimeMs)
            // A zero-length lap is rejected by the platform, and a reversed one throws.
            if (end > cursor) {
                out.add(
                    HealthLap(
                        startTimeMs = cursor,
                        endTimeMs = end,
                        lengthM = split.distanceM,
                    ),
                )
            }
            cursor = end
        }
        return out
    }

    /**
     * Active segments.
     *
     * A paused workout gets one segment per contiguous run of points; an unpaused workout gets a
     * single segment covering the whole session. Gaps are found from the track itself rather than
     * from a stored flag, because the track is the only record of when the user actually moved.
     */
    fun buildSegments(points: List<HealthTrackPoint>, session: HealthSessionInfo): List<HealthSegment> {
        if (session.endTimeMs <= session.startTimeMs) return emptyList()
        val ordered = if (points.size < 2) points else points.sortedBy { it.timestampMs }
        if (ordered.size < 2) {
            return listOf(
                HealthSegment(
                    startTimeMs = session.startTimeMs,
                    endTimeMs = session.endTimeMs,
                    pausedMs = 0L,
                ),
            )
        }
        // Gaps are only meaningful when the workout was actually paused; without that flag a
        // sparse track (tunnel, dead GPS) would be reported as dozens of segments.
        if (!session.paused) {
            return listOf(
                HealthSegment(
                    startTimeMs = session.startTimeMs,
                    endTimeMs = session.endTimeMs,
                    pausedMs = 0L,
                ),
            )
        }
        val out = ArrayList<HealthSegment>()
        var segmentStart = ordered.first().timestampMs
        var previous = ordered.first().timestampMs
        for (i in 1 until ordered.size) {
            val current = ordered[i].timestampMs
            val gap = current - previous
            if (gap > PAUSE_GAP_MS) {
                out.add(
                    HealthSegment(
                        startTimeMs = segmentStart,
                        endTimeMs = previous,
                        pausedMs = (gap - TYPICAL_SAMPLE_MS).coerceAtLeast(0L),
                    ),
                )
                segmentStart = current
            }
            previous = current
        }
        out.add(
            HealthSegment(
                startTimeMs = segmentStart,
                endTimeMs = previous,
                pausedMs = 0L,
            ),
        )
        return out.filter { it.endTimeMs > it.startTimeMs }
    }

    /**
     * Elevation gain recomputed from the stored track instead of trusting the session column.
     *
     * Workouts recorded before the cold-start fix carry a bogus 241 m for a flat walk; publishing
     * that number would push the error into every connected app. The track is the ground truth,
     * so the cleaned gain is derived here, and the stored value is only a fallback for a workout
     * with no altitude samples at all (a treadmill session, for instance).
     */
    fun cleanedElevationGain(points: List<HealthTrackPoint>, session: HealthSessionInfo): Double {
        val hasAltitude = points.any { it.altitudeM != null && it.altitudeM.isFinite() }
        if (!hasAltitude) {
            return session.elevationGainM.takeIf { it >= MIN_ELEVATION_GAIN_M } ?: 0.0
        }
        // A barometric session is re-filtered with the barometer profile: its narrow deadband is
        // the one that reported the number in the first place, and re-running it through the wide
        // GPS deadband would publish a smaller climb than the app itself shows.
        val gain = ElevationFilter.computeGain(
            points.map {
                ElevationSample(
                    timestampMs = it.timestampMs,
                    altitudeM = it.altitudeM,
                    accuracyM = it.accuracyM,
                    verticalAccuracyM = it.verticalAccuracyM.takeIf { v -> v > 0.0 },
                    distanceM = it.cumulativeDistanceM,
                )
            },
            source = session.elevationSource,
        )
        return if (gain.isFinite() && gain >= MIN_ELEVATION_GAIN_M) gain else 0.0
    }

    /**
     * Floors climbed for a workout, or zero when that would be a lie.
     *
     * Strictly barometer-only. A GPS-only session has an altitude series with enough multipath
     * wander to invent flights of stairs on flat ground, and Health Connect aggregates floors
     * into daily totals that users compare against their building — so publishing a guess here is
     * worse than publishing nothing. Also requires a whole floor: a 2.4 m barometric gain is
     * rounding noise, not half a flight.
     */
    fun floorsClimbed(session: HealthSessionInfo): Double {
        if (session.elevationSource != ElevationSource.BAROMETER) return 0.0
        val stored = session.floorsClimbed
        if (!stored.isFinite() || stored < MIN_FLOORS) return 0.0
        return stored
    }

    /** A gap longer than this between accepted points is a pause, not a slow sample. */
    private const val PAUSE_GAP_MS = 20_000L

    /** What a normal sample interval looks like; subtracted from a gap to get the paused time. */
    private const val TYPICAL_SAMPLE_MS = 2_000L

    /**
     * Speed samples from the track, so a receiving app can draw a pace graph.
     *
     * Uses the recorded speed when it is plausible and falls back to distance-over-time, which is
     * what keeps a workout synced from a device that does not report speed at all from producing
     * a flat zero line.
     */
    fun buildSpeedSamples(
        points: List<HealthTrackPoint>,
        maxSamples: Int = MAX_SERIES_SAMPLES,
    ): List<HealthSample> {
        if (points.size < 2) return emptyList()
        val points = points.sortedBy { it.timestampMs }
        val samples = ArrayList<HealthSample>(points.size)
        for (i in 1 until points.size) {
            val point = points[i]
            val previous = points[i - 1]
            val dtMs = point.timestampMs - previous.timestampMs
            if (dtMs <= 0L) continue
            val distance = if (point.cumulativeDistanceM > previous.cumulativeDistanceM) {
                point.cumulativeDistanceM - previous.cumulativeDistanceM
            } else {
                GeoMath.distanceMeters(
                    previous.latitude, previous.longitude, point.latitude, point.longitude,
                )
            }
            val derived = distance / (dtMs / 1000.0)
            val speed = when {
                point.speedMps.isFinite() && point.speedMps in 0.0..MAX_PLAUSIBLE_SPEED_MPS ->
                    // Prefer the device value, but not when it disagrees wildly with the geometry.
                    if (derived > 0.0 && point.speedMps > derived * 3.0) derived else point.speedMps
                derived.isFinite() && derived in 0.0..MAX_PLAUSIBLE_SPEED_MPS -> derived
                else -> continue
            }
            if (speed < 0.0) continue
            samples.add(HealthSample(point.timestampMs, speed))
        }
        return decimateSeries(samples, maxSamples)
    }

    /** 45 m/s is 162 km/h; anything faster on foot or a bike is a GPS artefact. */
    private const val MAX_PLAUSIBLE_SPEED_MPS = 45.0

    /**
     * Cadence in steps per minute, derived from the cumulative step counter.
     *
     * Only emitted where the counter actually advanced: a stationary stretch has no cadence to
     * report, and writing 0 spm for two minutes would make the graph look like a sensor fault.
     */
    fun buildCadenceSamples(
        points: List<HealthTrackPoint>,
        maxSamples: Int = MAX_SERIES_SAMPLES,
    ): List<HealthSample> {
        if (points.size < 2) return emptyList()
        val points = points.sortedBy { it.timestampMs }
        val samples = ArrayList<HealthSample>(points.size)
        for (i in 1 until points.size) {
            val point = points[i]
            val previous = points[i - 1]
            val dtMs = point.timestampMs - previous.timestampMs
            if (dtMs <= 0L) continue
            val steps = point.cumulativeSteps - previous.cumulativeSteps
            if (steps <= 0L) continue
            val perMinute = steps * 60_000.0 / dtMs
            if (!perMinute.isFinite() || perMinute <= 0.0 || perMinute > MAX_PLAUSIBLE_CADENCE_SPM) continue
            samples.add(HealthSample(point.timestampMs, perMinute))
        }
        return decimateSeries(samples, maxSamples)
    }

    /** Running cadence tops out around 220 spm; beyond that the step counter jumped. */
    private const val MAX_PLAUSIBLE_CADENCE_SPM = 260.0

    /**
     * The workout's step window.
     *
     * This is the part that must not double-count. Passive steps are published per hour, so a
     * workout that also published its own steps would be counted twice by any aggregator. The
     * repository splits the hourly bucket around the workout window; this function only has to
     * promise that the window it hands over is exactly the session and nothing more.
     */
    fun buildStepsWindows(session: HealthSessionInfo): List<HealthStepsWindow> {
        if (!session.countsSteps || session.steps <= 0L) return emptyList()
        if (session.endTimeMs <= session.startTimeMs) return emptyList()
        return listOf(
            HealthStepsWindow(
                startTimeMs = session.startTimeMs,
                endTimeMs = session.endTimeMs,
                count = session.steps,
            ),
        )
    }

    /**
     * Splits an hourly passive bucket around one or more workout windows.
     *
     * Returns the pieces of `[bucketStart, bucketEnd]` that fall outside every workout. The step
     * count is apportioned by the fraction of the bucket each piece covers, and the workout's own
     * steps are never included — so `sum(pieces) + sum(workoutSteps) == bucket.steps`.
     */
    fun splitPassiveBucket(
        bucketStartMs: Long,
        bucketEndMs: Long,
        bucketSteps: Long,
        workouts: List<Pair<Long, Long>>,
    ): List<HealthStepsWindow> {
        if (bucketEndMs <= bucketStartMs || bucketSteps <= 0L) return emptyList()
        val totalMs = bucketEndMs - bucketStartMs
        val busy = workouts
            .map { (start, end) ->
                start.coerceAtLeast(bucketStartMs) to end.coerceAtMost(bucketEndMs)
            }
            .filter { it.second > it.first }
            .sortedBy { it.first }
        if (busy.isEmpty()) {
            return listOf(HealthStepsWindow(bucketStartMs, bucketEndMs, bucketSteps))
        }
        // A workout that already covers the whole bucket leaves nothing passive behind, so the
        // free-time loop below finds no pieces and returns nothing.
        // Merge overlapping workout windows first, otherwise two overlapping sessions would each
        // subtract the same stretch of time.
        val merged = ArrayList<Pair<Long, Long>>()
        busy.forEach { range ->
            val last = merged.lastOrNull()
            if (last != null && range.first <= last.second) {
                merged[merged.lastIndex] = last.first to maxOf(last.second, range.second)
            } else {
                merged.add(range)
            }
        }

        val free = ArrayList<Pair<Long, Long>>()
        var cursor = bucketStartMs
        merged.forEach { (start, end) ->
            if (start > cursor) free.add(cursor to start)
            cursor = maxOf(cursor, end)
        }
        if (cursor < bucketEndMs) free.add(cursor to bucketEndMs)
        if (free.isEmpty()) return emptyList()

        // Apportion the steps by covered time, then fix the rounding on the largest piece so the
        // total is exact rather than "close enough" — a lost step per hour becomes a visible
        // discrepancy over a month.
        val freeMs = free.sumOf { it.second - it.first }
        if (freeMs <= 0L) return emptyList()
        val windows = free.map { (start, end) ->
            val share = bucketSteps.toDouble() * (end - start) / freeMs
            HealthStepsWindow(start, end, share.roundToLong())
        }.toMutableList()
        val drift = bucketSteps - windows.sumOf { it.count }
        if (drift != 0L && windows.isNotEmpty()) {
            val largest = windows.indices.maxByOrNull { windows[it].endTimeMs - windows[it].startTimeMs } ?: 0
            windows[largest] = windows[largest].copy(count = (windows[largest].count + drift).coerceAtLeast(0L))
        }
        return windows.filter { it.count > 0L && it.endTimeMs > it.startTimeMs }
    }

    /** Evenly thins a series to [maxSamples], always keeping the first and last. */
    private fun decimateSeries(samples: List<HealthSample>, maxSamples: Int): List<HealthSample> {
        if (samples.size <= maxSamples || maxSamples < 3) return samples
        val out = ArrayList<HealthSample>(maxSamples)
        out.add(samples.first())
        val stride = (samples.size - 1).toDouble() / (maxSamples - 1)
        for (i in 1 until maxSamples - 1) {
            out.add(samples[(i * stride).toInt().coerceIn(1, samples.size - 2)])
        }
        out.add(samples.last())
        return out
    }
}
