package com.opentrack.health.domain.engine

import kotlin.math.abs

data class RoutePointData(
    val timestampMs: Long,
    val latitude: Double,
    val longitude: Double,
    val altitudeM: Double? = null,
    val accuracyM: Double = 0.0,
    val verticalAccuracyM: Double = 0.0,
    val speedMps: Double = 0.0,
    val segmentDistanceM: Double = 0.0,
    val cumulativeDistanceM: Double = 0.0,
    val cumulativeSteps: Long = 0,
    val activeElapsedMs: Long = 0,
)

data class WorkoutSplit(
    val index: Int,
    val distanceM: Double,
    val durationMs: Long,
    val paceSecPerKm: Double,
    val elevationDeltaM: Double,
    val isPartial: Boolean,
)

data class WorkoutSummaryData(
    val startTimeMs: Long,
    val endTimeMs: Long,
    val activeDurationMs: Long,
    val distanceM: Double,
    val steps: Long,
    val elevationGainM: Double,
    val avgSpeedMps: Double,
    val avgPaceSecPerKm: Double,
    val splits: List<WorkoutSplit>,
    val pointCount: Int,
)

/**
 * Pure recalculation used by the trim editor, summary and Health Connect sync. All metrics
 * are derived from the surviving points, so a cropped "forgot to stop" tail cannot leak into
 * distance, duration, splits or elevation.
 */
object WorkoutAnalyzer {

    /** Anything shorter than this is a mis-tap, not a trim. Mirrored by the repository guard. */
    const val MIN_TRIM_WINDOW_MS = 15_000L

    /**
     * Net climb must clear this before any of it is credited, for a GPS-only series.
     *
     * @see ElevationFilter.GPS_DEADBAND_M
     */
    const val ELEVATION_DEADBAND_M = ElevationFilter.GPS_DEADBAND_M

    fun trim(
        points: List<RoutePointData>,
        trimStartMs: Long,
        trimEndMs: Long,
        splitMeters: Double = 1_000.0,
        elevationSource: ElevationSource = ElevationSource.GPS,
    ): WorkoutSummaryData? {
        if (points.size < 2 || trimEndMs <= trimStartMs) return null
        val sorted = points.sortedBy { it.timestampMs }
        val selected = sorted.filter { it.timestampMs in trimStartMs..trimEndMs }
        if (selected.size < 2) return null
        if (selected.last().timestampMs - selected.first().timestampMs < MIN_TRIM_WINDOW_MS) return null

        // Elevation is cleaned once for the whole selection, then the split loop only reads the
        // smoothed values. The old code compared raw altitudes with a 1 m threshold, which is
        // exactly how a flat walk accumulated 241 m: every 2 m jitter sample counted as a climb.
        val deadband = if (elevationSource == ElevationSource.BAROMETER) {
            ElevationFilter.BAROMETER_DEADBAND_M
        } else {
            ElevationFilter.GPS_DEADBAND_M
        }
        val elevationSamples = selected.map {
            ElevationSample(
                timestampMs = it.timestampMs,
                altitudeM = it.altitudeM,
                accuracyM = it.accuracyM,
                verticalAccuracyM = it.verticalAccuracyM.takeIf { v -> v > 0.0 },
                distanceM = it.cumulativeDistanceM,
            )
        }
        val smoothedAltitudes = ElevationFilter.smooth(elevationSamples, source = elevationSource)
        // The total is the streaming filter's own answer, so it matches what the live recording
        // showed and what Health Connect will publish. The per-split deltas below are then scaled
        // to sum to it exactly, which is what stops "the splits add up to 3 m more than the
        // header" being a bug report.
        val totalElevation = ElevationFilter.computeGain(elevationSamples, source = elevationSource)
        var distance = 0.0
        var elevation = 0.0
        // The hysteresis reference is carried across splits so `sum(splits) == total` instead of
        // each split restarting at zero and inventing a small climb of its own.
        var elevationReference: Double? = smoothedAltitudes.firstOrNull { it != null }
        val splits = mutableListOf<WorkoutSplit>()
        var splitStartTs = selected.first().timestampMs
        var splitDistance = 0.0
        var splitElevation = 0.0
        var splitIndex = 1

        for (i in 1 until selected.size) {
            val point = selected[i]
            val previous = selected[i - 1]
            val segment = if (point.segmentDistanceM > 0.0 && point.segmentDistanceM < 5_000.0) {
                point.segmentDistanceM
            } else {
                GeoMath.distanceMeters(previous.latitude, previous.longitude, point.latitude, point.longitude)
            }
            distance += segment
            splitDistance += segment

            val alt = smoothedAltitudes[i]
            val reference = elevationReference
            if (alt != null && reference != null) {
                val delta = alt - reference
                if (delta >= deadband) {
                    elevation += delta
                    splitElevation += delta
                    elevationReference = alt
                } else if (delta <= -deadband) {
                    elevationReference = alt
                }
            } else if (alt != null) {
                elevationReference = alt
            }

            if (splitDistance >= splitMeters) {
                val duration = point.timestampMs - splitStartTs
                splits += WorkoutSplit(
                    index = splitIndex,
                    distanceM = splitDistance,
                    durationMs = duration,
                    paceSecPerKm = pace(duration, splitDistance),
                    elevationDeltaM = splitElevation,
                    isPartial = false,
                )
                splitIndex++
                splitStartTs = point.timestampMs
                splitDistance = 0.0
                splitElevation = 0.0
            }
        }
        if (splitDistance > 15.0) {
            val duration = selected.last().timestampMs - splitStartTs
            splits += WorkoutSplit(
                index = splitIndex,
                distanceM = splitDistance,
                durationMs = duration,
                paceSecPerKm = pace(duration, splitDistance),
                elevationDeltaM = splitElevation,
                isPartial = true,
            )
        }

        // Scale the split deltas so they sum to the authoritative total. The split loop walks the
        // smoothed series with its own hysteresis reference and can drift by a metre or two from
        // the streaming filter; scaling keeps "the parts add up to the whole" true without
        // touching a single real climb.
        val scaledSplits = when {
            // The filter credited nothing overall, so no individual split may claim a climb.
            totalElevation <= 0.0 -> splits.map { it.copy(elevationDeltaM = 0.0) }
            elevation > 0.0 && elevation != totalElevation -> {
                val factor = totalElevation / elevation
                splits.map { it.copy(elevationDeltaM = it.elevationDeltaM * factor) }
            }
            else -> splits
        }

        val activeDuration = (selected.last().activeElapsedMs - selected.first().activeElapsedMs)
            .takeIf { it > 0 }
            ?: (selected.last().timestampMs - selected.first().timestampMs)
        val steps = (selected.last().cumulativeSteps - selected.first().cumulativeSteps).coerceAtLeast(0)
        val durationSec = activeDuration / 1000.0
        return WorkoutSummaryData(
            startTimeMs = selected.first().timestampMs,
            endTimeMs = selected.last().timestampMs,
            activeDurationMs = activeDuration,
            distanceM = distance,
            steps = steps,
            elevationGainM = totalElevation,
            avgSpeedMps = if (durationSec > 0) distance / durationSec else 0.0,
            avgPaceSecPerKm = pace(activeDuration, distance),
            splits = scaledSplits,
            pointCount = selected.size,
        )
    }

    fun pace(durationMs: Long, distanceM: Double): Double {
        if (distanceM < 1.0 || durationMs <= 0) return 0.0
        val secPerKm = (durationMs / 1000.0) / (distanceM / 1000.0)
        return if (secPerKm.isFinite() && secPerKm in 60.0..7200.0) secPerKm else 0.0
    }

    fun speedFromPace(secPerKm: Double): Double = if (secPerKm > 0) 1000.0 / secPerKm else 0.0

    fun formatDistance(meters: Double, imperial: Boolean): String {
        return if (imperial) {
            val miles = meters / 1609.344
            if (miles < 0.1) "${(meters * 3.28084).toInt()} ft" else "%.2f mi".format(miles)
        } else {
            if (meters < 1000) "${meters.toInt()} m" else "%.2f km".format(meters / 1000.0)
        }
    }

    fun formatDuration(ms: Long): String {
        val totalSec = (ms / 1000).coerceAtLeast(0)
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }

    fun elevationDifference(a: Double?, b: Double?): Double {
        if (a == null || b == null) return 0.0
        return abs(b - a)
    }
}
