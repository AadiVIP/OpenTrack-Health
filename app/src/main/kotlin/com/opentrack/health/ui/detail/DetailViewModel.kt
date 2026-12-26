package com.opentrack.health.ui.detail

import android.net.Uri
import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.opentrack.health.data.export.BackupManager
import com.opentrack.health.data.local.entity.WorkoutSessionEntity
import com.opentrack.health.data.local.entity.WorkoutTrackPointEntity
import com.opentrack.health.data.prefs.UserPreferencesRepository
import com.opentrack.health.data.repository.CatalogRepository
import com.opentrack.health.data.repository.WorkoutRepository
import com.opentrack.health.domain.engine.ElevationSource
import com.opentrack.health.domain.engine.MapRenderPlan
import com.opentrack.health.domain.engine.RouteGeometry
import com.opentrack.health.domain.engine.RoutePointData
import com.opentrack.health.domain.engine.WorkoutAnalyzer
import com.opentrack.health.domain.engine.WorkoutSplit
import com.opentrack.health.domain.model.AppSettings
import com.opentrack.health.domain.model.CatalogWorkout
import com.opentrack.health.domain.model.RoutePointSummary
import com.opentrack.health.domain.model.UnitSystem
import com.opentrack.health.domain.model.WorkoutDetail
import com.opentrack.health.data.maps.OsmTileFetcher
import com.opentrack.health.data.maps.OsmTileStore
import com.opentrack.health.domain.engine.OfflineTileCacher
import com.opentrack.health.domain.engine.RouteBounds
import com.opentrack.health.health.HealthConnectRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * Everything the detail screen draws, computed off the main thread.
 *
 * The screen previously mapped, re-timed and re-split a 2 000-point track during composition.
 * On a 33-minute walk that meant a freeze mid-crossfade and, on a 3 GB phone, a kill. All of it
 * now happens on [Dispatchers.Default] behind immutable flows.
 */
data class DetailAnalysis(
    val splits: List<WorkoutSplit> = emptyList(),
    val mapPlan: MapRenderPlan = MapRenderPlan.EMPTY,
    val elevationProfile: List<Float> = emptyList(),
    /** Pace window per colour band, for the map legend. */
    val paceLegend: List<RouteGeometry.PaceLegendEntry> = emptyList(),
    val totalPoints: Int = 0,
    /** Sensor behind the elevation numbers, so the UI can label a barometric profile as such. */
    val elevationSource: ElevationSource = ElevationSource.GPS,
    val ready: Boolean = false,
)

/**
 * Progress of an offline tile cache run, rendered on the map card's pill button.
 *
 * `total` is 0 until the tile list has been computed, which is why the label waits for it before
 * showing a fraction — "Caching 0/0…" would look like a hang.
 */
data class OfflineCacheState(
    val running: Boolean = false,
    val done: Int = 0,
    val total: Int = 0,
    val finished: Boolean = false,
    val cancelled: Boolean = false,
    val failed: Boolean = false,
) {
    val label: String
        get() = when {
            running && total > 0 -> "Caching $done/$total…"
            running -> "Caching…"
            failed -> "Retry cache"
            finished || cancelled -> "Cached"
            else -> "Cache offline"
        }
}

/** What the trim sliders would produce, computed without touching the database. */
data class TrimPreview(
    val startMs: Long,
    val endMs: Long,
    val distanceM: Double,
    val durationMs: Long,
    val elevationGainM: Double,
    /** Null while the window is too short or contains too few points to be a valid trim. */
    val valid: Boolean,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class DetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    @ApplicationContext private val context: Context,
    private val workoutRepository: WorkoutRepository,
    private val catalogRepository: CatalogRepository,
    private val backupManager: BackupManager,
    private val healthConnectRepository: HealthConnectRepository,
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

    /**
     * The single computed state the screen reads.
     *
     * combine + flowOn means the mapping, the split calculation, the polyline grouping and the
     * elevation decimation all run on a background dispatcher; the UI only ever sees the finished
     * immutable result.
     */
    val analysis: StateFlow<DetailAnalysis> = combine(detail, points, settings) { current, route, prefs ->
        val session = current?.session
        if (session == null || route.size < 2) {
            DetailAnalysis(totalPoints = route.size, ready = true)
        } else {
            analyse(
                session = session,
                route = route,
                // Splits follow the unit system: a mile split for an imperial user, a kilometre
                // split otherwise. Computing kilometre splits and relabelling them was wrong.
                splitMeters = if (prefs.profile.unitSystem == UnitSystem.IMPERIAL) 1609.344 else 1_000.0,
            )
        }
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DetailAnalysis())

    /**
     * The mapped track, kept in a flow so the preview recomputes when the track loads rather than
     * waiting for the user to nudge a slider.
     */
    private val routeData = MutableStateFlow<List<RoutePointData>>(emptyList())
    private val trimWindow = MutableStateFlow<Pair<Long, Long>?>(null)
    private val trimSource = MutableStateFlow(ElevationSource.GPS)

    /**
     * Preview statistics for the current trim sliders.
     *
     * Recalculated off the main thread whenever the window moves; the slider itself only writes a
     * pair of longs, so dragging stays smooth even on a 3 000-point track. The elevation source
     * comes from the session, so the preview cannot promise a climb the real trim would not make.
     */
    val trimPreview: StateFlow<TrimPreview?> = combine(trimWindow, routeData, trimSource) { window, route, source ->
        val (start, end) = window ?: return@combine null
        if (route.size < 2) return@combine null
        val summary = WorkoutAnalyzer.trim(route, start, end, elevationSource = source)
        TrimPreview(
            startMs = start,
            endMs = end,
            distanceM = summary?.distanceM ?: 0.0,
            durationMs = summary?.activeDurationMs ?: 0L,
            elevationGainM = summary?.elevationGainM ?: 0.0,
            valid = summary != null,
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun updateTrimPreview(startMs: Long, endMs: Long) {
        trimWindow.value = startMs to endMs
    }

    val splits: StateFlow<List<WorkoutSplit>> = analysis
        .map { it.splits }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val catalog: StateFlow<List<CatalogWorkout>> = flow { emit(catalogRepository.all()) }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private fun analyse(
        session: WorkoutSessionEntity,
        route: List<WorkoutTrackPointEntity>,
        splitMeters: Double,
    ): DetailAnalysis {
        // Both representations are built in one pass. Mapping the track twice was measurable on
        // a 3 000-point walk, and the map/geometry summary needs only a subset of the fields.
        val source = ElevationSource.fromStorage(session.elevationSource)
        val mapped = ArrayList<RoutePointData>(route.size)
        val summaries = ArrayList<RoutePointSummary>(route.size)
        route.forEach {
            val altitude = it.smoothedAltitudeM ?: it.altitudeM
            mapped.add(
                RoutePointData(
                    timestampMs = it.timestampMs,
                    latitude = it.latitude,
                    longitude = it.longitude,
                    altitudeM = altitude,
                    accuracyM = it.accuracyM,
                    verticalAccuracyM = it.verticalAccuracyM,
                    speedMps = it.speedMps,
                    segmentDistanceM = it.segmentDistanceM,
                    cumulativeDistanceM = it.cumulativeDistanceM,
                    cumulativeSteps = it.cumulativeSteps,
                    activeElapsedMs = it.activeElapsedMs,
                ),
            )
            summaries.add(
                RoutePointSummary(
                    timestampMs = it.timestampMs,
                    latitude = it.latitude,
                    longitude = it.longitude,
                    altitudeM = altitude,
                    speedMps = it.speedMps,
                    cumulativeDistanceM = it.cumulativeDistanceM,
                    accuracyM = it.accuracyM,
                    verticalAccuracyM = it.verticalAccuracyM,
                ),
            )
        }
        this.routeData.value = mapped
        this.trimSource.value = source
        val summary = WorkoutAnalyzer.trim(
            points = mapped,
            trimStartMs = session.startTimeMs,
            trimEndMs = session.endTimeMs,
            splitMeters = splitMeters,
            elevationSource = source,
        )
        return DetailAnalysis(
            splits = summary?.splits.orEmpty(),
            mapPlan = RouteGeometry.planFor(summaries),
            elevationProfile = RouteGeometry.elevationProfile(summaries, source = source),
            paceLegend = RouteGeometry.paceBands(summaries),
            totalPoints = route.size,
            elevationSource = source,
            ready = true,
        )
    }

    /**
     * Offline-cache progress for the map card's pill button.
     *
     * This is what replaced osmdroid's `CacheManager.downloadAreaAsync`, whose Holo
     * `ProgressDialog` crashed the screen the instant it opened. All of it is plain Compose
     * state now, so the button reads "Caching 14/62…" without any dialog at all.
     */
    private val _cacheState = MutableStateFlow(OfflineCacheState())
    val cacheState: StateFlow<OfflineCacheState> = _cacheState

    private var cacheJob: Job? = null

    /**
     * Downloads and stores the tiles covering [bounds], reporting progress on [cacheState].
     *
     * Runs on [Dispatchers.IO] inside [viewModelScope], so leaving the screen cancels it. The
     * whole body is defensive: a missing network, a throttled tile server, a full disk or a
     * locked tile database all end up as a snackbar message, never as a crash.
     */
    fun cacheOffline(bounds: RouteBounds) {
        if (_cacheState.value.running) return
        cacheJob?.cancel()
        cacheJob = viewModelScope.launch {
            _cacheState.value = OfflineCacheState(running = true, done = 0, total = 0)
            val store = OsmTileStore()
            try {
                val cacher = OfflineTileCacher(store = store, fetcher = OsmTileFetcher())
                val result = withContext(Dispatchers.IO) {
                    cacher.cache(bounds) { done, total ->
                        _cacheState.value = OfflineCacheState(running = true, done = done, total = total)
                    }
                }
                _cacheState.value = OfflineCacheState(
                    running = false,
                    done = result.total,
                    total = result.total,
                    finished = true,
                )
                _message.value = when {
                    result.total == 0 -> "Nothing to cache for this route"
                    result.cancelled -> "Caching stopped — ${result.added} tiles saved"
                    result.added == 0 && result.failed == 0 ->
                        "All ${result.total} tiles were already cached"
                    result.failed > 0 && result.added == 0 ->
                        "Could not cache tiles — check your connection"
                    result.failed > 0 ->
                        "Cached ${result.added} tiles, ${result.failed} failed"
                    result.alreadyCached > 0 ->
                        "Cached ${result.added} new tiles (${result.alreadyCached} already saved)"
                    else -> "Cached ${result.added} tiles for offline use"
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                _cacheState.value = _cacheState.value.copy(running = false, cancelled = true)
                throw cancelled
            } catch (e: Exception) {
                // Last line of defence: anything the per-tile guards missed still cannot crash.
                _cacheState.value = OfflineCacheState(running = false, failed = true)
                _message.value = "Offline caching failed: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                runCatching { store.close() }
            }
        }
    }

    /** Stops an in-flight cache run; the tiles already written stay cached. */
    fun cancelCaching() {
        cacheJob?.cancel()
        cacheJob = null
    }

    override fun onCleared() {
        cacheJob?.cancel()
        super.onCleared()
    }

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
                    // Local deletion already succeeded; Health Connect cleanup is best effort and
                    // must never block or fail removing the workout from this device.
                    runCatching { healthConnectRepository.deleteWorkoutRecords(workoutId) }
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
