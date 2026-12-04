package com.opentrack.health.ui.common

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Location permission state, including the background grant that Android splits off.
 *
 * Android 11+ will not show "Allow all the time" in the runtime dialog at all. It has to be
 * granted from the app's Location settings page, and only once foreground location is already
 * held. Rather than guess what the OS did, every check here reads the real grant.
 */
object LocationPermissions {

    enum class BackgroundState {
        /** Android 9 and below: the foreground grant covers background use. */
        IMPLIED,
        GRANTED,
        /** Fine location is held but background is not, so the OS can show the option. */
        NOT_GRANTED,
        /** Fine location is not held, so background cannot even be requested yet. */
        BLOCKED_BY_FOREGROUND,
    }

    fun hasFineLocation(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    fun hasBackgroundLocation(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return hasFineLocation(context)
        return ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
    }

    fun backgroundState(context: Context): BackgroundState {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return BackgroundState.IMPLIED
        if (hasBackgroundLocation(context)) return BackgroundState.GRANTED
        if (!hasFineLocation(context)) return BackgroundState.BLOCKED_BY_FOREGROUND
        return BackgroundState.NOT_GRANTED
    }

    /**
     * Whether requesting background location now would actually reach the user. Below Android
     * 11 the permission can ride along in the normal dialog; from 11 on it must be a separate
     * settings trip.
     */
    fun canRequestBackgroundDirectly(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            Build.VERSION.SDK_INT < Build.VERSION_CODES.R
}
