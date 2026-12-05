package com.opentrack.health.data.maps

import android.util.Log
import com.opentrack.health.domain.engine.TileFetcher
import com.opentrack.health.domain.engine.TileIndex
import com.opentrack.health.domain.engine.TileStore
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.modules.SqlTileWriter
import org.osmdroid.tileprovider.tilesource.ITileSource
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.MapTileIndex
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Downloads individual tiles straight from the OpenStreetMap tile server.
 *
 * Deliberately not osmdroid's downloader: that path runs inside its own thread pool and surfaces
 * failures by dropping a tile, which is fine for panning but useless for a bounded, user-initiated
 * job that has to report "12 tiles failed — you appear to be offline". A plain
 * `HttpURLConnection` here is a dozen lines and its failures are visible.
 */
class OsmTileFetcher(
    // getTileURLString lives on OnlineTileSourceBase; the ITileSource interface does not expose it.
    private val tileSource: OnlineTileSourceBase = TileSourceFactory.MAPNIK,
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 15_000,
) : TileFetcher {

    override fun fetch(tile: TileIndex): ByteArray? {
        var connection: HttpURLConnection? = null
        return try {
            val index = MapTileIndex.getTileIndex(tile.zoom, tile.x, tile.y)
            val url = URL(tileSource.getTileURLString(index))
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                instanceFollowRedirects = true
                // osmdroid requires an identifying User-Agent; OSM's tile policy blocks the
                // default JVM one outright.
                val agent = Configuration.getInstance().userAgentValue
                if (!agent.isNullOrBlank()) setRequestProperty("User-Agent", agent)
                setRequestProperty("Accept", "image/png,image/*;q=0.8")
            }
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                // 404 (no tile at this zoom), 429 (throttled) and 5xx all land here. Returning
                // null counts the tile as failed without aborting the rest of the run.
                Log.w(TAG, "Tile ${tile.key} returned HTTP $code")
                return null
            }
            val bytes = connection.inputStream.use { it.readBytes() }
            if (bytes.isEmpty()) null else bytes
        } catch (e: Exception) {
            // Offline, DNS failure, TLS error, timeout, malformed URL: all the same to the caller.
            Log.w(TAG, "Tile ${tile.key} failed: ${e.javaClass.simpleName} ${e.message}")
            null
        } finally {
            runCatching { connection?.disconnect() }
        }
    }

    private companion object {
        const val TAG = "OsmTileFetcher"
    }
}

/**
 * Stores tiles in osmdroid's own `SqlTileWriter`, so the map's normal render path finds them.
 *
 * Writing through [SqlTileWriter] rather than dropping PNGs into the archive cache is what makes
 * a cached tile actually usable offline: the map reads from this database first, and a tile that
 * only exists as a loose file in a directory osmdroid does not scan is invisible.
 *
 * The writer is opened once per caching run and [close]d in a `finally` by the caller. Leaving it
 * open would hold the SQLite database open and lock out `MapView`'s own writer.
 */
class OsmTileStore(
    private val tileSource: ITileSource = TileSourceFactory.MAPNIK,
) : TileStore, AutoCloseable {

    private var writer: SqlTileWriter? = null

    /**
     * Opens the writer, creating the osmdroid directories first.
     *
     * `SqlTileWriter` assumes `Configuration.osmdroidTileCache` exists; when it does not, its
     * database open throws and the whole cache run dies before the first tile. Creating the tree
     * here is the difference between "caching works" and "caching crashes on a fresh install".
     */
    private fun writer(): SqlTileWriter {
        writer?.let { return it }
        val configuration = Configuration.getInstance()
        runCatching { configuration.osmdroidBasePath?.mkdirs() }
        runCatching { configuration.osmdroidTileCache?.mkdirs() }
        return SqlTileWriter().also { writer = it }
    }

    override fun exists(tile: TileIndex): Boolean = try {
        writer().exists(tileSource, MapTileIndex.getTileIndex(tile.zoom, tile.x, tile.y))
    } catch (e: Exception) {
        // A database error here is reported as "not cached", which makes the caller try to
        // download it. That is the safe direction: a redundant download beats a skipped tile.
        Log.w(TAG, "exists(${tile.key}) failed: ${e.message}")
        false
    }

    override fun save(tile: TileIndex, data: ByteArray): Boolean = try {
        val index = MapTileIndex.getTileIndex(tile.zoom, tile.x, tile.y)
        val expiration = System.currentTimeMillis() + DEFAULT_TTL_MS
        writer().saveFile(tileSource, index, ByteArrayInputStream(data), expiration)
    } catch (e: Exception) {
        Log.w(TAG, "save(${tile.key}) failed: ${e.message}")
        false
    }

    /** Detaches the writer so the database is not left locked against `MapView`. */
    override fun close() {
        runCatching { writer?.onDetach() }
        writer = null
    }

    private companion object {
        const val TAG = "OsmTileStore"

        /** Tiles are good for a week; OSM roads do not change faster than that. */
        const val DEFAULT_TTL_MS = 7L * 24L * 60L * 60L * 1000L
    }
}
