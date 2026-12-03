package com.opentrack.health.steps

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.opentrack.health.detection.ActivityDetectionCoordinator
import com.opentrack.health.health.HealthSyncScheduler
import com.opentrack.health.data.prefs.UserPreferencesRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class BootReceiver : BroadcastReceiver() {

    @Inject lateinit var passiveStepTracker: PassiveStepTracker
    @Inject lateinit var healthSyncScheduler: HealthSyncScheduler
    @Inject lateinit var prefs: UserPreferencesRepository
    @Inject lateinit var activityDetectionCoordinator: ActivityDetectionCoordinator

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED &&
            action != Intent.ACTION_LOCKED_BOOT_COMPLETED
        ) {
            return
        }
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                passiveStepTracker.start()
                healthSyncScheduler.scheduleDailyRollup()
                val settings = prefs.current()
                healthSyncScheduler.schedulePeriodic(settings)
                activityDetectionCoordinator.ensureRunning()
            } finally {
                pending.finish()
            }
        }
    }
}
