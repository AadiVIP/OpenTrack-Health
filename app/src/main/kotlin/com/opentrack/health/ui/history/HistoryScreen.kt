package com.opentrack.health.ui.history

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsRun
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.opentrack.health.domain.model.ReliabilityTier
import com.opentrack.health.ui.common.Plural
import com.opentrack.health.ui.common.UiFormat
import com.opentrack.health.ui.components.EmptyState
import com.opentrack.health.ui.components.MetricTile
import com.opentrack.health.ui.components.ReliabilityBadge

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HistoryScreen(
    viewModel: HistoryViewModel = hiltViewModel(),
    onOpenDetail: (String) -> Unit,
) {
    val sessions by viewModel.sessions.collectAsStateWithLifecycle()
    val stats by viewModel.stats.collectAsStateWithLifecycle()
    val query by viewModel.query.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val imperial = settings.profile.unitSystem == com.opentrack.health.domain.model.UnitSystem.IMPERIAL

    Column {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text("History", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
            Text(
                Plural.workoutsRecorded(stats.workouts),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = query,
                onValueChange = viewModel::setQuery,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Search workouts, notes, categories") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
            )
        }

        Row(
            modifier = Modifier.padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MetricTile(
                icon = Icons.AutoMirrored.Rounded.DirectionsRun,
                label = "Distance",
                value = UiFormat.distance(stats.distanceMeters, imperial),
                modifier = Modifier.weight(1f),
            )
            MetricTile(
                icon = Icons.Rounded.History,
                label = "Time",
                value = UiFormat.durationLong(stats.activeMs),
                modifier = Modifier.weight(1f),
                tint = MaterialTheme.colorScheme.secondary,
            )
        }

        if (sessions.isEmpty()) {
            if (query.isNotBlank()) {
                // A filtered miss is not an empty history. Telling the user they have never
                // recorded a workout would be a lie.
                EmptyState(
                    icon = Icons.Rounded.Search,
                    title = "No matches for \"${query.trim()}\"",
                    body = "Search covers workout names, categories and notes.",
                )
            } else {
                EmptyState(
                    icon = Icons.Rounded.History,
                    title = "No workouts yet",
                    body = "Start a workout from the catalogue. Finished sessions appear here with route maps and splits.",
                )
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(sessions, key = { it.id }, contentType = { "history-session" }) { session ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenDetail(session.id) },
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        session.workoutName,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        "${UiFormat.dayLabel(session.startTimeMs)} • ${UiFormat.time(session.startTimeMs)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                ReliabilityBadge(WorkoutTier.of(session.reliabilityTier))
                            }
                            Spacer(Modifier.height(8.dp))
                            // Three readings, each measured on its own content. A large font
                            // scale pushes the last one past the card edge.
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    UiFormat.distance(session.distanceMeters, imperial),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    UiFormat.duration(session.activeDurationMs),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Text(
                                    "${UiFormat.calories(session.activeCalories)} kcal",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                            if (session.autoDetected || session.trimmed) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    listOfNotNull(
                                        "auto-detected".takeIf { session.autoDetected },
                                        "trimmed".takeIf { session.trimmed },
                                    ).joinToString(" • "),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.tertiary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private object WorkoutTier {
    fun of(raw: String): ReliabilityTier =
        runCatching { ReliabilityTier.valueOf(raw) }.getOrDefault(ReliabilityTier.LOW)
}
