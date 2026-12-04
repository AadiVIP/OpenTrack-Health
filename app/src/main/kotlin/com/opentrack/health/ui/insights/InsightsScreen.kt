package com.opentrack.health.ui.insights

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
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Straighten
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.opentrack.health.domain.model.Goals
import com.opentrack.health.ui.common.Plural
import com.opentrack.health.ui.common.UiFormat
import com.opentrack.health.ui.components.ChipLabel
import com.opentrack.health.ui.components.ChipRow
import com.opentrack.health.ui.components.BarChart
import com.opentrack.health.ui.components.SectionHeader

@Composable
fun InsightsScreen(
    onOpenHistory: () -> Unit,
    viewModel: InsightsViewModel = hiltViewModel(),
) {
    val charts by viewModel.charts.collectAsStateWithLifecycle()
    val summary by viewModel.summary.collectAsStateWithLifecycle()
    val records by viewModel.records.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val range by viewModel.rangeDays.collectAsStateWithLifecycle()
    val metric by viewModel.metric.collectAsStateWithLifecycle()
    val imperial = settings.profile.unitSystem == com.opentrack.health.domain.model.UnitSystem.IMPERIAL
    var goalsOpen by remember { mutableStateOf(false) }

    val values = charts.map {
        when (metric) {
            ChartMetric.STEPS -> it.steps.toFloat()
            ChartMetric.CALORIES -> it.activeCalories.toFloat()
            ChartMetric.DISTANCE -> (if (imperial) it.distanceMeters / 1609.344 else it.distanceMeters / 1000.0).toFloat()
            ChartMetric.MINUTES -> it.activeMinutes.toFloat()
        }
    }
    val goalValue = when (metric) {
        ChartMetric.STEPS -> summary.goals.steps.toFloat()
        ChartMetric.CALORIES -> summary.goals.activeCalories.toFloat()
        ChartMetric.DISTANCE -> (if (imperial) summary.goals.distanceMeters / 1609.344 else summary.goals.distanceMeters / 1000.0).toFloat()
        ChartMetric.MINUTES -> summary.goals.activeMinutes.toFloat()
    }

    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text("Insights", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
            Text(
                "Charts, goals and personal records",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        item {
            ChipRow {
                FilterChip(selected = range == 7, onClick = { viewModel.setRange(7) }, label = { ChipLabel("7 days") })
                FilterChip(selected = range == 30, onClick = { viewModel.setRange(30) }, label = { ChipLabel("30 days") })
                FilterChip(selected = range == 90, onClick = { viewModel.setRange(90) }, label = { ChipLabel("90 days") })
            }
        }

        item {
            Card(shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(16.dp)) {
                    // One wrapping group rather than two fixed halves: "Calories" and
                    // "Active min" are the longest labels and previously forced a break.
                    ChipRow {
                        FilterChip(
                            selected = metric == ChartMetric.STEPS,
                            onClick = { viewModel.setMetric(ChartMetric.STEPS) },
                            label = { ChipLabel("Steps") },
                        )
                        FilterChip(
                            selected = metric == ChartMetric.CALORIES,
                            onClick = { viewModel.setMetric(ChartMetric.CALORIES) },
                            label = { ChipLabel("Calories") },
                        )
                        FilterChip(
                            selected = metric == ChartMetric.DISTANCE,
                            onClick = { viewModel.setMetric(ChartMetric.DISTANCE) },
                            label = { ChipLabel("Distance") },
                        )
                        FilterChip(
                            selected = metric == ChartMetric.MINUTES,
                            onClick = { viewModel.setMetric(ChartMetric.MINUTES) },
                            label = { ChipLabel("Active min") },
                        )
                    }
                    BarChart(
                        values = values,
                        labels = charts.map {
                            if (range <= 7) it.label else UiFormat.dateShort(
                                java.time.LocalDate.ofEpochDay(it.epochDay)
                                    .atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(),
                            )
                        },
                        goal = goalValue,
                        modifier = Modifier.padding(top = 10.dp),
                        height = 170,
                        // Without a unit the peak caption is ambiguous: 8 could be km, kcal
                        // or minutes depending on the selected metric.
                        valueSuffix = when (metric) {
                            ChartMetric.STEPS -> "steps"
                            ChartMetric.CALORIES -> "kcal"
                            ChartMetric.DISTANCE -> if (imperial) "mi" else "km"
                            ChartMetric.MINUTES -> "min"
                        },
                    )
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                shape = RoundedCornerShape(20.dp),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionHeader(title = "Daily goals") {
                        TextButton(onClick = { goalsOpen = true }) { Text("Edit") }
                    }
                    GoalRow(
                        label = "Steps",
                        value = UiFormat.steps(summary.totals.steps),
                        goal = UiFormat.steps(summary.goals.steps.toLong()),
                        progress = summary.progress(summary.totals.steps.toDouble(), summary.goals.steps.toDouble()),
                    )
                    GoalRow(
                        label = "Active calories",
                        value = UiFormat.calories(summary.totals.activeCalories),
                        goal = summary.goals.activeCalories.toString(),
                        progress = summary.progress(summary.totals.activeCalories, summary.goals.activeCalories.toDouble()),
                    )
                    GoalRow(
                        label = "Distance",
                        value = UiFormat.distance(summary.totals.distanceMeters, imperial),
                        goal = UiFormat.distance(summary.goals.distanceMeters.toDouble(), imperial),
                        progress = summary.progress(summary.totals.distanceMeters, summary.goals.distanceMeters.toDouble()),
                    )
                    GoalRow(
                        label = "Active minutes",
                        value = summary.totals.activeMinutes.toString(),
                        goal = summary.goals.activeMinutes.toString(),
                        progress = summary.progress(summary.totals.activeMinutes.toDouble(), summary.goals.activeMinutes.toDouble()),
                    )
                }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RecordCard(
                    icon = Icons.Rounded.Straighten,
                    title = "Longest distance",
                    value = UiFormat.distance(records.longestDistanceM, imperial),
                    modifier = Modifier.weight(1f),
                )
                RecordCard(
                    icon = Icons.Rounded.Timer,
                    title = "Longest time",
                    value = UiFormat.durationLong(records.longestDurationMs),
                    modifier = Modifier.weight(1f),
                )
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RecordCard(
                    icon = Icons.Rounded.EmojiEvents,
                    title = "Most steps",
                    value = UiFormat.steps(records.mostSteps),
                    modifier = Modifier.weight(1f),
                )
                RecordCard(
                    icon = Icons.Rounded.LocalFireDepartment,
                    title = "Fastest 5 km",
                    value = if (records.fastest5kPaceSecPerKm > 0) {
                        UiFormat.paceWithUnit(records.fastest5kPaceSecPerKm, imperial)
                    } else "—",
                    modifier = Modifier.weight(1f),
                )
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RecordCard(
                    icon = Icons.Rounded.Insights,
                    title = "Workouts",
                    value = records.totalWorkouts.toString(),
                    modifier = Modifier.weight(1f),
                )
                RecordCard(
                    icon = Icons.Rounded.LocalFireDepartment,
                    title = "Step streak",
                    value = Plural.days(summary.stepStreak),
                    modifier = Modifier.weight(1f),
                )
            }
        }

        item {
            TextButton(onClick = onOpenHistory) { Text("Open full workout history") }
        }
    }

    if (goalsOpen) {
        GoalsDialog(
            current = summary.goals,
            imperial = imperial,
            onDismiss = { goalsOpen = false },
            onSave = { goals ->
                viewModel.saveGoals(
                    goals.steps,
                    goals.activeCalories,
                    goals.distanceMeters,
                    goals.activeMinutes,
                )
                goalsOpen = false
            },
        )
    }
}

@Composable
private fun GoalRow(label: String, value: String, goal: String, progress: Float) {
    Column {
        Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Text(
                label,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Text(
                "$value / $goal",
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(4.dp))
        LinearProgressIndicator(
            progress = { progress.coerceIn(0f, 1f) },
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp),
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
        )
    }
}

@Composable
private fun RecordCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(Modifier.padding(14.dp)) {
            androidx.compose.material3.Icon(
                icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(5.dp))
            Text(
                value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                title,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun GoalsDialog(
    current: Goals,
    imperial: Boolean,
    onDismiss: () -> Unit,
    onSave: (Goals) -> Unit,
) {
    var steps by remember { mutableStateOf(current.steps.toString()) }
    var calories by remember { mutableStateOf(current.activeCalories.toString()) }
    var distance by remember {
        mutableStateOf(
            if (imperial) "%.1f".format(current.distanceMeters / 1609.344)
            else "%.1f".format(current.distanceMeters / 1000.0),
        )
    }
    var minutes by remember { mutableStateOf(current.activeMinutes.toString()) }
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
                val distanceMeters = ((distance.toDoubleOrNull() ?: 0.0) * if (imperial) 1609.344 else 1000.0).toInt()
                onSave(
                    Goals(
                        steps = steps.toIntOrNull() ?: current.steps,
                        activeCalories = calories.toIntOrNull() ?: current.activeCalories,
                        distanceMeters = distanceMeters.coerceAtLeast(500),
                        activeMinutes = minutes.toIntOrNull() ?: current.activeMinutes,
                    ),
                )
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
