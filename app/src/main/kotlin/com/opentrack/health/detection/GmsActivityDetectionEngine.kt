package com.opentrack.health.detection

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.location.ActivityRecognition
import com.google.android.gms.location.ActivityTransition
import com.google.android.gms.location.ActivityTransitionRequest
import com.google.android.gms.location.DetectedActivity
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class GmsActivityDetectionEngine @Inject constructor(
    @ApplicationContext private val context: Context,
) : ActivityDetectionEngine {

    override val engineName: String = "Play Services Activity Recognition"
    private var running = false

    private fun pendingIntent(): PendingIntent = PendingIntent.getBroadcast(
        context,
        REQUEST_CODE,
        Intent(context, AutoActivityReceiver::class.java).setAction(AutoActivityReceiver.ACTION_TRANSITION),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
    )

    override fun isAvailable(): Boolean {
        val status = GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context)
        return status == ConnectionResult.SUCCESS
    }

    override fun ensureRunning(): Boolean {
        if (!isAvailable()) return false
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACTIVITY_RECOGNITION) !=
            PackageManager.PERMISSION_GRANTED
        ) return false
        if (running) return true
        val transitions = mutableListOf<ActivityTransition>()
        listOf(
            DetectedActivity.WALKING,
            DetectedActivity.RUNNING,
            DetectedActivity.ON_BICYCLE,
            DetectedActivity.IN_VEHICLE,
            DetectedActivity.STILL,
        ).forEach { activity ->
            transitions += ActivityTransition.Builder()
                .setActivityType(activity)
                .setActivityTransition(ActivityTransition.ACTIVITY_TRANSITION_ENTER)
                .build()
            transitions += ActivityTransition.Builder()
                .setActivityType(activity)
                .setActivityTransition(ActivityTransition.ACTIVITY_TRANSITION_EXIT)
                .build()
        }
        val request = ActivityTransitionRequest(transitions)
        return runCatching {
            ActivityRecognition.getClient(context)
                .requestActivityTransitionUpdates(request, pendingIntent())
                .addOnSuccessListener { running = true }
                .addOnFailureListener { running = false }
            true
        }.getOrDefault(false)
    }

    override fun stop() {
        if (!isAvailable()) return
        runCatching {
            ActivityRecognition.getClient(context).removeActivityTransitionUpdates(pendingIntent())
        }
        running = false
    }

    private companion object {
        const val REQUEST_CODE = 7301
    }
}
