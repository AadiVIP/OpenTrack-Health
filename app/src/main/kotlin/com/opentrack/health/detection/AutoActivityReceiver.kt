package com.opentrack.health.detection

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.google.android.gms.location.ActivityTransition
import com.google.android.gms.location.ActivityTransitionResult
import com.google.android.gms.location.DetectedActivity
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
        if (intent.action != ACTION_TRANSITION) return
        val result = ActivityTransitionResult.extractResult(intent) ?: return
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            try {
                for (event in result.transitionEvents) {
                    val movement = when (event.activityType) {
                        DetectedActivity.WALKING -> DetectedMovement.WALKING
                        DetectedActivity.RUNNING -> DetectedMovement.RUNNING
                        DetectedActivity.ON_BICYCLE -> DetectedMovement.CYCLING
                        DetectedActivity.IN_VEHICLE -> DetectedMovement.IN_VEHICLE
                        DetectedActivity.STILL -> DetectedMovement.STILL
                        else -> DetectedMovement.UNKNOWN
                    }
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

    companion object {
        const val ACTION_TRANSITION = "com.opentrack.health.action.ACTIVITY_TRANSITION"
    }
}
