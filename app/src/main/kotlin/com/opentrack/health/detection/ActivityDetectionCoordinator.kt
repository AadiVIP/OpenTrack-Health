package com.opentrack.health.detection

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.opentrack.health.MainActivity
import com.opentrack.health.data.prefs.UserPreferencesRepository
import com.opentrack.health.domain.model.SensorOverride
import com.opentrack.health.steps.PassiveStepTracker
import com.opentrack.health.tracking.WorkoutController
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToLong

@Singleton
class ActivityDetectionCoordinator @Inject constructor(
    @ApplicationContext private val context: Context,
    private val prefs: UserPreferencesRepository,
    private val gmsEngine: GmsActivityDetectionEngine,
    private val aospEngine: AospActivityDetectionEngine,
    private val eventBus: DetectionEventBus,
    private val candidateStore: DetectionCandidateStore,
    private val stepTracker: PassiveStepTracker,
    private val controller: WorkoutController,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var collecting = false
    private var activeEngine: ActivityDetectionEngine? = null
    private var lastEventAtMs = 0L

    fun ensureRunning() {
        scope.launch {
            val settings = runCatching { prefs.current() }.getOrNull() ?: return@launch
            val permission = ContextCompat.checkSelfPermission(context, Manifest.permission.ACTIVITY_RECOGNITION) ==
                PackageManager.PERMISSION_GRANTED
            if (!settings.sensors.autoDetectionEnabled || !permission ||
                settings.sensors.sensorOverride == SensorOverride.PREFER_PEDOMETER
            ) {
                activeEngine?.stop()
                activeEngine = null
                cancelAutoStart()
                return@launch
            }
            startCollecting()
            val preferred = if (settings.sensors.usePlayServicesDetection) gmsEngine else aospEngine
            val chosen = when {
                preferred.isAvailable() && preferred.ensureRunning() -> preferred
                aospEngine.isAvailable() && aospEngine.ensureRunning() -> aospEngine
                else -> null
            }
            if (activeEngine !== chosen) {
                activeEngine?.stop()
                activeEngine = chosen
            }
            scheduleRearm()
        }
    }

    private fun startCollecting() {
        if (collecting) return
        collecting = true
        scope.launch {
            eventBus.events.collect { onEvent(it) }
        }
    }

    private suspend fun onEvent(event: RawActivityEvent) {
        if (controller.state.value.running) return
        val now = System.currentTimeMillis()
        if (now - lastEventAtMs < 3_000L && event.movement != DetectedMovement.STILL) return
        lastEventAtMs = now
        val existing = candidateStore.get()
        if (!event.entering) {
            if (event.movement == DetectedMovement.STILL || event.movement == DetectedMovement.IN_VEHICLE ||
                existing?.movement == event.movement
            ) {
                candidateStore.clear()
                cancelAutoStart()
            }
            return
        }
        when (event.movement) {
            DetectedMovement.IN_VEHICLE, DetectedMovement.STILL -> {
                candidateStore.clear()
                cancelAutoStart()
            }
            DetectedMovement.WALKING, DetectedMovement.RUNNING, DetectedMovement.CYCLING -> {
                if (existing != null && now - existing.startedAtMs < 30 * 60_000L) {
                    // Keep the original movement start so backdating is honest.
                    candidateStore.put(existing.copy(lastSeenAtMs = now, movement = event.movement))
                    scheduleAutoStart(existing.copy(lastSeenAtMs = now, movement = event.movement), now)
                    return
                }
                val settings = runCatching { prefs.current() }.getOrNull() ?: return
                val currentSteps = stepTracker.trackerState.value.cumulativeAtBoot ?: 0L
                val measured = event.measuredSteps.coerceAtLeast(0L)
                val candidate = DetectionCandidate(
                    movement = event.movement,
                    startedAtMs = if (event.alreadySustained) event.atMs else now,
                    lastSeenAtMs = now,
                    stepsAtStart = (currentSteps - measured).coerceAtLeast(0L),
                    alreadySustained = event.alreadySustained,
                )
                candidateStore.put(candidate)
                scheduleAutoStart(candidate, now)
            }
            DetectedMovement.UNKNOWN -> Unit
        }
    }

    private fun scheduleAutoStart(candidate: DetectionCandidate, now: Long) {
        scope.launch {
            val settings = runCatching { prefs.current() }.getOrNull() ?: return@launch
            val thresholdMs = settings.sensors.minimumSustainedMinutes.coerceIn(1, 10) * 60_000L
            val elapsed = (now - candidate.startedAtMs).coerceAtLeast(0L)
            val delayMs = if (candidate.alreadySustained) 0L else (thresholdMs - elapsed).coerceAtLeast(0L)
            val wm = WorkManager.getInstance(context)
            if (delayMs >= 15_000L) {
                // Expedited work may not be delayed, so the wait is served by a plain timer whose
                // only job is to enqueue the expedited start below. That keeps the allowlist
                // exemption on the request that actually calls startForegroundService.
                wm.enqueueUniqueWork(
                    WORK_AUTO_START_TIMER,
                    ExistingWorkPolicy.REPLACE,
                    OneTimeWorkRequestBuilder<AutoStartTimerWorker>()
                        .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                        .build(),
                )
                return@launch
            }
            enqueueExpeditedAutoStart(wm)
        }
    }

    /**
     * Starting a foreground service from the background is forbidden on Android 12+ unless the
     * app holds a temporary allowlist exemption. Expedited work is the only exemption
     * WorkManager can grant, and without it the auto-start dies with
     * ForegroundServiceStartNotAllowedException and the user silently loses the workout.
     */
    private fun enqueueExpeditedAutoStart(wm: WorkManager) {
        val request = OneTimeWorkRequestBuilder<AutoStartWorker>()
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        wm.enqueueUniqueWork(WORK_AUTO_START, ExistingWorkPolicy.REPLACE, request)
    }

    internal fun enqueueExpeditedAutoStart() {
        enqueueExpeditedAutoStart(WorkManager.getInstance(context))
    }

    private fun cancelAutoStart() {
        val wm = WorkManager.getInstance(context)
        wm.cancelUniqueWork(WORK_AUTO_START)
        wm.cancelUniqueWork(WORK_AUTO_START_TIMER)
    }

    private fun scheduleRearm() {
        val request = PeriodicWorkRequestBuilder<DetectionRearmWorker>(15, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK_REARM,
            ExistingPeriodicWorkPolicy.UPDATE,
            request,
        )
    }

    suspend fun notifyDetectionFallback(candidate: DetectionCandidate) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_DETECTION,
                context.getString(com.opentrack.health.R.string.notification_channel_detection),
                NotificationManager.IMPORTANCE_HIGH,
            ),
        )
        val startIntent = Intent(context, NotificationActionReceiver::class.java).apply {
            action = NotificationActionReceiver.ACTION_START_DETECTED
            putExtra(NotificationActionReceiver.EXTRA_MOVEMENT, candidate.movement.name)
            putExtra(NotificationActionReceiver.EXTRA_START_AT, candidate.startedAtMs)
        }
        val pending = PendingIntent.getBroadcast(
            context,
            990,
            startIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val open = PendingIntent.getActivity(
            context,
            991,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_DETECTION)
            .setSmallIcon(com.opentrack.health.R.drawable.ic_quick_workout)
            .setContentTitle("Workout detected")
            .setContentText("Tap to start tracking your ${candidate.movement.name.lowercase()} workout.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(open)
            .addAction(0, "Start workout", pending)
            .build()
        manager.notify(DETECTION_NOTIFICATION_ID, notification)
    }

    companion object {
        const val WORK_AUTO_START = "opentrack_auto_start"
        const val WORK_AUTO_START_TIMER = "opentrack_auto_start_timer"
        const val WORK_REARM = "opentrack_detection_rearm"
        const val CHANNEL_DETECTION = "workout_detection"
        const val DETECTION_NOTIFICATION_ID = 4202
    }
}

@HiltWorker
class AutoStartTimerWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val coordinator: ActivityDetectionCoordinator,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        // The sustained-activity window has now elapsed. Hand off to the expedited worker, which
        // runs inside the allowlist exemption needed to start the foreground service.
        coordinator.enqueueExpeditedAutoStart()
        return Result.success()
    }
}

@HiltWorker
class AutoStartWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val coordinator: ActivityDetectionCoordinator,
    private val candidateStore: DetectionCandidateStore,
    private val prefs: UserPreferencesRepository,
    private val stepTracker: PassiveStepTracker,
    private val controller: WorkoutController,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val candidate = candidateStore.get()
        candidateStore.clear()
        if (candidate == null) return Result.success()
        val settings = runCatching { prefs.current() }.getOrNull() ?: return Result.success()
        if (!settings.sensors.autoDetectionEnabled) return Result.success()
        if (System.currentTimeMillis() - candidate.startedAtMs > 30 * 60_000L) return Result.success()
        if (controller.state.value.running) return Result.success()

        val workoutId = when (candidate.movement) {
            DetectedMovement.RUNNING -> "running"
            DetectedMovement.CYCLING -> "cycling"
            else -> "walking"
        }
        val currentSteps = stepTracker.trackerState.value.cumulativeAtBoot ?: 0L
        val bufferedSteps = (currentSteps - candidate.stepsAtStart).coerceIn(0L, 5_000L)
        val stride = when (candidate.movement) {
            DetectedMovement.RUNNING -> settings.stride.runningMeters
            else -> settings.stride.walkingMeters
        }
        val bufferedDistance = if (candidate.movement == DetectedMovement.CYCLING) 0.0 else bufferedSteps * stride
        val maxBackdate = System.currentTimeMillis() - 12 * 60_000L
        val backdatedStart = candidate.startedAtMs.coerceAtLeast(maxBackdate)
        val started = controller.start(
            workoutId = workoutId,
            autoStarted = true,
            backdatedStartMs = backdatedStart,
            initialSteps = bufferedSteps,
            initialDistanceMeters = bufferedDistance,
        )
        if (!started) {
            coordinator.notifyDetectionFallback(candidate)
        }
        return Result.success()
    }
}

@HiltWorker
class DetectionRearmWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val coordinator: ActivityDetectionCoordinator,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        coordinator.ensureRunning()
        return Result.success()
    }
}
