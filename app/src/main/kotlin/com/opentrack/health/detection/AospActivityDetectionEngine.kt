package com.opentrack.health.detection

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.core.content.ContextCompat
import com.opentrack.health.data.prefs.UserPreferencesRepository
import com.opentrack.health.domain.detection.AutoDetectionPolicy
import com.opentrack.health.domain.detection.CandidateKinematics
import com.opentrack.health.domain.detection.DetectedMovement
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Pure-AOSP fallback auto detection. It uses the one-shot significant-motion sensor to wake a
 * short window, counts steps, classifies cadence, then goes back to sleep. No GPS and no
 * foreground service run while idle.
 */
@Singleton
class AospActivityDetectionEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val eventBus: DetectionEventBus,
    private val prefs: UserPreferencesRepository,
) : ActivityDetectionEngine, SensorEventListener {

    override val engineName: String = "AOSP significant motion"
    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private var triggerRegistered = false
    private var windowActive = false
    private var stepSensor: Sensor? = null
    private var windowStartMs = 0L
    private var firstStepTotal = -1L
    private var lastStepTotal = -1L
    private var detectorSteps = 0L
    private var stepTimestamps = ArrayDeque<Long>()
    private var windowJob: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val significantMotion: Sensor? get() = sensorManager.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)
    private val stepCounter: Sensor? get() = sensorManager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
    private val stepDetector: Sensor? get() = sensorManager.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR)

    override fun isAvailable(): Boolean = significantMotion != null && (stepCounter != null || stepDetector != null)

    override fun ensureRunning(): Boolean {
        if (!isAvailable()) return false
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACTIVITY_RECOGNITION) !=
            PackageManager.PERMISSION_GRANTED
        ) return false
        if (!triggerRegistered && !windowActive) {
            val trigger = significantMotion ?: return false
            triggerRegistered = runCatching {
                sensorManager.registerListener(this, trigger, SensorManager.SENSOR_DELAY_NORMAL)
            }.getOrDefault(false)
        }
        return true
    }

    override fun stop() {
        runCatching { sensorManager.unregisterListener(this) }
        triggerRegistered = false
        windowActive = false
        windowJob?.cancel()
    }

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_SIGNIFICANT_MOTION -> if (event.values.isNotEmpty() && event.values[0] == 1f) {
                startWindow()
            }
            Sensor.TYPE_STEP_COUNTER -> if (windowActive) {
                lastStepTotal = event.values[0].toLong()
                if (firstStepTotal < 0) firstStepTotal = lastStepTotal
                stepTimestamps.addLast(System.currentTimeMillis())
            }
            Sensor.TYPE_STEP_DETECTOR -> if (windowActive) {
                detectorSteps++
                lastStepTotal = detectorSteps
                if (firstStepTotal < 0) firstStepTotal = 0
                stepTimestamps.addLast(System.currentTimeMillis())
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun startWindow() {
        if (windowActive) return
        windowActive = true
        runCatching { sensorManager.unregisterListener(this) }
        triggerRegistered = false
        stepTimestamps = ArrayDeque()
        firstStepTotal = -1L
        lastStepTotal = -1L
        detectorSteps = 0L
        windowStartMs = System.currentTimeMillis()
        stepSensor = stepCounter ?: stepDetector
        stepSensor?.let {
            runCatching { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL, 1_000_000) }
        }
        windowJob?.cancel()
        windowJob = scope.launch {
            val settings = runCatching { prefs.current() }.getOrNull()
            val minutes = (settings?.sensors?.minimumSustainedMinutes ?: 2).coerceIn(1, 10)
            delay(minutes * 60_000L)
            val steps = if (stepCounter != null) {
                (lastStepTotal - firstStepTotal).coerceAtLeast(0)
            } else {
                lastStepTotal.coerceAtLeast(0)
            }
            val cadence = steps / minutes.toDouble()
            // The cadence classifier feeds the same pure sanity checks as Play Services: a
            // movement the policy would reject can never open a candidate here either.
            val movement = when {
                cadence >= 140.0 -> DetectedMovement.RUNNING
                cadence >= AutoDetectionPolicy.WALK_MIN_CADENCE_SPM -> DetectedMovement.WALKING
                else -> null
            }
            if (steps >= 60 && movement != null &&
                AutoDetectionPolicy.isCandidateAllowed(
                    movement,
                    CandidateKinematics(stepCadenceSpm = cadence),
                )
            ) {
                eventBus.emit(
                    RawActivityEvent(
                        movement = movement,
                        entering = true,
                        atMs = windowStartMs,
                        alreadySustained = true,
                        measuredSteps = steps,
                        stepCadenceSpm = cadence,
                    ),
                )
            }
            windowActive = false
            stepSensor = null
            runCatching { sensorManager.unregisterListener(this@AospActivityDetectionEngine) }
            // Re-arm the one-shot trigger after a short cooldown.
            delay(45_000L)
            ensureRunning()
        }
    }
}
