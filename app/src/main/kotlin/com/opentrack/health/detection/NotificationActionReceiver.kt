package com.opentrack.health.detection

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.opentrack.health.steps.PassiveStepTracker
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Handles the "Start workout" / "Dismiss" actions on a detection notification.
 *
 * The action must not call `startForegroundService` directly: a broadcast receiver has no
 * foreground visibility, so Android 12+ rejects the start with
 * ForegroundServiceStartNotAllowedException. Instead the candidate is persisted and handed to
 * expedited work, which runs inside the temporary allowlist exemption that makes the start
 * legal.
 */
@AndroidEntryPoint
class NotificationActionReceiver : BroadcastReceiver() {

    @Inject lateinit var candidateStore: DetectionCandidateStore
    @Inject lateinit var coordinator: ActivityDetectionCoordinator
    @Inject lateinit var stepTracker: PassiveStepTracker

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_START_DETECTED -> {
                val movement = runCatching {
                    DetectedMovement.valueOf(intent.getStringExtra(EXTRA_MOVEMENT) ?: "WALKING")
                }.getOrDefault(DetectedMovement.WALKING)
                val startAt = intent.getLongExtra(EXTRA_START_AT, System.currentTimeMillis())
                val pending = goAsync()
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    try {
                        val now = System.currentTimeMillis()
                        val currentSteps = stepTracker.trackerState.value.cumulativeAtBoot ?: 0L
                        candidateStore.put(
                            DetectionCandidate(
                                movement = movement,
                                startedAtMs = startAt.coerceAtMost(now),
                                lastSeenAtMs = now,
                                stepsAtStart = currentSteps,
                                alreadySustained = true,
                            ),
                        )
                        coordinator.enqueueExpeditedAutoStart()
                    } finally {
                        pending.finish()
                    }
                }
            }
            ACTION_DISMISS_DETECTION -> {
                val pending = goAsync()
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    try {
                        candidateStore.clear()
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }

    companion object {
        const val ACTION_START_DETECTED = "com.opentrack.health.action.START_DETECTED"
        const val ACTION_DISMISS_DETECTION = "com.opentrack.health.action.DISMISS_DETECTION"
        const val EXTRA_MOVEMENT = "movement"
        const val EXTRA_START_AT = "start_at"
    }
}
