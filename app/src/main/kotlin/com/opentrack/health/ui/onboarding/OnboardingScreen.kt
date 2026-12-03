package com.opentrack.health.ui.onboarding

import android.Manifest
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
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
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.health.connect.client.PermissionController
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.opentrack.health.domain.model.BiologicalSex
import com.opentrack.health.domain.model.UnitSystem
import com.opentrack.health.ui.common.UiFormat
import com.opentrack.health.health.HealthAvailability
import com.opentrack.health.ui.components.InlineNote

@Composable
fun OnboardingScreen(
    viewModel: OnboardingViewModel = hiltViewModel(),
    onCompleted: () -> Unit,
) {
    val step by viewModel.step.collectAsStateWithLifecycle()
    val availability by viewModel.healthAvailability.collectAsStateWithLifecycle()
    val healthGranted by viewModel.healthGranted.collectAsStateWithLifecycle()
    val finishing by viewModel.finishing.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var permissionTick by remember { mutableIntStateOf(0) }
    var autoDetection by remember { mutableStateOf(true) }
    var playServices by remember { mutableStateOf(true) }
    var healthWrite by remember { mutableStateOf(false) }
    var batteryIgnored by remember {
        mutableStateOf(
            (context.getSystemService(PowerManager::class.java))
                .isIgnoringBatteryOptimizations(context.packageName),
        )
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
                    .verticalScroll(rememberScrollState())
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
                        batteryIgnored = batteryIgnored,
                        onGrant = { permissionLauncher.launch(missing.toTypedArray()) },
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
                            healthPermissionLauncher.launch(viewModel.requiredHealthPermissions())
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
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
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
                            label = { Text(if (option == UnitSystem.METRIC) "Metric" else "Imperial") },
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    BiologicalSex.entries.forEach { option ->
                        FilterChip(
                            selected = sex == option,
                            onClick = { onSex(option) },
                            label = { Text(option.name.take(1)) },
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
    batteryIgnored: Boolean,
    onGrant: () -> Unit,
    onOpenSettings: () -> Unit,
    onBattery: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Permissions", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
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
        InlineNote(
            "For automatic workout start while the app is in the background, Android also needs location permission set to " +
                "“Allow all the time”. If you prefer not to grant that, auto-detection falls back to a notification you can tap to start.",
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
        OutlinedButton(onClick = onOpenSettings) { Text("Open app settings (background location)") }
        Spacer(Modifier.height(4.dp))
        Text("Battery optimisation", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(
            "Long GPS sessions and passive step counting need the app to survive aggressive battery managers. " +
                "Exempting OpenTrack is optional but recommended on Xiaomi, Samsung, OnePlus and Huawei phones.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (batteryIgnored) {
            Text("Battery restrictions are relaxed.", color = MaterialTheme.colorScheme.primary)
        } else {
            Button(onClick = onBattery) { Text("Allow background activity") }
        }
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
                    when (availability) {
                        HealthAvailability.AVAILABLE -> "Available on this device."
                        HealthAvailability.UPDATE_REQUIRED -> "Health Connect needs an update before it can be used."
                        HealthAvailability.NOT_SUPPORTED -> "Not installed on this device. You can enable it later in Settings."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                CheckboxRow(
                    checked = healthWrite,
                    onChecked = {
                        onHealthWrite(it)
                    },
                    label = "Write workouts and daily totals to Health Connect",
                )
                if (healthWrite && availability == HealthAvailability.AVAILABLE) {
                    Button(onClick = onGrantHealth) {
                        Text(if (healthGranted) "Re-check permissions" else "Grant Health Connect permissions")
                    }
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
        if (!batteryIgnored) {
            OutlinedButton(onClick = onBattery) { Text("Relax battery restrictions") }
        }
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
        Text(text, style = MaterialTheme.typography.labelSmall)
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
