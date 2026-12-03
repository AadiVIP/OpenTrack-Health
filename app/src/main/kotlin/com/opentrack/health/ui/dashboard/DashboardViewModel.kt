package com.opentrack.health.ui.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.opentrack.health.data.prefs.UserPreferencesRepository
import com.opentrack.health.data.repository.CatalogRepository
import com.opentrack.health.data.repository.DashboardRepository
import com.opentrack.health.data.repository.HydrationRepository
import com.opentrack.health.data.repository.WorkoutRepository
import com.opentrack.health.domain.model.AppSettings
import com.opentrack.health.domain.model.CatalogWorkout
import com.opentrack.health.domain.model.ChartPoint
import com.opentrack.health.domain.model.PersonalRecords
import com.opentrack.health.domain.model.TodaySummary
import com.opentrack.health.tracking.WorkoutController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class DashboardShortcuts(
    val favorites: List<CatalogWorkout> = emptyList(),
    val recent: List<CatalogWorkout> = emptyList(),
)

@HiltViewModel
class DashboardViewModel @Inject constructor(
    private val dashboardRepository: DashboardRepository,
    private val hydrationRepository: HydrationRepository,
    private val workoutRepository: WorkoutRepository,
    private val catalogRepository: CatalogRepository,
    private val prefs: UserPreferencesRepository,
    private val controller: WorkoutController,
) : ViewModel() {

    val summary: StateFlow<TodaySummary> = dashboardRepository.todaySummary.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        TodaySummary(),
    )

    val weekCharts: StateFlow<List<ChartPoint>> = dashboardRepository.observeCharts(7).stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        emptyList(),
    )

    val records: StateFlow<PersonalRecords> = dashboardRepository.personalRecords.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        PersonalRecords(),
    )

    val settings: StateFlow<AppSettings> = prefs.settings.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        AppSettings(),
    )

    val liveState = controller.state

    val recentSessions = workoutRepository.observeRecent(3).stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        emptyList(),
    )

    val shortcuts: StateFlow<DashboardShortcuts> = prefs.settings
        .map { current ->
            DashboardShortcuts(
                favorites = catalogRepository.forIds(current.favoriteWorkoutIds).take(10),
                recent = catalogRepository.forIds(current.recentWorkoutIds).take(10),
            )
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DashboardShortcuts())

    fun addWater(ml: Int) {
        viewModelScope.launch { runCatching { hydrationRepository.add(ml) } }
    }

    fun startWorkout(workoutId: String, onStarted: () -> Unit) {
        if (controller.start(workoutId)) onStarted()
    }

    fun isFavorite(workoutId: String): Boolean = settings.value.favoriteWorkoutIds.contains(workoutId)

    fun toggleFavorite(workoutId: String) {
        viewModelScope.launch { prefs.toggleFavorite(workoutId) }
    }
}
