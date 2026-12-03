package com.opentrack.health.ui.live

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.opentrack.health.data.prefs.UserPreferencesRepository
import com.opentrack.health.domain.model.AppSettings
import com.opentrack.health.tracking.WorkoutController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
class LiveWorkoutViewModel @Inject constructor(
    private val controller: WorkoutController,
    prefs: UserPreferencesRepository,
) : ViewModel() {

    val state: StateFlow<com.opentrack.health.domain.model.LiveWorkoutState> = controller.state
    val completedSessionId = controller.completedSessionId
    val settings: StateFlow<AppSettings> = prefs.settings.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        AppSettings(),
    )

    fun pause() = controller.pause()
    fun resume() = controller.resume()
    fun stop() = controller.stop()
    fun clearCompleted() = controller.clearCompleted()
}
