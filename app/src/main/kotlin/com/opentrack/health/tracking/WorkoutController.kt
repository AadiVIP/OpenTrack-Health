package com.opentrack.health.tracking

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.ContextCompat
import com.opentrack.health.domain.model.LiveWorkoutState
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class WorkoutController @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val _state = MutableStateFlow(LiveWorkoutState())
    val state: StateFlow<LiveWorkoutState> = _state.asStateFlow()

    private val _completedSessionId = MutableStateFlow<String?>(null)
    val completedSessionId: StateFlow<String?> = _completedSessionId.asStateFlow()

    internal fun publish(state: LiveWorkoutState) {
        _state.value = state
    }

    internal fun publishCompleted(sessionId: String) {
        _completedSessionId.value = sessionId
    }

    fun clearCompleted() {
        _completedSessionId.value = null
    }

    fun start(
        workoutId: String,
        autoStarted: Boolean = false,
        backdatedStartMs: Long? = null,
        initialSteps: Long = 0L,
        initialDistanceMeters: Double = 0.0,
    ): Boolean {
        if (_state.value.running) return false
        val intent = Intent(context, WorkoutTrackingService::class.java).apply {
            action = WorkoutTrackingService.ACTION_START
            putExtra(WorkoutTrackingService.EXTRA_WORKOUT_ID, workoutId)
            putExtra(WorkoutTrackingService.EXTRA_AUTO_STARTED, autoStarted)
            putExtra(WorkoutTrackingService.EXTRA_BACKDATED_START, backdatedStartMs ?: 0L)
            putExtra(WorkoutTrackingService.EXTRA_INITIAL_STEPS, initialSteps)
            putExtra(WorkoutTrackingService.EXTRA_INITIAL_DISTANCE, initialDistanceMeters)
        }
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ContextCompat.startForegroundService(context, intent)
            } else {
                context.startService(intent)
            }
            true
        }.getOrDefault(false)
    }

    fun pause() = sendAction(WorkoutTrackingService.ACTION_PAUSE)
    fun resume() = sendAction(WorkoutTrackingService.ACTION_RESUME)
    fun stop() = sendAction(WorkoutTrackingService.ACTION_STOP)
    fun refresh() = sendAction(WorkoutTrackingService.ACTION_REFRESH)
    fun togglePause() {
        if (_state.value.paused) resume() else pause()
    }

    private fun sendAction(action: String) {
        runCatching {
            context.startService(Intent(context, WorkoutTrackingService::class.java).setAction(action))
        }
    }
}
