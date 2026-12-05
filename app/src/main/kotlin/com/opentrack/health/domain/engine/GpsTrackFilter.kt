package com.opentrack.health.domain.engine

import com.opentrack.health.domain.model.ActivityKind
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

object GeoMath {
    private const val EARTH_RADIUS_M = 6_371_008.8

    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLon / 2) * sin(dLon / 2)
        return 2 * EARTH_RADIUS_M * atan2(sqrt(a), sqrt(1 - a))
    }

    fun bearingDegrees(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Float {
        val phi1 = Math.toRadians(lat1)
        val phi2 = Math.toRadians(lat2)
        val dLon = Math.toRadians(lon2 - lon1)
        val y = sin(dLon) * cos(phi2)
        val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLon)
        return ((Math.toDegrees(atan2(y, x)) + 360) % 360).toFloat()
    }

    fun isValidCoordinate(latitude: Double, longitude: Double): Boolean =
        latitude in -90.0..90.0 && longitude in -180.0..180.0 && !(abs(latitude) < 0.0001 && abs(longitude) < 0.0001)
}

data class GpsSample(
    val timestampMs: Long,
    val latitude: Double,
    val longitude: Double,
    val altitudeM: Double? = null,
    val speedMps: Double? = null,
    val accuracyM: Float,
    val bearingDegrees: Float = 0f,
    val satellitesUsed: Int = 0,
    val satellitesVisible: Int = 0,
    val stepsInLastFiveSeconds: Int? = null,
    /** Reported vertical accuracy in metres, or null when the platform does not supply one. */
    val verticalAccuracyM: Double? = null,
)

data class FilteredGpsPoint(
    val timestampMs: Long,
    val latitude: Double,
    val longitude: Double,
    val altitudeM: Double?,
    val smoothedAltitudeM: Double?,
    val speedMps: Double,
    val accuracyM: Float,
    val bearingDegrees: Float,
    val satellitesUsed: Int,
    val satellitesVisible: Int,
    val segmentDistanceM: Double,
    val cumulativeDistanceM: Double,
)

enum class GpsRejectReason {
    INACCURATE,
    STALE,
    OUT_OF_ORDER,
    TELEPORT_SPIKE,
    DUPLICATE,
    INVALID_COORDINATE,
    ZERO_VELOCITY_LOCK,
}

data class GpsFilterDecision(
    val accepted: Boolean,
    val rejectReason: GpsRejectReason? = null,
    val point: FilteredGpsPoint? = null,
    val zeroVelocityLocked: Boolean = false,
)

data class GpsFilterConfig(
    val activity: ActivityKind = ActivityKind.WALK,
    val maxAccuracyM: Double = 25.0,
    val maxStaleMs: Long = 15_000L,
    val maxSpeedMps: Double? = null,
    val zeroVelocityEnabled: Boolean = true,
    val zeroVelocityArmAfterMs: Long = 5_000L,
    val stillnessSpeedThresholdMps: Double = 0.4,
)

/**
 * Stateful GPS sanity filter. Rejects bad accuracy, stale/out-of-order fixes, impossible
 * jumps, and freezes coordinate drift while the pedometer proves the person is standing still.
 * Pure Kotlin so all of the edge cases are unit-testable without Android.
 */
class GpsTrackFilter(config: GpsFilterConfig = GpsFilterConfig()) {
    var config: GpsFilterConfig = config
        set(value) {
            field = value
        }

    private var lastAccepted: GpsSample? = null
    private var smoothedAltitude: Double? = null
    private var smoothedSpeed: Double = 0.0
    private var stillSinceMs: Long? = null
    private var zeroVelocityLocked = false

    var totalDistanceM: Double = 0.0
        private set
    var acceptedPointCount: Int = 0
        private set

    fun reset() {
        lastAccepted = null
        smoothedAltitude = null
        smoothedSpeed = 0.0
        stillSinceMs = null
        zeroVelocityLocked = false
        totalDistanceM = 0.0
        acceptedPointCount = 0
    }

    fun process(sample: GpsSample, nowMs: Long = System.currentTimeMillis()): GpsFilterDecision {
        if (!GeoMath.isValidCoordinate(sample.latitude, sample.longitude)) {
            return GpsFilterDecision(false, GpsRejectReason.INVALID_COORDINATE, zeroVelocityLocked = zeroVelocityLocked)
        }
        if (sample.accuracyM <= 0f || sample.accuracyM > config.maxAccuracyM) {
            return GpsFilterDecision(false, GpsRejectReason.INACCURATE, zeroVelocityLocked = zeroVelocityLocked)
        }
        if (nowMs - sample.timestampMs > config.maxStaleMs) {
            return GpsFilterDecision(false, GpsRejectReason.STALE, zeroVelocityLocked = zeroVelocityLocked)
        }

        updateStillness(sample, nowMs)

        val previous = lastAccepted
        if (previous == null) {
            accept(sample, distance = 0.0)
            stillSinceMs = nowMs
            return GpsFilterDecision(true, point = buildPoint(sample, 0.0), zeroVelocityLocked = false)
        }

        if (sample.timestampMs <= previous.timestampMs) {
            return GpsFilterDecision(false, GpsRejectReason.OUT_OF_ORDER, zeroVelocityLocked = zeroVelocityLocked)
        }

        val rawDistance = GeoMath.distanceMeters(
            previous.latitude, previous.longitude, sample.latitude, sample.longitude,
        )
        val dtSec = (sample.timestampMs - previous.timestampMs) / 1000.0

        if (dtSec < 1.0 && rawDistance < 0.25) {
            return GpsFilterDecision(false, GpsRejectReason.DUPLICATE, zeroVelocityLocked = zeroVelocityLocked)
        }

        if (config.zeroVelocityEnabled && zeroVelocityLocked) {
            // While locked, only an actual movement signal unlocks us. GPS jitter alone never does.
            val stepsMoved = (sample.stepsInLastFiveSeconds ?: 0) > 0
            val clearlyMoving = (sample.speedMps ?: 0.0) > 1.2
            if (!stepsMoved && !clearlyMoving && rawDistance < maxOf(8.0, sample.accuracyM * 2.0)) {
                return GpsFilterDecision(false, GpsRejectReason.ZERO_VELOCITY_LOCK, zeroVelocityLocked = true)
            }
            zeroVelocityLocked = false
        }

        val maxSpeed = config.maxSpeedMps ?: when (config.activity) {
            ActivityKind.WALK -> 4.5
            ActivityKind.RUN -> 12.0
            ActivityKind.CYCLE -> 30.0
            ActivityKind.OTHER -> 20.0
        }
        if (dtSec > 0 && rawDistance / dtSec > maxSpeed) {
            return GpsFilterDecision(false, GpsRejectReason.TELEPORT_SPIKE, zeroVelocityLocked = zeroVelocityLocked)
        }

        accept(sample, rawDistance)
        return GpsFilterDecision(true, point = buildPoint(sample, rawDistance), zeroVelocityLocked = false)
    }

    private fun updateStillness(sample: GpsSample, nowMs: Long) {
        if (!config.zeroVelocityEnabled) {
            stillSinceMs = null
            zeroVelocityLocked = false
            return
        }
        if (config.activity != ActivityKind.WALK && config.activity != ActivityKind.RUN) {
            stillSinceMs = null
            zeroVelocityLocked = false
            return
        }
        val noSteps = (sample.stepsInLastFiveSeconds ?: -1) == 0
        val slow = (sample.speedMps ?: 0.0) < config.stillnessSpeedThresholdMps
        val stationary = noSteps && slow
        if (stationary) {
            val since = stillSinceMs ?: nowMs.also { stillSinceMs = it }
            if (nowMs - since >= config.zeroVelocityArmAfterMs) zeroVelocityLocked = true
        } else {
            stillSinceMs = null
            if ((sample.stepsInLastFiveSeconds ?: 0) > 0 || (sample.speedMps ?: 0.0) > 1.2) {
                zeroVelocityLocked = false
            }
        }
    }

    private fun accept(sample: GpsSample, distance: Double) {
        val previous = lastAccepted
        lastAccepted = sample
        totalDistanceM += distance
        acceptedPointCount++
        val altitude = sample.altitudeM
        smoothedAltitude = when {
            altitude == null -> smoothedAltitude
            smoothedAltitude == null -> altitude
            else -> smoothedAltitude!! + 0.2 * (altitude - smoothedAltitude!!)
        }
        val dtSec = if (previous != null) {
            (sample.timestampMs - previous.timestampMs).coerceAtLeast(1L) / 1000.0
        } else 1.0
        val rawSpeed = sample.speedMps ?: (distance / dtSec)
        smoothedSpeed = if (smoothedSpeed == 0.0) rawSpeed else smoothedSpeed + 0.3 * (rawSpeed - smoothedSpeed)
    }

    private fun buildPoint(sample: GpsSample, segment: Double): FilteredGpsPoint {
        val speed = sample.speedMps ?: smoothedSpeed
        return FilteredGpsPoint(
            timestampMs = sample.timestampMs,
            latitude = sample.latitude,
            longitude = sample.longitude,
            altitudeM = sample.altitudeM,
            smoothedAltitudeM = smoothedAltitude,
            speedMps = if (zeroVelocityLocked) 0.0 else speed,
            accuracyM = sample.accuracyM,
            bearingDegrees = sample.bearingDegrees,
            satellitesUsed = sample.satellitesUsed,
            satellitesVisible = sample.satellitesVisible,
            segmentDistanceM = segment,
            cumulativeDistanceM = totalDistanceM,
        )
    }
}
