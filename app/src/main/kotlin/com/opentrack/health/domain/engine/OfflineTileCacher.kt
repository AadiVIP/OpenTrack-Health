package com.opentrack.health.domain.engine

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sinh
import kotlin.math.tan

/**
 * One slippy-map tile.
 *
 * `x` runs west to east and `y` north to south, both in `[0, 2^zoom)`, which is the convention
 * every OSM tile server uses.
 */
data class TileIndex(val zoom: Int, val x: Int, val y: Int) {
    /** Stable key for logging and for the in-memory seen-set. */
    val key: String get() = "$zoom/$x/$y"
}

/**
 * Slippy map arithmetic, kept free of Android so it can be unit tested.
 *
 * This is the part of offline caching that is easy to get subtly wrong and impossible to notice
 * until a user reports a blank square on a map: an off-by-one in the latitude conversion shifts
 * every tile a row, and a missing clamp at the antimeridian asks the server for a tile that does
 * not exist.
 */
object TileGrid {

    /** Zoom levels worth pre-fetching for a workout: street level up to neighbourhood overview. */
    val DEFAULT_ZOOM_RANGE = 13..16

    /**
     * A hard ceiling per tap.
     *
     * 250 tiles is roughly 2–4 MB of PNG and a few seconds on a decent connection. The old
     * `downloadAreaAsync` path happily queued thousands, which is why it needed a progress dialog
     * in the first place; a bounded job can simply show its count on the button.
     */
    const val DEFAULT_MAX_TILES = 250

    /**
     * Smallest box half-width, in degrees, applied to a degenerate route.
     *
     * A single GPS fix, or a route shorter than a few metres, produces a bounding box with zero
     * span. Without padding the tile range collapses to one tile per zoom and the user sees a
     * single square around a pixel of road. ~0.002° is about 220 m north-south at mid latitudes,
     * which is the smallest area that reads as "the place where I walked".
     */
    const val MIN_HALF_SPAN_DEGREES = 0.002

    /** Longitude of the tile containing [longitude] at [zoom], clamped to the world. */
    fun tileX(longitude: Double, zoom: Int): Int {
        val n = tilesPerAxis(zoom)
        val normalized = ((longitude + 180.0) / 360.0).coerceIn(0.0, 0.9999999999)
        return (normalized * n).toInt().coerceIn(0, n - 1)
    }

    /** Latitude of the tile containing [latitude] at [zoom], clamped to the world. */
    fun tileY(latitude: Double, zoom: Int): Int {
        val n = tilesPerAxis(zoom)
        // The Web Mercator inverse; 85.0511° is where the projection reaches the pole.
        val clamped = latitude.coerceIn(-85.05112878, 85.05112878)
        val radians = Math.toRadians(clamped)
        val mercator = ln(tan(radians) + 1.0 / cos(radians))
        val normalized = (1.0 - mercator / Math.PI) / 2.0
        return (normalized * n).toInt().coerceIn(0, n - 1)
    }

    /** Longitude of the west edge of tile column [x] at [zoom]. */
    fun tileToLongitude(x: Int, zoom: Int): Double = x.toDouble() / tilesPerAxis(zoom) * 360.0 - 180.0

    /** Latitude of the north edge of tile row [y] at [zoom]. */
    fun tileToLatitude(y: Int, zoom: Int): Double {
        val n = tilesPerAxis(zoom)
        val mercator = Math.PI * (1.0 - 2.0 * y.toDouble() / n)
        return Math.toDegrees(atan(sinh(mercator)))
    }

    fun tilesPerAxis(zoom: Int): Int = 1 shl zoom.coerceIn(0, 29)

    /**
     * Pads [bounds] so a short or single-point route still covers a usable area.
     *
     * The padding is applied around the centre and never shrinks an already-large box, so a real
     * 5 km walk is cached exactly as drawn.
     */
    fun pad(bounds: RouteBounds, minHalfSpanDegrees: Double = MIN_HALF_SPAN_DEGREES): RouteBounds {
        val halfLat = max(abs(bounds.maxLatitude - bounds.minLatitude) / 2.0, minHalfSpanDegrees)
        val halfLon = max(abs(bounds.maxLongitude - bounds.minLongitude) / 2.0, minHalfSpanDegrees)
        val centerLat = bounds.centerLatitude.coerceIn(-85.0, 85.0)
        val centerLon = bounds.centerLongitude
        return RouteBounds(
            minLatitude = (centerLat - halfLat).coerceAtLeast(-85.0),
            minLongitude = (centerLon - halfLon).coerceAtLeast(-180.0),
            maxLatitude = (centerLat + halfLat).coerceAtMost(85.0),
            maxLongitude = (centerLon + halfLon).coerceAtMost(180.0),
        )
    }

    /** Every tile covering an already-padded [bounds] at one [zoom], north-west corner first. */
    fun tilesCoveringPadded(bounds: RouteBounds, zoom: Int): List<TileIndex> {
        val minX = tileX(bounds.minLongitude, zoom)
        val maxX = tileX(bounds.maxLongitude, zoom)
        val minY = tileY(bounds.maxLatitude, zoom) // the north edge is the smaller row index
        val maxY = tileY(bounds.minLatitude, zoom)
        val out = ArrayList<TileIndex>((maxX - minX + 1) * (maxY - minY + 1))
        for (y in minY..maxY) {
            for (x in minX..maxX) {
                out.add(TileIndex(zoom, x, y))
            }
        }
        return out
    }

    /** Every tile covering [bounds] at one [zoom], padding a degenerate box first. */
    fun tilesCovering(bounds: RouteBounds, zoom: Int): List<TileIndex> =
        tilesCoveringPadded(pad(bounds), zoom)

    /**
     * The full tile set for [bounds] across [zoomRange], capped at [maxTiles].
     *
     * Zoom levels are taken in ascending order because the low zooms cover the whole area in a
     * handful of tiles: if the budget runs out, the user still has a usable overview of the route
     * rather than a detailed corner of it. When a single level does not fit, it is sampled evenly
     * instead of truncated, so the partial level spans the area rather than piling into its
     * north-west corner.
     */
    fun tilesForBounds(
        bounds: RouteBounds,
        zoomRange: IntRange = DEFAULT_ZOOM_RANGE,
        maxTiles: Int = DEFAULT_MAX_TILES,
    ): List<TileIndex> {
        if (maxTiles <= 0) return emptyList()
        val padded = pad(bounds)
        val out = ArrayList<TileIndex>(minOf(maxTiles, 64))
        var remaining = maxTiles
        for (zoom in zoomRange) {
            if (remaining <= 0) break
            val level = tilesCoveringPadded(padded, zoom)
            if (level.size <= remaining) {
                out.addAll(level)
                remaining -= level.size
            } else {
                out.addAll(evenlySpaced(level, remaining))
                remaining = 0
            }
        }
        return out
    }

    /**
     * Picks [count] entries spread across [tiles].
     *
     * Deterministic, and the first and last tiles are always kept so the sampled level still
     * spans the whole box.
     */
    private fun evenlySpaced(tiles: List<TileIndex>, count: Int): List<TileIndex> {
        if (count <= 0) return emptyList()
        if (tiles.size <= count) return tiles
        if (count == 1) return listOf(tiles.first())
        val out = ArrayList<TileIndex>(count)
        val step = (tiles.size - 1).toDouble() / (count - 1).toDouble()
        for (i in 0 until count) {
            out.add(tiles[(i * step).toInt().coerceIn(0, tiles.lastIndex)])
        }
        return out.distinct()
    }
}

/** Where a tile goes once fetched, and how to tell whether it is already there. */
interface TileStore {
    /** True when the tile is already on disk, so it must not be downloaded again. */
    fun exists(tile: TileIndex): Boolean

    /** Persists [data]. Returns false when the write failed; never throws. */
    fun save(tile: TileIndex, data: ByteArray): Boolean
}

/** Fetches raw tile bytes. Returns null on any failure; never throws. */
interface TileFetcher {
    fun fetch(tile: TileIndex): ByteArray?
}

/** What one caching run did, so the UI can say something specific. */
data class CacheResult(
    val total: Int,
    val added: Int,
    val alreadyCached: Int,
    val failed: Int,
    /** True when the job was cancelled part-way; the counts describe what completed. */
    val cancelled: Boolean = false,
) {
    val isSuccess: Boolean get() = failed == 0 && !cancelled
}

/**
 * Downloads the tiles covering a route so the map still renders with no connection.
 *
 * This replaces osmdroid's `CacheManager.downloadAreaAsync`, which drove a Holo `ProgressDialog`
 * from an `AsyncTask` — that dialog is what crashed the detail screen the moment it opened. There
 * is no dialog here and no `AsyncTask`: progress is reported through a callback the caller turns
 * into Compose state, and the work is a plain suspend function the caller runs in
 * `viewModelScope`, so it dies with the screen.
 *
 * Every failure mode is swallowed per tile. Offline mode, a throttled tile server, a full disk and
 * a locked SQLite database all end the same way: those tiles are counted as failed and the caller
 * reports it. Nothing here throws, with the single exception of coroutine cancellation, which is
 * how the caller stops the job.
 */
class OfflineTileCacher(
    private val store: TileStore,
    private val fetcher: TileFetcher,
    private val maxTiles: Int = TileGrid.DEFAULT_MAX_TILES,
    private val zoomRange: IntRange = TileGrid.DEFAULT_ZOOM_RANGE,
) {

    /**
     * Caches the tiles for [bounds].
     *
     * @param onProgress called after each tile with the number processed so far and the total,
     *   so the button can read "Caching 14/62…". Invoked on the caller's dispatcher.
     */
    suspend fun cache(
        bounds: RouteBounds,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): CacheResult {
        val tiles = runCatching { TileGrid.tilesForBounds(bounds, zoomRange, maxTiles) }
            .getOrDefault(emptyList())
        if (tiles.isEmpty()) return CacheResult(0, 0, 0, 0)

        var added = 0
        var already = 0
        var failed = 0
        try {
            tiles.forEachIndexed { index, tile ->
                // A cancelled coroutine stops here rather than after the whole loop. This is the
                // one exception that escapes, because it is the caller asking to stop.
                currentCoroutineContext().ensureActive()

                val stored = runCatching { store.exists(tile) }.getOrDefault(false)
                if (stored) {
                    already++
                } else {
                    val bytes = runCatching { fetcher.fetch(tile) }.getOrNull()
                    if (bytes == null || bytes.isEmpty()) {
                        failed++
                    } else {
                        val saved = runCatching { store.save(tile, bytes) }.getOrDefault(false)
                        if (saved) added++ else failed++
                    }
                }
                // Deliberately not `runCatching`: that would swallow the CancellationException a
                // caller throws from its own progress callback to stop the run, and the job would
                // carry on downloading the rest of the tiles.
                try {
                    onProgress(index + 1, tiles.size)
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (ignored: Exception) {
                    // A callback that fails to update the UI is not a reason to stop caching.
                }
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            return CacheResult(
                total = tiles.size,
                added = added,
                alreadyCached = already,
                failed = failed,
                cancelled = true,
            )
        }
        return CacheResult(
            total = tiles.size,
            added = added,
            alreadyCached = already,
            failed = failed,
        )
    }
}
