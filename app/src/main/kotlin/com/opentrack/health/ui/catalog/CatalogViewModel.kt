package com.opentrack.health.ui.catalog

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.opentrack.health.data.prefs.UserPreferencesRepository
import com.opentrack.health.data.repository.CatalogRepository
import com.opentrack.health.data.repository.ManualWorkoutInput
import com.opentrack.health.data.repository.WorkoutRepository
import com.opentrack.health.domain.model.CatalogWorkout
import com.opentrack.health.domain.model.ReliabilityTier
import com.opentrack.health.domain.model.UnitSystem
import com.opentrack.health.tracking.WorkoutController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ManualEntryDraft(
    val workout: CatalogWorkout,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val distanceMeters: Double = 0.0,
    val notes: String = "",
)

@HiltViewModel
class CatalogViewModel @Inject constructor(
    private val catalogRepository: CatalogRepository,
    private val workoutRepository: WorkoutRepository,
    private val prefs: UserPreferencesRepository,
    private val controller: WorkoutController,
) : ViewModel() {

    val allWorkouts: StateFlow<List<CatalogWorkout>> = flow { emit(catalogRepository.all()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val categories: StateFlow<List<String>> = flow { emit(catalogRepository.categories()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val query = MutableStateFlow("")
    val selectedCategory = MutableStateFlow<String?>(null)
    val favoritesOnly = MutableStateFlow(false)
    val highConfidenceOnly = MutableStateFlow(false)

    val favoriteIds: StateFlow<Set<String>> = prefs.settings
        .map { it.favoriteWorkoutIds.toSet() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    /** Drives the unit label and conversion in the manual-entry dialog. */
    val unitSystem: StateFlow<UnitSystem> = prefs.settings
        .map { it.profile.unitSystem }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UnitSystem.METRIC)

    private data class Filters(
        val text: String,
        val category: String?,
        val favoritesOnly: Boolean,
        val highConfidenceOnly: Boolean,
    )

    val filtered: StateFlow<List<CatalogWorkout>> = combine(
        combine(allWorkouts, query, selectedCategory) { workouts, text, category ->
            workouts to Filters(text, category, favoritesOnly.value, highConfidenceOnly.value)
        },
        favoritesOnly,
        highConfidenceOnly,
        favoriteIds,
    ) { (workouts, filters), favOnly, highOnly, favorites ->
        val needle = filters.text.trim().lowercase()
        workouts.filter { workout ->
            (needle.isEmpty() || workout.searchHaystack.contains(needle)) &&
                (filters.category == null || workout.category == filters.category) &&
                (!favOnly || favorites.contains(workout.id)) &&
                (!highOnly || workout.reliabilityTier == ReliabilityTier.HIGH)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun setQuery(value: String) { query.value = value }
    fun selectCategory(value: String?) { selectedCategory.value = value }
    fun setFavoritesOnly(value: Boolean) { favoritesOnly.value = value }
    fun setHighConfidenceOnly(value: Boolean) { highConfidenceOnly.value = value }

    fun toggleFavorite(id: String) {
        viewModelScope.launch { prefs.toggleFavorite(id) }
    }

    fun startWorkout(id: String, onStarted: () -> Unit) {
        if (controller.start(id, autoStarted = false)) onStarted()
    }

    fun logManual(
        draft: ManualEntryDraft,
        onDone: () -> Unit,
        onError: (String) -> Unit,
    ) {
        viewModelScope.launch {
            runCatching {
                workoutRepository.manualEntry(
                    ManualWorkoutInput(
                        workout = draft.workout,
                        startTimeMs = draft.startTimeMs,
                        endTimeMs = draft.endTimeMs,
                        distanceMeters = draft.distanceMeters,
                        notes = draft.notes,
                    ),
                )
            }.onSuccess { onDone() }
                .onFailure { onError(it.message ?: "Could not save workout") }
        }
    }
}
