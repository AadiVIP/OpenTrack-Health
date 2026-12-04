package com.opentrack.health.ui.common

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.opentrack.health.health.HealthAvailabilityMapper

/**
 * Launching Health Connect from an app is remarkably easy to get wrong on Android 13.
 *
 * The provider is a separate Play Store app there, so any of these can be missing: the package
 * (not installed), the permission activity (old version), or the Play Store itself (an AOSP or
 * de-Googled build). Every call returns whether something actually launched so the caller can
 * show a snackbar instead of a tap that silently does nothing — which is exactly the symptom
 * that was reported.
 */
object HealthConnectLauncher {

    /** Play Store app, falling back to the web listing, then to nothing. */
    fun openPlayStore(context: Context): Boolean {
        val market = Intent(Intent.ACTION_VIEW, Uri.parse(HealthAvailabilityMapper.playStoreUri()))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (tryStart(context, market)) return true
        val web = Intent(Intent.ACTION_VIEW, Uri.parse(HealthAvailabilityMapper.playStoreWebUri()))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return tryStart(context, web)
    }

    /** Health Connect's own settings screen, where a user revokes or reviews access. */
    fun openSettings(context: Context): Boolean {
        val intent = Intent("android.health.connect.action.HEALTH_HOME_SETTINGS")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return tryStart(context, intent)
    }

    /**
     * The OS permission screen, used when the permission contract itself refuses to launch.
     * Newer versions expose this; on a device where it is absent the caller falls back to the
     * Play Store rather than failing silently.
     */
    fun openPermissionSettings(context: Context): Boolean {
        val intent = Intent("android.health.connect.action.HEALTH_HOME_SETTINGS")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return tryStart(context, intent)
    }

    /** App location settings, used by the PRECISE_LOCATION_OFF recovery action. */
    fun openAppLocationSettings(context: Context): Boolean {
        val intent = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return tryStart(context, intent)
    }

    private fun tryStart(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent)
        true
    } catch (e: ActivityNotFoundException) {
        // No handler. The caller shows the fallback message.
        false
    } catch (e: SecurityException) {
        // Some OEM builds export the activity but guard it; same handling as absent.
        false
    }
}
