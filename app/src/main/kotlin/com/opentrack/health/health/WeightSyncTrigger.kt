package com.opentrack.health.health

import android.util.Log
import com.opentrack.health.data.prefs.UserPreferencesRepository
import com.opentrack.health.domain.model.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Pulls external weigh-ins when the app becomes visible.
 *
 * Health Connect has no change notification here, so foreground resume is the cheapest reliable
 * moment to notice a scale that synced overnight. It is throttled: a user flipping between
 * screens must not produce a read on every resume.
 */
@Singleton
class WeightSyncTrigger @Inject constructor(
    private val repository: HealthConnectRepository,
    private val prefs: UserPreferencesRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var inFlight = false

    fun onAppForeground() {
        if (inFlight) return
        inFlight = true
        scope.launch {
            try {
                val settings = prefs.current()
                if (!shouldPull(settings)) return@launch
                val last = prefs.lastWeightPullAt()
                if (System.currentTimeMillis() - last < THROTTLE_MS) return@launch
                repository.pullExternalWeights(isForeground = true)
            } catch (t: Throwable) {
                // A failed pull must never surface on the dashboard; the Sync screen reports it.
                Log.w(TAG, "Foreground weigh-in pull failed: ${t.message}")
            } finally {
                inFlight = false
            }
        }
    }

    private fun shouldPull(settings: AppSettings): Boolean =
        settings.onboardingComplete && settings.health.syncWeightFromHealthConnect

    private companion object {
        const val TAG = "WeightSyncTrigger"
        const val THROTTLE_MS = 15L * 60_000L
    }
}
