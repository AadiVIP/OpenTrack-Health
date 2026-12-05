package com.opentrack.health.domain.engine

import com.opentrack.health.domain.model.RoutePointSummary
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** A latitude/longitude pair, kept out of osmdroid so the plan can be built on a worker thread. */
data class GeoVertex(val latitude: Double, val longitude: Double)

/** A contiguous stretch of the route that shares one pace band, drawn as a single polyline. */
data class RouteRun(val colorIndex: Int, val vertices: List<GeoVertex>)

data class RouteBounds(
    val minLatitude: Double,
    val minLongitude: Double,
    val maxLatitude: Double,
    val maxLongitude: Double,
) {
    /** A degenerate box makes zoomToBoundingBox divide by zero, so it is never fit as-is. */
    val hasSpan: Boolean
        get() = (maxLatitude - minLatitude) > 1e-7 || (maxLongitude - minLongitude) > 1e-7

    val centerLatitude: Double get() = (minLatitude + maxLatitude) / 2.0
    val centerLongitude: Double get() = (minLongitude + maxLongitude) / 2.0

    companion object {
        fun of(points: List<GeoVertex>): RouteBounds? {
            if (points.isEmpty()) return null
            var minLat = Double.MAX_VALUE
            var maxLat = -Double.MAX_VALUE
            var minLon = Double.MAX_VALUE
            var maxLon = -Double.MAX_VALUE
            points.forEach { point ->
                if (point.latitude < minLat) minLat = point.latitude
                if (point.latitude > maxLat) maxLat = point.latitude
                if (point.longitude < minLon) minLon = point.longitude
                if (point.longitude > maxLon) maxLon = point.longitude
            }
            return RouteBounds(minLat, minLon, maxLat, maxLon)
        }
    }
}

/**
 * Everything the map needs, precomputed off the main thread.
 *
 * A 2 000 point walk used to become a 2 000-vertex polyline rebuilt on every recomposition, which
 * is what froze the detail screen and then OOM-killed it on a 3 GB phone. The plan decimates the
 * drawn geometry and merges points into a handful of pace-banded polylines instead; the full
 * point list still lives in Room, so export and trimming are unaffected.
 */
data class MapRenderPlan(
    val runs: List<RouteRun>,
    val start: GeoVertex?,
    val end: GeoVertex?,
    val bounds: RouteBounds?,
    val rawPointCount: Int,
    val renderedVertexCount: Int,
) {
    /** Cheap identity so the AndroidView update block can skip a rebuild on every frame. */
    val signature: String
        get() = "$rawPointCount:$renderedVertexCount:${runs.size}:${start?.hashCode()}:${end?.hashCode()}"

    companion object {
        val EMPTY = MapRenderPlan(emptyList(), null, null, null, 0, 0)
    }
}

/**
 * Turns a raw GPS track into drawable geometry.
 *
 * Pure and allocation-conscious so it can run on Dispatchers.Default and be unit tested with a
 * synthetic 50-minute track.
 */
object RouteGeometry {

    /** Roughly 1 vertex per 3 seconds on a 50-minute walk; comfortably enough for a phone screen. */
    const val MAX_RENDER_VERTICES = 600

    const val PACE_BUCKETS = 5

    /** Below this a "segment" is GPS jitter, and its pace is meaningless. */
    private const val MIN_SEGMENT_M = 0.5

    /** Paces outside this window (3 min/km to 30 min/km) are noise, not running styles. */
    private const val MIN_PLAUSIBLE_PACE_SEC_PER_KM = 180.0
    private const val MAX_PLAUSIBLE_PACE_SEC_PER_KM = 1_800.0

    fun buildPlan(
        route: List<RoutePointSummary>,
        maxVertices: Int = MAX_RENDER_VERTICES,
    ): MapRenderPlan {
        if (route.isEmpty()) return MapRenderPlan.EMPTY
        val cap = maxVertices.coerceAtLeast(2)

        val points = route.filter {
            GeoMath.isValidCoordinate(it.latitude, it.longitude) &&
                it.latitude.isFinite() && it.longitude.isFinite()
        }
        if (points.isEmpty()) return MapRenderPlan.EMPTY
        if (points.size == 1) {
            val only = GeoVertex(points[0].latitude, points[0].longitude)
            return MapRenderPlan(
                runs = emptyList(),
                start = only,
                end = only,
                bounds = RouteBounds.of(listOf(only)),
                rawPointCount = route.size,
                renderedVertexCount = 1,
            )
        }

        val buckets = paceBuckets(points)
        val runs = buildRuns(points, buckets, cap)
        val rendered = runs.sumOf { it.vertices.size }
        val vertices = runs.flatMap { it.vertices }
        return MapRenderPlan(
            runs = runs,
            start = GeoVertex(points.first().latitude, points.first().longitude),
            end = GeoVertex(points.last().latitude, points.last().longitude),
            bounds = RouteBounds.of(vertices) ?: RouteBounds.of(points.map { GeoVertex(it.latitude, it.longitude) }),
            rawPointCount = route.size,
            renderedVertexCount = rendered,
        )
    }

    /**
     * One bucket index per point, describing the pace of the segment that *arrived* at it.
     *
     * The range is taken from the actual track rather than fixed thresholds, so a slow walk and a
     * fast ride both spread across all five bands instead of collapsing into one.
     */
    internal fun paceBuckets(points: List<RoutePointSummary>): IntArray {
        val raw = DoubleArray(points.size)
        var minPace = Double.MAX_VALUE
        var maxPace = -Double.MAX_VALUE
        for (i in 1 until points.size) {
            val pace = paceSecPerKm(points[i - 1], points[i])
            raw[i] = pace
            if (pace > 0.0) {
                if (pace < minPace) minPace = pace
                if (pace > maxPace) maxPace = pace
            }
        }
        val buckets = IntArray(points.size)
        if (minPace > maxPace) {
            return buckets
        }
        val span = maxPace - minPace
        for (i in 1 until points.size) {
            val pace = raw[i]
            buckets[i] = if (pace <= 0.0) {
                // No usable segment (zero distance, paused, clock jump): inherit the previous
                // band so it does not punch a false "fastest" stripe into the route.
                buckets[i - 1]
            } else if (span < 1e-6) {
                PACE_BUCKETS / 2
            } else {
                val normalized = (pace - minPace) / span
                (normalized * PACE_BUCKETS).toInt().coerceIn(0, PACE_BUCKETS - 1)
            }
        }
        return buckets
    }

    private fun paceSecPerKm(from: RoutePointSummary, to: RoutePointSummary): Double {
        val dtMs = to.timestampMs - from.timestampMs
        if (dtMs <= 0L) return 0.0
        val distance = segmentDistance(from, to)
        if (distance < MIN_SEGMENT_M) return 0.0
        val pace = (dtMs / 1000.0) / (distance / 1000.0)
        if (!pace.isFinite()) return 0.0
        if (pace < MIN_PLAUSIBLE_PACE_SEC_PER_KM || pace > MAX_PLAUSIBLE_PACE_SEC_PER_KM) return 0.0
        return pace
    }

    private fun segmentDistance(from: RoutePointSummary, to: RoutePointSummary): Double {
        val viaCumulative = to.cumulativeDistanceM - from.cumulativeDistanceM
        if (viaCumulative.isFinite() && viaCumulative > 0.0) return viaCumulative
        return GeoMath.distanceMeters(from.latitude, from.longitude, to.latitude, to.longitude)
    }

    /**
     * Groups contiguous same-bucket points and thins each run to fit the vertex budget.
     *
     * Every run after the first is prefixed with the previous run's final vertex, otherwise the
     * polylines would not meet and the route would show hairline gaps wherever the pace changes.
     */
    private fun buildRuns(
        points: List<RoutePointSummary>,
        buckets: IntArray,
        maxVertices: Int,
    ): List<RouteRun> {
        var groups = mutableListOf<MutableList<Int>>()
        var groupBuckets = mutableListOf<Int>()
        var current = mutableListOf(0)
        var currentBucket = buckets[0]
        for (i in 1 until points.size) {
            if (buckets[i] == currentBucket) {
                current.add(i)
            } else {
                groups.add(current)
                groupBuckets.add(currentBucket)
                currentBucket = buckets[i]
                current = mutableListOf(i)
            }
        }
        groups.add(current)
        groupBuckets.add(currentBucket)

        // A track whose pace oscillates between bands produces a great many tiny runs. Every run
        // costs at least two vertices (start and end) plus a bridging vertex, so at a tight
        // vertex budget the run count alone can blow the cap. Adjacent runs are therefore merged
        // until the remaining ones all fit; the merged run keeps the colour of its larger half,
        // which at this level of decimation is invisible and far cheaper than 400 overlays.
        val maxRuns = max(1, maxVertices / 3)
        while (groups.size > maxRuns) {
            val merged = ArrayList<MutableList<Int>>(groups.size / 2 + 1)
            val mergedBuckets = ArrayList<Int>(groups.size / 2 + 1)
            var i = 0
            while (i < groups.size) {
                if (i + 1 < groups.size) {
                    val first = groups[i]
                    val second = groups[i + 1]
                    val combined = ArrayList<Int>(first.size + second.size)
                    combined.addAll(first)
                    combined.addAll(second)
                    merged.add(combined)
                    mergedBuckets.add(if (first.size >= second.size) groupBuckets[i] else groupBuckets[i + 1])
                    i += 2
                } else {
                    merged.add(groups[i])
                    mergedBuckets.add(groupBuckets[i])
                    i += 1
                }
            }
            groups = merged
            groupBuckets = mergedBuckets
        }

        val total = groups.sumOf { it.size }
        val runs = ArrayList<RouteRun>(groups.size)
        var previousVertex: GeoVertex? = null
        groups.forEachIndexed { groupIndex, group ->
            // The budget is shared out proportionally rather than by one global stride: with a
            // single stride, every small group still paid its own minimum and a track that
            // oscillated between pace bands blew past the vertex cap by hundreds of points.
            val budget = if (total <= maxVertices) {
                group.size
            } else {
                max(2, (maxVertices.toLong() * group.size / total).toInt())
            }
            val indices = decimate(group, budget)
            val vertices = ArrayList<GeoVertex>(indices.size + 1)
            // Seeding from the previous run keeps the polylines touching. The very first run has
            // nothing to seed from, so its first vertex is kept explicitly below.
            previousVertex?.let { vertices.add(it) }
            indices.forEach { index ->
                val point = points[index]
                vertices.add(GeoVertex(point.latitude, point.longitude))
            }
            if (vertices.size >= 2) {
                runs.add(RouteRun(groupBuckets[groupIndex], vertices))
                previousVertex = vertices.last()
            } else if (vertices.isNotEmpty()) {
                // A single-vertex first group (the track changed pace on the second sample) used
                // to be dropped, losing the start of the route entirely. Carry it into the next
                // run instead so the drawn line still begins where the walk began.
                previousVertex = vertices.last()
            }
        }
        return runs
    }

    /** Thins [indices] down to at most [budget] entries, always keeping both ends. */
    private fun decimate(indices: List<Int>, budget: Int): List<Int> {
        if (indices.size <= budget || indices.size <= 2) return indices
        val stride = ceil(indices.size.toDouble() / budget).toInt().coerceAtLeast(2)
        val out = ArrayList<Int>(budget + 2)
        var i = 0
        while (i < indices.size) {
            out.add(indices[i])
            i += stride
        }
        val last = indices.last()
        if (out.last() != last) out.add(last)
        return out
    }

    /** Alias kept short for the ViewModel, which calls it once per track change. */
    fun planFor(route: List<RoutePointSummary>): MapRenderPlan = buildPlan(route)

    /**
     * The pace range each colour bucket covers, for the map legend.
     *
     * Buckets are range-relative, so the legend has to be derived from the same track rather than
     * from fixed thresholds — otherwise the colours would mean different things per workout.
     */
    fun paceBands(route: List<RoutePointSummary>): List<PaceLegendEntry> {
        if (route.size < 2) return emptyList()
        var minPace = Double.MAX_VALUE
        var maxPace = -Double.MAX_VALUE
        for (i in 1 until route.size) {
            val pace = paceSecPerKm(route[i - 1], route[i])
            if (pace > 0.0) {
                if (pace < minPace) minPace = pace
                if (pace > maxPace) maxPace = pace
            }
        }
        if (minPace > maxPace) return emptyList()
        val span = maxPace - minPace
        return (0 until PACE_BUCKETS).map { index ->
            val low = minPace + span * index / PACE_BUCKETS
            val high = minPace + span * (index + 1) / PACE_BUCKETS
            PaceLegendEntry(index, low, high)
        }
    }

    /** One entry of the pace legend: which colour, and the pace window (s/km) it stands for. */
    data class PaceLegendEntry(val colorIndex: Int, val minSecPerKm: Double, val maxSecPerKm: Double)

    /**
     * Elevation series thinned to [bins] samples by averaging, for a chart that must not redraw
     * thousands of points. Returns an empty list when the track carries no altitude at all.
     */
    fun elevationProfile(
        route: List<RoutePointSummary>,
        bins: Int = 120,
        source: ElevationSource = ElevationSource.GPS,
    ): List<Float> {
        // Clean the series before it is drawn. Plotting raw GPS altitude is how the -105 m
        // cold-start cliff ended up as a canyon on the chart, and why a flat walk looked like a
        // mountain profile even after the gain number had been corrected. The same filter the gain
        // uses also produces the line, so the chart cannot disagree with the number above it.
        val cleaned = ElevationFilter.smooth(
            route.map {
                ElevationSample(
                    timestampMs = it.timestampMs,
                    altitudeM = it.altitudeM,
                    accuracyM = it.accuracyM,
                    verticalAccuracyM = it.verticalAccuracyM.takeIf { v -> v > 0.0 },
                    distanceM = it.cumulativeDistanceM,
                )
            },
            source = source,
        ).filterNotNull()
        val altitudes = cleaned.filter { it.isFinite() }
        if (altitudes.size < 2) return emptyList()
        val target = min(bins.coerceAtLeast(2), altitudes.size)
        val out = ArrayList<Float>(target)
        for (bin in 0 until target) {
            val start = bin * altitudes.size / target
            val end = max(start + 1, (bin + 1) * altitudes.size / target)
            var sum = 0.0
            var count = 0
            for (i in start until min(end, altitudes.size)) {
                sum += altitudes[i]
                count++
            }
            if (count > 0) out.add((sum / count).toFloat())
        }
        return out
    }
}
