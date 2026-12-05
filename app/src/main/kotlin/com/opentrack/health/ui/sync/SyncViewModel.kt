package com.opentrack.health.ui.sync

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.opentrack.health.data.local.dao.SyncLogDao
import com.opentrack.health.data.local.entity.SyncLogEntity
import com.opentrack.health.data.prefs.SyncMeta
import com.opentrack.health.data.prefs.UserPreferencesRepository
import com.opentrack.health.domain.model.AppSettings
import com.opentrack.health.domain.model.HealthSettings
import com.opentrack.health.health.HealthAvailability
import com.opentrack.health.health.HealthConnectRepository
import com.opentrack.health.health.HealthPermissionState
import com.opentrack.health.health.HealthSyncScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SyncViewModel @Inject constructor(
    private val repository: HealthConnectRepository,
    private val prefs: UserPreferencesRepository,
    private val scheduler: HealthSyncScheduler,
    syncLogDao: SyncLogDao,
) : ViewModel() {

    val settings: StateFlow<AppSettings> = prefs.settings.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        AppSettings(),
    )
    val syncMeta: StateFlow<SyncMeta> = prefs.syncMeta.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        SyncMeta(),
    )
    val audit: StateFlow<List<SyncLogEntity>> = syncLogDao.observeRecent(40).stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        emptyList(),
    )

    val availability = MutableStateFlow(HealthAvailability.NOT_SUPPORTED)
    val permissions = MutableStateFlow(HealthPermissionState(false, false, emptySet()))
    val syncing = MutableStateFlow(false)
    val lastResult = MutableStateFlow<String?>(null)

    val requiredPermissions: Set<String> get() = repository.allPermissions

    /** Weight read is the one permission the import needs; surfaced so the UI can say so. */
    val weightReadPermission: String get() = repository.weightReadPermission

    /** The separately-prompted route grant, for the "add routes to existing workouts" card. */
    val routePermission: String get() = repository.routePermission

    /**
     * The separately-prompted floor grant.
     *
     * Optional for the same reason routes are: a user who connected before floor tracking existed
     * keeps a working sync, and only sees a card offering the extra record.
     */
    val floorsPermission: String get() = repository.floorsPermission

    val importingWeights = MutableStateFlow(false)

    fun setWeightImport(enabled: Boolean) {
        viewModelScope.launch {
            prefs.update { it.copy(health = it.health.copy(syncWeightFromHealthConnect = enabled)) }
            // The periodic job also carries the import, so its schedule follows the toggle.
            scheduler.schedulePeriodic(prefs.current())
            if (enabled && repository.weightReadPermission !in permissions.value.grantedPermissions) {
                lastResult.value =
                    "Grant Health Connect permissions to read weight from your scale."
            }
        }
    }

    fun importWeightsNow() {
        if (importingWeights.value) return
        viewModelScope.launch {
            importingWeights.value = true
            try {
                val result = repository.pullExternalWeights(isForeground = true, fullWindow = true)
                lastResult.value = result.message
            } catch (t: Throwable) {
                lastResult.value = t.message ?: "Weight import failed"
            } finally {
                importingWeights.value = false
            }
            refresh()
        }
    }

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            availability.value = repository.availability()
            permissions.value = repository.permissionState(twoWay = settings.value.health.twoWaySync)
        }
    }

    /** Re-reads availability and grants; the OS can change them while we are in the background. */
    fun onScreenResumed() = refresh()

    fun onPermissionsResult(granted: Set<String>) {
        viewModelScope.launch {
            availability.value = repository.availability()
            permissions.value = repository.permissionState(twoWay = settings.value.health.twoWaySync)
            lastResult.value = if (granted.isEmpty()) {
                "No Health Connect permissions were granted."
            } else {
                "${granted.size} Health Connect permissions granted."
            }
        }
    }

    fun setWriteEnabled(enabled: Boolean) {
        viewModelScope.launch {
            prefs.update { it.copy(health = it.health.copy(writeEnabled = enabled)) }
            scheduler.schedulePeriodic(prefs.current())
            refresh()
        }
    }

    fun setTwoWay(enabled: Boolean) {
        viewModelScope.launch {
            prefs.update { it.copy(health = it.health.copy(twoWaySync = enabled)) }
            refresh()
        }
    }

    fun setInterval(hours: Int) {
        viewModelScope.launch {
            prefs.update { it.copy(health = it.health.copy(syncIntervalHours = hours.coerceIn(1, 24))) }
            scheduler.schedulePeriodic(prefs.current())
        }
    }

    fun updateHealth(transform: (HealthSettings) -> HealthSettings) {
        viewModelScope.launch {
            prefs.update { it.copy(health = transform(it.health)) }
        }
    }

    /**
     * Re-pushes every stored workout with its full payload.
     *
     * Workouts recorded before routes, laps, cadence, speed and cleaned elevation existed are
     * already in Health Connect as bare sessions. Their versions are bumped here so the next
     * sync is a real write, then the sync runs immediately rather than waiting for the worker.
     */
    fun resyncAllWorkouts() {
        if (syncing.value) return
        viewModelScope.launch {
            syncing.value = true
            try {
                val queued = runCatching { repository.markAllWorkoutsForResync() }.getOrElse { 0 }
                if (queued == 0) {
                    lastResult.value = "There are no workouts to re-sync yet."
                    return@launch
                }
                val current = prefs.current()
                if (!current.health.writeEnabled) {
                    lastResult.value =
                        "$queued workout(s) queued. Enable \"Write workouts and daily totals\" to push them."
                    return@launch
                }
                val result = repository.sync(
                    trigger = "Re-sync all",
                    twoWay = current.health.twoWaySync,
                    isForeground = true,
                )
                lastResult.value = if (result.success) {
                    "Re-synced $queued workout(s). ${result.message}"
                } else {
                    result.message
                }
            } catch (t: Throwable) {
                lastResult.value = t.message ?: "Re-sync failed"
            } finally {
                syncing.value = false
            }
            refresh()
        }
    }

    fun syncNow() {
        if (syncing.value) return
        viewModelScope.launch {
            syncing.value = true
            try {
                val current = prefs.current()
                if (!current.health.writeEnabled) {
                    // Silently syncing with the master switch off would contradict the UI.
                    lastResult.value = "Sync is off. Enable \"Write workouts and daily totals\" first."
                    return@launch
                }
                val result = repository.sync(
                    trigger = "Manual",
                    twoWay = current.health.twoWaySync,
                    isForeground = true,
                )
                // The push result is the headline, but a weigh-in may have arrived too.
                val weight = runCatching {
                    repository.pullExternalWeights(isForeground = true)
                }.getOrNull()
                lastResult.value = if (weight != null && weight.success && weight.imported > 0) {
                    "${result.message}. ${weight.message}"
                } else {
                    result.message
                }
            } catch (t: Throwable) {
                lastResult.value = t.message ?: "Sync failed"
            } finally {
                // Without the finally, any throw left the button stuck on "Syncing…" forever.
                syncing.value = false
            }
            refresh()
        }
    }
}
