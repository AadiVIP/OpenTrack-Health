package com.opentrack.health.ui.live

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.opentrack.health.data.prefs.UserPreferencesRepository
import com.opentrack.health.domain.model.AppSettings
import com.opentrack.health.domain.model.LiveWorkoutState
import com.opentrack.health.domain.model.LocationState
import com.opentrack.health.domain.model.ReliabilityTier
import com.opentrack.health.tracking.WorkoutController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

/**
 * What the app bar needs. Changes when the workout starts, stops or pauses — a handful of times
 * per session, not once per second.
 */
@Immutable
data class LiveHeader(
    val workoutName: String = "",
    val reliabilityTier: ReliabilityTier = ReliabilityTier.LOW,
    val autoStarted: Boolean = false,
    val running: Boolean = false,
    val paused: Boolean = false,
    val autoPaused: Boolean = false,
)

/** The big numbers. Changes on every tick, so it is collected only by the metric card. */
@Immutable
data class LiveMetrics(
    val activeDurationMs: Long = 0L,
    val distanceMeters: Double = 0.0,
    val steps: Long = 0L,
    val cadenceSpm: Double = 0.0,
    val speedMps: Double = 0.0,
    val paceSecPerKm: Double = 0.0,
    val activeCalories: Double = 0.0,
    val totalCalories: Double = 0.0,
    val elevationGainM: Double = 0.0,
    val gpsPoints: Int = 0,
    val distanceSourceLabel: String = "waiting",
    val stepsEstimated: Boolean = false,
)

/**
 * Splits one 1 Hz state flow into narrow ones.
 *
 * The service publishes a whole [LiveWorkoutState] every second. Collecting that at the screen
 * root recomposed the Scaffold, the app bar and the entire LazyColumn once per second — the
 * 10 Hz-lag complaint was really this, plus osmdroid. Each consumer now subscribes to the slice
 * it draws, and `distinctUntilChanged` keeps a slice from emitting when its own values are
 * unchanged.
 */
@HiltViewModel
class LiveWorkoutViewModel @Inject constructor(
    private val controller: WorkoutController,
    prefs: UserPreferencesRepository,
) : ViewModel() {

    val state: StateFlow<LiveWorkoutState> = controller.state

    val header: StateFlow<LiveHeader> = controller.state
        .map {
            LiveHeader(
                workoutName = it.workoutName,
                reliabilityTier = it.reliabilityTier,
                autoStarted = it.autoStarted,
                running = it.running,
                paused = it.paused,
                autoPaused = it.autoPaused,
            )
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LiveHeader())

    val metrics: StateFlow<LiveMetrics> = controller.state
        .map {
            LiveMetrics(
                activeDurationMs = it.activeDurationMs,
                distanceMeters = it.distanceMeters,
                steps = it.steps,
                cadenceSpm = it.cadenceSpm,
                speedMps = it.speedMps,
                paceSecPerKm = it.paceSecPerKm,
                activeCalories = it.activeCalories,
                totalCalories = it.totalCalories,
                elevationGainM = it.elevationGainM,
                gpsPoints = it.gpsPoints,
                distanceSourceLabel = it.distanceSource.displayName(),
                stepsEstimated = it.stepsEstimated,
            )
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LiveMetrics())

    val location: StateFlow<LocationState> = controller.state
        .map { it.location }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LocationState())

    val sensorMessage: StateFlow<String?> = controller.state
        .map { it.sensorMessage }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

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
