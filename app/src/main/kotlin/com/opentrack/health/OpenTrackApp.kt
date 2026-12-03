package com.opentrack.health

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import androidx.work.WorkManager
import com.opentrack.health.data.prefs.UserPreferencesRepository
import com.opentrack.health.data.repository.WorkoutRepository
import com.opentrack.health.detection.ActivityDetectionCoordinator
import com.opentrack.health.health.HealthSyncScheduler
import com.opentrack.health.steps.PassiveStepTracker
import com.opentrack.health.widget.WidgetRefreshWorker
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.osmdroid.config.Configuration as OsmConfiguration
import javax.inject.Inject

@HiltAndroidApp
class OpenTrackApp : Application(), Configuration.Provider {

    @Inject lateinit var workerFactory: HiltWorkerFactory
    @Inject lateinit var prefs: UserPreferencesRepository
    @Inject lateinit var passiveStepTracker: PassiveStepTracker
    @Inject lateinit var healthSyncScheduler: HealthSyncScheduler
    @Inject lateinit var activityDetectionCoordinator: ActivityDetectionCoordinator
    @Inject lateinit var workoutRepository: WorkoutRepository

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .setMinimumLoggingLevel(android.util.Log.INFO)
            .build()

    override fun onCreate() {
        super.onCreate()
        // The manifest removes WorkManager's App Startup initializer, so this is the only
        // initialization path. It runs after Hilt has injected workerFactory.
        WorkManager.initialize(this, workManagerConfiguration)
        createNotificationChannels()
        OsmConfiguration.getInstance().apply {
            userAgentValue = packageName
            osmdroidBasePath = cacheDir
            osmdroidTileCache = java.io.File(cacheDir, "osmdroid-tiles")
        }
        appScope.launch {
            runCatching { workoutRepository.cleanupOrphanPoints() }
            passiveStepTracker.start()
            healthSyncScheduler.scheduleDailyRollup()
            activityDetectionCoordinator.ensureRunning()
            WidgetRefreshWorker.schedule(this@OpenTrackApp)
        }
        appScope.launch {
            prefs.settings.collectLatest { settings ->
                healthSyncScheduler.schedulePeriodic(settings)
                activityDetectionCoordinator.ensureRunning()
            }
        }
    }

    private fun createNotificationChannels() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannels(
            listOf(
                NotificationChannel("workout_detection", getString(R.string.notification_channel_detection), NotificationManager.IMPORTANCE_HIGH),
                NotificationChannel("active_workout", getString(R.string.notification_channel_workout), NotificationManager.IMPORTANCE_LOW),
                NotificationChannel("health_sync", getString(R.string.notification_channel_sync), NotificationManager.IMPORTANCE_DEFAULT),
                NotificationChannel("general", getString(R.string.notification_channel_general), NotificationManager.IMPORTANCE_DEFAULT),
            ),
        )
    }
}
