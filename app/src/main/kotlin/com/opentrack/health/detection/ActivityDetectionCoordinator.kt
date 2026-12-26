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
import androidx.work.workDataOf
import com.opentrack.health.MainActivity
import com.opentrack.health.data.prefs.UserPreferencesRepository
import com.opentrack.health.domain.detection.AutoDetectionPolicy
import com.opentrack.health.domain.detection.CandidateAction
import com.opentrack.health.domain.detection.CandidateKinematics
import com.opentrack.health.domain.detection.DetectedMovement
import com.opentrack.health.domain.detection.WeightedActivity
import com.opentrack.health.domain.model.DetectionMode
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
    private val vehicleEvidence: VehicleEvidenceTracker,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var collecting = false
    private var activeEngine: ActivityDetectionEngine? = null

    fun ensureRunning() {
        scope.launch {
            val settings = runCatching { prefs.current() }.getOrNull() ?: return@launch
            val permission = ContextCompat.checkSelfPermission(context, Manifest.permission.ACTIVITY_RECOGNITION) ==
                PackageManager.PERMISSION_GRANTED
            val disabled = !settings.sensors.autoDetectionEnabled || !permission ||
                settings.sensors.sensorOverride == SensorOverride.PREFER_PEDOMETER
            val candidate = candidateStore.get()
            if (candidate != null && (disabled ||
                    !AutoDetectionPolicy.isActivityEnabled(candidate.movement, settings.sensors))
            ) {
                candidateStore.clear()
                cancelAutoStart()
                cancelDetectionNotification()
            }
            if (disabled) {
                activeEngine?.stop()
                activeEngine = null
                cancelAutoStart()
                cancelDetectionNotification()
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
        val now = System.currentTimeMillis()

        // Vehicle evidence is recorded and acted on even while a workout is running: the
        // tracking service reads the tracker for its first-five-minutes auto-abort guard.
        if (event.batch.isNotEmpty()) {
            vehicleEvidence.record(AutoDetectionPolicy.inVehicleConfidence(event.batch), now)
        } else if (event.movement == DetectedMovement.IN_VEHICLE) {
            // An IN_VEHICLE enter transition is a full-confidence report; its exit clears it.
            vehicleEvidence.record(if (event.entering) 100 else 0, now)
        }
        val vehicleReport = when {
            event.batch.isNotEmpty() -> AutoDetectionPolicy.hasVehicleReport(event.batch)
            event.entering -> event.movement == DetectedMovement.IN_VEHICLE
            else -> false
        }
        if (vehicleReport) {
            val cooldownUntil = maxOf(
                candidateStore.getCooldownUntilMs(),
                AutoDetectionPolicy.startVehicleCooldown(now),
            )
            candidateStore.setCooldownUntilMs(cooldownUntil)
            candidateStore.clear()
            cancelAutoStart()
            cancelDetectionNotification()
            return
        }
        if (controller.state.value.running) return

        // Transitions carry no confidence and are wrapped into a single-entry batch. A bicycle
        // transition is not a candidate frame on its own: ON_BICYCLE needs its confidence and
        // the IN_VEHICLE comparison from a real Play Services confidence batch.
        val batch = when {
            event.batch.isNotEmpty() -> event.batch
            event.entering && event.movement != DetectedMovement.CYCLING ->
                listOf(WeightedActivity(event.movement, 100))
            else -> emptyList()
        }
        if (batch.isEmpty()) {
            if (!event.entering) {
                // A movement leaving clears the candidate it opened.
                if (event.movement == DetectedMovement.STILL ||
                    event.movement == DetectedMovement.IN_VEHICLE
                ) {
                    return
                }
                val existing = candidateStore.get()
                if (existing?.movement == event.movement) {
                    candidateStore.clear()
                    cancelAutoStart()
                    cancelDetectionNotification()
                }
            }
            return
        }

        val existing = candidateStore.get()
        val movement = AutoDetectionPolicy.candidateFromBatch(batch)
        if (movement == null) {
            if (existing != null) {
                candidateStore.clear()
                cancelAutoStart()
                cancelDetectionNotification()
            }
            return
        }
        val settings = runCatching { prefs.current() }.getOrNull() ?: return
        val cooldownUntil = candidateStore.getCooldownUntilMs()
        val rejected = AutoDetectionPolicy.gateRejection(movement, settings.sensors, cooldownUntil, now) != null ||
            AutoDetectionPolicy.kinematicsRejection(
                movement,
                CandidateKinematics(stepCadenceSpm = event.stepCadenceSpm),
            ) != null
        if (rejected) {
            if (existing != null) {
                candidateStore.clear()
                cancelAutoStart()
                cancelDetectionNotification()
            }
            return
        }

        if (existing != null && existing.movement == movement && now - existing.startedAtMs < 30 * 60_000L) {
            // Debounce bursts of identical evidence without ever delaying a veto or a clear.
            if (now - existing.lastSeenAtMs < 3_000L) return
            // Keep the original movement start so backdating is honest.
            val refreshed = existing.copy(lastSeenAtMs = now)
            candidateStore.put(refreshed)
            // A prompt already on screen stays put while the same movement continues; only a
            // mode change back to Auto-start should schedule a start from it.
            if (settings.sensors.detectionMode == DetectionMode.SUGGEST && refreshed.suggestedAtMs > 0L) {
                return
            }
            scheduleAutoStart(refreshed, now)
            return
        }
        if (existing != null) {
            // Movement changed (or the old candidate went stale): retire its timer and prompt.
            cancelAutoStart()
            cancelDetectionNotification()
        }
        val currentSteps = stepTracker.trackerState.value.cumulativeAtBoot ?: 0L
        val measured = event.measuredSteps.coerceAtLeast(0L)
        val candidate = DetectionCandidate(
            movement = movement,
            startedAtMs = if (event.alreadySustained) event.atMs else now,
            lastSeenAtMs = now,
            stepsAtStart = (currentSteps - measured).coerceAtLeast(0L),
            alreadySustained = event.alreadySustained,
        )
        candidateStore.put(candidate)
        scheduleAutoStart(candidate, now)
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
    private fun enqueueExpeditedAutoStart(wm: WorkManager, confirmed: Boolean = false) {
        val request = OneTimeWorkRequestBuilder<AutoStartWorker>()
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .apply {
                if (confirmed) setInputData(workDataOf(KEY_CONFIRMED to true))
            }
            .build()
        wm.enqueueUniqueWork(WORK_AUTO_START, ExistingWorkPolicy.REPLACE, request)
    }

    internal fun enqueueExpeditedAutoStart(confirmed: Boolean = false) {
        enqueueExpeditedAutoStart(WorkManager.getInstance(context), confirmed)
    }

    /**
     * Clears the pending candidate and its notification. Used by "Not a workout" and by the
     * dismiss action on a suggest-mode prompt.
     */
    suspend fun dismissDetection() {
        candidateStore.clear()
        cancelAutoStart()
        cancelDetectionNotification()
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

    private fun ensureDetectionChannel(): NotificationManager {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_DETECTION,
                context.getString(com.opentrack.health.R.string.notification_channel_detection),
                NotificationManager.IMPORTANCE_HIGH,
            ),
        )
        return manager
    }

    private fun openAppPendingIntent(): PendingIntent = PendingIntent.getActivity(
        context,
        991,
        Intent(context, MainActivity::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /**
     * Suggest mode: asks the user to confirm instead of silently recording. The Start action is
     * an explicit confirmation, while "Not a workout" dismisses the candidate.
     */
    suspend fun notifyDetectionSuggestion(candidate: DetectionCandidate) {
        val manager = ensureDetectionChannel()
        val startIntent = Intent(context, NotificationActionReceiver::class.java).apply {
            action = NotificationActionReceiver.ACTION_START_DETECTED
            putExtra(NotificationActionReceiver.EXTRA_MOVEMENT, candidate.movement.name)
            putExtra(NotificationActionReceiver.EXTRA_START_AT, candidate.startedAtMs)
        }
        val startPending = PendingIntent.getBroadcast(
            context,
            990,
            startIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val dismissIntent = Intent(context, NotificationActionReceiver::class.java).apply {
            action = NotificationActionReceiver.ACTION_NOT_A_WORKOUT
            putExtra(NotificationActionReceiver.EXTRA_MOVEMENT, candidate.movement.name)
        }
        val dismissPending = PendingIntent.getBroadcast(
            context,
            992,
            dismissIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_DETECTION)
            .setSmallIcon(com.opentrack.health.R.drawable.ic_quick_workout)
            .setContentTitle(AutoDetectionPolicy.suggestionText(candidate.movement))
            .setContentText("Tap Start to record your workout.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppPendingIntent())
            .addAction(0, "Start", startPending)
            .addAction(0, "Not a workout", dismissPending)
            .build()
        manager.notify(DETECTION_NOTIFICATION_ID, notification)
    }

    /**
     * Fallback prompt used when an automatic start could not begin recording at all (for example
     * the foreground-service start was refused).
     */
    suspend fun notifyDetectionFallback(candidate: DetectionCandidate) {
        val manager = ensureDetectionChannel()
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
        val notification = NotificationCompat.Builder(context, CHANNEL_DETECTION)
            .setSmallIcon(com.opentrack.health.R.drawable.ic_quick_workout)
            .setContentTitle("Workout detected")
            .setContentText("Tap to start tracking your ${candidate.movement.name.lowercase()} workout.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openAppPendingIntent())
            .addAction(0, "Start workout", pending)
            .build()
        manager.notify(DETECTION_NOTIFICATION_ID, notification)
    }

    fun cancelDetectionNotification() {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.cancel(DETECTION_NOTIFICATION_ID)
    }

    companion object {
        const val WORK_AUTO_START = "opentrack_auto_start"
        const val WORK_AUTO_START_TIMER = "opentrack_auto_start_timer"
        const val WORK_REARM = "opentrack_detection_rearm"
        const val CHANNEL_DETECTION = "workout_detection"
        const val DETECTION_NOTIFICATION_ID = 4202
        const val KEY_CONFIRMED = "confirmed"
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
        val confirmed = inputData.getBoolean(ActivityDetectionCoordinator.KEY_CONFIRMED, false)
        val candidate = candidateStore.get() ?: return Result.success()
        val now = System.currentTimeMillis()
        val settings = runCatching { prefs.current() }.getOrNull()
        if (settings == null) {
            candidateStore.clear()
            coordinator.cancelDetectionNotification()
            return Result.success()
        }
        if (!confirmed) {
            if (!settings.sensors.autoDetectionEnabled) {
                candidateStore.clear()
                coordinator.cancelDetectionNotification()
                return Result.success()
            }
            val rejected = AutoDetectionPolicy.gateRejection(
                candidate.movement,
                settings.sensors,
                candidateStore.getCooldownUntilMs(),
                now,
            ) != null
            if (rejected) {
                candidateStore.clear()
                coordinator.cancelDetectionNotification()
                return Result.success()
            }
        }
        if (now - candidate.startedAtMs > 30 * 60_000L) {
            candidateStore.clear()
            coordinator.cancelDetectionNotification()
            return Result.success()
        }
        if (controller.state.value.running) {
            candidateStore.clear()
            coordinator.cancelDetectionNotification()
            return Result.success()
        }

        if (AutoDetectionPolicy.promptAction(settings.sensors.detectionMode, confirmed) == CandidateAction.SUGGEST) {
            // Keep the candidate so the prompt can be cleared when the activity stops, a
            // vehicle report arrives, or the user disables that activity.
            val prompted = candidate.copy(lastSeenAtMs = now, suggestedAtMs = now)
            candidateStore.put(prompted)
            coordinator.notifyDetectionSuggestion(prompted)
            return Result.success()
        }
        candidateStore.clear()
        coordinator.cancelDetectionNotification()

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
        val maxBackdate = now - 12 * 60_000L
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
