package com.opentrack.health.ui.detail

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Straighten
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.VerticalAlignTop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.opentrack.health.domain.engine.RouteGeometry
import com.opentrack.health.domain.model.ReliabilityTier
import com.opentrack.health.domain.model.UnitSystem
import com.opentrack.health.ui.common.UiFormat
import com.opentrack.health.ui.components.MetricTile
import com.opentrack.health.ui.components.ReliabilityBadge
import com.opentrack.health.ui.components.ReliabilityCard
import com.opentrack.health.ui.components.RouteMap
import com.opentrack.health.ui.components.SectionHeader
import com.opentrack.health.ui.components.TrendLineChart
import com.opentrack.health.ui.components.paceColorFor
import org.osmdroid.tileprovider.cachemanager.CacheManager
import org.osmdroid.util.BoundingBox
import org.osmdroid.views.MapView

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DetailScreen(
    viewModel: DetailViewModel = hiltViewModel(),
    onBack: () -> Unit,
    onDeleted: () -> Unit,
) {
    val detail by viewModel.detail.collectAsStateWithLifecycle()
    val analysis by viewModel.analysis.collectAsStateWithLifecycle()
    val splits = analysis.splits
    val catalog by viewModel.catalog.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var menuOpen by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }
    var showNotes by remember { mutableStateOf(false) }
    var showReassign by remember { mutableStateOf(false) }
    var mapView by remember { mutableStateOf<MapView?>(null) }
    var caching by remember { mutableStateOf(false) }

    val gpxLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/gpx+xml"),
    ) { uri ->
        if (uri != null) viewModel.exportGpx(uri)
    }

    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            viewModel.clearMessage()
        }
    }

    val session = detail?.session
    val imperial = settings.profile.unitSystem == UnitSystem.IMPERIAL

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        session?.workoutName ?: "Workout",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = {
                        viewModel.shareGpx { uri ->
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "application/gpx+xml"
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(send, "Share GPX"))
                        }
                    }) {
                        Icon(Icons.Rounded.Share, contentDescription = "Share GPX")
                    }
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Rounded.MoreVert, contentDescription = "More actions")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Save GPX") },
                            leadingIcon = { Icon(Icons.Rounded.Download, contentDescription = null) },
                            onClick = {
                                menuOpen = false
                                gpxLauncher.launch(viewModel.suggestedFileName())
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Change workout type") },
                            leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                            onClick = {
                                menuOpen = false
                                showReassign = true
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Delete workout") },
                            leadingIcon = { Icon(Icons.Rounded.Delete, contentDescription = null) },
                            onClick = {
                                menuOpen = false
                                showDelete = true
                            },
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        if (session == null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(padding)
                    .padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }
        val unit = settings.profile.unitSystem
        val tier = runCatching { ReliabilityTier.valueOf(session.reliabilityTier) }
            .getOrDefault(ReliabilityTier.LOW)
        val catalogEntry = catalog.find { it.id == session.workoutId }
        // Trimming is expressed against the original recording window, so a second trim cannot
        // silently re-crop an already cropped session. Points outside the kept window have been
        // deleted, so the usable base is bounded by what still exists in the track.
        val routePoints = detail?.route.orEmpty()
        val trackStart = routePoints.firstOrNull()?.timestampMs
        val trackEnd = routePoints.lastOrNull()?.timestampMs
        val trimBaseStart = maxOf(
            session.originalStartTimeMs ?: session.startTimeMs,
            trackStart ?: Long.MIN_VALUE,
        )
        val trimBaseEnd = minOf(
            session.originalEndTimeMs ?: session.endTimeMs,
            trackEnd ?: Long.MAX_VALUE,
        )
        val span = (trimBaseEnd - trimBaseStart).coerceAtLeast(1L)
        var trimStartFraction by remember(session.id, session.startTimeMs, session.endTimeMs) {
            mutableFloatStateOf(((session.startTimeMs - trimBaseStart).toFloat() / span).coerceIn(0f, 1f))
        }
        var trimEndFraction by remember(session.id, session.startTimeMs, session.endTimeMs) {
            mutableFloatStateOf(((session.endTimeMs - trimBaseStart).toFloat() / span).coerceIn(0f, 1f))
        }
        val trimStartMs = trimBaseStart + (span * trimStartFraction).toLong()
        val trimEndMs = trimBaseStart + (span * trimEndFraction).toLong()

        // The sliders fire on every frame of a drag, so the preview is computed in the ViewModel
        // on Dispatchers.Default rather than by walking the track here.
        val trimPreview by viewModel.trimPreview.collectAsStateWithLifecycle()
        LaunchedEffect(trimStartMs, trimEndMs) {
            viewModel.updateTrimPreview(trimStartMs, trimEndMs)
        }

        LazyColumn(
            modifier = Modifier.padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            UiFormat.dateTime(session.startTimeMs),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            session.category,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    ReliabilityBadge(tier)
                }
                Spacer(Modifier.height(6.dp))
                // Up to three flags on one line. At a large font scale that is wider than the
                // card, so the group wraps instead of clipping the last one.
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val flags = buildList {
                        if (session.autoDetected) add("Auto-detected")
                        if (session.autoPaused) add("Auto-pause used")
                        if (session.trimmed) add("Trimmed")
                    }
                    flags.forEach { flag ->
                        Text(
                            flag,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }

            if (analysis.mapPlan.rawPointCount >= 2) {
                item {
                    Card(shape = RoundedCornerShape(20.dp)) {
                        Column {
                            RouteMap(
                                plan = analysis.mapPlan,
                                onMapReady = { mapView = it },
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "${analysis.mapPlan.rawPointCount} GPS points",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedButton(
                                    enabled = !caching && mapView != null,
                                    onClick = {
                                        val map = mapView ?: return@OutlinedButton
                                        val bounds = analysis.mapPlan.bounds ?: return@OutlinedButton
                                        if (!bounds.hasSpan) return@OutlinedButton
                                        caching = true
                                        runCatching {
                                            val box = BoundingBox(
                                                bounds.maxLatitude,
                                                bounds.maxLongitude,
                                                bounds.minLatitude,
                                                bounds.minLongitude,
                                            ).increaseByScale(1.4f)
                                            // Without the callback the button stayed disabled on
                                            // "Caching…" forever, because nothing ever cleared it.
                                            CacheManager(map).downloadAreaAsync(
                                                context,
                                                box,
                                                12,
                                                16,
                                                object : CacheManager.CacheManagerCallback {
                                                    // osmdroid calls these on a worker thread; Compose
                                                    // state must be written on the main thread.
                                                    override fun onTaskComplete() {
                                                        map.post { caching = false }
                                                    }

                                                    override fun onTaskFailed(errors: Int) {
                                                        map.post { caching = false }
                                                    }

                                                    override fun updateProgress(
                                                        progress: Int,
                                                        currentZoomLevel: Int,
                                                        zoomMin: Int,
                                                        zoomMax: Int,
                                                    ) = Unit

                                                    override fun downloadStarted() = Unit

                                                    override fun setPossibleTilesInArea(total: Int) = Unit
                                                },
                                            )
                                        }.onFailure {
                                            caching = false
                                        }
                                    },
                                ) {
                                    Text(if (caching) "Caching…" else "Cache offline")
                                }
                            }
                            if (analysis.paceLegend.isNotEmpty()) {
                                PaceLegend(
                                    bands = analysis.paceLegend,
                                    imperial = imperial,
                                )
                            }
                        }
                    }
                }
            }

            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricTile(
                        icon = Icons.Rounded.Straighten,
                        label = "Distance",
                        value = UiFormat.distance(session.distanceMeters, unit == UnitSystem.IMPERIAL),
                        modifier = Modifier.weight(1f),
                    )
                    MetricTile(
                        icon = Icons.Rounded.Timer,
                        label = "Active time",
                        value = UiFormat.duration(session.activeDurationMs),
                        modifier = Modifier.weight(1f),
                        tint = MaterialTheme.colorScheme.secondary,
                    )
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricTile(
                        icon = Icons.AutoMirrored.Rounded.TrendingUp,
                        label = "Avg pace",
                        value = UiFormat.paceWithUnit(session.avgPaceSecPerKm, unit == UnitSystem.IMPERIAL),
                        modifier = Modifier.weight(1f),
                        tint = MaterialTheme.colorScheme.tertiary,
                    )
                    MetricTile(
                        icon = Icons.Rounded.LocalFireDepartment,
                        label = "Active kcal",
                        value = UiFormat.calories(session.activeCalories),
                        modifier = Modifier.weight(1f),
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricTile(
                        icon = Icons.Rounded.VerticalAlignTop,
                        label = "Elevation",
                        value = UiFormat.elevation(session.elevationGainM, unit == UnitSystem.IMPERIAL),
                        modifier = Modifier.weight(1f),
                    )
                    MetricTile(
                        icon = Icons.Rounded.Straighten,
                        label = "Steps",
                        value = UiFormat.steps(session.steps),
                        modifier = Modifier.weight(1f),
                        tint = MaterialTheme.colorScheme.secondary,
                    )
                }
            }

            item {
                ReliabilityCard(
                    tier = tier,
                    reason = catalogEntry?.reliabilityReason.orEmpty(),
                )
            }

            // Only rendered when the track actually carried altitude. A flat line drawn from
            // missing data would claim a profile the workout never had.
            if (analysis.elevationProfile.size >= 2) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        shape = RoundedCornerShape(18.dp),
                    ) {
                        Column(Modifier.padding(16.dp)) {
                            SectionHeader(title = "Elevation profile")
                            TrendLineChart(
                                values = analysis.elevationProfile,
                                labels = emptyList(),
                                height = 120,
                            )
                        }
                    }
                }
            }

            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    shape = RoundedCornerShape(18.dp),
                ) {
                    Column(Modifier.padding(16.dp)) {
                        SectionHeader(title = "Notes") {
                            TextButton(onClick = { showNotes = true }) { Text("Edit") }
                        }
                        Text(
                            session.notes.ifBlank { "No notes yet. Add how the workout felt, terrain or weather." },
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (session.notes.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant
                            else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }

            if (detail?.route.orEmpty().size >= 2) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        shape = RoundedCornerShape(18.dp),
                    ) {
                        Column(Modifier.padding(16.dp)) {
                            SectionHeader(title = "Trim workout")
                            Text(
                                "Forgot to stop? Choose the real start and finish. Distance, calories, steps and splits are recalculated from the surviving GPS points.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "Start ${UiFormat.time(trimStartMs)}  •  Finish ${UiFormat.time(trimEndMs)}",
                                style = MaterialTheme.typography.labelMedium,
                            )
                            val preview = trimPreview
                            if (preview != null) {
                                Text(
                                    if (preview.valid) {
                                        val distance = UiFormat.distance(preview.distanceM, imperial)
                                        "Keeps $distance • ${UiFormat.duration(preview.durationMs)}" +
                                            if (preview.elevationGainM > 0.5) {
                                                " • ${preview.elevationGainM.toInt()} m climb"
                                            } else {
                                                ""
                                            }
                                    } else {
                                        "That window is too short to keep"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (preview.valid) {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    } else {
                                        MaterialTheme.colorScheme.error
                                    },
                                )
                            }
                            Text("Start", style = MaterialTheme.typography.labelSmall)
                            Slider(
                                value = trimStartFraction,
                                onValueChange = {
                                    trimStartFraction = it.coerceIn(0f, (trimEndFraction - 0.02f).coerceAtLeast(0f))
                                },
                                valueRange = 0f..1f,
                            )
                            Text("Finish", style = MaterialTheme.typography.labelSmall)
                            Slider(
                                value = trimEndFraction,
                                onValueChange = {
                                    trimEndFraction = it.coerceIn((trimStartFraction + 0.02f).coerceAtMost(1f), 1f)
                                },
                                valueRange = 0f..1f,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                            ) {
                                TextButton(
                                    onClick = { viewModel.trim(trimStartMs, trimEndMs) },
                                    enabled = trimPreview?.valid != false,
                                ) { Text("Apply trim") }
                            }
                        }
                    }
                }
            }

            if (splits.isNotEmpty()) {
                // The split length follows the unit system, so the header says which one rather
                // than leaving a mile split looking like a short kilometre.
                item {
                    SectionHeader(
                        title = if (unit == UnitSystem.IMPERIAL) "Mile splits" else "Kilometre splits",
                    )
                }
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    ) {
                        Column(Modifier.padding(vertical = 6.dp)) {
                            splits.forEach { split ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        "${split.index}",
                                        modifier = Modifier.width(24.dp),
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                    Text(
                                        "%s %s".format(
                                            UiFormat.distance(split.distanceM, unit == UnitSystem.IMPERIAL),
                                            if (split.isPartial) "(partial)" else "",
                                        ),
                                        modifier = Modifier.weight(1f),
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    Text(
                                        UiFormat.paceWithUnit(split.paceSecPerKm, unit == UnitSystem.IMPERIAL),
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Text(
                                        UiFormat.elevation(split.elevationDeltaM, unit == UnitSystem.IMPERIAL),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showNotes && session != null) {
        var noteText by remember(session.notes) { mutableStateOf(session.notes) }
        AlertDialog(
            onDismissRequest = { showNotes = false },
            title = { Text("Workout notes") },
            text = {
                OutlinedTextField(
                    value = noteText,
                    onValueChange = { noteText = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                )
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.updateNotes(noteText)
                    showNotes = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showNotes = false }) { Text("Cancel") } },
        )
    }

    if (showDelete && session != null) {
        AlertDialog(
            onDismissRequest = { showDelete = false },
            title = { Text("Delete workout?") },
            text = { Text("This removes the session, its GPS track and any pending Health Connect update.") },
            confirmButton = {
                Button(onClick = {
                    showDelete = false
                    viewModel.delete(onDeleted)
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { showDelete = false }) { Text("Cancel") } },
        )
    }

    if (showReassign) {
        ReassignDialog(
            catalog = catalog,
            currentId = session?.workoutId,
            onDismiss = { showReassign = false },
            onPick = {
                viewModel.reassign(it)
                showReassign = false
            },
        )
    }
}

/**
 * Colour key for the route.
 *
 * The five bands are derived from this track's own pace range, so the legend has to show the
 * actual paces rather than fixed thresholds — otherwise the same colour would mean a different
 * speed on every workout.
 */
@Composable
private fun PaceLegend(
    bands: List<RouteGeometry.PaceLegendEntry>,
    imperial: Boolean,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        bands.forEach { band ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(width = 14.dp, height = 4.dp)
                        .background(paceColorFor(band.colorIndex), RoundedCornerShape(2.dp)),
                )
                Spacer(Modifier.width(3.dp))
                Text(
                    UiFormat.pace(band.minSecPerKm, imperial),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        Spacer(Modifier.weight(1f))
        Text(
            "fast",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun ReassignDialog(
    catalog: List<com.opentrack.health.domain.model.CatalogWorkout>,
    currentId: String?,
    onDismiss: () -> Unit,
    onPick: (com.opentrack.health.domain.model.CatalogWorkout) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(query, catalog) {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) catalog
        else catalog.filter { it.searchHaystack.contains(needle) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Change workout type") },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Search") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                Spacer(Modifier.height(8.dp))
                LazyColumn(modifier = Modifier.heightIn(max = 380.dp)) {
                    items(filtered.take(60), key = { it.id }) { workout ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    workout.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (workout.id == currentId) FontWeight.Bold else FontWeight.Normal,
                                )
                                Text(
                                    workout.category,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TextButton(onClick = { onPick(workout) }) { Text("Choose") }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

