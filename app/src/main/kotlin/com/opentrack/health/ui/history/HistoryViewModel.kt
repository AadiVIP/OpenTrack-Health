package com.opentrack.health.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.opentrack.health.data.prefs.UserPreferencesRepository
import com.opentrack.health.data.repository.WorkoutRepository
import com.opentrack.health.data.local.entity.WorkoutSessionEntity
import com.opentrack.health.domain.model.AppSettings
import com.opentrack.health.health.HealthConnectRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class HistoryStats(
    val workouts: Int = 0,
    val distanceMeters: Double = 0.0,
    val activeMs: Long = 0,
    val calories: Double = 0.0,
)

@HiltViewModel
class HistoryViewModel @Inject constructor(
    private val workoutRepository: WorkoutRepository,
    private val prefs: UserPreferencesRepository,
    private val healthConnectRepository: HealthConnectRepository,
) : ViewModel() {

    val query = MutableStateFlow("")

    val settings: StateFlow<AppSettings> = prefs.settings.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        AppSettings(),
    )

    val sessions: StateFlow<List<WorkoutSessionEntity>> = combine(
        workoutRepository.observeHistory(),
        query,
    ) { all, text ->
        val needle = text.trim().lowercase()
        if (needle.isEmpty()) all
        else all.filter {
            it.workoutName.lowercase().contains(needle) ||
                it.category.lowercase().contains(needle) ||
                it.notes.lowercase().contains(needle)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val stats: StateFlow<HistoryStats> = workoutRepository.observeHistory()
        .map { all ->
            HistoryStats(
                workouts = all.size,
                distanceMeters = all.sumOf { it.distanceMeters },
                activeMs = all.sumOf { it.activeDurationMs },
                calories = all.sumOf { it.activeCalories },
            )
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HistoryStats())

    fun setQuery(value: String) { query.value = value }

    fun delete(id: String, onDeleted: () -> Unit) {
        viewModelScope.launch {
            runCatching { workoutRepository.delete(id) }.onSuccess {
                // Best-effort removal of the same workout's Health Connect records.
                runCatching { healthConnectRepository.deleteWorkoutRecords(id) }
                onDeleted()
            }
        }
    }
}
