package com.opentrack.health.detection

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.google.android.gms.location.ActivityRecognitionResult
import com.google.android.gms.location.ActivityTransition
import com.google.android.gms.location.ActivityTransitionResult
import com.google.android.gms.location.DetectedActivity
import com.opentrack.health.domain.detection.DetectedMovement
import com.opentrack.health.domain.detection.WeightedActivity
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class AutoActivityReceiver : BroadcastReceiver() {

    @Inject lateinit var eventBus: DetectionEventBus

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_TRANSITION -> handleTransitions(intent)
            ACTION_ACTIVITY -> handleActivityUpdate(intent)
        }
    }

    /** Enter/exit transition broadcasts (no confidence attached). */
    private fun handleTransitions(intent: Intent) {
        val result = ActivityTransitionResult.extractResult(intent) ?: return
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            try {
                for (event in result.transitionEvents) {
                    val movement = movementOf(event.activityType)
                    if (movement == DetectedMovement.UNKNOWN) continue
                    eventBus.emit(
                        RawActivityEvent(
                            movement = movement,
                            entering = event.transitionType == ActivityTransition.ACTIVITY_TRANSITION_ENTER,
                            atMs = System.currentTimeMillis(),
                        ),
                    )
                }
            } finally {
                pending.finish()
            }
        }
    }

    /**
     * Confidence batches from `requestActivityUpdates`. The whole batch is forwarded so the
     * policy can see `IN_VEHICLE` alongside `ON_BICYCLE` instead of trusting one label.
     */
    private fun handleActivityUpdate(intent: Intent) {
        val result = ActivityRecognitionResult.extractResult(intent) ?: return
        val known = result.probableActivities.mapNotNull { activity ->
            val movement = movementOf(activity.type)
            if (movement == DetectedMovement.UNKNOWN) {
                null
            } else {
                WeightedActivity(movement = movement, confidence = activity.confidence)
            }
        }
        if (known.isEmpty()) return
        val top = known.maxByOrNull { it.confidence } ?: return
        val atMs = System.currentTimeMillis()
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            try {
                eventBus.emit(
                    RawActivityEvent(
                        movement = top.movement,
                        entering = true,
                        atMs = atMs,
                        batch = known,
                    ),
                )
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_TRANSITION = "com.opentrack.health.action.ACTIVITY_TRANSITION"
        const val ACTION_ACTIVITY = "com.opentrack.health.action.ACTIVITY_UPDATE"

        fun movementOf(activityType: Int): DetectedMovement = when (activityType) {
            DetectedActivity.WALKING -> DetectedMovement.WALKING
            DetectedActivity.RUNNING -> DetectedMovement.RUNNING
            DetectedActivity.ON_BICYCLE -> DetectedMovement.CYCLING
            DetectedActivity.IN_VEHICLE -> DetectedMovement.IN_VEHICLE
            DetectedActivity.STILL -> DetectedMovement.STILL
            else -> DetectedMovement.UNKNOWN
        }
    }
}
