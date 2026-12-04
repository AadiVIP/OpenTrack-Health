package com.opentrack.health.ui.catalog

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.opentrack.health.domain.model.CatalogWorkout
import com.opentrack.health.ui.common.UiFormat
import com.opentrack.health.ui.components.ChipLabel
import com.opentrack.health.ui.components.ChipRow
import com.opentrack.health.ui.components.DateTimeField
import com.opentrack.health.ui.components.ReliabilityBadge
import com.opentrack.health.ui.components.ReliabilityCard
import com.opentrack.health.ui.components.SectionHeader

@Composable
fun CatalogScreen(
    viewModel: CatalogViewModel = hiltViewModel(),
    onStarted: () -> Unit,
) {
    val workouts by viewModel.filtered.collectAsStateWithLifecycle()
    val categories by viewModel.categories.collectAsStateWithLifecycle()
    val favorites by viewModel.favoriteIds.collectAsStateWithLifecycle()
    val query by viewModel.query.collectAsStateWithLifecycle()
    val selectedCategory by viewModel.selectedCategory.collectAsStateWithLifecycle()
    val favoritesOnly by viewModel.favoritesOnly.collectAsStateWithLifecycle()
    val highOnly by viewModel.highConfidenceOnly.collectAsStateWithLifecycle()
    val all by viewModel.allWorkouts.collectAsStateWithLifecycle()
    val unitSystem by viewModel.unitSystem.collectAsStateWithLifecycle()

    var detailTarget by remember { mutableStateOf<CatalogWorkout?>(null) }
    var manualTarget by remember { mutableStateOf<CatalogWorkout?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    Column {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text("Workouts", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "${workouts.size} of ${all.size} activities",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                ReliabilityBadge(com.opentrack.health.domain.model.ReliabilityTier.HIGH)
            }
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = query,
                onValueChange = viewModel::setQuery,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Search 240+ workouts") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
            )
        }

        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                FilterChip(
                    selected = favoritesOnly,
                    onClick = { viewModel.setFavoritesOnly(!favoritesOnly) },
                    label = { ChipLabel("Favourites") },
                    leadingIcon = {
                        Icon(
                            if (favoritesOnly) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                )
            }
            item {
                FilterChip(
                    selected = highOnly,
                    onClick = { viewModel.setHighConfidenceOnly(!highOnly) },
                    label = { ChipLabel("GPS accurate") },
                )
            }
            item {
                FilterChip(
                    selected = selectedCategory == null,
                    onClick = { viewModel.selectCategory(null) },
                    label = { ChipLabel("All") },
                )
            }
            items(categories, key = { it }, contentType = { "category-chip" }) { category ->
                FilterChip(
                    selected = selectedCategory == category,
                    onClick = { viewModel.selectCategory(if (selectedCategory == category) null else category) },
                    label = { ChipLabel(category) },
                )
            }
        }

        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (workouts.isEmpty()) {
                item {
                    Text(
                        "No workouts match these filters.",
                        modifier = Modifier.padding(24.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(workouts, key = { it.id }, contentType = { "catalog-workout" }) { workout ->
                CatalogRow(
                    workout = workout,
                    favorite = favorites.contains(workout.id),
                    onFavorite = { viewModel.toggleFavorite(workout.id) },
                    onOpen = { detailTarget = workout },
                    onStart = { viewModel.startWorkout(workout.id, onStarted = onStarted) },
                )
            }
        }
    }

    detailTarget?.let { workout ->
        AlertDialog(
            onDismissRequest = { detailTarget = null },
            title = {
                Column {
                    Text(workout.name)
                    Text(
                        workout.category,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 430.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ReliabilityCard(workout.reliabilityTier, workout.reliabilityReason)
                    ChipRow {
                        AssistChip(
                            onClick = {},
                            enabled = false,
                            label = { ChipLabel("MET %.1f".format(workout.metValue)) },
                        )
                        AssistChip(
                            onClick = {},
                            enabled = false,
                            label = { ChipLabel(if (workout.usesGps) "GPS route" else "No GPS") },
                        )
                    }
                    Text(
                        if (workout.countsSteps) {
                            "Counts steps and distance."
                        } else {
                            "This activity does not translate into walking steps; distance and calories use the timer and MET value."
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    detailTarget = null
                    viewModel.startWorkout(workout.id, onStarted = onStarted)
                }) { Text("Start") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        manualTarget = workout
                        detailTarget = null
                    }) { Text("Log manually") }
                    TextButton(onClick = { detailTarget = null }) { Text("Close") }
                }
            },
        )
    }

    manualTarget?.let { workout ->
        ManualEntryDialog(
            workout = workout,
            imperial = unitSystem == com.opentrack.health.domain.model.UnitSystem.IMPERIAL,
            onDismiss = { manualTarget = null },
            onSave = { draft ->
                viewModel.logManual(
                    draft,
                    onDone = {
                        manualTarget = null
                        message = "Saved ${workout.name}"
                    },
                    onError = { message = it },
                )
            },
        )
    }

    message?.let {
        AlertDialog(
            onDismissRequest = { message = null },
            confirmButton = { TextButton(onClick = { message = null }) { Text("OK") } },
            title = { Text("OpenTrack") },
            text = { Text(it) },
        )
    }
}

@Composable
private fun CatalogRow(
    workout: CatalogWorkout,
    favorite: Boolean,
    onFavorite: () -> Unit,
    onOpen: () -> Unit,
    onStart: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    workout.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    workout.category,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(3.dp))
                ReliabilityBadge(workout.reliabilityTier)
            }
            IconButton(onClick = onFavorite) {
                Icon(
                    if (favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = if (favorite) "Remove favourite" else "Add favourite",
                    tint = if (favorite) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onStart) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = "Start ${workout.name}")
            }
        }
    }
}

@Composable
private fun ManualEntryDialog(
    workout: CatalogWorkout,
    imperial: Boolean,
    onDismiss: () -> Unit,
    onSave: (ManualEntryDraft) -> Unit,
) {
    val now = System.currentTimeMillis()
    // Keyed on the workout so opening the dialog for a different activity starts clean instead
    // of reusing the previous entry's times.
    var start by remember(workout.id) { mutableStateOf(now - 3_600_000L) }
    var end by remember(workout.id) { mutableStateOf(now) }
    var distanceText by remember(workout.id) { mutableStateOf("") }
    var notes by remember(workout.id) { mutableStateOf("") }
    var error by remember(workout.id) { mutableStateOf<String?>(null) }
    val distanceUnit = if (imperial) "mi" else "km"

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Log ${workout.name}") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                DateTimeField("Start", start) { start = it }
                DateTimeField("End", end) { end = it }
                OutlinedTextField(
                    value = distanceText,
                    onValueChange = { distanceText = it.filter { ch -> ch.isDigit() || ch == '.' } },
                    label = { Text("Distance ($distanceUnit, optional)") },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = KeyboardType.Decimal,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Notes") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                )
                Text(
                    "Manual entries are marked as timer/MET estimates. Duration informs calories; distance is optional.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                val metres = (distanceText.toDoubleOrNull() ?: 0.0) * if (imperial) 1_609.344 else 1_000.0
                when {
                    end <= start -> error = "End time must be after start time"
                    end - start < 60_000L -> error = "Log at least one minute"
                    start > System.currentTimeMillis() + 60_000L -> error = "Start time is in the future"
                    metres > 1_000_000.0 -> error = "That distance is not realistic"
                    else -> onSave(
                        ManualEntryDraft(
                            workout = workout,
                            startTimeMs = start,
                            endTimeMs = end,
                            distanceMeters = metres.coerceAtLeast(0.0),
                            notes = notes.trim(),
                        ),
                    )
                }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
