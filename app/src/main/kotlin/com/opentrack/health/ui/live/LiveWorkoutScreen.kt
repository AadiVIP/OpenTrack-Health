package com.opentrack.health.ui.live

import android.content.Intent
import android.net.Uri
import android.provider.Settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.automirrored.rounded.DirectionsRun
import androidx.compose.material.icons.rounded.GpsFixed
import androidx.compose.material.icons.rounded.GpsOff
import androidx.compose.material.icons.rounded.GpsNotFixed
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.opentrack.health.domain.model.LocationPhase
import com.opentrack.health.domain.model.LocationState
import com.opentrack.health.domain.model.UnitSystem
import com.opentrack.health.ui.common.UiFormat
import com.opentrack.health.ui.components.EmbeddedInsets
import com.opentrack.health.ui.components.MetricTile
import com.opentrack.health.ui.components.ReliabilityBadge

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveWorkoutScreen(
    viewModel: LiveWorkoutViewModel = hiltViewModel(),
    onClose: () -> Unit,
    onFinished: (String) -> Unit,
) {
    // Only the slices each section draws are collected here. The full 1 Hz state flow is never
    // read at the root, so a tick cannot recompose the Scaffold or the whole list.
    val header by viewModel.header.collectAsStateWithLifecycle()
    val completedId by viewModel.completedSessionId.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    var confirmStop by remember { mutableStateOf(false) }

    if (completedId != null) {
        LaunchedEffect(completedId) {
            val finished = completedId ?: return@LaunchedEffect
            // Cleared before navigating: this screen is removed from the back stack by
            // onFinished, so any code after the navigation call may never run. A stale id would
            // then bounce the next workout straight to the previous summary.
            viewModel.clearCompleted()
            onFinished(finished)
        }
    }

    val imperial = settings.profile.unitSystem == UnitSystem.IMPERIAL
    val context = LocalContext.current

    // The root Scaffold in AppNavHost already applies the system-bar insets, so this
    // inner one must not apply them again — see [EmbeddedInsets].
    Scaffold(
        contentWindowInsets = EmbeddedInsets.Scaffold,
        topBar = {
            TopAppBar(
                windowInsets = EmbeddedInsets.TopAppBar,
                title = { Text(header.workoutName.ifBlank { "Active workout" }) },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Rounded.Close, contentDescription = "Minimise workout")
                    }
                },
                actions = {
                    if (header.autoStarted) {
                        Text(
                            "AUTO",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.padding(end = 12.dp),
                        )
                    }
                    ReliabilityBadge(header.reliabilityTier, modifier = Modifier.padding(end = 8.dp))
                },
            )
        },
    ) { padding ->
        if (!header.running && completedId == null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    Icons.AutoMirrored.Rounded.DirectionsRun,
                    contentDescription = null,
                    modifier = Modifier.size(48.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                Text("No workout is running", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Start a workout from the catalogue or the Quick Settings tile.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(12.dp))
                Button(onClick = onClose) { Text("Back") }
            }
            return@Scaffold
        }

        LazyColumn(
            modifier = Modifier.padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Each item collects only its own slice. A 1 Hz tick therefore invalidates this
            // node and nothing above it: the Scaffold, the app bar and the list stay put.
            item(key = "metrics", contentType = "live-metrics") {
                val metrics by viewModel.metrics.collectAsStateWithLifecycle()
                LiveMetricsCard(
                    metrics = metrics,
                    paused = header.paused,
                    autoPaused = header.autoPaused,
                    imperial = imperial,
                )
            }

            item(key = "location", contentType = "live-location") {
                val location by viewModel.location.collectAsStateWithLifecycle()
                val sensorMessage by viewModel.sensorMessage.collectAsStateWithLifecycle()
                LiveLocationCard(
                    location = location,
                    sensorMessage = sensorMessage,
                    context = context,
                )
            }

            item(key = "calories", contentType = "live-calories") {
                val metrics by viewModel.metrics.collectAsStateWithLifecycle()
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricTile(
                        icon = Icons.Rounded.LocalFireDepartment,
                        label = "Active kcal",
                        value = UiFormat.calories(metrics.activeCalories),
                        modifier = Modifier.weight(1f),
                        tint = MaterialTheme.colorScheme.error,
                    )
                    MetricTile(
                        icon = Icons.AutoMirrored.Rounded.DirectionsRun,
                        label = "Steps",
                        value = UiFormat.steps(metrics.steps),
                        modifier = Modifier.weight(1f),
                        tint = MaterialTheme.colorScheme.secondary,
                    )
                }
            }

            item(key = "elevation", contentType = "live-elevation") {
                val metrics by viewModel.metrics.collectAsStateWithLifecycle()
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricTile(
                        icon = Icons.AutoMirrored.Rounded.TrendingUp,
                        label = "Elevation gain",
                        value = UiFormat.elevation(metrics.elevationGainM, imperial),
                        modifier = Modifier.weight(1f),
                    )
                    MetricTile(
                        icon = Icons.Rounded.Timer,
                        label = "Total kcal",
                        value = UiFormat.calories(metrics.totalCalories),
                        modifier = Modifier.weight(1f),
                        tint = MaterialTheme.colorScheme.tertiary,
                    )
                }
            }

            item(key = "controls", contentType = "live-controls") {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            if (header.paused) viewModel.resume() else viewModel.pause()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp),
                    ) {
                        Icon(
                            if (header.paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                            contentDescription = null,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(if (header.paused) "Resume" else "Pause")
                    }
                    OutlinedButton(
                        onClick = { confirmStop = true },
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) {
                        Icon(Icons.Rounded.Stop, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Finish")
                    }
                }
            }

            item(key = "footer", contentType = "live-footer") {
                Text(
                    "Tracking is protected by a foreground service. You can close this screen and the workout keeps running.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    if (confirmStop) {
        AlertDialog(
            onDismissRequest = { confirmStop = false },
            title = { Text("Finish workout?") },
            text = { Text("Your route, steps and calories will be saved to History and queued for Health Connect.") },
            confirmButton = {
                Button(onClick = {
                    confirmStop = false
                    viewModel.stop()
                }) { Text("Finish") }
            },
            dismissButton = {
                TextButton(onClick = { confirmStop = false }) { Text("Keep going") }
            },
        )
    }
}

/**
 * The headline card.
 *
 * Takes plain values rather than the whole state so Compose can skip it when nothing it draws
 * changed; the caller collects [LiveMetrics] once, at this node.
 */
@Composable
private fun LiveMetricsCard(
    metrics: LiveMetrics,
    paused: Boolean,
    autoPaused: Boolean,
    imperial: Boolean,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (paused) MaterialTheme.colorScheme.tertiaryContainer
            else MaterialTheme.colorScheme.primaryContainer,
        ),
        shape = RoundedCornerShape(24.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                if (autoPaused) "Auto-paused" else if (paused) "Paused" else "Active",
                style = MaterialTheme.typography.labelLarge,
            )
            Text(
                UiFormat.duration(metrics.activeDurationMs),
                style = MaterialTheme.typography.displayMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                UiFormat.distance(metrics.distanceMeters, imperial),
                style = MaterialTheme.typography.headlineMedium,
            )
            Text(
                "Distance • ${metrics.distanceSourceLabel}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (metrics.stepsEstimated) {
                Text(
                    "Steps/distance estimated from cadence",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
            Spacer(Modifier.height(10.dp))
            // Equal thirds rather than intrinsic widths: three stats measured on their own
            // content overflow the card as soon as the font scale rises.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                LiveStat(
                    label = "Pace",
                    value = UiFormat.paceWithUnit(metrics.paceSecPerKm, imperial),
                    modifier = Modifier.weight(1f),
                )
                LiveStat(
                    label = "Cadence",
                    value = "${metrics.cadenceSpm.toInt()} spm",
                    modifier = Modifier.weight(1f),
                )
                LiveStat(
                    label = "Speed",
                    value = UiFormat.speed(metrics.speedMps, imperial),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** The GPS status card. Its own subscription, so a 1 Hz tick only redraws this card. */
@Composable
private fun LiveLocationCard(
    location: LocationState,
    sensorMessage: String?,
    context: android.content.Context,
) {
    val phaseColor = when (location.phase) {
        LocationPhase.LOCKED -> MaterialTheme.colorScheme.primary
        LocationPhase.ACQUIRING -> MaterialTheme.colorScheme.tertiary
        LocationPhase.WEAK_PEDOMETER_FALLBACK -> MaterialTheme.colorScheme.secondary
        LocationPhase.PRECISE_LOCATION_OFF -> MaterialTheme.colorScheme.error
        LocationPhase.DISABLED -> MaterialTheme.colorScheme.error
    }
    val phaseIcon = when (location.phase) {
        LocationPhase.LOCKED -> Icons.Rounded.GpsFixed
        LocationPhase.ACQUIRING -> Icons.Rounded.GpsNotFixed
        LocationPhase.WEAK_PEDOMETER_FALLBACK -> Icons.Rounded.GpsNotFixed
        LocationPhase.PRECISE_LOCATION_OFF -> Icons.Rounded.GpsOff
        LocationPhase.DISABLED -> Icons.Rounded.GpsOff
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = RoundedCornerShape(18.dp),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.Top) {
            Icon(phaseIcon, contentDescription = null, tint = phaseColor)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    location.displayLabel(),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = phaseColor,
                )
                Text(
                    "${location.satellitesLabel} • fix ${UiFormat.relativeAge(location.lastFixAgeMs)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                location.accuracyMeters?.let {
                    Text(
                        "Accuracy ±${it.toInt()} m",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (location.needsPreciseLocation) {
                    // The one failure mode that looks identical to a dead GPS chip:
                    // Android 12+ grants "approximate" and GPS_PROVIDER then delivers
                    // literally nothing. One tap fixes it, so offer the tap.
                    Text(
                        "Android is only sharing approximate location, so GPS stays silent. " +
                            "Tap to allow precise location.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Spacer(Modifier.height(6.dp))
                    Button(
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.parse("package:${context.packageName}"),
                                    ),
                                )
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    ) { Text("Enable precise location", maxLines = 1, softWrap = false) }
                } else if (!location.providerEnabled) {
                    Text(
                        "Location is turned off in system settings. Tracking continues with the pedometer.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                } else if (!location.permissionGranted) {
                    Text(
                        "Location permission is missing. Tracking continues with the pedometer.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                } else if (location.source == LocationState.SOURCE_AWAITING_VISIBILITY) {
                    // Android 14 refuses while-in-use location to a service that was
                    // started from the background. This screen being on-screen is
                    // exactly the moment the session gets promoted, so explain it.
                    Text(
                        "This workout was detected in the background. GPS starts now that the app is open.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                sensorMessage?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
                }
            }
        }
    }
}

@Composable
private fun LiveStat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
