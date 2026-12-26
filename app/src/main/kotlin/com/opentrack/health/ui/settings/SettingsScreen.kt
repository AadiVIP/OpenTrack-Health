package com.opentrack.health.ui.settings

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.Straighten
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.opentrack.health.domain.model.AudioCuePresets
import com.opentrack.health.domain.model.AutoPauseDelay
import com.opentrack.health.domain.model.BiologicalSex
import com.opentrack.health.domain.model.DetectionMode
import com.opentrack.health.domain.model.Goals
import com.opentrack.health.domain.model.formatAutoPauseSeconds
import com.opentrack.health.domain.model.SensorOverride
import com.opentrack.health.domain.model.ThemeMode
import com.opentrack.health.domain.model.UnitSystem
import com.opentrack.health.domain.model.UserProfile
import com.opentrack.health.health.HealthAvailability
import com.opentrack.health.ui.common.AppLinks
import com.opentrack.health.ui.common.LocationPermissions
import com.opentrack.health.ui.common.UiFormat
import com.opentrack.health.ui.components.ChipLabel
import com.opentrack.health.ui.components.ChipRow
import com.opentrack.health.ui.components.SectionHeader
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel = hiltViewModel(),
    onOpenSensors: () -> Unit,
    onOpenSync: () -> Unit,
    onOpenWellness: () -> Unit,
    onOpenInsights: () -> Unit,
    onReplayOnboarding: () -> Unit,
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val syncMeta by viewModel.syncMeta.collectAsStateWithLifecycle()
    val stepState by viewModel.stepState.collectAsStateWithLifecycle()
    val availability by viewModel.healthAvailability.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val cacheBytes by viewModel.cacheBytes.collectAsStateWithLifecycle()
    val cacheFiles by viewModel.mapCacheFiles.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    // Hoisted so a failed Intent launch can report through the same snackbar host the rest of
    // the screen uses, instead of silently doing nothing.
    val snackbarScope = rememberCoroutineScope()
    val powerManager = remember { context.getSystemService(PowerManager::class.java) }
    var batteryIgnored by remember { mutableStateOf(powerManager.isIgnoringBatteryOptimizations(context.packageName)) }
    var permissionTick by remember { mutableIntStateOf(0) }
    val backgroundState = remember(permissionTick) { LocationPermissions.backgroundState(context) }

    // Both the battery exemption and background location are granted from system settings, so
    // the only moment the app can notice the change is on return. Re-reading here is what makes
    // the badge and the battery card correct without a restart.
    LifecycleResumeEffect(Unit) {
        batteryIgnored = powerManager.isIgnoringBatteryOptimizations(context.packageName)
        permissionTick++
        // Health Connect can be installed or updated while we are in the background — that is
        // the whole Android 13 flow — so availability is re-read every time we come back.
        viewModel.refreshHealth()
        // Caching offline tiles from a workout's map happens on another screen, so the tile
        // count and storage size are stale by the time the user gets back here. Re-reading on
        // resume is what makes "Offline maps" show the space the cache run just used.
        viewModel.refreshCacheStats()
        onPauseOrDispose { }
    }

    val backgroundLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        permissionTick++
        batteryIgnored = powerManager.isIgnoringBatteryOptimizations(context.packageName)
    }

    var showProfile by remember { mutableStateOf(false) }
    var showGoals by remember { mutableStateOf(false) }
    var showStride by remember { mutableStateOf(false) }
    var showAutoPauseCustom by remember { mutableStateOf(false) }
    var showLicense by remember { mutableStateOf(false) }
    var pendingRestore by remember { mutableStateOf<Uri?>(null) }
    val imperial = settings.profile.unitSystem == UnitSystem.IMPERIAL

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        permissionTick++
        batteryIgnored = powerManager.isIgnoringBatteryOptimizations(context.packageName)
    }

    val openBackgroundLocationSettings: () -> Unit = {
        if (!LocationPermissions.hasFineLocation(context)) {
            permissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION))
        } else {
            runCatching {
                backgroundLauncher.launch(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:${context.packageName}"),
                    ),
                )
            }
        }
    }


    val exportJson = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri -> uri?.let(viewModel::exportJson) }
    val exportZip = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri -> uri?.let(viewModel::exportCsvZip) }
    val exportDb = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri -> uri?.let(viewModel::exportSqlite) }
    val restoreLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) pendingRestore = uri }

    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            viewModel.clearMessage()
        }
    }

    val missingPermissions = remember(permissionTick, settings.onboardingComplete) {
        buildList {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) !=
                PackageManager.PERMISSION_GRANTED
            ) add(Manifest.permission.ACCESS_FINE_LOCATION)
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACTIVITY_RECOGNITION) !=
                PackageManager.PERMISSION_GRANTED
            ) add(Manifest.permission.ACTIVITY_RECOGNITION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // Settings is a root tab, so it uses the same header as Today / Workouts / History /
    // Insights: a bold headline and a short subtitle inside the list's content padding. The
    // outer Scaffold in AppNavHost already applies the status-bar inset; adding a TopAppBar here
    // applied it a second time, which is why this screen sat ~56 dp lower than the other tabs.
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            // Same content padding as Today / History / Insights, so the headline baseline lands
            // at the same height on every root tab.
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "settings-header", contentType = "settings-header") {
                Text(
                    "Settings",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "Profile, goals, health sync and app behaviour",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            item {
                SettingsCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Person, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                settings.profile.displayName.ifBlank { "Your profile" },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                "${settings.profile.age} y • ${settings.profile.sex.label()} • " +
                                    UiFormat.height(settings.profile.heightCm, imperial) + " • " +
                                    UiFormat.weight(settings.profile.weightKg, imperial),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            // BMI follows the profile weight, so an imported weigh-in moves it
                            // without the user opening a dialog to look.
                            val bmi = com.opentrack.health.domain.engine.CalorieAndStrideCalculator
                                .bmi(settings.profile.weightKg, settings.profile.heightCm)
                            if (bmi > 0.0) {
                                Text(
                                    "BMI %.1f".format(bmi),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        OutlinedButton(onClick = { showProfile = true }) { Text("Edit") }
                    }
                }
            }

            item {
                SettingsCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Flag, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Daily goals", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "${UiFormat.steps(settings.goals.steps.toLong())} steps • ${settings.goals.activeCalories} kcal • " +
                                    UiFormat.distance(settings.goals.distanceMeters.toDouble(), imperial) + " • " +
                                    "${settings.goals.activeMinutes} min",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedButton(onClick = { showGoals = true }) { Text("Edit") }
                    }
                }
            }

            item {
                SettingsCard {
                    SectionHeader(title = "Appearance")
                    Spacer(Modifier.height(6.dp))
                    ChipRow {
                        ThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = settings.themeMode == mode,
                                onClick = { viewModel.setTheme(mode) },
                                label = {
                                    ChipLabel(mode.name.lowercase().replaceFirstChar(Char::uppercase))
                                },
                            )
                        }
                    }
                    SettingSwitch(
                        title = "Dynamic colour",
                        subtitle = "Use the wallpaper palette on Android 12+",
                        checked = settings.dynamicColor,
                        onCheckedChange = viewModel::setDynamicColor,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text("Units", style = MaterialTheme.typography.labelLarge)
                    ChipRow {
                        FilterChip(
                            selected = settings.profile.unitSystem == UnitSystem.METRIC,
                            onClick = { viewModel.setUnits(UnitSystem.METRIC) },
                            label = { ChipLabel("Metric") },
                        )
                        FilterChip(
                            selected = settings.profile.unitSystem == UnitSystem.IMPERIAL,
                            onClick = { viewModel.setUnits(UnitSystem.IMPERIAL) },
                            label = { ChipLabel("Imperial") },
                        )
                    }
                }
            }

            item {
                SettingsCard {
                    SectionHeader(title = "Sensors and auto-detection")
                    Spacer(Modifier.height(4.dp))
                    SettingsRow(
                        icon = Icons.Rounded.Sensors,
                        title = "Sensor diagnostics",
                        subtitle = "${stepState.source} • ${stepState.message}",
                        onClick = onOpenSensors,
                    )
                    SettingSwitch(
                        title = "Automatic workout detection",
                        subtitle = "Suggest or start walking, running and cycling after sustained motion.",
                        checked = settings.sensors.autoDetectionEnabled,
                        onCheckedChange = viewModel::setAutoDetection,
                    )
                    if (settings.sensors.autoDetectionEnabled) {
                        Text("Detection Mode", style = MaterialTheme.typography.labelLarge)
                        ChipRow {
                            FilterChip(
                                selected = settings.sensors.detectionMode == DetectionMode.SUGGEST,
                                onClick = { viewModel.setDetectionMode(DetectionMode.SUGGEST) },
                                label = { ChipLabel("Suggest (notify)") },
                            )
                            FilterChip(
                                selected = settings.sensors.detectionMode == DetectionMode.AUTO_START,
                                onClick = { viewModel.setDetectionMode(DetectionMode.AUTO_START) },
                                label = { ChipLabel("Auto-start") },
                            )
                        }
                        Text("Activities to Auto-Detect", style = MaterialTheme.typography.labelLarge)
                        ChipRow {
                            FilterChip(
                                selected = settings.sensors.autoDetectWalking,
                                onClick = { viewModel.setAutoDetectWalking(!settings.sensors.autoDetectWalking) },
                                label = { ChipLabel("Walking") },
                            )
                            FilterChip(
                                selected = settings.sensors.autoDetectRunning,
                                onClick = { viewModel.setAutoDetectRunning(!settings.sensors.autoDetectRunning) },
                                label = { ChipLabel("Running") },
                            )
                            FilterChip(
                                selected = settings.sensors.autoDetectCycling,
                                onClick = { viewModel.setAutoDetectCycling(!settings.sensors.autoDetectCycling) },
                                label = { ChipLabel("Cycling") },
                            )
                        }
                        Text(
                            "Cycling auto-detection can mistake scooters and motorbikes in slow traffic; keep it off or use Suggest mode if you ride a two-wheeler.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    SettingSwitch(
                        title = "Prefer Play Services detection",
                        subtitle = "Uses only the Activity Recognition API. GPS tracking itself never uses Play Services.",
                        checked = settings.sensors.usePlayServicesDetection,
                        onCheckedChange = viewModel::setPlayServicesDetection,
                    )
                    SettingSwitch(
                        title = "Auto-pause",
                        subtitle = "Pause when no movement is detected for ${AutoPauseDelay.of(settings.sensors.autoPauseDelaySeconds).describe()}.",
                        checked = settings.sensors.autoPauseEnabled,
                        onCheckedChange = viewModel::setAutoPause,
                    )
                    if (settings.sensors.autoPauseEnabled) {
                        val currentDelay = AutoPauseDelay.of(settings.sensors.autoPauseDelaySeconds).seconds
                        ChipRow {
                            AutoPauseDelay.PRESETS.forEach { preset ->
                                FilterChip(
                                    selected = currentDelay == preset,
                                    onClick = { viewModel.setAutoPauseDelay(preset) },
                                    label = { ChipLabel(AutoPauseDelay.of(preset).describeCompact()) },
                                )
                            }
                            // The Custom chip carries the active value when it is not a preset,
                            // so the row never shows an unrelated number as "Custom (10 s)".
                            val custom = currentDelay !in AutoPauseDelay.PRESETS
                            FilterChip(
                                selected = custom,
                                onClick = { showAutoPauseCustom = true },
                                label = {
                                    ChipLabel(
                                        if (custom) {
                                            "Custom (${AutoPauseDelay.of(currentDelay).describeCompact()})"
                                        } else {
                                            "Custom"
                                        },
                                    )
                                },
                            )
                        }
                    }
                    // Sliders keep their own state and only commit on release. Writing straight
                    // through would hit DataStore dozens of times per drag, and every write
                    // re-serialises the whole settings blob.
                    var sustainedDraft by remember(settings.sensors.minimumSustainedMinutes) {
                        mutableFloatStateOf(settings.sensors.minimumSustainedMinutes.toFloat())
                    }
                    Text(
                        "Minimum sustained minutes: ${sustainedDraft.toInt()}",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Slider(
                        value = sustainedDraft,
                        onValueChange = { sustainedDraft = it },
                        onValueChangeFinished = { viewModel.setMinimumSustained(sustainedDraft.toInt()) },
                        valueRange = 1f..10f,
                        steps = 8,
                    )
                    var autoEndDraft by remember(settings.sensors.autoEndMinutes) {
                        mutableFloatStateOf(settings.sensors.autoEndMinutes.toFloat())
                    }
                    Text(
                        "Auto-end after pause: ${if (autoEndDraft.toInt() == 0) "never" else "${autoEndDraft.toInt()} min"}",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Slider(
                        value = autoEndDraft,
                        onValueChange = { autoEndDraft = it },
                        onValueChangeFinished = { viewModel.setAutoEndMinutes(autoEndDraft.toInt()) },
                        valueRange = 0f..60f,
                        steps = 11,
                    )
                    Text("Sensor mode", style = MaterialTheme.typography.labelLarge)
                    ChipRow {
                        FilterChip(
                            selected = settings.sensors.sensorOverride == SensorOverride.AUTO_FUSION,
                            onClick = { viewModel.setSensorOverride(SensorOverride.AUTO_FUSION) },
                            label = { ChipLabel("Fusion") },
                        )
                        FilterChip(
                            selected = settings.sensors.sensorOverride == SensorOverride.PREFER_GPS,
                            onClick = { viewModel.setSensorOverride(SensorOverride.PREFER_GPS) },
                            label = { ChipLabel("GPS") },
                        )
                        FilterChip(
                            selected = settings.sensors.sensorOverride == SensorOverride.PREFER_PEDOMETER,
                            onClick = { viewModel.setSensorOverride(SensorOverride.PREFER_PEDOMETER) },
                            label = { ChipLabel("Pedometer") },
                        )
                    }
                    var accuracyDraft by remember(settings.sensors.maxGpsAccuracyM) {
                        mutableFloatStateOf(settings.sensors.maxGpsAccuracyM.toFloat())
                    }
                    Text(
                        "GPS accuracy gate: ±${accuracyDraft.toInt()} m",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Slider(
                        value = accuracyDraft,
                        onValueChange = { accuracyDraft = it },
                        onValueChangeFinished = { viewModel.setMaxGpsAccuracy(accuracyDraft.toDouble()) },
                        valueRange = 8f..60f,
                        steps = 12,
                    )
                }
            }

            item {
                SettingsCard {
                    SectionHeader(title = "Training")
                    SettingsRow(
                        icon = Icons.Rounded.Straighten,
                        title = "Stride calibration",
                        subtitle = "Walk %.2f m • Run %.2f m${if (settings.stride.manualOverride) " • manual" else " • auto-calibrated"}".format(
                            settings.stride.walkingMeters,
                            settings.stride.runningMeters,
                        ),
                        onClick = { showStride = true },
                    )
                    SettingSwitch(
                        title = "Voice cues",
                        subtitle = "Spoken distance, pace and time cues during workouts.",
                        checked = settings.audio.enabled,
                        onCheckedChange = viewModel::setAudioEnabled,
                    )
                    if (settings.audio.enabled) {
                        Text("Distance cue", style = MaterialTheme.typography.labelLarge)
                        ChipRow {
                            AudioCuePresets.distancePresets(imperial, settings.audio.cueDistanceMeters).forEach { distance ->
                                FilterChip(
                                    selected = settings.audio.cueDistanceMeters == distance,
                                    onClick = { viewModel.setAudioDistance(distance) },
                                    label = { ChipLabel(UiFormat.cueDistance(distance, imperial)) },
                                )
                            }
                        }
                        Text("Time cue", style = MaterialTheme.typography.labelLarge)
                        ChipRow {
                            AudioCuePresets.intervalMinutes.forEach { minutes ->
                                FilterChip(
                                    selected = settings.audio.cueIntervalMinutes == minutes,
                                    onClick = { viewModel.setAudioInterval(minutes) },
                                    label = { ChipLabel(UiFormat.cueMinutes(minutes)) },
                                )
                            }
                        }
                    }
                }
            }

            item {
                SettingsCard {
                    SectionHeader(title = "Health")
                    SettingsRow(
                        icon = Icons.Rounded.HealthAndSafety,
                        title = "Health Connect",
                        subtitle = when (availability) {
                            HealthAvailability.AVAILABLE ->
                                "Sync workouts, steps, calories, routes, sleep and weight"
                            HealthAvailability.UPDATE_REQUIRED ->
                                "Not installed or needs an update — tap to fix"
                            HealthAvailability.NOT_SUPPORTED ->
                                "Not supported on this device — tracking still works fully offline"
                        },
                        onClick = onOpenSync,
                    )
                    SettingSwitch(
                        title = "Write to Health Connect",
                        subtitle = if (syncMeta.lastSyncAt != null) {
                            "Last sync ${UiFormat.dateTime(syncMeta.lastSyncAt!!)}"
                        } else {
                            "Off by default. Nothing leaves the device unless you enable it."
                        },
                        checked = settings.health.writeEnabled,
                        onCheckedChange = viewModel::setWriteEnabled,
                    )
                }
            }

            item {
                SettingsCard {
                    SectionHeader(title = "Permissions")
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (missingPermissions.isEmpty()) {
                            "All core permissions granted."
                        } else {
                            "Missing: ${missingPermissions.joinToString { it.substringAfterLast('.') }}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (missingPermissions.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant
                        else MaterialTheme.colorScheme.error,
                    )
                    if (missingPermissions.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = { permissionLauncher.launch(missingPermissions.toTypedArray()) }) {
                            Text("Grant missing permissions")
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    when (backgroundState) {
                        LocationPermissions.BackgroundState.GRANTED -> {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "Background location allowed",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            Text(
                                "Workout auto-detection can start a session while the app is closed.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        LocationPermissions.BackgroundState.IMPLIED -> {
                            Text(
                                "This Android version grants background location with precise location.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        LocationPermissions.BackgroundState.NOT_GRANTED -> {
                            Text(
                                "Location is set to “While using the app”. Auto-detection in the background " +
                                    "needs “Allow all the time”, which Android only offers on a settings page.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = { openBackgroundLocationSettings() }) {
                                Text("Allow background location")
                            }
                        }
                        LocationPermissions.BackgroundState.BLOCKED_BY_FOREGROUND -> {
                            Text(
                                "Grant precise location first; Android hides “Allow all the time” until then.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            item {
                SettingsCard {
                    SectionHeader(title = "Battery and reliability")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // An exemption is the good state, so it is drawn as one: a check in the
                        // primary colour. The warning icon is reserved for the restricted case.
                        Icon(
                            if (batteryIgnored) Icons.Rounded.BatteryFull else Icons.Rounded.BatteryAlert,
                            contentDescription = null,
                            tint = if (batteryIgnored) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.error,
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (batteryIgnored) "Battery usage: Unrestricted"
                                else "Battery usage: Restricted / Optimised",
                                style = MaterialTheme.typography.titleSmall,
                                color = if (batteryIgnored) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.error,
                            )
                            Text(
                                if (batteryIgnored) {
                                    "Long sessions and passive step counting keep running. Android will not " +
                                        "pause OpenTrack to save power."
                                } else {
                                    "Android may pause a long workout or stop passive step counting. Some OEMs " +
                                        "kill sessions without this exemption."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    ChipRow {
                        if (!batteryIgnored) {
                            Button(onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(
                                            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                            Uri.parse("package:${context.packageName}"),
                                        ),
                                    )
                                }.onFailure {
                                    runCatching {
                                        context.startActivity(
                                            Intent(
                                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                                Uri.parse("package:${context.packageName}"),
                                            ),
                                        )
                                    }
                                }
                                batteryIgnored = powerManager.isIgnoringBatteryOptimizations(context.packageName)
                            }) { Text("Allow background") }
                        }
                        OutlinedButton(onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.parse("package:${context.packageName}"),
                                    ),
                                )
                            }
                        }) { Text(if (batteryIgnored) "Battery settings" else "OEM settings") }
                    }
                }
            }

            item {
                SettingsCard {
                    SectionHeader(title = "Offline maps")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Map, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                "${"%.1f".format(cacheBytes / 1_048_576.0)} MB • $cacheFiles tiles",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                "osmdroid caches every viewed tile. Open a workout and tap “Cache offline” to save its route area.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    ChipRow {
                        OutlinedButton(onClick = viewModel::refreshCacheStats) {
                            Text("Refresh", maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(onClick = viewModel::clearMapCache) {
                            Text("Clear cache", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }

            item {
                SettingsCard {
                    SectionHeader(title = "Backup and export")
                    if (busy) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("Working…", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    SettingsRow(
                        icon = Icons.Rounded.CloudUpload,
                        title = "Full JSON backup",
                        subtitle = "Everything, restorable. Includes settings and all raw track points.",
                        onClick = { exportJson.launch("opentrack-backup-${java.time.LocalDate.now()}.json") },
                    )
                    SettingsRow(
                        icon = Icons.Rounded.Download,
                        title = "CSV + JSON archive",
                        subtitle = "ZIP with workouts, daily, hydration, weight and sleep CSV plus a restorable backup.json.",
                        onClick = { exportZip.launch("opentrack-backup-${java.time.LocalDate.now()}.zip") },
                    )
                    SettingsRow(
                        icon = Icons.Rounded.Download,
                        title = "Raw SQLite database",
                        subtitle = "For advanced analysis. Checkpointed before copy.",
                        onClick = { exportDb.launch("opentrack-raw-${java.time.LocalDate.now()}.sqlite") },
                    )
                    SettingsRow(
                        icon = Icons.Rounded.Upload,
                        title = "Restore backup",
                        subtitle = "Accepts OpenTrack JSON or ZIP. Replaces local workouts and logs.",
                        onClick = { restoreLauncher.launch(arrayOf("application/json", "application/zip", "application/octet-stream")) },
                    )
                    Text(
                        "Exports are written wherever you choose through the system file picker. No cloud is involved.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            item {
                SettingsCard {
                    SectionHeader(title = "Data")
                    SettingsRow(
                        icon = Icons.Rounded.CloudDownload,
                        title = "Wellness log",
                        subtitle = "Hydration, weight and sleep",
                        onClick = onOpenWellness,
                    )
                    SettingsRow(
                        icon = Icons.Rounded.FitnessCenter,
                        title = "Insights and records",
                        subtitle = "Charts, goals and personal records",
                        onClick = onOpenInsights,
                    )
                    SettingsRow(
                        icon = Icons.Rounded.Sensors,
                        title = "Pedometer",
                        subtitle = stepState.message,
                        onClick = viewModel::restartPedometer,
                    )
                    SettingsRow(
                        icon = Icons.Rounded.DarkMode,
                        title = "Replay onboarding",
                        subtitle = "Walk through permissions and defaults again.",
                        onClick = {
                            viewModel.replayOnboarding()
                            onReplayOnboarding()
                        },
                    )
                }
            }

            item {
                SettingsCard {
                    SectionHeader(title = "About")
                    Row(verticalAlignment = Alignment.Top) {
                        Icon(Icons.Rounded.Info, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("OpenTrack Health ${viewModel.appVersion()}", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "A local-first health and workout tracker. No account, no analytics, no network requirement. " +
                                    "Maps © OpenStreetMap contributors. Workout catalogue uses public MET values. " +
                                    "Health Connect is optional and only syncs what you choose.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    SettingsRow(
                        icon = Icons.Rounded.Code,
                        title = "Source code",
                        // The bare host/path reads as an address; the scheme is noise in a subtitle.
                        subtitle = AppLinks.REPO_DISPLAY,
                        onClick = {
                            if (!openUrl(context, AppLinks.REPO_URL)) {
                                snackbarScope.launch {
                                    snackbar.showSnackbar("No app available to open ${AppLinks.REPO_URL}")
                                }
                            }
                        },
                    )
                    SettingsRow(
                        icon = Icons.Rounded.Description,
                        title = "License",
                        subtitle = AppLinks.LICENSE_NAME,
                        onClick = { showLicense = true },
                    )
                }
            }
        }

        // The snackbar floats over the list rather than living in a Scaffold of its own: a second
        // Scaffold here is what introduced the duplicate inset in the first place.
        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(16.dp),
        )
    }

    if (showProfile) {
        ProfileDialog(
            profile = settings.profile,
            imperial = imperial,
            onDismiss = { showProfile = false },
            onSave = { name, heightCm, weightKg, age, sex, units ->
                viewModel.updateProfileFields(name, heightCm, weightKg, age, sex, units)
                showProfile = false
            },
        )
    }

    if (showGoals) {
        GoalsDialog(
            goals = settings.goals,
            imperial = imperial,
            onDismiss = { showGoals = false },
            onSave = { goals ->
                viewModel.updateGoals(goals)
                showGoals = false
            },
        )
    }

    if (showStride) {
        StrideDialog(
            current = settings.stride,
            onDismiss = { showStride = false },
            onSave = { walking, running, manual ->
                viewModel.setStride(walking, running, manual)
                showStride = false
            },
        )
    }

    if (showAutoPauseCustom) {
        AutoPauseDelayDialog(
            currentSeconds = AutoPauseDelay.of(settings.sensors.autoPauseDelaySeconds).seconds,
            onDismiss = { showAutoPauseCustom = false },
            onSave = { seconds ->
                viewModel.setAutoPauseDelay(seconds)
                showAutoPauseCustom = false
            },
        )
    }

    if (showLicense) {
        LicenseDialog(
            onDismiss = { showLicense = false },
            onViewOnGitHub = {
                if (!openUrl(context, AppLinks.LICENSE_URL)) {
                    snackbarScope.launch {
                        snackbar.showSnackbar("No app available to open ${AppLinks.LICENSE_URL}")
                    }
                }
                showLicense = false
            },
        )
    }

    pendingRestore?.let { uri ->
        AlertDialog(
            onDismissRequest = { pendingRestore = null },
            title = { Text("Replace all local data?") },
            text = {
                Text(
                    "Restoring will delete current workouts, tracks, daily totals, hydration, weight and sleep logs, " +
                        "then import the selected backup. Settings are replaced too. Health Connect records are not deleted.",
                )
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.restore(uri)
                    pendingRestore = null
                }) { Text("Restore") }
            },
            dismissButton = { TextButton(onClick = { pendingRestore = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) { content() }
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

@Composable
private fun SettingsRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                // A URL is a single unbreakable token; at 320 dp the default composition would
                // split it mid-word. One clamped line keeps the row height stable and reads as
                // an address. Every other subtitle here is short enough to lose nothing.
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ProfileDialog(
    profile: UserProfile,
    imperial: Boolean,
    onDismiss: () -> Unit,
    onSave: (String, Double, Double, Int, BiologicalSex, UnitSystem) -> Unit,
) {
    var name by remember { mutableStateOf(profile.displayName) }
    var height by remember {
        mutableStateOf("%.0f".format(if (imperial) UiFormat.cmToInches(profile.heightCm) else profile.heightCm))
    }
    var weight by remember { mutableStateOf("%.1f".format(UiFormat.weightValue(profile.weightKg, imperial))) }
    var age by remember { mutableStateOf(profile.age.toString()) }
    var sex by remember { mutableStateOf(profile.sex) }
    var units by remember { mutableStateOf(profile.unitSystem) }
    var error by remember { mutableStateOf<String?>(null) }
    val unitImperial = units == UnitSystem.IMPERIAL
    val unitLabel = if (unitImperial) {
        "Height (inches) / weight (pounds)"
    } else {
        "Height (cm) / weight (kg)"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Profile") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Display name") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(unitLabel, style = MaterialTheme.typography.labelSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = height,
                        onValueChange = { height = it.filter { ch -> ch.isDigit() || ch == '.' } },
                        label = { Text("Height") },
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = weight,
                        onValueChange = { weight = it.filter { ch -> ch.isDigit() || ch == '.' } },
                        label = { Text("Weight") },
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                    )
                }
                OutlinedTextField(
                    value = age,
                    onValueChange = { age = it.filter(Char::isDigit) },
                    label = { Text("Age") },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                ChipRow {
                    BiologicalSex.entries.forEach { option ->
                        FilterChip(
                            selected = sex == option,
                            onClick = { sex = option },
                            label = { ChipLabel(option.name.lowercase().replaceFirstChar(Char::uppercase)) },
                        )
                    }
                }
                ChipRow {
                    UnitSystem.entries.forEach { option ->
                        FilterChip(
                            selected = units == option,
                            onClick = {
                                if (option == units) return@FilterChip
                                // The typed numbers are in the old unit. Converting them on the
                                // spot is the only way switching the chip does not silently
                                // reinterpret 170 cm as 170 inches on save.
                                val fromImperial = units == UnitSystem.IMPERIAL
                                val toImperial = option == UnitSystem.IMPERIAL
                                if (fromImperial != toImperial) {
                                    height.toDoubleOrNull()?.let { typed ->
                                        val cm = if (fromImperial) UiFormat.heightToCm(typed) else typed
                                        height = "%.0f".format(if (toImperial) UiFormat.cmToInches(cm) else cm)
                                    }
                                    weight.toDoubleOrNull()?.let { typed ->
                                        val kg = UiFormat.weightToKg(typed, fromImperial)
                                        weight = "%.1f".format(UiFormat.weightValue(kg, toImperial))
                                    }
                                }
                                units = option
                            },
                            label = {
                                ChipLabel(option.name.lowercase().replaceFirstChar(Char::uppercase))
                            },
                        )
                    }
                }
                Text(
                    "Height and weight refine calories and stride. Nothing is sent anywhere.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                // Falling back to a default here would silently rewrite a real profile because
                // the user mistyped one character.
                val heightValue = height.toDoubleOrNull()
                val weightValue = weight.toDoubleOrNull()
                val heightCm = heightValue?.let { if (unitImperial) UiFormat.heightToCm(it) else it }
                val weightKg = weightValue?.let { UiFormat.weightToKg(it, unitImperial) }
                val parsedAge = age.toIntOrNull()
                when {
                    heightCm == null || heightCm !in 90.0..250.0 -> error = "Enter a height between 90 and 250 cm"
                    weightKg == null || weightKg !in 25.0..350.0 -> error = "Enter a realistic weight"
                    parsedAge == null || parsedAge !in 13..120 -> error = "Enter an age between 13 and 120"
                    else -> onSave(name.trim(), heightCm, weightKg, parsedAge, sex, units)
                }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun GoalsDialog(
    goals: Goals,
    imperial: Boolean,
    onDismiss: () -> Unit,
    onSave: (Goals) -> Unit,
) {
    var steps by remember { mutableStateOf(goals.steps.toString()) }
    var calories by remember { mutableStateOf(goals.activeCalories.toString()) }
    var distance by remember {
        mutableStateOf("%.1f".format(if (imperial) goals.distanceMeters / 1609.344 else goals.distanceMeters / 1000.0))
    }
    var minutes by remember { mutableStateOf(goals.activeMinutes.toString()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Daily goals") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = steps,
                    onValueChange = { steps = it.filter(Char::isDigit) },
                    label = { Text("Steps") },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = calories,
                    onValueChange = { calories = it.filter(Char::isDigit) },
                    label = { Text("Active calories") },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = distance,
                    onValueChange = { distance = it.filter { ch -> ch.isDigit() || ch == '.' } },
                    label = { Text(if (imperial) "Distance (miles)" else "Distance (km)") },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = minutes,
                    onValueChange = { minutes = it.filter(Char::isDigit) },
                    label = { Text("Active minutes") },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(onClick = {
                val typedDistance = distance.toDoubleOrNull()
                val meters = if (typedDistance == null) {
                    goals.distanceMeters
                } else {
                    (typedDistance * if (imperial) 1609.344 else 1000.0).toInt()
                }
                onSave(
                    Goals(
                        steps = (steps.toIntOrNull() ?: goals.steps).coerceIn(500, 100_000),
                        activeCalories = (calories.toIntOrNull() ?: goals.activeCalories).coerceIn(50, 10_000),
                        distanceMeters = meters.coerceIn(500, 100_000),
                        activeMinutes = (minutes.toIntOrNull() ?: goals.activeMinutes).coerceIn(5, 1_440),
                    ),
                )
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun StrideDialog(
    current: com.opentrack.health.domain.model.StrideSettings,
    onDismiss: () -> Unit,
    onSave: (Double, Double, Boolean) -> Unit,
) {
    var walking by remember { mutableStateOf("%.2f".format(current.walkingMeters)) }
    var running by remember { mutableStateOf("%.2f".format(current.runningMeters)) }
    var manual by remember { mutableStateOf(current.manualOverride) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Stride calibration") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = walking,
                    onValueChange = { walking = it.filter { ch -> ch.isDigit() || ch == '.' } },
                    label = { Text("Walking stride (metres)") },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = running,
                    onValueChange = { running = it.filter { ch -> ch.isDigit() || ch == '.' } },
                    label = { Text("Running stride (metres)") },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Manual override", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "When off, validated GPS + pedometer workouts refine stride automatically.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = manual, onCheckedChange = { manual = it })
                }
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                val walk = walking.toDoubleOrNull()
                val run = running.toDoubleOrNull()
                when {
                    walk == null || walk !in 0.4..1.2 -> error = "Walking stride must be 0.40–1.20 m"
                    run == null || run !in 0.7..2.2 -> error = "Running stride must be 0.70–2.20 m"
                    else -> onSave(walk, run, manual)
                }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * Opens [url] in whatever handles `VIEW` intents, returning false if nothing does.
 *
 * Both exceptions are real on Android: a device with no browser at all throws
 * `ActivityNotFoundException`, and a device where the only handler is disabled or restricted by
 * device policy throws `SecurityException`. Returning a boolean rather than swallowing the failure
 * lets the caller surface a snackbar instead of leaving the user staring at a dead row.
 */
private fun openUrl(context: Context, url: String): Boolean = try {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}

/**
 * Offline copy of the licence summary, plus a link to the authoritative text.
 *
 * Deliberately not a WebView: the point of the dialog is that it works with no network and no
 * browser, and a WebView would fail at exactly the moment it is needed. The summary is short
 * enough to read but says the four things an Apache-2.0 user actually needs to know; the button
 * exists for anyone who wants the operative text.
 */
@Composable
private fun LicenseDialog(
    onDismiss: () -> Unit,
    onViewOnGitHub: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(AppLinks.LICENSE_NAME) },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    AppLinks.COPYRIGHT,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "OpenTrack Health is free and open source. You may:",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                AppLinks.LICENSE_SUMMARY.forEach { line ->
                    Row(verticalAlignment = Alignment.Top) {
                        Text(
                            "•",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(line, style = MaterialTheme.typography.bodySmall)
                    }
                }
                Text(
                    "These bullets are a summary, not the licence. The full text is in the LICENSE " +
                        "file in the repository and governs your use.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onViewOnGitHub) { Text("View on GitHub") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

private fun BiologicalSex.label(): String = when (this) {
    BiologicalSex.MALE -> "Male"
    BiologicalSex.FEMALE -> "Female"
    BiologicalSex.UNSPECIFIED -> "Unspecified"
}

/**
 * Numeric seconds entry for a non-preset auto-pause delay.
 *
 * Validation is inline rather than on save: an out-of-range number keeps the Save button
 * disabled and shows the range underneath, because the alternative — accepting the tap,
 * clamping silently and closing — tells the user nothing about what was actually stored.
 */
@Composable
private fun AutoPauseDelayDialog(
    currentSeconds: Int,
    onDismiss: () -> Unit,
    onSave: (Int) -> Unit,
) {
    var text by remember(currentSeconds) { mutableStateOf(currentSeconds.toString()) }
    val parsed = AutoPauseDelay.parse(text)
    val showError = text.isNotBlank() && parsed == null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Custom auto-pause") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { input -> text = input.filter(Char::isDigit).take(3) },
                    label = { Text("Seconds without movement") },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                    ),
                    isError = showError,
                    supportingText = {
                        Text(
                            if (showError) {
                                "Enter between ${AutoPauseDelay.MIN_SECONDS} and ${AutoPauseDelay.MAX_SECONDS} seconds."
                            } else {
                                "Between ${AutoPauseDelay.MIN_SECONDS} and ${AutoPauseDelay.MAX_SECONDS} seconds."
                            },
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                parsed?.let {
                    Text(
                        "Pauses after ${formatAutoPauseSeconds(it)} without movement.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { parsed?.let(onSave) },
                enabled = parsed != null,
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}