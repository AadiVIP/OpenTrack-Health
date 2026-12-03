package com.opentrack.health.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.opentrack.health.domain.model.RoutePointSummary
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.util.BoundingBox

/**
 * osmdroid route viewer. No API key, no Google Maps. Tiles are cached on disk by osmdroid and
 * remain usable offline after being viewed or pre-cached through the route detail action.
 */
@Composable
fun RouteMap(
    route: List<RoutePointSummary>,
    modifier: Modifier = Modifier,
    interactive: Boolean = true,
    onMapReady: (MapView) -> Unit = {},
) {
    val context = LocalContext.current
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
        mapView.onResume()
        onDispose {
            mapView.onPause()
            mapView.onDetach()
        }
    }
    // `update` runs on every recomposition, and recomposition happens constantly while a slider
    // is being dragged. Re-fitting the camera each time would fight the user's pan and zoom, so
    // the overlays are rebuilt only when the route itself changes.
    val routeSignature = remember(
        route.size,
        route.firstOrNull()?.timestampMs,
        route.lastOrNull()?.timestampMs,
    ) {
        "${route.size}:${route.firstOrNull()?.timestampMs}:${route.lastOrNull()?.timestampMs}"
    }
    val lastFitted = remember { arrayOfNulls<String>(1) }
    AndroidView(
        factory = {
            mapView.also { onMapReady(it) }
        },
        modifier = modifier
            .fillMaxWidth()
            .height(230.dp),
        update = { map ->
            if (lastFitted[0] == routeSignature) return@AndroidView
            lastFitted[0] = routeSignature
            map.overlays.clear()
            if (route.size >= 2) {
                val geoPoints = route.map { GeoPoint(it.latitude, it.longitude) }
                val line = Polyline().apply {
                    setPoints(geoPoints)
                    outlinePaint.strokeWidth = 9f
                    outlinePaint.isAntiAlias = true
                    outlinePaint.color = android.graphics.Color.rgb(0, 108, 76)
                }
                map.overlays.add(line)
                val start = Marker(map).apply {
                    position = geoPoints.first()
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                    title = "Start"
                    setInfoWindow(null)
                }
                val end = Marker(map).apply {
                    position = geoPoints.last()
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                    title = "Finish"
                    setInfoWindow(null)
                }
                map.overlays.add(start)
                map.overlays.add(end)
                runCatching {
                    map.zoomToBoundingBox(
                        BoundingBox.fromGeoPoints(geoPoints).increaseByScale(1.25f),
                        false,
                        80,
                    )
                }.onFailure { map.controller.setZoom(15.0); map.controller.setCenter(geoPoints.first()) }
            }
            map.invalidate()
        },
    )
}
