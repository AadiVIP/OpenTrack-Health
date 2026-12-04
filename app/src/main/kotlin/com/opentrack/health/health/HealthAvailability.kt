package com.opentrack.health.health

/**
 * What the Health Connect integration can actually do right now.
 *
 * Android 13 is the awkward one: Health Connect ships as a separate app from the Play Store, so
 * it is very often missing or too old on a Samsung device that has never used it. On Android 14+
 * it is part of the platform and `getSdkStatus` reports AVAILABLE. The three states below are
 * kept distinct because the remedy for each is different (install, update, or nothing at all).
 */
enum class HealthAvailability {
    /** Provider present and new enough to talk to. */
    AVAILABLE,

    /** Provider package exists but is older than the client library needs. */
    UPDATE_REQUIRED,

    /** No provider at all: either the OS is too old, or the app was never installed. */
    NOT_SUPPORTED,
    ;

    val canRequestPermissions: Boolean get() = this == AVAILABLE

    /**
     * Whether the user can fix this themselves by visiting the Play Store. Only meaningful for
     * UPDATE_REQUIRED: on NOT_SUPPORTED the OS simply has no Health Connect.
     */
    val needsPlayStore: Boolean get() = this == UPDATE_REQUIRED
}

/**
 * Maps the raw `HealthConnectClient.getSdkStatus` integers onto [HealthAvailability].
 *
 * Pure so the mapping can be asserted without the SDK present, and so the one place that
 * interprets the constants is also the one place that documents them.
 */
object HealthAvailabilityMapper {

    // Mirrored from HealthConnectClient so this file needs no Android or SDK dependency.
    const val SDK_UNAVAILABLE = 1
    const val SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED = 2
    const val SDK_AVAILABLE = 3

    fun fromSdkStatus(status: Int): HealthAvailability = when (status) {
        SDK_AVAILABLE -> HealthAvailability.AVAILABLE
        SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> HealthAvailability.UPDATE_REQUIRED
        else -> HealthAvailability.NOT_SUPPORTED
    }

    /** Any throw from the SDK IPC (provider dying mid-call) must not read as "supported". */
    fun fromSdkStatusOrNotSupported(status: Int?): HealthAvailability =
        if (status == null) HealthAvailability.NOT_SUPPORTED else fromSdkStatus(status)

    fun headline(availability: HealthAvailability): String = when (availability) {
        HealthAvailability.AVAILABLE -> "Health Connect available"
        HealthAvailability.UPDATE_REQUIRED -> "Install / Update Health Connect"
        HealthAvailability.NOT_SUPPORTED -> "Health Connect isn't supported on this device"
    }

    fun detail(availability: HealthAvailability): String = when (availability) {
        HealthAvailability.AVAILABLE -> "Sync workouts, steps, calories, routes, sleep and weight."
        HealthAvailability.UPDATE_REQUIRED ->
            "Health Connect app is not installed or needs an update on Android 13. " +
                "Install it from the Play Store, then come back here."
        HealthAvailability.NOT_SUPPORTED ->
            "Health Connect isn't supported on this device — OpenTrack works fully offline without it."
    }

    /** Label for the action button, or null when there is nothing to press. */
    fun actionLabel(availability: HealthAvailability): String? = when (availability) {
        HealthAvailability.AVAILABLE -> null
        HealthAvailability.UPDATE_REQUIRED -> "Install / Update Health Connect"
        HealthAvailability.NOT_SUPPORTED -> null
    }

    /** Health Connect ships under this package before Android 14 folds it into the platform. */
    const val PROVIDER_PACKAGE = "com.google.android.apps.healthdata"

    /** AOSP/internal provider package, also matched by the manifest <queries> block. */
    const val AOSP_PROVIDER_PACKAGE = "com.android.healthconnect"

    fun playStoreUri(): String = "market://details?id=$PROVIDER_PACKAGE"

    fun playStoreWebUri(): String = "https://play.google.com/store/apps/details?id=$PROVIDER_PACKAGE"
}
