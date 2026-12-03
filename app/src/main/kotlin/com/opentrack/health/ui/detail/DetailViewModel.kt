package com.opentrack.health.ui.detail

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.opentrack.health.data.export.BackupManager
import com.opentrack.health.data.local.entity.WorkoutSessionEntity
import com.opentrack.health.data.local.entity.WorkoutTrackPointEntity
import com.opentrack.health.data.prefs.UserPreferencesRepository
import com.opentrack.health.data.repository.CatalogRepository
import com.opentrack.health.data.repository.WorkoutRepository
import com.opentrack.health.domain.engine.WorkoutAnalyzer
import com.opentrack.health.domain.engine.WorkoutSplit
import com.opentrack.health.domain.model.AppSettings
import com.opentrack.health.domain.model.CatalogWorkout
import com.opentrack.health.domain.model.WorkoutDetail
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class DetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val workoutRepository: WorkoutRepository,
    private val catalogRepository: CatalogRepository,
    private val backupManager: BackupManager,
    prefs: UserPreferencesRepository,
) : ViewModel() {

    private val workoutId: String = savedStateHandle.get<String>("id").orEmpty()

    val settings: StateFlow<AppSettings> = prefs.settings.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        AppSettings(),
    )

    val detail: StateFlow<WorkoutDetail?> = if (workoutId.isBlank()) {
        flowOf(null)
    } else {
        workoutRepository.observeDetail(workoutId)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val points: StateFlow<List<WorkoutTrackPointEntity>> = if (workoutId.isBlank()) {
        flowOf(emptyList())
    } else {
        workoutRepository.observePoints(workoutId)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val splits: StateFlow<List<WorkoutSplit>> = combine(detail, points) { current, route ->
        val session = current?.session
        if (session == null || route.size < 2) {
            emptyList()
        } else {
            WorkoutAnalyzer.trim(
                points = route.map {
                    com.opentrack.health.domain.engine.RoutePointData(
                        timestampMs = it.timestampMs,
                        latitude = it.latitude,
                        longitude = it.longitude,
                        altitudeM = it.smoothedAltitudeM ?: it.altitudeM,
                        accuracyM = it.accuracyM,
                        speedMps = it.speedMps,
                        segmentDistanceM = it.segmentDistanceM,
                        cumulativeDistanceM = it.cumulativeDistanceM,
                        cumulativeSteps = it.cumulativeSteps,
                        activeElapsedMs = it.activeElapsedMs,
                    )
                },
                trimStartMs = session.startTimeMs,
                trimEndMs = session.endTimeMs,
            )?.splits.orEmpty()
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val catalog: StateFlow<List<CatalogWorkout>> = flow { emit(catalogRepository.all()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    fun clearMessage() { _message.value = null }

    fun updateNotes(notes: String) {
        viewModelScope.launch {
            runCatching { workoutRepository.updateNotes(workoutId, notes) }
                .onSuccess { _message.value = "Notes saved" }
                .onFailure { _message.value = it.message ?: "Could not save notes" }
        }
    }

    fun trim(startTimeMs: Long, endTimeMs: Long) {
        viewModelScope.launch {
            val before = detail.value?.session
            workoutRepository.trim(workoutId, startTimeMs, endTimeMs)
                .onSuccess { after ->
                    _message.value = if (before != null && after.startTimeMs == before.startTimeMs &&
                        after.endTimeMs == before.endTimeMs
                    ) {
                        "That window is already the whole workout"
                    } else {
                        "Workout trimmed to the selected window"
                    }
                }
                .onFailure { _message.value = it.message ?: "Trim failed" }
        }
    }

    fun reassign(workout: CatalogWorkout) {
        viewModelScope.launch {
            workoutRepository.reassignType(workoutId, workout)
                .onSuccess { _message.value = "Moved to ${workout.name}" }
                .onFailure { _message.value = it.message ?: "Could not change workout type" }
        }
    }

    fun delete(onDeleted: () -> Unit) {
        viewModelScope.launch {
            runCatching { workoutRepository.delete(workoutId) }
                .onSuccess {
                    _message.value = "Workout deleted"
                    onDeleted()
                }
                .onFailure { _message.value = it.message ?: "Could not delete workout" }
        }
    }

    fun exportGpx(uri: Uri) {
        viewModelScope.launch {
            backupManager.exportGpx(uri, workoutId)
                .onSuccess { _message.value = "GPX saved: $it" }
                .onFailure { _message.value = it.message ?: "Could not export GPX" }
        }
    }

    fun shareGpx(onReady: (Uri) -> Unit) {
        viewModelScope.launch {
            backupManager.shareGpx(workoutId)
                .onSuccess(onReady)
                .onFailure { _message.value = it.message ?: "Could not prepare GPX" }
        }
    }

    fun suggestedFileName(): String {
        val session = detail.value?.session ?: return "opentrack-workout.gpx"
        return com.opentrack.health.data.export.GpxExporter.fileName(session)
    }

    fun session(): WorkoutSessionEntity? = detail.value?.session
}
