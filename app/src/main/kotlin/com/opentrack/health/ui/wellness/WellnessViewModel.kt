package com.opentrack.health.ui.wellness

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.opentrack.health.data.local.entity.HydrationLogEntity
import com.opentrack.health.data.local.entity.SleepLogEntity
import com.opentrack.health.data.local.entity.WeightLogEntity
import com.opentrack.health.data.prefs.UserPreferencesRepository
import com.opentrack.health.data.repository.HydrationRepository
import com.opentrack.health.data.repository.SleepRepository
import com.opentrack.health.data.repository.WeightRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class WellnessViewModel @Inject constructor(
    private val hydrationRepository: HydrationRepository,
    private val weightRepository: WeightRepository,
    private val sleepRepository: SleepRepository,
    val prefs: UserPreferencesRepository,
) : ViewModel() {

    val hydrationToday: StateFlow<Int> = hydrationRepository.observeToday()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)
    val hydrationLogs: StateFlow<List<HydrationLogEntity>> = hydrationRepository.observeRecent(60)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val weightLogs: StateFlow<List<WeightLogEntity>> = weightRepository.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val sleepLogs: StateFlow<List<SleepLogEntity>> = sleepRepository.observeRecent(30)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val settings = prefs.settings.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        com.opentrack.health.domain.model.AppSettings(),
    )

    /**
     * Surfaces the first failure instead of swallowing it. A rejected entry (out of range, end
     * before start) previously looked exactly like a tap that did nothing.
     */
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    fun clearMessage() {
        _message.value = null
    }

    private fun runReporting(block: suspend () -> Unit) {
        viewModelScope.launch {
            runCatching { block() }.onFailure {
                _message.value = it.message ?: "Could not save that entry"
            }
        }
    }

    fun addWater(ml: Int) {
        val error = when {
            ml <= 0 -> "Enter an amount greater than 0 ml"
            ml > 5_000 -> "A single water entry cannot exceed 5000 ml"
            else -> null
        }
        if (error != null) {
            _message.value = error
            return
        }
        runReporting { hydrationRepository.add(ml) }
    }

    fun deleteWater(id: String) = runReporting { hydrationRepository.delete(id) }

    fun addWeight(displayValue: Double, imperial: Boolean) {
        val kg = com.opentrack.health.ui.common.UiFormat.weightToKg(displayValue, imperial)
        if (kg.isNaN() || kg !in 25.0..350.0) {
            _message.value = "Enter a weight between 25 and 350 kg"
            return
        }
        runReporting { weightRepository.add(kg) }
    }

    fun deleteWeight(id: String) = runReporting { weightRepository.delete(id) }

    fun addSleep(start: Long, end: Long, note: String) {
        val error = when {
            end <= start -> "Wake time must be after bedtime"
            end - start > 24 * 3_600_000L -> "A sleep session cannot exceed 24 hours"
            else -> null
        }
        if (error != null) {
            _message.value = error
            return
        }
        runReporting { sleepRepository.add(start, end, note) }
    }

    fun deleteSleep(id: String) = runReporting { sleepRepository.delete(id) }
}
