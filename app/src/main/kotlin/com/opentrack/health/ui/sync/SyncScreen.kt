package com.opentrack.health.ui.sync

import android.content.ActivityNotFoundException
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.health.connect.client.PermissionController
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.opentrack.health.health.HealthAvailability
import com.opentrack.health.health.HealthAvailabilityMapper
import com.opentrack.health.ui.common.HealthConnectLauncher
import com.opentrack.health.ui.common.UiFormat
import com.opentrack.health.ui.components.EmbeddedInsets
import com.opentrack.health.ui.components.ChipLabel
import com.opentrack.health.ui.components.ChipRow
import com.opentrack.health.ui.components.InlineNote
import com.opentrack.health.ui.components.SectionHeader
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncScreen(
    viewModel: SyncViewModel = hiltViewModel(),
    onBack: () -> Unit,
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val meta by viewModel.syncMeta.collectAsStateWithLifecycle()
    val audit by viewModel.audit.collectAsStateWithLifecycle()
    val availability by viewModel.availability.collectAsStateWithLifecycle()
    val permissions by viewModel.permissions.collectAsStateWithLifecycle()
    val syncing by viewModel.syncing.collectAsStateWithLifecycle()
    val importingWeights by viewModel.importingWeights.collectAsStateWithLifecycle()
    // Derived from the collected permission state, so granting weight read in Health Connect and
    // returning to this screen re-enables the button without a restart.
    val weightReadGranted = viewModel.weightReadPermission in permissions.grantedPermissions
    val lastResult by viewModel.lastResult.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var showDetail by remember { mutableStateOf<com.opentrack.health.data.local.entity.SyncLogEntity?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    // Every outbound intent is allowed to fail: on an Android 13 phone with no Play Store, or a
    // Health Connect build without the permission activity, startActivity throws. A snackbar is
    // the difference between "nothing happened" and knowing why.
    fun notify(message: String) {
        scope.launch { snackbarHostState.showSnackbar(message) }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        PermissionController.createRequestPermissionResultContract(),
    ) { granted -> viewModel.onPermissionsResult(granted) }

    // Availability and grants can change while the app is in the background (the user may grant
    // Health Connect access from system settings), so this refreshes on resume, not once.
    LifecycleResumeEffect(Unit) {
        viewModel.onScreenResumed()
        onPauseOrDispose { }
    }

    // The root Scaffold in AppNavHost already applies the system-bar insets, so this
    // inner one must not apply them again — see [EmbeddedInsets].
    Scaffold(
        contentWindowInsets = EmbeddedInsets.Scaffold,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                windowInsets = EmbeddedInsets.TopAppBar,
                title = { Text("Health Connect") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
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
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                when {
                                    availability != HealthAvailability.AVAILABLE -> Icons.Rounded.CloudOff
                                    permissions.granted -> Icons.Rounded.CheckCircle
                                    else -> Icons.Rounded.CloudSync
                                },
                                contentDescription = null,
                                tint = when {
                                    availability != HealthAvailability.AVAILABLE -> MaterialTheme.colorScheme.error
                                    permissions.granted -> MaterialTheme.colorScheme.primary
                                    else -> MaterialTheme.colorScheme.tertiary
                                },
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    HealthAvailabilityMapper.headline(availability),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    when {
                                        availability != HealthAvailability.AVAILABLE ->
                                            HealthAvailabilityMapper.detail(availability)
                                        permissions.granted ->
                                            "Permissions granted. Writes are idempotent with stable client record ids."
                                        else ->
                                            "Permissions are requested only when you enable syncing."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        when {
                            availability == HealthAvailability.UPDATE_REQUIRED -> {
                                Button(onClick = {
                                    if (!HealthConnectLauncher.openPlayStore(context)) {
                                        notify("No Play Store on this device — install Health Connect manually")
                                    }
                                }) { Text("Install / Update Health Connect") }
                            }
                            // Nothing to press on NOT_SUPPORTED: the OS has no Health Connect at
                            // all, so a Play Store button would just confuse. The detail text
                            // above already says the app works fully offline without it.
                            availability == HealthAvailability.NOT_SUPPORTED -> Unit
                            !permissions.granted -> {
                                Button(onClick = {
                                    // The contract can throw ActivityNotFoundException when the
                                    // provider is present but its permission activity is not —
                                    // common on Android 13 builds. Never let that be silent.
                                    try {
                                        permissionLauncher.launch(viewModel.requiredPermissions)
                                    } catch (e: ActivityNotFoundException) {
                                        notify("Health Connect permissions screen is unavailable")
                                    } catch (e: SecurityException) {
                                        notify("Health Connect refused the permission request")
                                    }
                                }) { Text("Grant Health Connect permissions") }
                            }
                            else -> {
                                OutlinedButton(onClick = {
                                    if (!HealthConnectLauncher.openSettings(context)) {
                                        notify("Health Connect settings are unavailable on this build")
                                    }
                                }) { Text("Open Health Connect settings") }
                            }
                        }
                    }
                }
            }

            if (permissions.needsFloorsPermission) {
                item(key = "floors-permission") {
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        ),
                    ) {
                        Column(Modifier.padding(16.dp)) {
                            Text(
                                "Count flights of stairs",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Granting floor access lets OpenTrack publish the floors you climbed during " +
                                    "workouts that had a barometer. Every 3 m of ascent counts as one floor. " +
                                    "It is only ever taken from the pressure sensor, never from GPS altitude.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = {
                                try {
                                    permissionLauncher.launch(setOf(viewModel.floorsPermission))
                                } catch (e: ActivityNotFoundException) {
                                    notify("Health Connect permissions screen is unavailable")
                                } catch (e: SecurityException) {
                                    notify("Health Connect refused the permission request")
                                }
                            }) { Text("Allow floors") }
                        }
                    }
                }
            }

            if (permissions.needsRoutePermission && settings.health.syncExerciseRoutes) {
                item(key = "route-permission") {
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        ),
                    ) {
                        Column(Modifier.padding(16.dp)) {
                            Text(
                                "Add GPS routes to your workouts",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "You are already connected. Granting exercise-route access lets OpenTrack attach the " +
                                    "GPS track, lap splits and speed samples to each workout, so other apps can show " +
                                    "the route instead of just the duration.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = {
                                try {
                                    permissionLauncher.launch(setOf(viewModel.routePermission))
                                } catch (e: ActivityNotFoundException) {
                                    notify("Health Connect permissions screen is unavailable")
                                } catch (e: SecurityException) {
                                    notify("Health Connect refused the permission request")
                                }
                            }) { Text("Allow routes") }
                        }
                    }
                }
            }

            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                ) {
                    Column(Modifier.padding(16.dp)) {
                        SettingSwitch(
                            title = "Write workouts and daily totals",
                            subtitle = "Workouts, GPS routes, steps, distance, calories, hydration, weight, height and sleep.",
                            checked = settings.health.writeEnabled,
                            onCheckedChange = viewModel::setWriteEnabled,
                        )
                        SettingSwitch(
                            title = "Two-way sync",
                            subtitle = "Also read Health Connect data from other apps into OpenTrack. Background reads require the extra permission.",
                            checked = settings.health.twoWaySync,
                            onCheckedChange = viewModel::setTwoWay,
                        )
                        SettingSwitch(
                            title = "Include sleep",
                            subtitle = "Add sleep sessions to Health Connect.",
                            checked = settings.health.syncSleep,
                            onCheckedChange = { value -> viewModel.updateHealth { it.copy(syncSleep = value) } },
                        )
                        SettingSwitch(
                            title = "Include weight",
                            subtitle = "Add weight entries to Health Connect.",
                            checked = settings.health.syncWeight,
                            onCheckedChange = { value -> viewModel.updateHealth { it.copy(syncWeight = value) } },
                        )
                        SettingSwitch(
                            title = "Include hydration",
                            subtitle = "Add water logs to Health Connect.",
                            checked = settings.health.syncHydration,
                            onCheckedChange = { value -> viewModel.updateHealth { it.copy(syncHydration = value) } },
                        )
                        SettingSwitch(
                            title = "Sync weight from Health Connect",
                            subtitle = if (weightReadGranted) {
                                "Adopt weigh-ins written by your smart scale. The newest reading also updates your profile weight, which drives calories, BMI and the hydration goal."
                            } else {
                                "Grant Health Connect weight read access above to import weigh-ins from your smart scale."
                            },
                            checked = settings.health.syncWeightFromHealthConnect,
                            onCheckedChange = viewModel::setWeightImport,
                        )
                        if (settings.health.syncWeightFromHealthConnect) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedButton(
                                    onClick = viewModel::importWeightsNow,
                                    enabled = !importingWeights && weightReadGranted,
                                ) { Text(if (importingWeights) "Importing…" else "Import weigh-ins now") }
                                Text(
                                    "Imported weigh-ins are never written back to Health Connect.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        SettingSwitch(
                            title = "Include exercise routes",
                            subtitle = "Attach the simplified GPS route to each workout. Requires route permission.",
                            checked = settings.health.syncExerciseRoutes,
                            onCheckedChange = { value -> viewModel.updateHealth { it.copy(syncExerciseRoutes = value) } },
                        )
                        Spacer(Modifier.height(6.dp))
                        Text("Automatic sync interval", style = MaterialTheme.typography.labelLarge)
                        ChipRow {
                            listOf(1, 3, 6, 12, 24).forEach { hours ->
                                FilterChip(
                                    selected = settings.health.syncIntervalHours == hours,
                                    onClick = { viewModel.setInterval(hours) },
                                    label = { ChipLabel("${hours}h") },
                                )
                            }
                        }
                    }
                }
            }

            item {
                Button(
                    onClick = viewModel::syncNow,
                    enabled = !syncing && availability == HealthAvailability.AVAILABLE,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                ) {
                    if (syncing) {
                        CircularProgressIndicator(
                            modifier = Modifier.width(20.dp).height(20.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(Modifier.width(10.dp))
                        Text("Syncing…")
                    } else {
                        Icon(Icons.Rounded.CloudSync, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Sync now")
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    if (meta.lastSyncAt != null) {
                        "Last attempt ${UiFormat.dateTime(meta.lastSyncAt!!)}" +
                            if (meta.lastSuccessAt != null) " • last success ${UiFormat.dateTime(meta.lastSuccessAt!!)}" else ""
                    } else {
                        "No sync attempted yet."
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (meta.lastMessage.isNotBlank()) {
                    Text(
                        meta.lastMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (meta.lastSuccess) MaterialTheme.colorScheme.onSurfaceVariant
                        else MaterialTheme.colorScheme.error,
                    )
                }
                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    onClick = viewModel::resyncAllWorkouts,
                    enabled = !syncing && availability == HealthAvailability.AVAILABLE,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.CloudSync, contentDescription = null, modifier = Modifier.width(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Re-sync all workouts")
                }
                Text(
                    "Re-pushes every workout with its route, lap splits, speed, cadence and cleaned elevation gain. " +
                        "Use it once after an update, or if a workout arrived in Health Connect without its route.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                lastResult?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                }
            }

            item {
                InlineNote(
                    "Writes use deterministic client IDs and record versions, so re-syncing or editing a workout updates " +
                        "the same Health Connect record instead of duplicating it. Every attempt is written to the audit log below.",
                )
            }

            item { SectionHeader(title = "Audit log") }
            if (audit.isEmpty()) {
                item {
                    Text(
                        "No sync attempts recorded.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(
                count = audit.size,
                key = { index -> audit[index].timestampMs.toString() + "_" + index },
                contentType = { "sync-log" },
            ) { index ->
                val log = audit[index]
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = if (log.success) MaterialTheme.colorScheme.surfaceContainerLow
                        else MaterialTheme.colorScheme.errorContainer,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            if (log.success) Icons.Rounded.CheckCircle else Icons.Rounded.Error,
                            contentDescription = null,
                            tint = if (log.success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                "${log.trigger} • ${log.mode}",
                                style = MaterialTheme.typography.labelLarge,
                            )
                            Text(
                                UiFormat.dateTime(log.timestampMs),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                if (log.success) "↑${log.recordsPushed} ↓${log.recordsPulled}" else log.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (log.success) MaterialTheme.colorScheme.onSurfaceVariant
                                else MaterialTheme.colorScheme.error,
                            )
                        }
                        if (!log.success || log.message.isNotBlank()) {
                            TextButton(onClick = { showDetail = log }) { Text("Details") }
                        }
                    }
                }
            }
        }
    }

    showDetail?.let { log ->
        AlertDialog(
            onDismissRequest = { showDetail = null },
            title = { Text(if (log.success) "Sync details" else "Sync error") },
            text = {
                Column {
                    Text(log.message, style = MaterialTheme.typography.bodyMedium)
                    if (log.errorDetail.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            log.errorDetail.take(1_500),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showDetail = null }) { Text("Close") } },
        )
    }
}

@Composable
private fun SettingSwitch(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
