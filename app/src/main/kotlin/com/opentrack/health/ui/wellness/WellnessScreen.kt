package com.opentrack.health.ui.wellness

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.MonitorWeight
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.opentrack.health.ui.common.UiFormat
import com.opentrack.health.ui.components.EmbeddedInsets
import com.opentrack.health.ui.components.ChipLabel
import com.opentrack.health.ui.components.ChipRow
import com.opentrack.health.ui.components.DateTimeField
import com.opentrack.health.ui.components.GoalRing
import com.opentrack.health.ui.components.SectionHeader
import com.opentrack.health.ui.components.TrendLineChart
import java.time.LocalDate
import java.time.ZoneId

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WellnessScreen(
    viewModel: WellnessViewModel = hiltViewModel(),
    onBack: () -> Unit,
) {
    val water by viewModel.hydrationToday.collectAsStateWithLifecycle()
    val waterLogs by viewModel.hydrationLogs.collectAsStateWithLifecycle()
    val weights by viewModel.weightLogs.collectAsStateWithLifecycle()
    val sleeps by viewModel.sleepLogs.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val imperial = settings.profile.unitSystem == com.opentrack.health.domain.model.UnitSystem.IMPERIAL
    val message by viewModel.message.collectAsStateWithLifecycle()
    var tab by remember { mutableIntStateOf(0) }
    var showAddWater by remember { mutableStateOf(false) }
    var showAddWeight by remember { mutableStateOf(false) }
    var showAddSleep by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            viewModel.clearMessage()
        }
    }

    // The root Scaffold in AppNavHost already applies the system-bar insets, so this
    // inner one must not apply them again — see [EmbeddedInsets].
    Scaffold(
        contentWindowInsets = EmbeddedInsets.Scaffold,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                windowInsets = EmbeddedInsets.TopAppBar,
                title = { Text("Wellness") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding)) {
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Hydration") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Weight") })
                Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text("Sleep") })
            }

            when (tab) {
                0 -> HydrationTab(
                    water = water,
                    goalMl = settings.profile.hydrationGoalMl(),
                    logs = waterLogs,
                    imperial = imperial,
                    onQuickAdd = viewModel::addWater,
                    onAdd = { showAddWater = true },
                    onDelete = viewModel::deleteWater,
                )
                1 -> WeightTab(
                    logs = weights,
                    imperial = imperial,
                    onAdd = { showAddWeight = true },
                    onDelete = viewModel::deleteWeight,
                )
                else -> SleepTab(
                    logs = sleeps,
                    onAdd = { showAddSleep = true },
                    onDelete = viewModel::deleteSleep,
                )
            }
        }
    }

    if (showAddWater) {
        var amount by remember { mutableStateOf("300") }
        var error by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showAddWater = false },
            title = { Text("Add water") },
            text = {
                Column {
                    OutlinedTextField(
                        value = amount,
                        onValueChange = { amount = it.filter(Char::isDigit) },
                        label = { Text("Millilitres") },
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    error?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val ml = amount.toIntOrNull()
                    // The repository rejects out-of-range volumes, and its exception was being
                    // swallowed, so an invalid entry silently did nothing.
                    if (ml == null || ml !in 1..5_000) {
                        error = "Enter between 1 and 5000 ml"
                    } else {
                        viewModel.addWater(ml)
                        showAddWater = false
                    }
                }) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { showAddWater = false }) { Text("Cancel") } },
        )
    }

    if (showAddWeight) {
        var value by remember { mutableStateOf("") }
        var error by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showAddWeight = false },
            title = { Text("Log weight") },
            text = {
                Column {
                    OutlinedTextField(
                        value = value,
                        onValueChange = { value = it.filter { ch -> ch.isDigit() || ch == '.' } },
                        label = { Text(if (imperial) "Pounds" else "Kilograms") },
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    error?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val parsed = value.toDoubleOrNull()
                    val kg = parsed?.let { UiFormat.weightToKg(it, imperial) }
                    if (parsed == null || kg == null || kg !in 25.0..350.0) {
                        error = "Enter a realistic weight"
                    } else {
                        viewModel.addWeight(parsed, imperial)
                        showAddWeight = false
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showAddWeight = false }) { Text("Cancel") } },
        )
    }

    if (showAddSleep) {
        val now = System.currentTimeMillis()
        var start by remember { mutableStateOf(now - 8 * 3_600_000L) }
        var end by remember { mutableStateOf(now) }
        var note by remember { mutableStateOf("") }
        var error by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showAddSleep = false },
            title = { Text("Log sleep") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DateTimeField("Bedtime", start) { start = it }
                    DateTimeField("Wake time", end) { end = it }
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it },
                        label = { Text("Note") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    error?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (end <= start) error = "Wake time must be after bedtime"
                    else {
                        viewModel.addSleep(start, end, note.trim())
                        showAddSleep = false
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showAddSleep = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun HydrationTab(
    water: Int,
    goalMl: Int,
    logs: List<com.opentrack.health.data.local.entity.HydrationLogEntity>,
    imperial: Boolean,
    onQuickAdd: (Int) -> Unit,
    onAdd: () -> Unit,
    onDelete: (String) -> Unit,
) {
    // Fall back to a sane target if a profile ever yields zero.
    val goal = goalMl.coerceAtLeast(500)
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Card(shape = RoundedCornerShape(22.dp)) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    GoalRing(
                        progress = (water / goal.toFloat()).coerceIn(0f, 1f),
                        centerTop = UiFormat.volume(water, imperial),
                        centerBottom = "of ${UiFormat.volume(goal, imperial)}",
                        ringColor = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    ChipRow {
                        listOf(200, 250, 500).forEach {
                            AssistChip(onClick = { onQuickAdd(it) }, label = { ChipLabel("+$it ml") })
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = onAdd) {
                        Icon(Icons.Rounded.Add, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Custom amount")
                    }
                }
            }
        }
        item { SectionHeader(title = "Today and recent") }
        items(logs, key = { it.id }, contentType = { "water-log" }) { log ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.WaterDrop, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(UiFormat.volume(log.volumeMl, imperial), style = MaterialTheme.typography.titleSmall)
                        Text(
                            "${UiFormat.dayLabel(log.timestampMs)} • ${UiFormat.time(log.timestampMs)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { onDelete(log.id) }) {
                        Icon(Icons.Rounded.Delete, contentDescription = "Delete water entry")
                    }
                }
            }
        }
        if (logs.isEmpty()) {
            item {
                Text(
                    "No hydration logged yet. Quick-add above or use the dashboard.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun WeightTab(
    logs: List<com.opentrack.health.data.local.entity.WeightLogEntity>,
    imperial: Boolean,
    onAdd: () -> Unit,
    onDelete: (String) -> Unit,
) {
    val zone = ZoneId.systemDefault()
    val chartLogs = remember(logs) { logs.sortedBy { it.timestampMs }.takeLast(60) }
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Card(shape = RoundedCornerShape(22.dp)) {
                Column(Modifier.padding(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Weight trend", style = MaterialTheme.typography.labelLarge)
                            Text(
                                logs.lastOrNull()?.let { UiFormat.weight(it.weightKg, imperial) } ?: "No entries",
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Button(onClick = onAdd) {
                            Icon(Icons.Rounded.Add, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("Log")
                        }
                    }
                    if (chartLogs.size >= 2) {
                        TrendLineChart(
                            values = chartLogs.map {
                                UiFormat.weightValue(it.weightKg, imperial).toFloat()
                            },
                            labels = chartLogs.map {
                                java.time.Instant.ofEpochMilli(it.timestampMs).atZone(zone).toLocalDate()
                                    .format(java.time.format.DateTimeFormatter.ofPattern("d MMM"))
                            },
                            modifier = Modifier.padding(top = 12.dp),
                        )
                    }
                    val first = chartLogs.firstOrNull()?.weightKg
                    val last = chartLogs.lastOrNull()?.weightKg
                    if (first != null && last != null && chartLogs.size >= 2) {
                        val deltaKg = last - first
                        Text(
                            "${UiFormat.signed(UiFormat.weightValue(deltaKg, imperial))} ${if (imperial) "lb" else "kg"} over ${chartLogs.size} entries",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        item { SectionHeader(title = "Entries") }
        items(logs, key = { it.id }, contentType = { "sleep-log" }) { log ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.MonitorWeight, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(UiFormat.weight(log.weightKg, imperial), style = MaterialTheme.typography.titleSmall)
                        Text(
                            UiFormat.dateTime(log.timestampMs),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { onDelete(log.id) }) {
                        Icon(Icons.Rounded.Delete, contentDescription = "Delete weight entry")
                    }
                }
            }
        }
        if (logs.isEmpty()) {
            item {
                Text(
                    "Log your weight to see trends. Adding an entry also updates your calorie estimate.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SleepTab(
    logs: List<com.opentrack.health.data.local.entity.SleepLogEntity>,
    onAdd: () -> Unit,
    onDelete: (String) -> Unit,
) {
    val latest = logs.firstOrNull()
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Card(shape = RoundedCornerShape(22.dp)) {
                Column(Modifier.padding(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Bedtime, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Sleep", style = MaterialTheme.typography.labelLarge)
                            Text(
                                latest?.let {
                                    "%.1f hours".format((it.endTimeMs - it.startTimeMs) / 3_600_000.0)
                                } ?: "No sleep logged",
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            latest?.let {
                                Text(
                                    "${UiFormat.date(it.startTimeMs)} ${UiFormat.time(it.startTimeMs)} → ${UiFormat.time(it.endTimeMs)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Button(onClick = onAdd) {
                            Icon(Icons.Rounded.Add, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("Log")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Health Connect can be the source of truth for sleep. This local log works fully offline.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        item { SectionHeader(title = "Sleep history") }
        items(logs, key = { it.id }, contentType = { "weight-log" }) { log ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Bedtime, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            "%.1f h".format((log.endTimeMs - log.startTimeMs) / 3_600_000.0),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            "${UiFormat.dayLabel(log.startTimeMs)} • ${UiFormat.time(log.startTimeMs)}–${UiFormat.time(log.endTimeMs)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (log.autoDetected) {
                            Text(
                                "imported / auto",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.tertiary,
                            )
                        }
                    }
                    IconButton(onClick = { onDelete(log.id) }) {
                        Icon(Icons.Rounded.Delete, contentDescription = "Delete sleep entry")
                    }
                }
            }
        }
        if (logs.isEmpty()) {
            item {
                Text(
                    "No sleep entries yet.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    LocalDate.now()
}
