package com.opentrack.health.ui.insights

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.opentrack.health.data.prefs.UserPreferencesRepository
import com.opentrack.health.data.repository.DashboardRepository
import com.opentrack.health.domain.model.AppSettings
import com.opentrack.health.domain.model.ChartPoint
import com.opentrack.health.domain.model.PersonalRecords
import com.opentrack.health.domain.model.TodaySummary
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class ChartMetric { STEPS, CALORIES, DISTANCE, MINUTES }

@HiltViewModel
class InsightsViewModel @Inject constructor(
    private val dashboardRepository: DashboardRepository,
    private val prefs: UserPreferencesRepository,
) : ViewModel() {

    val rangeDays = MutableStateFlow(7)
    val metric = MutableStateFlow(ChartMetric.STEPS)

    @OptIn(ExperimentalCoroutinesApi::class)
    val charts: StateFlow<List<ChartPoint>> = rangeDays
        .flatMapLatest { days -> dashboardRepository.observeCharts(days) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val summary: StateFlow<TodaySummary> = dashboardRepository.todaySummary
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TodaySummary())

    val records: StateFlow<PersonalRecords> = dashboardRepository.personalRecords
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PersonalRecords())

    val settings: StateFlow<AppSettings> = prefs.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    fun setRange(days: Int) {
        rangeDays.value = days
    }

    fun setMetric(value: ChartMetric) {
        metric.value = value
    }

    fun saveGoals(steps: Int, calories: Int, distanceMeters: Int, activeMinutes: Int) {
        viewModelScope.launch {
            prefs.update {
                it.copy(
                    goals = com.opentrack.health.domain.model.Goals(
                        steps = steps.coerceIn(500, 100_000),
                        activeCalories = calories.coerceIn(50, 10_000),
                        distanceMeters = distanceMeters.coerceIn(500, 100_000),
                        activeMinutes = activeMinutes.coerceIn(5, 1_440),
                    ),
                )
            }
        }
    }
}
