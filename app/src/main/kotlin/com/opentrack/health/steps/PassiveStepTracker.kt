package com.opentrack.health.steps

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.opentrack.health.data.local.dao.DailyStepDao
import com.opentrack.health.data.local.dao.SensorBaselineDao
import com.opentrack.health.data.local.entity.SensorBaselineEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

data class StepTrackerState(
    val active: Boolean = false,
    val source: String = "none",
    val hasStepCounter: Boolean = false,
    val hasStepDetector: Boolean = false,
    val permissionGranted: Boolean = false,
    val cumulativeAtBoot: Long? = null,
    val lastDelta: Long = 0,
    val message: String = "Idle",
)

/**
 * Passive hardware step counter. Registers only the low-power sensor hub, holds no wake lock,
 * and checkpoints the cumulative value to Room every few seconds. Because TYPE_STEP_COUNTER is
 * cumulative since boot, a process restart re-sums everything since the last checkpoint; a
 * counter decrease or a stale checkpoint across a reboot is handled as a reset.
 */
@Singleton
class PassiveStepTracker @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dailyStepDao: DailyStepDao,
    private val baselineDao: SensorBaselineDao,
) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val state = MutableStateFlow(StepTrackerState())
    val trackerState: StateFlow<StepTrackerState> = state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var drainJob: Job? = null
    private var registered = false
    private var detectorMode = false
    private var pendingDelta: Long = 0
    private var currentCumulative: Long = 0
    private var currentSinceBootAtMs: Long = 0
    @Volatile private var started = false
    private var lastDrainWallMs = 0L

    private val stepCounter: Sensor? get() = sensorManager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
    private val stepDetector: Sensor? get() = sensorManager.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR)

    fun start() {
        if (started) return
        started = true
        val hasCounter = stepCounter != null
        val hasDetector = stepDetector != null
        val permission = ContextCompat.checkSelfPermission(context, Manifest.permission.ACTIVITY_RECOGNITION) ==
            PackageManager.PERMISSION_GRANTED
        if (!permission || (!hasCounter && !hasDetector)) {
            state.value = StepTrackerState(
                hasStepCounter = hasCounter,
                hasStepDetector = hasDetector,
                permissionGranted = permission,
                message = when {
                    !permission -> "Activity recognition permission is not granted"
                    !hasCounter && !hasDetector -> "No hardware pedometer detected"
                    else -> "Pedometer unavailable"
                },
            )
            started = false
            return
        }
        val sensor = if (hasCounter) stepCounter else stepDetector
        detectorMode = !hasCounter
        registered = sensorManager.registerListener(
            this,
            sensor,
            SensorManager.SENSOR_DELAY_NORMAL,
            60_000_000,
        )
        if (!registered) {
            state.value = StepTrackerState(
                hasStepCounter = hasCounter,
                hasStepDetector = hasDetector,
                permissionGranted = true,
                message = "Pedometer registration failed",
            )
            started = false
            return
        }
        state.value = StepTrackerState(
            active = true,
            source = if (hasCounter) "TYPE_STEP_COUNTER" else "TYPE_STEP_DETECTOR",
            hasStepCounter = hasCounter,
            hasStepDetector = hasDetector,
            permissionGranted = true,
            message = if (hasCounter) {
                "Hardware pedometer active (low-power sensor hub)"
            } else {
                "Using step detector fallback while the app process is alive"
            },
        )
        drainJob?.cancel()
        drainJob = scope.launch {
            while (true) {
                delay(4_000L)
                drain()
            }
        }
    }

    fun restart() {
        stop()
        start()
    }

    fun stop() {
        if (registered) sensorManager.unregisterListener(this)
        registered = false
        drainJob?.cancel()
        drainJob = null
        started = false
        state.value = state.value.copy(active = false, message = "Stopped")
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type == Sensor.TYPE_STEP_COUNTER) {
            currentCumulative = event.values[0].toLong()
            currentSinceBootAtMs = System.currentTimeMillis()
            pendingDelta += 0 // cumulative handled during drain
        } else if (event.sensor.type == Sensor.TYPE_STEP_DETECTOR) {
            pendingDelta += 1
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private suspend fun drain() {
        if (!started) return
        val total = currentCumulative
        val now = System.currentTimeMillis()
        val bootTime = now - SystemClock.elapsedRealtime()

        if (detectorMode) {
            if (pendingDelta <= 0) return
            val delta = pendingDelta
            pendingDelta = 0
            addToToday(delta)
            lastDrainWallMs = now
            state.value = state.value.copy(lastDelta = delta, message = "Detector fallback: +$delta steps")
            return
        }
        if (currentSinceBootAtMs == 0L) return

        val baseline = baselineDao.get(KEY_COUNTER)
        if (baseline == null) {
            baselineDao.put(
                SensorBaselineEntity(
                    key = KEY_COUNTER,
                    value = total,
                    bootCount = 0,
                    updatedAt = now,
                ),
            )
            state.value = state.value.copy(
                cumulativeAtBoot = total,
                message = "Pedometer baseline captured",
                lastDelta = 0,
            )
            return
        }
        // A counter that moved backwards means the sensor rebooted. A checkpoint written before
        // the current boot proves the same thing. Either way the whole current counter value
        // belongs to this boot, so it must NOT be credited to today in one lump: the checkpoint
        // predates it, and most of those steps happened on unknown earlier days. Rebaseline.
        val counterReset = total < baseline.value
        val staleAcrossBoot = baseline.updatedAt < bootTime
        // A checkpoint older than the start of today cannot be attributed to today: the delta
        // would silently dump several days of walking into a single day's total.
        val startOfToday = LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault())
            .toInstant().toEpochMilli()
        val staleAcrossDays = baseline.updatedAt < startOfToday
        val delta = when {
            counterReset || staleAcrossBoot || staleAcrossDays -> 0L
            else -> (total - baseline.value).coerceAtLeast(0L)
        }
        // Steps are legitimately accumulated while the process is dozed, so the sanity bound is
        // derived from elapsed wall time rather than a fixed per-drain number. A jump beyond any
        // human cadence is a broken sensor, not activity, and is dropped.
        val elapsedMs = if (lastDrainWallMs == 0L) 4_000L else (now - lastDrainWallMs).coerceAtLeast(1L)
        lastDrainWallMs = now
        val plausibleMax = (elapsedMs / 1000.0 * MAX_STEPS_PER_SECOND).toLong().coerceAtLeast(4L)
        if (delta in 1..plausibleMax) {
            addToToday(delta)
            state.value = state.value.copy(
                cumulativeAtBoot = total,
                lastDelta = delta,
                message = "Pedometer: +$delta steps",
            )
        } else if (delta > plausibleMax) {
            state.value = state.value.copy(
                cumulativeAtBoot = total,
                lastDelta = 0,
                message = "Ignored implausible step jump of $delta",
            )
        }
        baselineDao.put(
            SensorBaselineEntity(
                key = KEY_COUNTER,
                value = total,
                bootCount = 0,
                updatedAt = now,
            ),
        )
    }

    private suspend fun addToToday(delta: Long) {
        if (delta <= 0) return
        // Steps observed after local midnight belong to the new day even if the process was
        // alive across the boundary.
        val epochDay = LocalDate.now().toEpochDay()
        val existing = dailyStepDao.getByDay(epochDay)
        val updated = if (existing == null) {
            com.opentrack.health.data.local.entity.DailyStepBucketEntity(
                epochDay = epochDay,
                steps = delta,
                updatedAt = System.currentTimeMillis(),
            )
        } else {
            existing.copy(
                steps = existing.steps + delta,
                updatedAt = System.currentTimeMillis(),
            )
        }
        dailyStepDao.upsert(updated)
    }

    fun sensorSnapshot(): StepTrackerState = state.value

    companion object {
        private const val KEY_COUNTER = "step_counter_cumulative"

        /** Fastest sustained human cadence; anything above this is sensor noise. */
        private const val MAX_STEPS_PER_SECOND = 5.0
    }
}
