package com.opentrack.health.domain.engine

import com.opentrack.health.domain.model.LocationPhase

/**
 * Which location source a fresh fix came from.
 *
 * GPS_PROVIDER is raw AOSP satellite positioning and is preferred whenever it is alive. FUSED is
 * the platform's own (non-GMS) fusion provider: on budget Samsung hardware the GNSS chipset
 * sometimes never reports through GPS_PROVIDER until something else has warmed the location
 * stack, so FUSED acts as the warm-up that makes GPS start delivering.
 */
enum class LocationSourceKind { NONE, GPS, FUSED, PEDOMETER }

/** Snapshot the state machine reasons about. Every field is something the service really knows. */
data class GpsInputs(
    /** Fine location is held. False means only approximate was granted, or nothing at all. */
    val fineGranted: Boolean,
    /** Coarse location is held. True with [fineGranted] false is the "precise off" trap. */
    val coarseGranted: Boolean,
    /** The system location switch is on. */
    val locationEnabled: Boolean,
    val gpsProviderEnabled: Boolean,
    val fusedProviderAvailable: Boolean,
    /** The device really has a GPS chip; a Wi-Fi-only tablet does not. */
    val gpsProviderSupported: Boolean = true,
    /** Android 14 background-start rule: no while-in-use location yet. */
    val holdsLocationType: Boolean = true,
    /** Settings asked for pedometer-only tracking. */
    val gpsAllowed: Boolean = true,
    val lastFixWallMs: Long,
    val lastFixAccuracyM: Float?,
    val bestAccuracyM: Float?,
    val lastSource: LocationSourceKind = LocationSourceKind.NONE,
)

/** What the service should do about providers this tick. */
data class GpsPlan(
    val phase: LocationPhase,
    val attachGps: Boolean,
    val attachFused: Boolean,
    /** True when GPS has been silent long enough that FUSED is worth starting as a warm-up. */
    val fusedWarmUp: Boolean,
)

/**
 * Decides the visible location phase and which providers to listen to.
 *
 * Pure, so the transitions a budget Android 13 phone goes through (coarse-only grant, a silent
 * GPS provider, a late FUSED warm-up) are unit-testable on the JVM instead of only on hardware.
 */
object GpsStateMachine {

    /** Older than this and we are no longer "locked", just "still waiting". */
    const val LOCK_MAX_AGE_MS = 12_000L

    /** A fix this fresh from GPS means the fallback has nothing to add. */
    const val FUSED_YIELD_AGE_MS = 5_000L

    /** GPS silence beyond this triggers the FUSED warm-up. */
    const val FUSED_WARM_UP_AFTER_MS = 20_000L

    /** Accepted initial lock. Relaxed from 25 m for weak GNSS hardware. */
    const val LOCK_ACCURACY_M = 35f

    fun decide(inputs: GpsInputs, nowWallMs: Long): GpsPlan {
        // Approximate-only is its own phase, not "disabled": the user can fix it in one tap and
        // the reason GPS_PROVIDER stays silent forever is otherwise completely invisible.
        if (!inputs.fineGranted && inputs.coarseGranted) {
            return GpsPlan(LocationPhase.PRECISE_LOCATION_OFF, attachGps = false, attachFused = false, fusedWarmUp = false)
        }
        if (!inputs.gpsAllowed) {
            return GpsPlan(LocationPhase.DISABLED, attachGps = false, attachFused = false, fusedWarmUp = false)
        }
        if (!inputs.fineGranted) {
            return GpsPlan(LocationPhase.DISABLED, attachGps = false, attachFused = false, fusedWarmUp = false)
        }
        if (!inputs.locationEnabled) {
            return GpsPlan(LocationPhase.DISABLED, attachGps = false, attachFused = false, fusedWarmUp = false)
        }
        if (!inputs.holdsLocationType) {
            return GpsPlan(LocationPhase.DISABLED, attachGps = false, attachFused = false, fusedWarmUp = false)
        }
        if (!inputs.gpsProviderSupported || !inputs.gpsProviderEnabled) {
            // Location is on but this device has no usable GPS provider. If the platform can fuse
            // a position for us, keep trying rather than declaring defeat.
            return if (inputs.fusedProviderAvailable) {
                GpsPlan(LocationPhase.ACQUIRING, attachGps = false, attachFused = true, fusedWarmUp = true)
            } else {
                GpsPlan(LocationPhase.DISABLED, attachGps = false, attachFused = false, fusedWarmUp = false)
            }
        }

        val gpsFresh = inputs.lastSource == LocationSourceKind.GPS &&
            inputs.lastFixWallMs > 0L &&
            nowWallMs - inputs.lastFixWallMs <= FUSED_YIELD_AGE_MS
        val silentFor = if (inputs.lastFixWallMs == 0L) Long.MAX_VALUE else nowWallMs - inputs.lastFixWallMs
        val gpsSilent = inputs.lastFixWallMs == 0L || silentFor > FUSED_WARM_UP_AFTER_MS

        // GPS is always worth listening to; FUSED only joins once GPS has been quiet, or when the
        // last fix came from FUSED and GPS has not taken over yet. While GPS is fresh, FUSED is
        // dropped so the two providers cannot ping-pong the track between them.
        val attachFused = inputs.fusedProviderAvailable && !gpsFresh
        val fusedWarmUp = attachFused && gpsSilent

        val accuracy = inputs.bestAccuracyM ?: inputs.lastFixAccuracyM
        val phase = when {
            inputs.lastFixWallMs == 0L -> LocationPhase.ACQUIRING
            silentFor <= LOCK_MAX_AGE_MS && accuracy != null && accuracy <= LOCK_ACCURACY_M ->
                LocationPhase.LOCKED
            // A stale or loose fix means we are still hunting; saying "locked" would be a lie.
            else -> LocationPhase.ACQUIRING
        }
        return GpsPlan(phase, attachGps = true, attachFused = attachFused, fusedWarmUp = fusedWarmUp)
    }

    /**
     * Whether a raw fix is good enough to record.
     *
     * The initial lock is allowed at [LOCK_ACCURACY_M]. After that a looser fix is still recorded
     * if nothing tighter has arrived recently, so a walk under tree cover keeps a track instead of
     * silently dropping every point — but a fix worse than the ceiling is always refused.
     */
    fun acceptForTrack(
        accuracyM: Float,
        nowWallMs: Long,
        bestRecentAccuracyM: Float?,
        lastAcceptedWallMs: Long,
        hasAcceptedAny: Boolean,
        tightAccuracyM: Float = TIGHT_ACCURACY_M,
        ceilingAccuracyM: Float = LOCK_ACCURACY_M,
    ): Boolean {
        if (!accuracyM.isFinite() || accuracyM <= 0f) return false
        val ceiling = ceilingAccuracyM.coerceIn(1f, MAX_TRACK_ACCURACY_M)
        val tight = tightAccuracyM.coerceIn(1f, ceiling)
        if (accuracyM > ceiling) return false
        if (accuracyM <= tight) return true
        // The very first point decides whether the workout has a track at all, so it is allowed
        // the full relaxed ceiling rather than the tight one.
        if (!hasAcceptedAny) return accuracyM <= ceiling
        val gap = nowWallMs - lastAcceptedWallMs
        // Only relax once the tight fixes have actually dried up, otherwise a single bad fix in a
        // good run would be recorded ahead of a better one arriving a second later.
        val stale = gap > RELAXED_ACCURACY_GAP_MS
        val noBetterFix = bestRecentAccuracyM == null || bestRecentAccuracyM > tight
        return stale && noBetterFix
    }

    /** Normal acceptance threshold. Below this, a fix is recorded without hesitation. */
    const val TIGHT_ACCURACY_M = 25f

    /** Absolute ceiling; beyond this a "fix" is a cell-tower guess and must never become a point. */
    const val MAX_TRACK_ACCURACY_M = 60f

    /** How long without an acceptable fix before the relaxed threshold kicks in. */
    const val RELAXED_ACCURACY_GAP_MS = 30_000L
}
