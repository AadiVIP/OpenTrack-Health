package com.opentrack.health.domain.engine

import com.google.common.truth.Truth.assertThat
import com.opentrack.health.domain.model.LocationPhase
import org.junit.Test

/**
 * The three states a budget Android 13 Samsung actually reported:
 * 1. approximate-only location, where GPS_PROVIDER silently never delivers,
 * 2. acquiring with a weak but real fix that used to be dropped instead of shown,
 * 3. GPS_PROVIDER silent forever until FUSED_PROVIDER warmed the stack up.
 */
class GpsStateMachineTest {

    private fun inputs(
        fine: Boolean = true,
        coarse: Boolean = true,
        locationEnabled: Boolean = true,
        gpsEnabled: Boolean = true,
        fusedAvailable: Boolean = true,
        gpsSupported: Boolean = true,
        holdsLocationType: Boolean = true,
        gpsAllowed: Boolean = true,
        lastFixWallMs: Long = 0L,
        lastAccuracy: Float? = null,
        bestAccuracy: Float? = null,
        lastSource: LocationSourceKind = LocationSourceKind.NONE,
    ) = GpsInputs(
        fineGranted = fine,
        coarseGranted = coarse,
        locationEnabled = locationEnabled,
        gpsProviderEnabled = gpsEnabled,
        fusedProviderAvailable = fusedAvailable,
        gpsProviderSupported = gpsSupported,
        holdsLocationType = holdsLocationType,
        gpsAllowed = gpsAllowed,
        lastFixWallMs = lastFixWallMs,
        lastFixAccuracyM = lastAccuracy,
        bestAccuracyM = bestAccuracy,
        lastSource = lastSource,
    )

    // --- approximate-only ---------------------------------------------------

    @Test
    fun coarseOnlyReportsPreciseLocationOff() {
        val plan = GpsStateMachine.decide(inputs(fine = false, coarse = true), nowWallMs = 1_000L)
        assertThat(plan.phase).isEqualTo(LocationPhase.PRECISE_LOCATION_OFF)
        // Listening would produce nothing at all: Android will not hand a coarse app GNSS fixes.
        assertThat(plan.attachGps).isFalse()
        assertThat(plan.attachFused).isFalse()
    }

    @Test
    fun preciseLocationOffTakesPriorityOverGpsBeingDisabled() {
        // Both are true on the broken device, and the actionable one is the permission.
        val plan = GpsStateMachine.decide(
            inputs(fine = false, coarse = true, gpsEnabled = false, locationEnabled = false),
            nowWallMs = 1_000L,
        )
        assertThat(plan.phase).isEqualTo(LocationPhase.PRECISE_LOCATION_OFF)
    }

    @Test
    fun noLocationPermissionAtAllIsDisabled() {
        val plan = GpsStateMachine.decide(inputs(fine = false, coarse = false), nowWallMs = 1_000L)
        assertThat(plan.phase).isEqualTo(LocationPhase.DISABLED)
        assertThat(plan.attachGps).isFalse()
    }

    @Test
    fun preciseLocationOffLabelsItself() {
        assertThat(LocationPhase.PRECISE_LOCATION_OFF.label).isEqualTo("Precise location disabled")
        val state = com.opentrack.health.domain.model.LocationState(
            phase = LocationPhase.PRECISE_LOCATION_OFF,
        )
        assertThat(state.displayLabel()).contains("tap to enable")
        assertThat(state.needsPreciseLocation).isTrue()
    }

    // --- acquiring with a weak fix -----------------------------------------

    @Test
    fun weakFixStaysAcquiringButStillReportsAccuracy() {
        val now = 100_000L
        // 42 m is worse than the 35 m lock threshold but is a real indoor fix, not a dead chip.
        val plan = GpsStateMachine.decide(
            inputs(lastFixWallMs = now - 2_000L, lastAccuracy = 42f, lastSource = LocationSourceKind.GPS),
            nowWallMs = now,
        )
        assertThat(plan.phase).isEqualTo(LocationPhase.ACQUIRING)
        assertThat(plan.attachGps).isTrue()

        val state = com.opentrack.health.domain.model.LocationState(
            phase = LocationPhase.ACQUIRING,
            accuracyMeters = 42f,
            satellitesUsed = 4,
            satellitesVisible = 14,
        )
        // The user must be able to see the receiver is alive and merely weak.
        assertThat(state.displayLabel()).isEqualTo("Acquiring (±42m • 4/14 sats)")
    }

    @Test
    fun acquiringWithoutAnyFixSaysNoSatellitesYet() {
        val state = com.opentrack.health.domain.model.LocationState(phase = LocationPhase.ACQUIRING)
        assertThat(state.displayLabel()).isEqualTo("Acquiring (no satellites yet)")
    }

    @Test
    fun acquiringWithSatellitesButNoFixSaysSearching() {
        val state = com.opentrack.health.domain.model.LocationState(
            phase = LocationPhase.ACQUIRING,
            satellitesUsed = 0,
            satellitesVisible = 6,
        )
        assertThat(state.displayLabel()).isEqualTo("Acquiring (searching • 0/6 sats)")
    }

    @Test
    fun tightFreshFixLocks() {
        val now = 200_000L
        val plan = GpsStateMachine.decide(
            inputs(lastFixWallMs = now - 3_000L, lastAccuracy = 8f, lastSource = LocationSourceKind.GPS),
            nowWallMs = now,
        )
        assertThat(plan.phase).isEqualTo(LocationPhase.LOCKED)
    }

    @Test
    fun staleFixIsNotALock() {
        val now = 200_000L
        val plan = GpsStateMachine.decide(
            inputs(
                lastFixWallMs = now - GpsStateMachine.LOCK_MAX_AGE_MS - 1_000L,
                lastAccuracy = 5f,
                lastSource = LocationSourceKind.GPS,
            ),
            nowWallMs = now,
        )
        assertThat(plan.phase).isEqualTo(LocationPhase.ACQUIRING)
    }

    // --- GPS over FUSED -----------------------------------------------------

    @Test
    fun freshGpsFixDoesNotStartTheFusedFallback() {
        val now = 300_000L
        val plan = GpsStateMachine.decide(
            inputs(lastFixWallMs = now - 1_000L, lastAccuracy = 6f, lastSource = LocationSourceKind.GPS),
            nowWallMs = now,
        )
        assertThat(plan.attachGps).isTrue()
        assertThat(plan.attachFused).isFalse()
        assertThat(plan.fusedWarmUp).isFalse()
    }

    @Test
    fun silentGpsStartsTheFusedWarmUp() {
        val now = 400_000L
        val plan = GpsStateMachine.decide(
            inputs(
                lastFixWallMs = now - GpsStateMachine.FUSED_WARM_UP_AFTER_MS - 5_000L,
                lastAccuracy = 30f,
                lastSource = LocationSourceKind.GPS,
            ),
            nowWallMs = now,
        )
        assertThat(plan.attachGps).isTrue()
        assertThat(plan.attachFused).isTrue()
        assertThat(plan.fusedWarmUp).isTrue()
    }

    @Test
    fun neverAnyFixStartsTheFusedWarmUp() {
        val plan = GpsStateMachine.decide(inputs(), nowWallMs = 5_000L)
        assertThat(plan.phase).isEqualTo(LocationPhase.ACQUIRING)
        assertThat(plan.attachFused).isTrue()
        assertThat(plan.fusedWarmUp).isTrue()
    }

    @Test
    fun fusedFixIsSupersededOnceGpsArrives() {
        val now = 500_000L
        val fromFused = GpsStateMachine.decide(
            inputs(lastFixWallMs = now - 1_000L, lastAccuracy = 12f, lastSource = LocationSourceKind.FUSED),
            nowWallMs = now,
        )
        // GPS has not delivered yet, so the fallback stays attached.
        assertThat(fromFused.attachFused).isTrue()

        val fromGps = GpsStateMachine.decide(
            inputs(lastFixWallMs = now - 1_000L, lastAccuracy = 6f, lastSource = LocationSourceKind.GPS),
            nowWallMs = now,
        )
        assertThat(fromGps.attachFused).isFalse()
    }

    @Test
    fun noFusedProviderMeansNoFallback() {
        val plan = GpsStateMachine.decide(
            inputs(fusedAvailable = false, lastFixWallMs = 0L),
            nowWallMs = 10_000L,
        )
        assertThat(plan.attachFused).isFalse()
        assertThat(plan.attachGps).isTrue()
    }

    // --- other disabled reasons --------------------------------------------

    @Test
    fun gpsProviderMissingUsesFusedWhenPossible() {
        val plan = GpsStateMachine.decide(
            inputs(gpsEnabled = false, fusedAvailable = true),
            nowWallMs = 1_000L,
        )
        assertThat(plan.phase).isEqualTo(LocationPhase.ACQUIRING)
        assertThat(plan.attachGps).isFalse()
        assertThat(plan.attachFused).isTrue()
    }

    @Test
    fun gpsProviderMissingWithoutFusedIsDisabled() {
        val plan = GpsStateMachine.decide(
            inputs(gpsEnabled = false, fusedAvailable = false),
            nowWallMs = 1_000L,
        )
        assertThat(plan.phase).isEqualTo(LocationPhase.DISABLED)
    }

    @Test
    fun pedometerOnlySettingIsDisabled() {
        val plan = GpsStateMachine.decide(inputs(gpsAllowed = false), nowWallMs = 1_000L)
        assertThat(plan.phase).isEqualTo(LocationPhase.DISABLED)
        assertThat(plan.attachGps).isFalse()
    }

    @Test
    fun backgroundStartRestrictionIsDisabled() {
        val plan = GpsStateMachine.decide(inputs(holdsLocationType = false), nowWallMs = 1_000L)
        assertThat(plan.phase).isEqualTo(LocationPhase.DISABLED)
        assertThat(plan.attachGps).isFalse()
    }

    @Test
    fun systemLocationSwitchOffIsDisabled() {
        val plan = GpsStateMachine.decide(inputs(locationEnabled = false), nowWallMs = 1_000L)
        assertThat(plan.phase).isEqualTo(LocationPhase.DISABLED)
    }

    // --- relaxed track acceptance ------------------------------------------

    @Test
    fun tightFixIsAlwaysAccepted() {
        assertThat(
            GpsStateMachine.acceptForTrack(
                accuracyM = 10f,
                nowWallMs = 1_000L,
                bestRecentAccuracyM = 10f,
                lastAcceptedWallMs = 0L,
                hasAcceptedAny = true,
            ),
        ).isTrue()
    }

    @Test
    fun looseFixIsAcceptedWhenNothingTightArrivedRecently() {
        val now = 100_000L
        assertThat(
            GpsStateMachine.acceptForTrack(
                accuracyM = 33f,
                nowWallMs = now,
                bestRecentAccuracyM = 40f,
                lastAcceptedWallMs = now - GpsStateMachine.RELAXED_ACCURACY_GAP_MS - 1_000L,
                hasAcceptedAny = true,
            ),
        ).isTrue()
    }

    @Test
    fun looseFixIsRejectedWhileTightFixesAreFlowing() {
        val now = 100_000L
        // 40 m is past the lock threshold; a tight fix arrived a second ago, so no relaxation.
        assertThat(
            GpsStateMachine.acceptForTrack(
                accuracyM = 40f,
                nowWallMs = now,
                bestRecentAccuracyM = 8f,
                lastAcceptedWallMs = now - 1_000L,
                hasAcceptedAny = true,
            ),
        ).isFalse()
    }

    @Test
    fun teleportationGradeFixIsAlwaysRejected() {
        assertThat(
            GpsStateMachine.acceptForTrack(
                accuracyM = GpsStateMachine.MAX_TRACK_ACCURACY_M + 5f,
                nowWallMs = 100_000L,
                bestRecentAccuracyM = 90f,
                lastAcceptedWallMs = 0L,
                hasAcceptedAny = false,
            ),
        ).isFalse()
    }

    @Test
    fun firstFixMustMeetTheRelaxedLockThreshold() {
        // The very first point is what decides whether a track exists at all, so it is allowed
        // up to the 35 m lock threshold — but never the loose ceiling.
        assertThat(
            GpsStateMachine.acceptForTrack(
                accuracyM = 32f,
                nowWallMs = 100_000L,
                bestRecentAccuracyM = null,
                lastAcceptedWallMs = 0L,
                hasAcceptedAny = false,
            ),
        ).isTrue()
        assertThat(
            GpsStateMachine.acceptForTrack(
                accuracyM = 40f,
                nowWallMs = 100_000L,
                bestRecentAccuracyM = null,
                lastAcceptedWallMs = 0L,
                hasAcceptedAny = false,
            ),
        ).isFalse()
    }

    @Test
    fun nonFiniteAccuracyIsRejected() {
        assertThat(
            GpsStateMachine.acceptForTrack(Float.NaN, 1_000L, null, 0L, hasAcceptedAny = true),
        ).isFalse()
        assertThat(
            GpsStateMachine.acceptForTrack(0f, 1_000L, null, 0L, hasAcceptedAny = true),
        ).isFalse()
    }

    @Test
    fun lockThresholdIsRelaxedTo35Metres() {
        assertThat(GpsStateMachine.LOCK_ACCURACY_M).isEqualTo(35f)
        assertThat(GpsStateMachine.TIGHT_ACCURACY_M).isEqualTo(25f)
    }

    @Test
    fun ceilingComesFromSettingsSoAUserCanTightenIt() {
        // A user who set the ceiling to 15 m gets no point looser than 15 m, even after a gap.
        assertThat(
            GpsStateMachine.acceptForTrack(
                accuracyM = 30f,
                nowWallMs = 200_000L,
                bestRecentAccuracyM = 40f,
                lastAcceptedWallMs = 0L,
                hasAcceptedAny = true,
                ceilingAccuracyM = 15f,
            ),
        ).isFalse()
        assertThat(
            GpsStateMachine.acceptForTrack(
                accuracyM = 12f,
                nowWallMs = 200_000L,
                bestRecentAccuracyM = 40f,
                lastAcceptedWallMs = 0L,
                hasAcceptedAny = true,
                ceilingAccuracyM = 15f,
            ),
        ).isTrue()
    }

    @Test
    fun aFixBetweenTightAndCeilingNeedsTheGap() {
        val now = 300_000L
        // 30 m: above the tight 25 m, below the 35 m ceiling. Only acceptable once the tight
        // fixes have dried up, otherwise it would drag the track sideways a second later.
        assertThat(
            GpsStateMachine.acceptForTrack(
                accuracyM = 30f,
                nowWallMs = now,
                bestRecentAccuracyM = 8f,
                lastAcceptedWallMs = now - 2_000L,
                hasAcceptedAny = true,
            ),
        ).isFalse()
        assertThat(
            GpsStateMachine.acceptForTrack(
                accuracyM = 30f,
                nowWallMs = now,
                bestRecentAccuracyM = 45f,
                lastAcceptedWallMs = now - GpsStateMachine.RELAXED_ACCURACY_GAP_MS - 1_000L,
                hasAcceptedAny = true,
            ),
        ).isTrue()
    }
}
