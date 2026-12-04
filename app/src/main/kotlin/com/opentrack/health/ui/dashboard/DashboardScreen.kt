package com.opentrack.health.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.automirrored.rounded.DirectionsRun
import androidx.compose.material.icons.automirrored.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.MonitorWeight
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Straighten
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.opentrack.health.domain.model.CatalogWorkout
import com.opentrack.health.domain.model.TodaySummary
import com.opentrack.health.ui.common.UiFormat
import com.opentrack.health.ui.components.ChipLabel
import com.opentrack.health.ui.components.ChipRow
import com.opentrack.health.ui.components.BarChart
import com.opentrack.health.ui.components.GoalRing
import com.opentrack.health.ui.components.MetricTile
import com.opentrack.health.ui.components.SectionHeader
import com.opentrack.health.ui.components.GoalRing as Ring

@Composable
fun DashboardScreen(
    viewModel: DashboardViewModel = hiltViewModel(),
    onOpenCatalog: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenWellness: () -> Unit,
    onOpenInsights: () -> Unit,
    onOpenLive: () -> Unit,
    onOpenWorkout: (String) -> Unit,
    onOpenDetail: (String) -> Unit,
) {
    val summary by viewModel.summary.collectAsStateWithLifecycle()
    val charts by viewModel.weekCharts.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val shortcuts by viewModel.shortcuts.collectAsStateWithLifecycle()
    val live by viewModel.liveState.collectAsStateWithLifecycle()
    val recent by viewModel.recentSessions.collectAsStateWithLifecycle()
    val imperial = settings.profile.unitSystem == com.opentrack.health.domain.model.UnitSystem.IMPERIAL

    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text(
                        UiFormat.greeting(),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        if (settings.profile.displayName.isBlank()) "Today" else settings.profile.displayName,
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                FilledTonalButton(onClick = onOpenCatalog) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Workout")
                }
            }
        }

        if (live.running) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    shape = RoundedCornerShape(20.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.DirectionsRun,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                live.workoutName.ifBlank { "Workout in progress" },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                "${UiFormat.duration(live.activeDurationMs)} • ${UiFormat.distance(live.distanceMeters, imperial)}" +
                                    if (live.paused) " • paused" else "",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        TextButton(onClick = onOpenLive) {
                            // An active session is not paused; offering "Resume" there would be
                            // a lie about its state.
                            Text(if (live.paused) "Resume" else "View")
                        }
                    }
                }
            }
        }

        item {
            Card(shape = RoundedCornerShape(24.dp)) {
                Column(Modifier.padding(18.dp)) {
                    BoxWithConstraints {
                        // The step count is displaySmall (36 sp) beside a fixed 120 dp ring. On a
                        // 320 dp phone at 1.3x scale the text column gets under 160 dp and
                        // "12,345" no longer fits, so the ring shrinks with the viewport while
                        // the number stays legible.
                        val ringSize = if (maxWidth < 300.dp) 96.dp else 120.dp
                        val stepStyle = if (maxWidth < 300.dp) {
                            MaterialTheme.typography.headlineMedium
                        } else {
                            MaterialTheme.typography.displaySmall
                        }
                        Row(verticalAlignment = Alignment.Top) {
                            Column(Modifier.weight(1f)) {
                                Text("Steps today", style = MaterialTheme.typography.labelLarge)
                                Text(
                                    UiFormat.steps(summary.totals.steps),
                                    style = stepStyle,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "Goal ${UiFormat.steps(summary.goals.steps.toLong())} • ${(summary.progress(summary.totals.steps.toDouble(), summary.goals.steps.toDouble()) * 100).toInt()}%",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            GoalRing(
                                progress = summary.progress(summary.totals.steps.toDouble(), summary.goals.steps.toDouble()),
                                centerTop = "${(summary.progress(summary.totals.steps.toDouble(), summary.goals.steps.toDouble()) * 100).toInt()}%",
                                centerBottom = "of goal",
                                modifier = Modifier.size(width = ringSize, height = ringSize),
                                strokeWidth = 14f,
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StreakPill(
                            icon = Icons.Rounded.LocalFireDepartment,
                            value = "${summary.stepStreak}d",
                            label = "step streak",
                            modifier = Modifier.weight(1f),
                        )
                        StreakPill(
                            icon = Icons.Rounded.EmojiEvents,
                            value = "${summary.activeStreak}d",
                            label = "active streak",
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricTile(
                    icon = Icons.Rounded.LocalFireDepartment,
                    label = "Active kcal",
                    value = UiFormat.calories(summary.totals.activeCalories),
                    subvalue = "Goal ${summary.goals.activeCalories}",
                    modifier = Modifier.weight(1f),
                    tint = MaterialTheme.colorScheme.error,
                )
                MetricTile(
                    icon = Icons.Rounded.Straighten,
                    label = "Distance",
                    value = UiFormat.distance(summary.totals.distanceMeters, imperial),
                    subvalue = "Goal ${UiFormat.distance(summary.goals.distanceMeters.toDouble(), imperial)}",
                    modifier = Modifier.weight(1f),
                    tint = MaterialTheme.colorScheme.tertiary,
                )
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricTile(
                    icon = Icons.Rounded.Timer,
                    label = "Active minutes",
                    value = summary.totals.activeMinutes.toString(),
                    subvalue = "Goal ${summary.goals.activeMinutes}",
                    modifier = Modifier.weight(1f),
                )
                MetricTile(
                    icon = Icons.AutoMirrored.Rounded.DirectionsWalk,
                    label = "Workouts",
                    value = summary.totals.workoutCount.toString(),
                    subvalue = "today",
                    modifier = Modifier.weight(1f),
                    tint = MaterialTheme.colorScheme.secondary,
                )
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                shape = RoundedCornerShape(20.dp),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.WaterDrop, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary)
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Hydration", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                "${UiFormat.volume(summary.hydrationMl, imperial)} of ${UiFormat.volume(summary.hydrationGoalMl, imperial)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = onOpenWellness) { Text("Details") }
                    }
                    Spacer(Modifier.height(6.dp))
                    ChipRow {
                        listOf(200, 250, 500).forEach { amount ->
                            AssistChip(
                                onClick = { viewModel.addWater(amount) },
                                label = { ChipLabel("+$amount ml") },
                            )
                        }
                    }
                }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Card(
                    modifier = Modifier.weight(1f),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    shape = RoundedCornerShape(18.dp),
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Icon(Icons.Rounded.MonitorWeight, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            summary.latestWeightKg?.let { UiFormat.weight(it, imperial) } ?: "No weight",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "Latest weight",
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Card(
                    modifier = Modifier.weight(1f),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    shape = RoundedCornerShape(18.dp),
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Icon(Icons.Rounded.Bedtime, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            summary.lastSleepHours?.let { "%.1f h".format(it) } ?: "No sleep",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "Last sleep",
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        item {
            Card(shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(16.dp)) {
                    SectionHeader(title = "Last 7 days") {
                        TextButton(onClick = onOpenInsights) { Text("Insights") }
                    }
                    BarChart(
                        values = charts.map { it.steps.toFloat() },
                        labels = charts.map { UiFormat.weekdayLetter(it.epochDay) },
                        goal = summary.goals.steps.toFloat(),
                        modifier = Modifier.padding(top = 8.dp),
                        valueSuffix = "steps",
                    )
                }
            }
        }

        if (shortcuts.favorites.isNotEmpty() || shortcuts.recent.isNotEmpty()) {
            item {
                Column {
                    SectionHeader(
                        title = if (shortcuts.favorites.isNotEmpty()) "Favourites" else "Recently used",
                        modifier = Modifier.padding(bottom = 8.dp),
                    ) {
                        TextButton(onClick = onOpenCatalog) { Text("All workouts") }
                    }
                    val workouts = if (shortcuts.favorites.isNotEmpty()) shortcuts.favorites else shortcuts.recent
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(workouts, key = { it.id }, contentType = { "recent-workout" }) { workout ->
                            QuickWorkoutCard(
                                workout = workout,
                                onStart = { viewModel.startWorkout(workout.id) { onOpenWorkout(workout.id) } },
                            )
                        }
                    }
                }
            }
        }

        if (recent.isNotEmpty()) {
            item {
                Column {
                    SectionHeader(
                        title = "Recent workouts",
                        modifier = Modifier.padding(bottom = 4.dp),
                    ) {
                        TextButton(onClick = onOpenHistory) { Text("History") }
                    }
                    recent.forEach { session ->
                        Surface(
                            onClick = { onOpenDetail(session.id) },
                            color = Color.Transparent,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .background(
                                            MaterialTheme.colorScheme.secondaryContainer,
                                            RoundedCornerShape(12.dp),
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.DirectionsRun, contentDescription = null)
                                }
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(session.workoutName, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        "${UiFormat.dayLabel(session.startTimeMs)} • ${UiFormat.duration(session.activeDurationMs)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Text(
                                    UiFormat.distance(session.distanceMeters, imperial),
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Icon(
                                    Icons.AutoMirrored.Rounded.ArrowForward,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(8.dp)) }
    }
}

@Composable
private fun StreakPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    value: String,
    label: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(12.dp))
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
        Spacer(Modifier.width(6.dp))
        Text(
            value,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(4.dp))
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

@Composable
private fun QuickWorkoutCard(
    workout: CatalogWorkout,
    onStart: () -> Unit,
) {
    Card(
        modifier = Modifier.width(190.dp),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Rounded.DirectionsRun, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(6.dp))
                Text(workout.category, style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                workout.name,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                modifier = Modifier.height(40.dp),
            )
            Text(
                workout.reliabilityTier.badge,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Button(onClick = onStart, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Start")
            }
        }
    }
}

@Suppress("unused")
@Composable
private fun FavoriteAction(favorite: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(
            if (favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
            contentDescription = if (favorite) "Remove favourite" else "Add favourite",
        )
    }
}
