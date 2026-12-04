package com.opentrack.health.health

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Android 13 is the state that broke Health Connect for the user: the provider is a separate
 * Play Store app there, so `getSdkStatus` can legitimately return all three values on the same
 * device across its lifetime. Each one needs a different remedy, so each must stay distinct.
 */
class HealthAvailabilityTest {

    @Test
    fun mapsAllThreeSdkStates() {
        assertThat(HealthAvailabilityMapper.fromSdkStatus(HealthAvailabilityMapper.SDK_AVAILABLE))
            .isEqualTo(HealthAvailability.AVAILABLE)
        assertThat(
            HealthAvailabilityMapper.fromSdkStatus(
                HealthAvailabilityMapper.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED,
            ),
        ).isEqualTo(HealthAvailability.UPDATE_REQUIRED)
        assertThat(HealthAvailabilityMapper.fromSdkStatus(HealthAvailabilityMapper.SDK_UNAVAILABLE))
            .isEqualTo(HealthAvailability.NOT_SUPPORTED)
    }

    @Test
    fun unknownSdkStatusIsNotSupported() {
        assertThat(HealthAvailabilityMapper.fromSdkStatus(0)).isEqualTo(HealthAvailability.NOT_SUPPORTED)
        assertThat(HealthAvailabilityMapper.fromSdkStatus(99)).isEqualTo(HealthAvailability.NOT_SUPPORTED)
        assertThat(HealthAvailabilityMapper.fromSdkStatus(-1)).isEqualTo(HealthAvailability.NOT_SUPPORTED)
    }

    @Test
    fun nullStatusFromSdkThrowIsNotSupported() {
        // getSdkStatus can throw when the provider process dies mid-call; runCatching turns that
        // into null, and null must never read as "available".
        assertThat(HealthAvailabilityMapper.fromSdkStatusOrNotSupported(null))
            .isEqualTo(HealthAvailability.NOT_SUPPORTED)
        assertThat(HealthAvailabilityMapper.fromSdkStatusOrNotSupported(HealthAvailabilityMapper.SDK_AVAILABLE))
            .isEqualTo(HealthAvailability.AVAILABLE)
    }

    @Test
    fun onlyAvailableCanRequestPermissions() {
        assertThat(HealthAvailability.AVAILABLE.canRequestPermissions).isTrue()
        assertThat(HealthAvailability.UPDATE_REQUIRED.canRequestPermissions).isFalse()
        assertThat(HealthAvailability.NOT_SUPPORTED.canRequestPermissions).isFalse()
    }

    @Test
    fun onlyUpdateRequiredPointsAtThePlayStore() {
        assertThat(HealthAvailability.UPDATE_REQUIRED.needsPlayStore).isTrue()
        assertThat(HealthAvailability.AVAILABLE.needsPlayStore).isFalse()
        // Nothing to install on a device whose OS has no Health Connect at all.
        assertThat(HealthAvailability.NOT_SUPPORTED.needsPlayStore).isFalse()
    }

    @Test
    fun updateRequiredOffersAnInstallButton() {
        assertThat(HealthAvailabilityMapper.actionLabel(HealthAvailability.UPDATE_REQUIRED))
            .isEqualTo("Install / Update Health Connect")
        assertThat(HealthAvailabilityMapper.actionLabel(HealthAvailability.AVAILABLE)).isNull()
        assertThat(HealthAvailabilityMapper.actionLabel(HealthAvailability.NOT_SUPPORTED)).isNull()
    }

    @Test
    fun notSupportedSaysTheAppStillWorksOffline() {
        val detail = HealthAvailabilityMapper.detail(HealthAvailability.NOT_SUPPORTED)
        assertThat(detail).contains("isn't supported on this device")
        assertThat(detail).contains("works fully offline")
    }

    @Test
    fun updateRequiredMentionsAndroid13() {
        val detail = HealthAvailabilityMapper.detail(HealthAvailability.UPDATE_REQUIRED)
        assertThat(detail).contains("Android 13")
        assertThat(detail).contains("Play Store")
    }

    @Test
    fun headlinesAreDistinct() {
        val headlines = HealthAvailability.entries.map { HealthAvailabilityMapper.headline(it) }
        assertThat(headlines.toSet()).hasSize(HealthAvailability.entries.size)
    }

    @Test
    fun playStoreUrisTargetTheProviderPackage() {
        assertThat(HealthAvailabilityMapper.playStoreUri())
            .isEqualTo("market://details?id=com.google.android.apps.healthdata")
        assertThat(HealthAvailabilityMapper.playStoreWebUri())
            .isEqualTo("https://play.google.com/store/apps/details?id=com.google.android.apps.healthdata")
    }

    @Test
    fun providerPackagesCoverBothAndroid13AndAosp() {
        assertThat(HealthAvailabilityMapper.PROVIDER_PACKAGE)
            .isEqualTo("com.google.android.apps.healthdata")
        assertThat(HealthAvailabilityMapper.AOSP_PROVIDER_PACKAGE)
            .isEqualTo("com.android.healthconnect")
    }
}
