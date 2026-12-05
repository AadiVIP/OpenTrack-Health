package com.opentrack.health.ui.sensors

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.opentrack.health.ui.common.UiFormat
import com.opentrack.health.ui.components.EmbeddedInsets
import com.opentrack.health.ui.components.ChipRow
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SensorsScreen(
    viewModel: SensorsViewModel = hiltViewModel(),
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // A diagnostics snapshot that only loads once keeps showing the state from when the screen
    // was first opened, even after the user changes a permission or turns the GPS provider on.
    LifecycleResumeEffect(Unit) {
        val job = scope.launch { viewModel.refresh() }
        onPauseOrDispose { job.cancel() }
    }

    // The root Scaffold in AppNavHost already applies the system-bar insets, so this
    // inner one must not apply them again — see [EmbeddedInsets].
    Scaffold(
        contentWindowInsets = EmbeddedInsets.Scaffold,
        topBar = {
            TopAppBar(
                windowInsets = EmbeddedInsets.TopAppBar,
                title = { Text("Sensor diagnostics") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { viewModel.restartPedometer() }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Restart pedometer")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                DiagnosticsCard(title = "Pedometer (passive)") {
                    StatusLine("Step counter", state.sensors.any { it.name == "Step counter" && it.available })
                    StatusLine("Step detector", state.sensors.any { it.name == "Step detector" && it.available })
                    StatusLine("Activity permission", state.activityRecognition)
                    InfoLine("Runtime", if (state.stepState.active) "Active" else "Stopped")
                    InfoLine("Source", state.stepState.source)
                    InfoLine("Cumulative at boot", state.stepState.cumulativeAtBoot?.toString() ?: "—")
                    InfoLine("Last delta", state.stepState.lastDelta.toString())
                    InfoLine("Status", state.stepState.message)
                    Button(onClick = viewModel::restartPedometer) { Text("Restart pedometer") }
                }
            }

            item {
                DiagnosticsCard(title = "Location") {
                    StatusLine("GPS provider", state.gpsProvider)
                    StatusLine("Fused provider (fallback)", state.fusedProvider)
                    StatusLine("Network provider", state.networkProvider)
                    StatusLine("Precise location granted", state.fineLocation)
                    StatusLine("Approximate location granted", state.coarseLocation)
                    StatusLine("Location usable", state.locationUsable)
                    StatusLine("Background location (for auto-start)", state.backgroundLocation)
                    // The exact line a support conversation needs: GPS off plus fine granted
                    // versus GPS on but only coarse granted look identical on screen otherwise.
                    InfoLine(
                        "GPS source",
                        when {
                            state.locationUsable && state.gpsProvider -> "GPS_PROVIDER active"
                            state.locationUsable && state.fusedProvider -> "GPS quiet — FUSED_PROVIDER warm-up"
                            state.coarseLocation && !state.fineLocation -> "Approximate only — precise location off"
                            !state.locationUsable -> "Location switch off"
                            else -> "No provider available"
                        },
                    )
                    InfoLine("Last fix", state.lastFixTimeMs?.let { UiFormat.dateTime(it) } ?: "No fix in provider cache")
                    InfoLine("Last fix age", UiFormat.relativeAge(state.lastFixAgeMs))
                    InfoLine("Accuracy", state.lastFixAccuracy?.let { "±${it.toInt()} m" } ?: "—")
                    ChipRow {
                        OutlinedButton(onClick = {
                            runCatching {
                                context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                            }
                        }) { Text("Location settings", maxLines = 1, softWrap = false) }
                        OutlinedButton(onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.parse("package:${context.packageName}"),
                                    ),
                                )
                            }
                        }) { Text("App permissions", maxLines = 1, softWrap = false) }
                    }
                }
            }

            item {
                DiagnosticsCard(title = "Motion and environment") {
                    state.sensors.forEach { sensor ->
                        StatusLine(sensor.name, sensor.available, sensor.detail)
                    }
                    // Floors are barometer-only, so this line answers the question the detail
                    // screen raises: why some workouts show a floor count and some do not.
                    InfoLine(
                        "Floor tracking",
                        if (state.barometerAvailable) {
                            "Active — flights counted from pressure, 3 m per floor"
                        } else {
                            "Unavailable — no barometer, so no floor records are written"
                        },
                    )
                }
            }

            item {
                DiagnosticsCard(title = "Workout detection") {
                    StatusLine("Play Services available", state.gmsAvailable)
                    StatusLine("Auto-detection enabled", state.autoDetectionEnabled)
                    InfoLine("Preferred engine", if (state.playServicesPreferred) "Play Services transitions" else "AOSP significant motion")
                    InfoLine("Sensor mode", state.sensorMode)
                    InfoLine("Minimum sustained", "${state.minimumSustainedMinutes} min")
                    if (!state.gmsAvailable) {
                        Text(
                            "Without Play Services, OpenTrack uses the AOSP significant-motion sensor and a step-count window. No GPS runs while idle.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            item {
                DiagnosticsCard(title = "Permissions and power") {
                    StatusLine("Notifications", state.notifications)
                    StatusLine("Battery unrestricted", !state.batteryOptimized)
                    InfoLine("Health Connect", state.healthConnectStatus)
                    Text(
                        "Some phone manufacturers (Xiaomi, Huawei, Samsung, OnePlus) aggressively stop background services. " +
                            "Exempt OpenTrack from battery optimisation if long workouts stop unexpectedly.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.parse("package:${context.packageName}"),
                                ),
                            )
                        }
                    }) { Text("Open app settings") }
                }
            }
        }
    }
}

@Composable
private fun DiagnosticsCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
private fun StatusLine(label: String, ok: Boolean, detail: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.Error,
            contentDescription = null,
            tint = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            if (detail != null) {
                Text(
                    detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text(
            if (ok) "Available" else "Missing",
            style = MaterialTheme.typography.labelSmall,
            color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodySmall)
    }
}
