package com.opentrack.health.ui.components

import android.content.Context
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.opentrack.health.domain.engine.GeoVertex
import com.opentrack.health.domain.engine.MapRenderPlan
import com.opentrack.health.domain.engine.RouteBounds
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.io.File

/**
 * Pace band palette. Worst pace first, so the legend reads slow-to-fast.
 *
 * Deliberately five fixed colours rather than a gradient: each becomes one Polyline, and on a
 * 3 GB device the difference between 5 overlays and 2 000 overlays is the difference between
 * drawing a route and being killed.
 */
private val PaceColors: List<Color> = listOf(
    Color(0xFFD94F4F),
    Color(0xFFE88A3C),
    Color(0xFFC9B43A),
    Color(0xFF4FA86B),
    Color(0xFF1E7A4E),
)

private fun paceColor(index: Int): Color = PaceColors[index.coerceIn(0, PaceColors.lastIndex)]

/** The colour a pace band is drawn in, so the legend and the route cannot disagree. */
fun paceColorFor(index: Int): Color = paceColor(index)

/**
 * osmdroid route viewer. No API key, no Google Maps.
 *
 * Low-RAM notes, learned from a 3 GB Samsung that died on a 2 000-point walk:
 * - The geometry arrives pre-decimated and pre-grouped in a [MapRenderPlan]; nothing here loops
 *   over the raw track.
 * - Tiles and the base path are pinned to cacheDir, and the in-memory tile cache is capped, so
 *   the map cannot grow an unbounded heap footprint.
 * - Camera fitting is deferred until the view has been laid out. Calling zoomToBoundingBox on a
 *   0×0 MapView is both a no-op and, on some devices, a crash.
 */
@Composable
fun RouteMap(
    plan: MapRenderPlan,
    modifier: Modifier = Modifier,
    interactive: Boolean = true,
    onMapReady: (MapView) -> Unit = {},
) {
    val context = LocalContext.current
    configureOsmdroid(context)

    val mapView = remember(context) {
        MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(interactive)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            setUseDataConnection(true)
            setTilesScaledToDpi(true)
            minZoomLevel = 3.0
            maxZoomLevel = 19.0
        }
    }

    DisposableEffect(mapView) {
        // onResume/onPause are the documented tile-provider lifecycle hooks. onDetach releases
        // the native tile cache; skipping it leaks every bitmap the map ever decoded.
        mapView.onResume()
        onDispose {
            runCatching { mapView.onPause() }
            runCatching { mapView.onDetach() }
        }
    }

    // The update block runs on every recomposition, which during a slider drag is every frame.
    // The plan carries a cheap signature so the overlay rebuild is skipped unless the geometry
    // genuinely changed.
    val lastSignature = remember { arrayOfNulls<String>(1) }

    AndroidView(
        factory = {
            mapView.also { onMapReady(it) }
        },
        modifier = modifier
            .fillMaxWidth()
            .height(230.dp),
        update = { map ->
            if (lastSignature[0] == plan.signature) return@AndroidView
            lastSignature[0] = plan.signature
            drawPlan(map, plan)
        },
    )
}

private fun drawPlan(map: MapView, plan: MapRenderPlan) {
    map.overlays.clear()
    val start = plan.start
    val end = plan.end
    if (start == null || plan.runs.isEmpty()) {
        // A single point is still worth showing: the start marker alone tells the user the track
        // was recorded but never moved, which is different from having no track at all.
        if (start != null) {
            map.overlays.add(marker(map, start, "Start"))
            centerOn(map, RouteBounds.of(listOf(start)))
        }
        map.invalidate()
        return
    }

    plan.runs.forEach { run ->
        val color = paceColor(run.colorIndex).toArgb()
        val vertices = run.vertices
        val line = Polyline().apply {
            setPoints(vertices.map { GeoPoint(it.latitude, it.longitude) })
            outlinePaint.strokeWidth = 9f
            outlinePaint.isAntiAlias = true
            outlinePaint.color = color
        }
        map.overlays.add(line)
    }
    map.overlays.add(marker(map, start, "Start"))
    if (end != null) map.overlays.add(marker(map, end, "Finish"))
    centerOn(map, plan.bounds)
    map.invalidate()
}

private fun marker(map: MapView, vertex: GeoVertex, title: String): Marker = Marker(map).apply {
    position = GeoPoint(vertex.latitude, vertex.longitude)
    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
    this.title = title
    setInfoWindow(null)
}

/**
 * Fits the camera once the view has real dimensions.
 *
 * A zero-width MapView computes an infinite zoom and a degenerate box divides by zero, so both
 * are guarded rather than caught. If the span is empty (a there-and-back loop that starts and
 * ends at the same coordinate) the camera is simply centred instead.
 */
private fun centerOn(map: MapView, bounds: RouteBounds?) {
    if (bounds == null) return
    map.post {
        if (map.width <= 0 || map.height <= 0) return@post
        if (!bounds.hasSpan) {
            map.controller.setZoom(17.0)
            map.controller.setCenter(GeoPoint(bounds.centerLatitude, bounds.centerLongitude))
            return@post
        }
        runCatching {
            map.zoomToBoundingBox(
                BoundingBox(
                    bounds.maxLatitude,
                    bounds.maxLongitude,
                    bounds.minLatitude,
                    bounds.minLongitude,
                ).increaseByScale(1.25f),
                false,
                80,
            )
        }.onFailure {
            map.controller.setZoom(15.0)
            map.controller.setCenter(GeoPoint(bounds.centerLatitude, bounds.centerLongitude))
        }
    }
}

/**
 * Applies the low-RAM osmdroid configuration.
 *
 * Idempotent and cheap, so calling it on every composition of the map is harmless; the actual
 * work happens once. Tiles go under cacheDir so an uninstall or "clear cache" reclaims them, and
 * the in-memory cache is capped because the default keeps far too many bitmaps for a 3 GB phone.
 */
fun configureOsmdroid(context: Context) {
    val configuration = Configuration.getInstance()
    if (configuration.userAgentValue == context.packageName) return
    configuration.userAgentValue = context.packageName
    // The directories are deliberately not created here: this function is also called from
    // composition, and mkdirs on the main thread during a screen transition is exactly the kind
    // of tiny disk write that shows up as jank. osmdroid creates them on first tile write.
    val base = File(context.cacheDir, "osmdroid")
    val tiles = File(base, "tiles")
    configuration.osmdroidBasePath = base
    configuration.osmdroidTileCache = tiles
    // The in-memory tile cache is what actually grows the heap while panning, and its default is
    // sized for a flagship. 64 tiles is still several screens of look-ahead at typical zooms.
    configuration.cacheMapTileCount = 64
    // On-disk cache is bounded separately so a long-lived install cannot fill internal storage.
    configuration.tileFileSystemCacheMaxBytes = 200L * 1024L * 1024L
    configuration.tileFileSystemCacheTrimBytes = 160L * 1024L * 1024L
}
