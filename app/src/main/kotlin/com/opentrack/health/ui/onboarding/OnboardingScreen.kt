package com.opentrack.health.ui.onboarding

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.automirrored.rounded.DirectionsRun
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.health.connect.client.PermissionController
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.opentrack.health.domain.model.BiologicalSex
import com.opentrack.health.domain.model.UnitSystem
import com.opentrack.health.ui.common.LocationPermissions
import com.opentrack.health.ui.common.UiFormat
import com.opentrack.health.health.HealthAvailability
import com.opentrack.health.health.HealthAvailabilityMapper
import com.opentrack.health.ui.common.HealthConnectLauncher
import com.opentrack.health.ui.components.ChipLabel
import com.opentrack.health.ui.components.ChipRow
import com.opentrack.health.ui.components.InlineNote

@Composable
fun OnboardingScreen(
    viewModel: OnboardingViewModel = hiltViewModel(),
    onCompleted: () -> Unit,
) {
    val step by viewModel.step.collectAsStateWithLifecycle()
    val availability by viewModel.healthAvailability.collectAsStateWithLifecycle()
    var healthNotice by remember { mutableStateOf<String?>(null) }
    val healthGranted by viewModel.healthGranted.collectAsStateWithLifecycle()
    val finishing by viewModel.finishing.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var permissionTick by remember { mutableIntStateOf(0) }
    // One scroll state per step. A shared state carried the previous step's offset into the
    // next one, so arriving at Step 2 already scrolled past its "Permissions" headline and the
    // text looked clipped. Keying the remember on the step gives every step a clean top.
    val scrollState = remember(step) { ScrollState(0) }
    val backgroundState = remember(permissionTick) {
        LocationPermissions.backgroundState(context)
    }
    // Granting "Allow all the time" happens in system settings, so the result can only be read
    // when the user comes back. Without this the badge stayed stale after a successful grant.
    var autoDetection by remember { mutableStateOf(true) }
    var playServices by remember { mutableStateOf(true) }
    var healthWrite by remember { mutableStateOf(false) }
    var batteryIgnored by remember {
        mutableStateOf(
            (context.getSystemService(PowerManager::class.java))
                .isIgnoringBatteryOptimizations(context.packageName),
        )
    }

    // Battery exemption and "Allow all the time" are both granted from system settings, so the
    // only moment either can be observed is on return. Without this the badge and the battery
    // card kept showing the state from when onboarding was first opened.
    LifecycleResumeEffect(Unit) {
        batteryIgnored = context.getSystemService(PowerManager::class.java)
            .isIgnoringBatteryOptimizations(context.packageName)
        permissionTick++
        onPauseOrDispose { }
    }

    var name by remember { mutableStateOf("") }
    var height by remember { mutableStateOf("170") }
    var weight by remember { mutableStateOf("70") }
    var age by remember { mutableStateOf("30") }
    var sex by remember { mutableStateOf(BiologicalSex.UNSPECIFIED) }
    var units by remember { mutableStateOf(UnitSystem.METRIC) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { permissionTick++ }

    // On Android 11+ requesting ACCESS_BACKGROUND_LOCATION through the normal permission
    // contract is silently ignored, so the app's Location page is opened instead. Below 11 the
    // runtime dialog can carry it, and the two-step rule is already satisfied because this
    // launcher is only reachable once fine location is held.
    val backgroundLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        permissionTick++
    }

    val openBackgroundLocationSettings: () -> Unit = {
        val fineGranted = LocationPermissions.hasFineLocation(context)
        if (!fineGranted) {
            // Nothing to open yet: the OS hides the option until fine location is granted.
            permissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION))
        } else {
            backgroundLauncher.launch(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:${context.packageName}"),
                ),
            )
        }
    }

    val healthPermissionLauncher = rememberLauncherForActivityResult(
        PermissionController.createRequestPermissionResultContract(),
    ) { granted ->
        viewModel.onHealthPermissions(granted)
    }

    val missing = remember(permissionTick) {
        buildList {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACTIVITY_RECOGNITION) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED
            ) add(Manifest.permission.ACTIVITY_RECOGNITION)
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED
            ) add(Manifest.permission.ACCESS_FINE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED
            ) add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp),
        ) {
            Spacer(Modifier.height(20.dp))
            LinearProgressIndicator(
                progress = { (step + 1) / 3f },
                modifier = Modifier.fillMaxWidth(),
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "Step ${step + 1} of 3",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(scrollState)
                    .padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                when (step) {
                    0 -> WelcomeStep(
                        name = name,
                        onName = { name = it },
                        height = height,
                        onHeight = { height = it },
                        weight = weight,
                        onWeight = { weight = it },
                        age = age,
                        onAge = { age = it },
                        sex = sex,
                        onSex = { sex = it },
                        units = units,
                        onUnits = { units = it },
                    )
                    1 -> PermissionsStep(
                        missing = missing,
                        backgroundState = backgroundState,
                        batteryIgnored = batteryIgnored,
                        onGrant = { permissionLauncher.launch(missing.toTypedArray()) },
                        onOpenBackgroundLocation = openBackgroundLocationSettings,
                        onOpenSettings = {
                            runCatching {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.parse("package:${context.packageName}"),
                                    ),
                                )
                            }
                        },
                        onBattery = {
                            runCatching {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                        Uri.parse("package:${context.packageName}"),
                                    ),
                                )
                            }
                            batteryIgnored = context.getSystemService(PowerManager::class.java)
                                .isIgnoringBatteryOptimizations(context.packageName)
                        },
                    )
                    else -> FinishStep(
                        autoDetection = autoDetection,
                        onAutoDetection = {
                            autoDetection = it
                            viewModel.setAutoDetection(it)
                        },
                        playServices = playServices,
                        onPlayServices = {
                            playServices = it
                            viewModel.setPlayServices(it)
                        },
                        availability = availability,
                        healthGranted = healthGranted,
                        healthWrite = healthWrite,
                        onHealthWrite = {
                            healthWrite = it
                            viewModel.setHealthWrite(it)
                        },
                        onGrantHealth = {
                            // The contract throws when the provider has no permission activity —
                            // which is exactly the Android 13 case this fix is about.
                            try {
                                healthPermissionLauncher.launch(viewModel.requiredHealthPermissions())
                            } catch (e: ActivityNotFoundException) {
                                healthNotice = "Health Connect permissions screen is unavailable"
                            } catch (e: SecurityException) {
                                healthNotice = "Health Connect refused the permission request"
                            }
                        },
                        onInstallHealthConnect = {
                            if (!HealthConnectLauncher.openPlayStore(context)) {
                                healthNotice = "No Play Store on this device — install Health Connect manually"
                            }
                        },
                        healthNotice = healthNotice,
                        onBattery = {
                            runCatching {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                        Uri.parse("package:${context.packageName}"),
                                    ),
                                )
                            }
                        },
                        batteryIgnored = batteryIgnored,
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (step > 0) {
                    OutlinedButton(onClick = viewModel::back) { Text("Back") }
                }
                Spacer(Modifier.weight(1f))
                if (step < 2) {
                    Button(onClick = {
                        if (step == 0) {
                            viewModel.saveProfile(
                                name = name.trim(),
                                heightCm = heightCmFrom(height, units),
                                weightKg = weightKgFrom(weight, units),
                                age = (age.toIntOrNull() ?: 30).coerceIn(13, 120),
                                sex = sex,
                                units = units,
                            )
                        }
                        viewModel.next()
                    }) { Text(if (step == 1) "Continue" else "Next") }
                } else {
                    Button(
                        onClick = {
                            viewModel.saveProfile(
                                name = name.trim(),
                                heightCm = heightCmFrom(height, units),
                                weightKg = weightKgFrom(weight, units),
                                age = (age.toIntOrNull() ?: 30).coerceIn(13, 120),
                                sex = sex,
                                units = units,
                            )
                            viewModel.finish(onCompleted)
                        },
                        enabled = !finishing,
                        modifier = Modifier.height(48.dp),
                    ) {
                        Icon(Icons.Rounded.Check, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Start tracking")
                    }
                }
            }
        }
    }
}

@Composable
private fun WelcomeStep(
    name: String,
    onName: (String) -> Unit,
    height: String,
    onHeight: (String) -> Unit,
    weight: String,
    onWeight: (String) -> Unit,
    age: String,
    onAge: (String) -> Unit,
    sex: BiologicalSex,
    onSex: (BiologicalSex) -> Unit,
    units: UnitSystem,
    onUnits: (UnitSystem) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.AutoMirrored.Rounded.DirectionsRun,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(40.dp),
            )
            Spacer(Modifier.width(10.dp))
            Column {
                Text("OpenTrack Health", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(
                    "Your training, entirely on your phone.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text(
            "A GPS workout tracker, step counter, wellness log and Health Connect bridge built to work without an account or a network.",
            style = MaterialTheme.typography.bodyMedium,
        )
        ChipRow {
            FeaturePill(Icons.Rounded.Lock, "Local first")
            FeaturePill(Icons.Rounded.Sensors, "Sensor fusion")
            FeaturePill(Icons.Rounded.Favorite, "No ads")
        }

        Text("About you", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(
            "Height, weight, age and sex refine calorie and stride estimates. You can change everything later.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = name,
            onValueChange = onName,
            label = { Text("Display name (optional)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = height,
                onValueChange = { onHeight(it.filter { ch -> ch.isDigit() || ch == '.' }) },
                label = { Text(if (units == UnitSystem.IMPERIAL) "Height (in)" else "Height (cm)") },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f),
                singleLine = true,
            )
            OutlinedTextField(
                value = weight,
                onValueChange = { onWeight(it.filter { ch -> ch.isDigit() || ch == '.' }) },
                label = { Text(if (units == UnitSystem.IMPERIAL) "Weight (lb)" else "Weight (kg)") },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f),
                singleLine = true,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = age,
                onValueChange = { onAge(it.filter(Char::isDigit)) },
                label = { Text("Age") },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
                singleLine = true,
            )
            Column(Modifier.weight(2f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ChipRow(horizontalSpacing = 4.dp) {
                    UnitSystem.entries.forEach { option ->
                        FilterChip(
                            selected = units == option,
                            onClick = {
                                if (option == units) return@FilterChip
                                // Convert what is already typed, so switching to imperial does
                                // not silently reinterpret 170 cm as 170 inches.
                                val fromImperial = units == UnitSystem.IMPERIAL
                                val toImperial = option == UnitSystem.IMPERIAL
                                if (fromImperial != toImperial) {
                                    height.toDoubleOrNull()?.let { typed ->
                                        val cm = if (fromImperial) UiFormat.heightToCm(typed) else typed
                                        onHeight("%.0f".format(if (toImperial) UiFormat.cmToInches(cm) else cm))
                                    }
                                    weight.toDoubleOrNull()?.let { typed ->
                                        val kg = UiFormat.weightToKg(typed, fromImperial)
                                        onWeight("%.1f".format(UiFormat.weightValue(kg, toImperial)))
                                    }
                                }
                                onUnits(option)
                            },
                            label = {
                                ChipLabel(if (option == UnitSystem.METRIC) "Metric" else "Imperial")
                            },
                        )
                    }
                }
                ChipRow(horizontalSpacing = 4.dp) {
                    BiologicalSex.entries.forEach { option ->
                        FilterChip(
                            selected = sex == option,
                            onClick = { onSex(option) },
                            label = { ChipLabel(option.name.take(1)) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionsStep(
    missing: List<String>,
    backgroundState: LocationPermissions.BackgroundState,
    batteryIgnored: Boolean,
    onGrant: () -> Unit,
    onOpenBackgroundLocation: () -> Unit,
    onOpenSettings: () -> Unit,
    onBattery: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // The line height is stated explicitly: with only a font size the first headline of a
        // freshly shown step can lose its top when the scroll state settles on first layout.
        Text(
            "Permissions",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 2.dp),
        )
        Text(
            "OpenTrack is transparent about why each permission exists. Denying one disables only the matching feature.",
            style = MaterialTheme.typography.bodyMedium,
        )
        PermissionRow(
            "Physical activity",
            "Hardware step counter and workout auto-detection. No camera or microphone access.",
        )
        PermissionRow(
            "Precise location",
            "GPS route, distance, pace and elevation while a workout is running. Coordinates stay on this device unless you enable Health Connect.",
        )
        PermissionRow(
            "Notifications",
            "The live workout notification, detection prompts and sync status. Required for a foreground service on Android 13+.",
        )
        if (missing.isEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(6.dp))
                Text("Core permissions granted", style = MaterialTheme.typography.bodyMedium)
            }
        } else {
            Button(onClick = onGrant) { Text("Grant ${missing.size} permission(s)") }
        }

        BackgroundLocationSection(
            state = backgroundState,
            onOpenBackgroundLocation = onOpenBackgroundLocation,
            onOpenSettings = onOpenSettings,
        )

        Spacer(Modifier.height(4.dp))
        Text("Battery optimisation", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(
            "Long GPS sessions and passive step counting need the app to survive aggressive battery managers. " +
                "Exempting OpenTrack is optional but recommended on Xiaomi, Samsung, OnePlus and Huawei phones.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        BatteryStatusSection(batteryIgnored = batteryIgnored, onBattery = onBattery)
    }
}

/**
 * Two-step background location. Android 11+ never offers "Allow all the time" in the runtime
 * dialog, so the app walks the user to the Location settings page and reads the result back on
 * resume rather than pretending a normal request covers it.
 */
@Composable
private fun BackgroundLocationSection(
    state: LocationPermissions.BackgroundState,
    onOpenBackgroundLocation: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    when (state) {
        LocationPermissions.BackgroundState.IMPLIED -> {
            InlineNote(
                "This Android version grants background location together with precise location, " +
                    "so auto-detection can start workouts while the app is closed.",
            )
        }
        LocationPermissions.BackgroundState.GRANTED -> {
            StatusBadge("Background location allowed")
            Text(
                "Auto-detection can start a workout while your phone is in your pocket. If you revoke " +
                    "this later, detection falls back to a notification you tap to start.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        LocationPermissions.BackgroundState.NOT_GRANTED -> {
            InlineNote(
                "For automatic workout start while the app is in the background, location must be set to " +
                    "“Allow all the time”. Android only offers that on a settings page, and only after " +
                    "precise location is granted.",
            )
            ChipRow {
                Button(onClick = onOpenBackgroundLocation) {
                    Text("Allow all the time", maxLines = 1, softWrap = false)
                }
                OutlinedButton(onClick = onOpenSettings) {
                    Text("App settings", maxLines = 1, softWrap = false)
                }
            }
            Text(
                "Without it, auto-detection still works while the app is open.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        LocationPermissions.BackgroundState.BLOCKED_BY_FOREGROUND -> {
            InlineNote(
                "Background location can only be requested after precise location is granted. " +
                    "Grant the core permissions above first.",
            )
        }
    }
}

@Composable
private fun StatusBadge(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
    }
}

/**
 * Unrestricted reads as a success state, not a warning. The warning styling is reserved for the
 * case that actually needs the user to act.
 */
@Composable
private fun BatteryStatusSection(batteryIgnored: Boolean, onBattery: () -> Unit) {
    if (batteryIgnored) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Rounded.BatteryFull,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                "Battery usage: Unrestricted",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Text(
            "Long sessions and passive step counting will keep running.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(onClick = onBattery) { Text("Battery settings") }
    } else {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Rounded.BatteryAlert,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                "Battery usage: Restricted / Optimised",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Text(
            "Android may pause a long workout or stop passive step counting. Exempting OpenTrack fixes that.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(onClick = onBattery) { Text("Allow background activity") }
    }
}

@Composable
private fun FinishStep(
    autoDetection: Boolean,
    onAutoDetection: (Boolean) -> Unit,
    playServices: Boolean,
    onPlayServices: (Boolean) -> Unit,
    availability: HealthAvailability,
    healthGranted: Boolean,
    healthWrite: Boolean,
    onHealthWrite: (Boolean) -> Unit,
    onGrantHealth: () -> Unit,
    onInstallHealthConnect: () -> Unit,
    healthNotice: String?,
    onBattery: () -> Unit,
    batteryIgnored: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Final bits", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(
            "Health Connect is optional. OpenTrack works fully offline and keeps everything local when it is disabled.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.HealthAndSafety, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text("Health Connect", style = MaterialTheme.typography.titleSmall)
                }
                Text(
                    HealthAvailabilityMapper.detail(availability),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // Health Connect is a separate Play Store app on Android 13, so "not installed"
                // and "needs an update" are the two states a fresh Samsung is actually in. Both
                // used to leave the user with a disabled checkbox and no way forward.
                if (availability == HealthAvailability.UPDATE_REQUIRED) {
                    Button(
                        onClick = onInstallHealthConnect,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    ) { Text("Install / Update Health Connect", maxLines = 1, softWrap = false) }
                }
                if (availability != HealthAvailability.NOT_SUPPORTED) {
                    CheckboxRow(
                        checked = healthWrite,
                        onChecked = {
                            onHealthWrite(it)
                        },
                        label = "Write workouts and daily totals to Health Connect",
                    )
                }
                if (healthWrite && availability == HealthAvailability.AVAILABLE) {
                    Button(onClick = onGrantHealth) {
                        Text(if (healthGranted) "Re-check permissions" else "Grant Health Connect permissions")
                    }
                }
                healthNotice?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                }
            }
        }
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Sensors, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary)
                    Spacer(Modifier.width(8.dp))
                    Text("Workout detection", style = MaterialTheme.typography.titleSmall)
                }
                CheckboxRow(
                    checked = autoDetection,
                    onChecked = onAutoDetection,
                    label = "Suggest workouts after sustained walking, running or cycling",
                )
                if (autoDetection) {
                    CheckboxRow(
                        checked = playServices,
                        onChecked = onPlayServices,
                        label = "Prefer Play Services activity transitions (GPS still uses AOSP LocationManager)",
                    )
                }
            }
        }
        BatteryStatusSection(batteryIgnored = batteryIgnored, onBattery = onBattery)
        Spacer(Modifier.height(4.dp))
        InlineNote(
            "Everything you log is stored in a local SQLite database. You can export GPX, JSON, CSV and a raw database from Settings at any time.",
        )
        Text(
            "By continuing you agree that OpenTrack is a fitness tool, not a medical device.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun FeaturePill(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    Row(
        modifier = Modifier
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(4.dp))
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PermissionRow(title: String, body: String) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(Icons.Rounded.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun CheckboxRow(checked: Boolean, onChecked: (Boolean) -> Unit, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = onChecked)
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
    }
}

/**
 * Clamps the *typed* value in its own unit before converting.
 *
 * Clamping after conversion was wrong: an imperial entry of "150" (pounds) became 150 kg, was
 * clamped to 150 kg, and saved as 150 kg. The typed number must be validated in the unit the
 * user actually typed it in.
 */
private fun heightCmFrom(text: String, units: UnitSystem): Double {
    val typed = text.toDoubleOrNull() ?: if (units == UnitSystem.IMPERIAL) 67.0 else 170.0
    val cm = if (units == UnitSystem.IMPERIAL) UiFormat.heightToCm(typed) else typed
    return cm.coerceIn(90.0, 250.0)
}

private fun weightKgFrom(text: String, units: UnitSystem): Double {
    val typed = text.toDoubleOrNull() ?: if (units == UnitSystem.IMPERIAL) 154.0 else 70.0
    val kg = UiFormat.weightToKg(typed, units == UnitSystem.IMPERIAL)
    return kg.coerceIn(25.0, 350.0)
}
