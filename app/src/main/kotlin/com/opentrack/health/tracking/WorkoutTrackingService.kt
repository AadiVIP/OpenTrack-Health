package com.opentrack.health.tracking

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.opentrack.health.MainActivity
import com.opentrack.health.data.local.entity.WorkoutSessionEntity
import com.opentrack.health.data.local.entity.WorkoutTrackPointEntity
import com.opentrack.health.data.prefs.UserPreferencesRepository
import com.opentrack.health.data.repository.CatalogRepository
import com.opentrack.health.data.repository.WorkoutRepository
import com.opentrack.health.detection.ActivityDetectionCoordinator
import com.opentrack.health.detection.VehicleEvidenceTracker
import com.opentrack.health.domain.detection.AutoAbortInput
import com.opentrack.health.domain.detection.AutoAbortState
import com.opentrack.health.domain.detection.AutoDetectionPolicy
import com.opentrack.health.domain.detection.MotionGrade
import com.opentrack.health.domain.engine.AutoPausePolicy
import com.opentrack.health.domain.engine.CalorieAndStrideCalculator
import com.opentrack.health.domain.engine.ElevationTracker
import com.opentrack.health.domain.engine.FusionInput
import com.opentrack.health.domain.engine.GpsFilterConfig
import com.opentrack.health.domain.engine.GpsInputs
import com.opentrack.health.domain.engine.GpsPlan
import com.opentrack.health.domain.engine.GpsSample
import com.opentrack.health.domain.engine.GpsStateMachine
import com.opentrack.health.domain.engine.LocationSourceKind
import com.opentrack.health.domain.engine.GpsTrackFilter
import com.opentrack.health.domain.engine.StepAndDistanceFusionEngine
import com.opentrack.health.domain.engine.WorkoutAnalyzer
import com.opentrack.health.domain.model.ActivityKind
import com.opentrack.health.domain.model.AppSettings
import com.opentrack.health.domain.model.AutoPauseDelay
import com.opentrack.health.domain.model.CatalogWorkout
import com.opentrack.health.domain.model.DistanceSource
import com.opentrack.health.domain.model.LiveWorkoutState
import com.opentrack.health.domain.model.LocationPhase
import com.opentrack.health.domain.model.LocationState
import com.opentrack.health.domain.model.ReliabilityTier
import com.opentrack.health.domain.model.SensorOverride
import com.opentrack.health.health.HealthSyncScheduler
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject
import kotlin.math.roundToLong
import kotlin.math.sqrt

@AndroidEntryPoint
class WorkoutTrackingService : android.app.Service(), SensorEventListener {

    @Inject lateinit var controller: WorkoutController
    @Inject lateinit var catalogRepository: CatalogRepository
    @Inject lateinit var prefs: UserPreferencesRepository
    @Inject lateinit var workoutRepository: WorkoutRepository
    @Inject lateinit var healthSyncScheduler: HealthSyncScheduler
    @Inject lateinit var vehicleEvidence: VehicleEvidenceTracker

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /**
     * Finalisation must not die with the service. When the system destroys us mid-workout the
     * service scope is cancelled immediately after onDestroy returns, so the save is handed to
     * an application-lifetime scope instead.
     */
    private val finalizeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var locationManager: LocationManager
    private lateinit var sensorManager: SensorManager
    private lateinit var notificationManager: NotificationManager
    private lateinit var powerManager: PowerManager

    private var started = false
    /** True between ACTION_START and the async session becoming live; blocks a double start. */
    private var starting = false
    private var running = false
    private var paused = false
    private var autoPaused = false
    private var manuallyPaused = false
    private var autoStarted = false
    private var sessionId = ""
    /** Wall-clock instant an auto-started recording began; anchors the five-minute abort guard. */
    private var autoAbortStartMs = 0L
    private var autoAbortState = AutoAbortState()
    private val gradeSamples = ArrayDeque<GradeSample>()
    private var gpsGradeDistanceM = 0.0
    private var flushJob: Job? = null
    private var workout: CatalogWorkout? = null
    private var settings: AppSettings = AppSettings()
    private var activityKind = ActivityKind.OTHER
    private var startTimeMs = 0L
    private var activeAccumulatedMs = 0L
    private var lastResumeElapsedMs = 0L
    private var autoPausedAtElapsedMs = 0L
    private var lastMovementAtElapsedMs = 0L

    private val gpsFilter = GpsTrackFilter()
    private val fusion = StepAndDistanceFusionEngine()
    private val elevationTracker = ElevationTracker()
    private var pendingGpsDistanceM = 0.0
    private var pendingPoints = mutableListOf<WorkoutTrackPointEntity>()
    private var lastFlushElapsedMs = 0L
    private var maxSpeedMps = 0.0
    private var acceptedAccuracySum = 0.0
    private var acceptedAccuracyCount = 0
    private var lastAcceptedSpeedMps = 0.0
    private var lastAcceptedAltitudeM: Double? = null
    private var firstLatitude: Double? = null
    private var firstLongitude: Double? = null
    private var lastLatitude: Double? = null
    private var lastLongitude: Double? = null
    private var stepsAtLastTick = 0L
    private var currentDistanceM = 0.0
    private var currentSteps = 0L
    private var currentCalories = 0.0
    private var currentTotalCalories = 0.0
    private var currentCadence = 0.0
    private var lastPhase = LocationPhase.DISABLED
    private var lastDistanceSource: DistanceSource = DistanceSource.NONE
    private var lastStepsEstimated = false
    private val gpsLock = Any()
    private var lastSatellitesUsed = 0
    private var lastSatellitesVisible = 0
    private var lastAccuracy: Float? = null
    private var lastFixWallMs = 0L
    private var hadFix = false
    private var gpsAttached = false
    private var fusedAttached = false
    /** Which provider produced the most recent accepted fix. */
    private var lastFixSource: LocationSourceKind = LocationSourceKind.NONE
    /** Tightest accuracy seen in the last minute; drives the relaxed-track threshold. */
    private var bestRecentAccuracy: Float? = null
    private var bestRecentAtMs = 0L
    private var lastAcceptedWallMs = 0L
    private var gpsAllowed = true
    private var sensorMessage: String? = null
    private var pressureAvailable = false
    private var stepCounterAvailable = false
    private var stepDetectorAvailable = false
    private var accelFallback = false
    private var hardwarePedometer = false
    private var latestSensorTotal: Long? = null
    private var latestCumulative = 0L
    private var fallbackAccelSteps = 0L
    private var lastFallbackStepElapsed = 0L
    private var gravity = 9.81f
    private var lastAccelMagnitude = 0f
    private val stepSamples = ArrayDeque<Pair<Long, Long>>()
    private var tickJob: Job? = null
    private var settingsJob: Job? = null
    /**
     * Live copy of the standstill threshold. Seeded from the stored setting at start and refreshed
     * whenever the settings blob changes, so editing the delay mid-workout takes effect on the
     * next tick instead of on the next session.
     */
    private var autoPauseDelay: AutoPauseDelay = AutoPauseDelay.of(AutoPauseDelay.DEFAULT_SECONDS)
    private var wakeLock: PowerManager.WakeLock? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var nextDistanceCueM = 0.0
    private var nextTimeCueMs = 0L
    private var lastNotificationText = ""
    private var lastNotificationAt = 0L
    /** Sticky: once the session legally holds the location FGS type it keeps it. */
    private var locationTypeClaimed = false

    private val mainHandler = Handler(Looper.getMainLooper())

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) = onGpsLocation(location, LocationSourceKind.GPS)
        override fun onProviderEnabled(provider: String) = refreshGpsAttachment()
        override fun onProviderDisabled(provider: String) {
            hadFix = false
            refreshGpsAttachment()
        }
        @Deprecated("Deprecated in Android")
        override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) = Unit
    }

    /**
     * Platform fused provider, used only as a warm-up when GPS_PROVIDER stays silent.
     *
     * On the budget Samsung this fixed, the GNSS chipset simply never reported through
     * GPS_PROVIDER until some other consumer had started the location stack. FUSED (pure AOSP on
     * API 31+, no GMS involved) starts it, and GPS takes over as soon as it delivers.
     */
    private val fusedListener = object : LocationListener {
        override fun onLocationChanged(location: Location) = onGpsLocation(location, LocationSourceKind.FUSED)
        override fun onProviderEnabled(provider: String) = refreshGpsAttachment()
        override fun onProviderDisabled(provider: String) = refreshGpsAttachment()
        @Deprecated("Deprecated in Android")
        override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) = Unit
    }

    private val gnssCallback = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(status: GnssStatus) {
            lastSatellitesVisible = status.satelliteCount
            var used = 0
            for (i in 0 until status.satelliteCount) {
                if (status.usedInFix(i)) used++
            }
            lastSatellitesUsed = used
        }
    }

    private val providerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshGpsAttachment()
        }
    }

    override fun onCreate() {
        super.onCreate()
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        createNotificationChannel()
        val filter = IntentFilter().apply {
            addAction(LocationManager.PROVIDERS_CHANGED_ACTION)
            addAction(LocationManager.MODE_CHANGED_ACTION)
        }
        ContextCompat.registerReceiver(this, providerReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        serviceScope.launch { workoutRepository.cleanupOrphanPoints() }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // A START intent is not yet `started`, but the session is coming up. Anything else
        // only keeps the service alive if a session exists.
        var keepAlive = started || starting || intent?.action == ACTION_START
        when (intent?.action) {
            ACTION_START -> {
                if (!started && !starting) {
                    val workoutId = intent.getStringExtra(EXTRA_WORKOUT_ID) ?: return stopWithoutSession()
                    starting = true
                    autoStarted = intent.getBooleanExtra(EXTRA_AUTO_STARTED, false)
                    val backdated = intent.getLongExtra(EXTRA_BACKDATED_START, 0L)
                    val initialSteps = intent.getLongExtra(EXTRA_INITIAL_STEPS, 0L)
                    val initialDistance = intent.getDoubleExtra(EXTRA_INITIAL_DISTANCE, 0.0)
                    // Android demands the notification within a few seconds of
                    // startForegroundService, but loading the catalogue is suspending. Post a
                    // provisional notification now and re-post with the real FGS type once the
                    // workout is known, which is the only way to declare `location` legally.
                    startForegroundWithNotification(buildNotification(force = true))
                    startWorkout(workoutId, backdated, initialSteps, initialDistance)
                    // startWorkout is asynchronous, so `started` is still false here. The
                    // session is being initialised and must not be stopped.
                    keepAlive = true
                }
            }
            ACTION_PAUSE -> if (started && !paused) {
                manuallyPaused = true
                autoPaused = false
                applyPause()
            }
            ACTION_RESUME -> if (started && paused) {
                manuallyPaused = false
                autoPaused = false
                applyResume()
            }
            ACTION_STOP -> if (started) finishWorkout() else stopWithoutSession()
            ACTION_DISCARD -> if (started && autoStarted) discardAutoStartedWorkout()
            ACTION_REFRESH -> {
                if (started) {
                    // The app just became visible (or settings changed). A session started from
                    // the background can now legally claim the location FGS type and open GNSS.
                    onAppBecameVisible()
                    restartSensorsIfNeeded()
                }
            }
        }
        if (!keepAlive) {
            stopSelf()
        }
        return android.app.Service.START_NOT_STICKY
    }

    private fun startWorkout(
        workoutId: String,
        backdatedStartMs: Long,
        initialSteps: Long,
        initialDistanceMeters: Double,
    ) {
        serviceScope.launch {
            // Anything that throws in here leaves `starting` true forever, which keeps the
            // service alive with a provisional notification and no session. Everything up to the
            // point the session is committed is therefore guarded.
            val loaded = runCatching {
                prefs.current() to (catalogRepository.byId(workoutId) ?: catalogRepository.all().firstOrNull())
            }.getOrNull()
            val catalogWorkout = loaded?.second
            if (loaded == null || catalogWorkout == null) {
                starting = false
                stopWithoutSession()
                return@launch
            }
            settings = loaded.first
            autoPauseDelay = AutoPauseDelay.of(settings.sensors.autoPauseDelaySeconds)
            workout = catalogWorkout
            sessionId = UUID.randomUUID().toString()
            activityKind = activityKindOf(catalogWorkout)
            startTimeMs = if (autoStarted && backdatedStartMs > 0) backdatedStartMs else System.currentTimeMillis()
            val initialActive = if (autoStarted && backdatedStartMs > 0) {
                (System.currentTimeMillis() - startTimeMs).coerceAtLeast(0L)
            } else 0L
            activeAccumulatedMs = initialActive
            lastResumeElapsedMs = SystemClock.elapsedRealtime()
            lastMovementAtElapsedMs = lastResumeElapsedMs
            gpsAllowed = settings.sensors.sensorOverride != SensorOverride.PREFER_PEDOMETER
            gpsFilter.config = GpsFilterConfig(
                activity = activityKind,
                maxAccuracyM = settings.sensors.maxGpsAccuracyM,
            )
            gpsFilter.reset()
            elevationTracker.reset()
            lastFixSource = LocationSourceKind.NONE
            bestRecentAccuracy = null
            bestRecentAtMs = 0L
            lastAcceptedWallMs = 0L
            hadFix = false
            lastFixWallMs = 0L
            lastAccuracy = null
            gpsLock.let { synchronized(it) { pendingGpsDistanceM = 0.0; pendingPoints.clear() } }
            maxSpeedMps = 0.0
            acceptedAccuracySum = 0.0
            acceptedAccuracyCount = 0
            lastAcceptedSpeedMps = 0.0
            lastAcceptedAltitudeM = null
            firstLatitude = null
            firstLongitude = null
            lastLatitude = null
            lastLongitude = null
            lastFixWallMs = 0L
            lastAccuracy = null
            hadFix = false
            lastPhase = LocationPhase.DISABLED
            lastDistanceSource = DistanceSource.NONE
            lastStepsEstimated = false
            currentCalories = 0.0
            currentTotalCalories = 0.0
            currentCadence = 0.0
            stepSamples.clear()
            autoAbortStartMs = System.currentTimeMillis()
            autoAbortState = AutoAbortState()
            gradeSamples.clear()
            gpsGradeDistanceM = 0.0
            locationTypeClaimed = false
            fusion.reset()
            fusion.seed(initialSteps, initialDistanceMeters)
            currentSteps = initialSteps
            stepsAtLastTick = initialSteps
            currentDistanceM = initialDistanceMeters
            nextDistanceCueM = settings.audio.cueDistanceMeters.toDouble()
            nextTimeCueMs = settings.audio.cueIntervalMinutes * 60_000L
            setupSensors()
            started = true
            starting = false
            running = true
            paused = false
            activeAccumulatedMs = initialActive
            lastResumeElapsedMs = SystemClock.elapsedRealtime()
            nextDistanceCueM = settings.audio.cueDistanceMeters.toDouble().coerceAtLeast(100.0)
            nextTimeCueMs = settings.audio.cueIntervalMinutes.coerceAtLeast(1) * 60_000L
            acquireWakeLock()
            // Foreground must come after `workout` is set: the FGS type depends on it, and
            // Android kills a service that does not post its notification in time regardless.
            startForegroundWithNotification(buildNotification(force = true))
            refreshGpsAttachment()
            publishState()
            tickJob = serviceScope.launch { tickLoop() }
            settingsJob = serviceScope.launch { observeSettings() }
            prefs.addRecentWorkout(catalogWorkout.id)
            initTts()
        }
    }

    private suspend fun tickLoop() {
        while (serviceScope.isActive && started) {
            delay(1_000L)
            if (!started) break
            tick()
        }
    }

    /**
     * Keeps [autoPauseDelay] in step with the stored setting for the lifetime of the session.
     *
     * Only the threshold is adopted here. Re-reading the whole blob would also drag in the GPS
     * accuracy ceiling and stride mid-workout, which the rest of the session cannot apply without
     * a restart, so the live listener is deliberately narrow and honest about it.
     */
    private suspend fun observeSettings() {
        prefs.settings
            .map { AutoPauseDelay.of(it.sensors.autoPauseDelaySeconds) }
            .distinctUntilChanged()
            .collect { autoPauseDelay = it }
    }

    private var lastGpsRefreshWallMs = 0L

    private fun tick() {
        val nowElapsed = SystemClock.elapsedRealtime()
        val nowWall = System.currentTimeMillis()
        val durationMs = activeDurationMs(nowElapsed)

        // Auto-started sessions are watched for vehicle motion for their first five minutes.
        // A manual session is never auto-discarded.
        if (autoStarted && autoAbortState.monitoring && evaluateAutoAbortGuard(nowWall)) {
            discardAutoStartedWorkout()
            return
        }

        // A silent GPS_PROVIDER never fires a callback, so nothing would otherwise notice that it
        // has gone quiet. Re-evaluating once a second is what actually starts the FUSED warm-up
        // (and drops it again once GPS returns).
        if (nowWall - lastGpsRefreshWallMs >= GPS_REFRESH_INTERVAL_MS) {
            lastGpsRefreshWallMs = nowWall
            refreshGpsAttachment()
        }

        val rawPhase = computePhase(nowWall)
        val phase = projectPhase(rawPhase)
        if (phase != lastPhase) lastPhase = phase

        val delta = synchronized(gpsLock) {
            val value = pendingGpsDistanceM
            pendingGpsDistanceM = 0.0
            value
        }
        // The fusion engine always observes the hardware. While frozen it reports movement but
        // credits no steps and no distance, which is what lets an auto-paused session wake up.
        val out = fusion.tick(
            FusionInput(
                nowMs = nowWall,
                sensorStepTotal = latestSensorTotal,
                gpsDistanceDeltaM = if (paused) 0.0 else delta,
                locationPhase = if (settings.sensors.sensorOverride == SensorOverride.PREFER_PEDOMETER) {
                    LocationPhase.DISABLED
                } else phase,
                countsSteps = workout?.countsSteps ?: true,
                override = settings.sensors.sensorOverride,
                hasPedometer = hardwarePedometer || accelFallback,
                pedometerEnabled = settings.sensors.pedometerEnabled,
                gpsDistanceM = currentDistanceM,
                strideLengthM = CalorieAndStrideCalculator.currentStride(settings.stride, activityKind),
                activity = activityKind,
            ),
            frozen = paused,
        )
        val gpsMoving = !paused && lastAcceptedSpeedMps > 0.9
        val moving = if (paused) {
            out.movedWhileFrozen || gpsMoving
        } else {
            out.totalSteps > stepsAtLastTick || gpsMoving ||
                (out.cadenceSpm > 25.0 && (nowElapsed - lastMovementAtElapsedMs) < 4_000L)
        }

        if (!paused) {
            currentSteps = out.totalSteps
            currentDistanceM = out.totalDistanceM
            currentCadence = out.cadenceSpm
            lastDistanceSource = out.distanceSource
            lastStepsEstimated = out.stepsEstimated
            lastAcceptedSpeedMps = lastAcceptedSpeedMps.coerceAtLeast(0.0)
            if (moving) lastMovementAtElapsedMs = nowElapsed
            stepsAtLastTick = out.totalSteps
        } else {
            currentCadence = 0.0
            lastAcceptedSpeedMps = 0.0
        }

        if (!paused && AutoPausePolicy.shouldPause(
                enabled = settings.sensors.autoPauseEnabled,
                nowElapsedMs = nowElapsed,
                lastMovementAtElapsedMs = lastMovementAtElapsedMs,
                activityKind = activityKind,
                delay = autoPauseDelay,
            )
        ) {
            autoPause()
        } else if (autoPaused && moving) {
            // Resuming from an automatic pause must not credit the steps taken while stopped.
            applyResume()
            stepsAtLastTick = currentSteps
        }

        if (autoPaused && autoStarted && settings.sensors.autoEndMinutes > 0 &&
            nowElapsed - autoPausedAtElapsedMs >= settings.sensors.autoEndMinutes * 60_000L
        ) {
            finishWorkout()
            return
        }

        if (paused) {
            val frozenDuration = activeDurationMs(nowElapsed)
            publishState(nowElapsed, nowWall, frozenDuration, lastDistanceSource, lastStepsEstimated)
            val frozenNotification = buildNotification()
            val frozenText = notificationText
            if (frozenText != lastNotificationText || nowWall - lastNotificationAt > 5_000L) {
                lastNotificationText = frozenText
                lastNotificationAt = nowWall
                notificationManager.notify(NOTIFICATION_ID, frozenNotification)
            }
            return
        }

        val durationForCalories = activeDurationMs(nowElapsed)
        val averageSpeed = if (durationForCalories > 0) {
            currentDistanceM / (durationForCalories / 1000.0)
        } else 0.0
        val calorieResult = CalorieAndStrideCalculator.calories(
            profile = settings.profile,
            baseMet = workout?.metValue ?: 3.0,
            activity = activityKind,
            speedMps = averageSpeed,
            activeDurationMs = durationForCalories,
        )
        currentCalories = calorieResult.activeCalories
        currentTotalCalories = calorieResult.totalCalories
        if (lastAcceptedSpeedMps > maxSpeedMps) maxSpeedMps = lastAcceptedSpeedMps

        flushPointsIfNeeded(nowElapsed)
        playCuesIfNeeded(durationForCalories)
        publishState(nowElapsed, nowWall, durationForCalories, out.distanceSource, out.stepsEstimated)
        val notification = buildNotification()
        val text = notificationText
        if (text != lastNotificationText || nowWall - lastNotificationAt > 5_000L || paused) {
            lastNotificationText = text
            lastNotificationAt = nowWall
            notificationManager.notify(NOTIFICATION_ID, notification)
        }
    }

    private fun publishState(
        nowElapsed: Long = SystemClock.elapsedRealtime(),
        nowWall: Long = System.currentTimeMillis(),
        durationOverride: Long? = null,
        source: DistanceSource = lastDistanceSource,
        estimated: Boolean = lastStepsEstimated,
    ) {
        val duration = durationOverride ?: activeDurationMs(nowElapsed)
        val pace = WorkoutAnalyzer.pace(duration, currentDistanceM)
        val location = locationState(nowWall)
        controller.publish(
            LiveWorkoutState(
                sessionId = sessionId,
                workoutId = workout?.id ?: "",
                workoutName = workout?.name ?: "Workout",
                reliabilityTier = runCatching { ReliabilityTier.valueOf(workout?.reliabilityTier?.name ?: "LOW") }
                    .getOrDefault(ReliabilityTier.LOW),
                running = started && running,
                paused = paused,
                autoStarted = autoStarted,
                startTimeMs = startTimeMs,
                activeDurationMs = duration,
                distanceMeters = currentDistanceM,
                steps = currentSteps,
                cadenceSpm = currentCadence,
                speedMps = lastAcceptedSpeedMps,
                paceSecPerKm = pace,
                activeCalories = currentCalories,
                totalCalories = currentTotalCalories,
                elevationGainM = elevationTracker.elevationGainM,
                currentAltitudeM = elevationTracker.currentAltitudeM ?: lastAcceptedAltitudeM,
                location = location,
                distanceSource = source,
                stepsEstimated = estimated,
                autoPaused = autoPaused,
                gpsPoints = gpsFilter.acceptedPointCount,
                sensorMessage = sensorMessage,
            ),
        )
    }

    private fun activeDurationMs(nowElapsed: Long = SystemClock.elapsedRealtime()): Long =
        if (paused) activeAccumulatedMs else activeAccumulatedMs + (nowElapsed - lastResumeElapsedMs).coerceAtLeast(0L)

    private fun applyPause() {
        if (!paused) {
            activeAccumulatedMs += (SystemClock.elapsedRealtime() - lastResumeElapsedMs).coerceAtLeast(0L)
            paused = true
            synchronized(gpsLock) { pendingGpsDistanceM = 0.0 }
        }
        publishState()
        notificationManager.notify(NOTIFICATION_ID, buildNotification(force = true))
    }

    private fun autoPause() {
        if (paused) return
        activeAccumulatedMs += (SystemClock.elapsedRealtime() - lastResumeElapsedMs).coerceAtLeast(0L)
        paused = true
        synchronized(gpsLock) { pendingGpsDistanceM = 0.0 }
        autoPaused = true
        autoPausedAtElapsedMs = SystemClock.elapsedRealtime()
        publishState()
        notificationManager.notify(NOTIFICATION_ID, buildNotification(force = true))
    }

    private fun applyResume() {
        if (paused) {
            lastResumeElapsedMs = SystemClock.elapsedRealtime()
            fusion.rebaseSensorBaseline()
            synchronized(gpsLock) { pendingGpsDistanceM = 0.0 }
            paused = false
            autoPaused = false
            manuallyPaused = false
            lastMovementAtElapsedMs = lastResumeElapsedMs
            autoPausedAtElapsedMs = 0
        }
        publishState()
        notificationManager.notify(NOTIFICATION_ID, buildNotification(force = true))
    }

    private fun gpsInputs(nowWall: Long): GpsInputs {
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val locationEnabled = runCatching { LocationManagerCompat.isLocationEnabled(locationManager) }
            .getOrDefault(locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER))
        val gpsProviderEnabled = runCatching {
            locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)
        }.getOrDefault(false)
        val gpsSupported = runCatching {
            locationManager.allProviders.contains(LocationManager.GPS_PROVIDER)
        }.getOrDefault(gpsProviderEnabled)
        val fusedAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            runCatching { locationManager.allProviders.contains(LocationManager.FUSED_PROVIDER) }
                .getOrDefault(false)
        return GpsInputs(
            fineGranted = fine,
            coarseGranted = coarse,
            locationEnabled = locationEnabled,
            gpsProviderEnabled = gpsProviderEnabled,
            fusedProviderAvailable = fusedAvailable,
            gpsProviderSupported = gpsSupported,
            holdsLocationType = holdsLocationType(),
            gpsAllowed = gpsAllowed,
            lastFixWallMs = lastFixWallMs,
            lastFixAccuracyM = lastAccuracy,
            bestAccuracyM = bestRecentAccuracy,
            lastSource = lastFixSource,
        )
    }

    private fun currentPlan(nowWall: Long = System.currentTimeMillis()): GpsPlan =
        GpsStateMachine.decide(gpsInputs(nowWall), nowWall)

    private fun refreshGpsAttachment() {
        // Indoor, strength and mobility workouts must never spin up the GNSS receiver.
        val needsGps = workout?.usesGps == true
        if (!started || !needsGps) {
            detachGps()
            return
        }
        val now = System.currentTimeMillis()
        val plan = currentPlan(now)
        // Android 14 denies while-in-use location to a service whose start came from the
        // background, and an approximate-only grant leaves GPS_PROVIDER permanently silent.
        // Both mean no listening, but they are reported as different phases.
        //
        // Only a plan that asks for *neither* provider stops listening. A device with no usable
        // GPS_PROVIDER but a working FUSED_PROVIDER used to fall into this branch and detach
        // immediately, which is why that hardware never got a track even with location on.
        if (!plan.attachGps && !plan.attachFused) {
            hadFix = false
            detachGps()
            publishState()
            return
        }
        val minTime = settings.sensors.gpsMinTimeMs.coerceIn(500L, 10_000L)
        val minDistance = settings.sensors.gpsMinDistanceM.coerceIn(0f, 20f)
        if (plan.attachGps && !gpsAttached) {
            runCatching {
                locationManager.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    minTime,
                    minDistance,
                    locationListener,
                    Looper.getMainLooper(),
                )
                locationManager.registerGnssStatusCallback(gnssCallback, mainHandler)
                gpsAttached = true
            }.onFailure {
                gpsAttached = false
                sensorMessage = "GPS registration failed: ${it.message}"
            }
        } else if (!plan.attachGps && gpsAttached) {
            // The provider vanished mid-session (user toggled GPS off and FUSED took over).
            runCatching { locationManager.removeUpdates(locationListener) }
            runCatching { locationManager.unregisterGnssStatusCallback(gnssCallback) }
            gpsAttached = false
        }
        if (plan.attachFused && !fusedAttached) {
            runCatching {
                locationManager.requestLocationUpdates(
                    LocationManager.FUSED_PROVIDER,
                    minTime,
                    minDistance,
                    fusedListener,
                    Looper.getMainLooper(),
                )
                fusedAttached = true
                sensorMessage = "GPS quiet — warming up with the fused provider"
            }.onFailure {
                fusedAttached = false
            }
        } else if (!plan.attachFused && fusedAttached) {
            // GPS is delivering again; drop the fallback so the two cannot fight over the track.
            runCatching { locationManager.removeUpdates(fusedListener) }
            fusedAttached = false
        }
        publishState()
    }

    private fun detachGps() {
        if (gpsAttached) {
            runCatching { locationManager.removeUpdates(locationListener) }
            runCatching { locationManager.unregisterGnssStatusCallback(gnssCallback) }
            gpsAttached = false
        }
        if (fusedAttached) {
            runCatching { locationManager.removeUpdates(fusedListener) }
            fusedAttached = false
        }
    }

    private fun onGpsLocation(location: Location, source: LocationSourceKind = LocationSourceKind.GPS) {
        if (!started) return
        val now = System.currentTimeMillis()
        val accuracy = if (location.hasAccuracy()) location.accuracy else 999f
        // A GPS fix always supersedes a fused one; a fused fix must never mask a live GPS.
        if (source == LocationSourceKind.GPS || lastFixSource != LocationSourceKind.GPS ||
            now - lastFixWallMs > GpsStateMachine.FUSED_YIELD_AGE_MS
        ) {
            lastFixWallMs = now
            lastAccuracy = accuracy
            lastFixSource = source
        }
        // Track the tightest recent accuracy, which decides whether a loose fix may be recorded.
        if (accuracy > 0f && accuracy.isFinite()) {
            val best = bestRecentAccuracy
            if (best == null || accuracy < best || now - bestRecentAtMs > 60_000L) {
                bestRecentAccuracy = accuracy
                bestRecentAtMs = now
            }
        }
        val sample = GpsSample(
            timestampMs = if (location.time > 0) location.time else now,
            latitude = location.latitude,
            longitude = location.longitude,
            altitudeM = bestEffortAltitudeMeters(location),
            speedMps = if (location.hasSpeed()) location.speed.toDouble() else null,
            accuracyM = accuracy,
            bearingDegrees = if (location.hasBearing()) location.bearing else 0f,
            satellitesUsed = lastSatellitesUsed,
            satellitesVisible = lastSatellitesVisible,
            stepsInLastFiveSeconds = stepsInLastFiveSeconds(now),
            verticalAccuracyM = verticalAccuracyMeters(location),
        )
        lastAcceptedSpeedMps = sample.speedMps?.coerceAtLeast(0.0) ?: lastAcceptedSpeedMps
        // Two gates, in order:
        //  1. GpsStateMachine.acceptForTrack decides whether this accuracy is worth recording at
        //     all — tight fixes always, loose ones only once the tight ones have dried up.
        //  2. The filter stays the spike/teleport/zero-velocity guard and the hard ceiling.
        // Without gate 1 a 34 m fix was recorded a second after a 6 m one, dragging the track
        // sideways; without the relaxation a walk under trees recorded nothing at all.
        val accuracyAccepted = GpsStateMachine.acceptForTrack(
            accuracyM = accuracy,
            nowWallMs = now,
            bestRecentAccuracyM = bestRecentAccuracy,
            lastAcceptedWallMs = lastAcceptedWallMs,
            hasAcceptedAny = gpsFilter.acceptedPointCount > 0,
            ceilingAccuracyM = settings.sensors.maxGpsAccuracyM.toFloat(),
        )
        if (!accuracyAccepted) {
            publishState()
            return
        }
        val decision = gpsFilter.process(sample, now)
        if (decision.accepted && decision.point != null) {
            hadFix = true
            val point = decision.point
            // The filter state still advances so a resume cannot look like a teleport, but a
            // paused session must not grow its distance or its track.
            if (paused) {
                lastAcceptedSpeedMps = 0.0
                lastAcceptedAltitudeM = point.smoothedAltitudeM ?: point.altitudeM
                publishState()
                return
            }
            acceptedAccuracySum += sample.accuracyM
            acceptedAccuracyCount++
            lastAcceptedWallMs = now
            synchronized(gpsLock) {
                pendingGpsDistanceM += point.segmentDistanceM
            }
            if (firstLatitude == null) {
                firstLatitude = point.latitude
                firstLongitude = point.longitude
            }
            lastLatitude = point.latitude
            lastLongitude = point.longitude
            lastAcceptedSpeedMps = point.speedMps
            lastAcceptedAltitudeM = point.smoothedAltitudeM ?: point.altitudeM
            recordGradeSample(now, point.smoothedAltitudeM ?: point.altitudeM, point.segmentDistanceM)
            if (!elevationTracker.barometerActive) {
                // Raw altitude, and only with its own accuracy and the distance walked so far: the
                // filter drops the cold-start cliff, the slow multipath wave and the jitter that
                // produced 241 m and then 75 m on flat walks. Feeding it `smoothedAltitudeM` here
                // would smooth an already-smoothed series and lose a real climb to the lag.
                //
                // Gated on a barometer sample having actually arrived, not merely on the sensor
                // being present: a registered listener that never fires would otherwise leave the
                // session with no elevation at all, when GPS could still have provided one.
                elevationTracker.add(
                    altitudeM = point.altitudeM,
                    fromBarometer = false,
                    timestampMs = point.timestampMs,
                    horizontalAccuracyM = sample.accuracyM.toDouble(),
                    verticalAccuracyM = sample.verticalAccuracyM,
                    distanceM = currentDistanceM + pendingGpsDistanceM,
                )
            }
            val trackEntity = WorkoutTrackPointEntity(
                sessionId = sessionId,
                timestampMs = point.timestampMs,
                latitude = point.latitude,
                longitude = point.longitude,
                altitudeM = point.altitudeM,
                smoothedAltitudeM = point.smoothedAltitudeM,
                accuracyM = sample.accuracyM.toDouble(),
                verticalAccuracyM = sample.verticalAccuracyM ?: 0.0,
                speedMps = point.speedMps,
                bearingDegrees = point.bearingDegrees,
                satellitesUsed = sample.satellitesUsed,
                satellitesVisible = sample.satellitesVisible,
                segmentDistanceM = point.segmentDistanceM,
                cumulativeDistanceM = currentDistanceM + pendingGpsDistanceM,
                cumulativeSteps = fusion.currentSteps,
                activeElapsedMs = activeDurationMs(),
                source = "GPS",
            )
            synchronized(gpsLock) { pendingPoints += trackEntity }
        }
        publishState()
    }

    /**
     * Altitude in metres, preferring mean sea level over the WGS84 ellipsoid.
     *
     * On API 34+ `Location.getMslAltitudeMeters()` exists and is already corrected for the
     * ellipsoid-to-geoid offset; `getAltitude()` returns an ellipsoidal height, which in most of
     * the world sits tens of metres off sea level. Charts drawn from the ellipsoidal value show a
     * constant negative offset that looks like a data fault even though the *relative* profile is
     * fine. The offset cancels in a difference, but only if every point uses the same datum —
     * and mixing the two across a session does not.
     */
    private fun bestEffortAltitudeMeters(location: Location): Double? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val msl = runCatching {
                if (location.hasMslAltitude()) location.mslAltitudeMeters else null
            }.getOrNull()
            if (msl != null && msl.isFinite()) return msl
        }
        return if (location.hasAltitude()) location.altitude else null
    }

    /**
     * Reported vertical accuracy, or null when the platform does not supply one.
     *
     * Null is meaningful: it means "unknown", and the filter must not treat unknown as good or as
     * bad. Only a *reported* value above the GPS threshold is grounds for rejection.
     */
    private fun verticalAccuracyMeters(location: Location): Double? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        return runCatching {
            if (location.hasVerticalAccuracy()) location.verticalAccuracyMeters.toDouble() else null
        }.getOrNull()?.takeIf { it.isFinite() && it > 0.0 }
    }

    private fun stepsInLastFiveSeconds(nowWall: Long): Int? {
        if (latestSensorTotal == null) return null
        while (stepSamples.isNotEmpty() && nowWall - stepSamples.first().first > 6_000L) stepSamples.removeFirst()
        val oldest = stepSamples.firstOrNull()?.second ?: latestSensorTotal!!
        return ((latestSensorTotal!! - oldest).coerceAtLeast(0L)).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    private fun setupSensors() {
        stepCounterAvailable = sensorManager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) != null
        stepDetectorAvailable = sensorManager.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR) != null
        pressureAvailable = sensorManager.getDefaultSensor(Sensor.TYPE_PRESSURE) != null
        val hasActivityPermission = ContextCompat.checkSelfPermission(this, Manifest.permission.ACTIVITY_RECOGNITION) ==
            PackageManager.PERMISSION_GRANTED
        if (hasActivityPermission) {
            val sensor = when {
                stepCounterAvailable -> sensorManager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
                stepDetectorAvailable -> sensorManager.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR)
                else -> null
            }
            if (sensor != null) {
                runCatching { sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL, 1_000_000) }
                hardwarePedometer = true
            }
        }
        if (!hardwarePedometer) {
            val accel = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            if (accel != null) {
                runCatching { sensorManager.registerListener(this, accel, SensorManager.SENSOR_DELAY_NORMAL) }
                accelFallback = true
                latestSensorTotal = 0L
            }
        }
        sensorMessage = when {
            stepCounterAvailable -> null
            stepDetectorAvailable -> "Step detector only — active-session steps"
            accelFallback -> "No hardware pedometer — accelerometer estimate"
            else -> "No pedometer — steps estimated from GPS"
        }
        if (pressureAvailable) {
            val pressure = sensorManager.getDefaultSensor(Sensor.TYPE_PRESSURE)
            runCatching { sensorManager.registerListener(this, pressure, SensorManager.SENSOR_DELAY_NORMAL) }
        }
    }

    private fun restartSensorsIfNeeded() {
        stopSensors()
        setupSensors()
    }

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_STEP_COUNTER -> {
                val total = event.values[0].toLong()
                latestCumulative = total
                latestSensorTotal = total
                val now = System.currentTimeMillis()
                stepSamples.addLast(now to total)
                while (stepSamples.isNotEmpty() && now - stepSamples.first().first > 8_000L) stepSamples.removeFirst()
            }
            Sensor.TYPE_STEP_DETECTOR -> {
                latestCumulative += 1
                latestSensorTotal = latestCumulative
                val now = System.currentTimeMillis()
                stepSamples.addLast(now to latestCumulative)
                while (stepSamples.isNotEmpty() && now - stepSamples.first().first > 8_000L) stepSamples.removeFirst()
            }
            Sensor.TYPE_ACCELEROMETER -> {
                val x = event.values[0]
                val y = event.values[1]
                val z = event.values[2]
                val magnitude = sqrt((x * x + y * y + z * z).toDouble()).toFloat()
                gravity = gravity * 0.8f + magnitude * 0.2f
                val linear = magnitude - gravity
                val now = SystemClock.elapsedRealtime()
                if (linear > 1.8f && lastAccelMagnitude <= 1.8f && now - lastFallbackStepElapsed > 300L) {
                    lastFallbackStepElapsed = now
                    fallbackAccelSteps++
                    latestCumulative = fallbackAccelSteps
                    latestSensorTotal = fallbackAccelSteps
                    stepSamples.addLast(System.currentTimeMillis() to fallbackAccelSteps)
                }
                lastAccelMagnitude = linear
            }
            Sensor.TYPE_PRESSURE -> {
                val altitude = ElevationTracker.pressureToAltitudeMeters(event.values[0])
                elevationTracker.add(
                    altitudeM = altitude,
                    fromBarometer = true,
                    timestampMs = System.currentTimeMillis(),
                )
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    /**
     * Phase reported by the UI.
     *
     * Delegated to [GpsStateMachine] so "approximate only", "location off", "background-start
     * restriction" and "still acquiring" stay distinguishable — they used to all collapse into
     * DISABLED, which is why a phone that simply needed precise location looked broken.
     */
    private fun computePhase(nowWall: Long): LocationPhase =
        GpsStateMachine.decide(gpsInputs(nowWall), nowWall).phase

    private fun projectPhase(phase: LocationPhase): LocationPhase {
        // Phase already accounts for permissions and the FGS type; a DISABLED phase stays
        // disabled regardless of what the caller asks to project.
        val plan = currentPlan()
        return if (plan.phase == LocationPhase.DISABLED || plan.phase == LocationPhase.PRECISE_LOCATION_OFF) {
            plan.phase
        } else {
            phase
        }
    }

    private fun locationState(nowWall: Long): LocationState {
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val provider = runCatching {
            locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)
        }.getOrDefault(false)
        val phase = computePhase(nowWall)
        return LocationState(
            phase = phase,
            satellitesUsed = lastSatellitesUsed,
            satellitesVisible = lastSatellitesVisible,
            // Reported even while acquiring: a weak fix on screen is the difference between
            // "the chip is working, badly" and "the chip is dead".
            accuracyMeters = lastAccuracy,
            source = when {
                !gpsAllowed -> "pedometer-only setting"
                gpsAttached && fusedAttached -> "GNSS + fused fallback"
                gpsAttached -> "GNSS"
                !holdsLocationType() -> LocationState.SOURCE_AWAITING_VISIBILITY
                else -> "none"
            },
            lastFixAgeMs = if (lastFixWallMs == 0L) null else nowWall - lastFixWallMs,
            providerEnabled = provider,
            permissionGranted = fine,
        )
    }

    private fun flushPointsIfNeeded(nowElapsed: Long) {
        val toSave = synchronized(gpsLock) {
            if (pendingPoints.size >= 15 || (pendingPoints.isNotEmpty() && nowElapsed - lastFlushElapsedMs >= 10_000L)) {
                lastFlushElapsedMs = nowElapsed
                pendingPoints.toList().also { pendingPoints.clear() }
            } else {
                null
            }
        }
        if (toSave != null) {
            // Chain flushes so a discard only has to await the newest job; every earlier write
            // has completed by the time it finishes.
            val previous = flushJob
            flushJob = serviceScope.launch {
                previous?.join()
                workoutRepository.appendPoints(toSave)
            }
        }
    }

    private fun playCuesIfNeeded(durationMs: Long) {
        if (!settings.audio.enabled || !ttsReady) return
        if (workout == null || currentDistanceM < 1.0) return
        if (currentDistanceM >= nextDistanceCueM) {
            val label = if (settings.profile.unitSystem == com.opentrack.health.domain.model.UnitSystem.IMPERIAL) {
                val miles = currentDistanceM / 1609.344
                "%.1f miles".format(miles)
            } else {
                "%.1f kilometers".format(currentDistanceM / 1000.0)
            }
            speakCue("$label. ${WorkoutAnalyzer.formatDuration(durationMs)}. Pace ${CalorieAndStrideCalculator.formatPace(WorkoutAnalyzer.pace(durationMs, currentDistanceM))} per kilometer.")
            nextDistanceCueM += settings.audio.cueDistanceMeters.coerceAtLeast(100).toDouble()
        }
        if (durationMs >= nextTimeCueMs) {
            speakCue("${(durationMs / 60_000).toInt()} minutes. ${"%.2f".format(java.util.Locale.US, currentDistanceM / 1000.0)} kilometers. ${currentCalories.roundToLong()} active calories.")
            nextTimeCueMs += settings.audio.cueIntervalMinutes.coerceAtLeast(1) * 60_000L
        }
    }

    private fun initTts() {
        if (!settings.audio.enabled) return
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = java.util.Locale.getDefault()
                ttsReady = true
            }
        }
    }

    private fun speakCue(text: String) {
        runCatching { tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "opentrack_cue") }
    }

    private fun buildNotification(force: Boolean = false): Notification {
        val duration = if (started) activeDurationMs() else 0L
        val location = locationState(System.currentTimeMillis())
        val title = workout?.name ?: "OpenTrack workout"
        val status = when {
            paused -> if (autoPaused) "Auto-paused — tap resume" else "Paused"
            location.phase == LocationPhase.LOCKED -> "Location locked ±${(location.accuracyMeters ?: 0f).toInt()}m"
            location.phase == LocationPhase.ACQUIRING -> "Getting location (${location.satellitesLabel})"
            location.phase == LocationPhase.WEAK_PEDOMETER_FALLBACK -> "Pedometer fallback"
            location.source == LocationState.SOURCE_AWAITING_VISIBILITY ->
                "Tracking steps — open OpenTrack to start GPS"
            else -> "Location disabled"
        }
        val distance = WorkoutAnalyzer.formatDistance(currentDistanceM, settings.profile.unitSystem == com.opentrack.health.domain.model.UnitSystem.IMPERIAL)
        val pace = CalorieAndStrideCalculator.formatPace(WorkoutAnalyzer.pace(duration, currentDistanceM))
        val contentIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_ACTIVE_WORKOUT, true)
        }
        val pending = PendingIntent.getActivity(
            this, 11, contentIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val pauseAction = PendingIntent.getService(
            this, 12,
            Intent(this, WorkoutTrackingService::class.java).setAction(if (paused) ACTION_RESUME else ACTION_PAUSE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopAction = PendingIntent.getService(
            this, 13,
            Intent(this, WorkoutTrackingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val text = "$status • $distance • $pace /km • ${WorkoutAnalyzer.formatDuration(duration)}"
        notificationText = text
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(com.opentrack.health.R.drawable.ic_quick_workout)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pending)
        if (shouldOfferVehicleDiscard()) {
            val discardAction = PendingIntent.getService(
                this, 14,
                Intent(this, WorkoutTrackingService::class.java).setAction(ACTION_DISCARD),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(0, "Discard (Vehicle)", discardAction)
        }
        return builder
            .addAction(0, if (paused) "Resume" else "Pause", pauseAction)
            .addAction(0, "Stop", stopAction)
            .build()
    }

    private var notificationText = ""

    /**
     * Recomputes the FGS type from the current permissions, the workout and process visibility.
     *
     * The type is always a subset of `{health, location}` — never `dataSync`. Android 15 and 16
     * cap a `dataSync` foreground service at six hours per 24, and a long walk that silently
     * loses its foreground status mid-recording is worse than not starting at all. `health` and
     * `location` have no such cap.
     *
     * A background start (auto-detection) may only claim `location` on Android 14+ when the app
     * holds ACCESS_BACKGROUND_LOCATION, and claiming `health` without a granted health runtime
     * permission throws. Opening the app promotes the session to `location`.
     *
     * Once [locationTypeClaimed] is set the type is sticky: a running workout must not lose GPS
     * because the user switched apps or locked the screen.
     *
     * @return the type to claim, or 0 when neither is legal — see [canTrackWithoutForeground].
     */
    private fun currentForegroundServiceType(): Int {
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val activityGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.ACTIVITY_RECOGNITION) ==
            PackageManager.PERMISSION_GRANTED
        var type = 0
        if (locationTypeClaimed) {
            type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        } else if (fine && workout?.usesGps == true && mayClaimLocationNow()) {
            type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        }
        if (activityGranted) {
            // The health FGS type requires one of BODY_SENSORS, ACTIVITY_RECOGNITION or a
            // health read/write grant. ACTIVITY_RECOGNITION is the one this app asks for anyway
            // to read the step counter, so it is the gate that matters in practice.
            type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH
        }
        return type
    }

    /**
     * True when there is anything at all worth recording without a foreground service.
     *
     * With no location grant and no activity recognition the app can measure neither distance
     * nor steps, so a session would be an empty wall-clock timer. That case stops cleanly and
     * says why, instead of burning a `dataSync` slot it is not entitled to.
     */
    private fun canTrackWithoutForeground(): Boolean {
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val activityGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.ACTIVITY_RECOGNITION) ==
            PackageManager.PERMISSION_GRANTED
        return fine || activityGranted
    }

    /** While-in-use location is only legal for a background start with background permission. */
    private fun mayClaimLocationNow(): Boolean {
        if (AppVisibility.isVisible) return true
        return ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun holdsLocationType(): Boolean = locationTypeClaimed ||
        currentForegroundServiceType() and ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION != 0

    /**
     * Promotes a session that started in the background to a real location session once the app
     * becomes visible. Called on ACTION_REFRESH and whenever the activity resumes.
     */
    internal fun onAppBecameVisible() {
        if (!started) return
        startForegroundWithNotification(buildNotification(force = true))
        refreshGpsAttachment()
        publishState()
    }

    private fun startForegroundWithNotification(notification: Notification) {
        val type = currentForegroundServiceType()
        if (type == 0) {
            // Nothing legal to claim. Starting anyway with `dataSync` would work for six hours
            // and then be killed mid-workout, so be honest immediately instead.
            if (!canTrackWithoutForeground()) {
                sensorMessage = "Grant activity or location permission to record a workout"
                publishState()
                stopSelf()
                return
            }
            // Still has a permission worth using; fall back to health, which the manifest
            // declares and which has no runtime cap.
            val healthOnly = ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH
            runCatching {
                ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, healthOnly)
            }.onFailure {
                sensorMessage = "Foreground service start failed: ${it.message}"
                stopSelf()
            }
            return
        }
        if (type and ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION != 0) locationTypeClaimed = true
        runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
        }.onFailure {
            sensorMessage = "Foreground service start failed: ${it.message}"
            stopSelf()
        }
    }

    /** True for any running auto-started session, so false detections can be thrown away. */
    private fun shouldOfferVehicleDiscard(): Boolean = started && autoStarted

    /**
     * Feeds the latest vehicle confidence, GPS speed and grade into the pure auto-abort policy.
     * Returns true when the session must be discarded as a false vehicle detection.
     */
    private fun evaluateAutoAbortGuard(nowWall: Long): Boolean {
        val fixFresh = lastFixWallMs > 0L && nowWall - lastFixWallMs <= AUTO_ABORT_FIX_TTL_MS
        val accuracy = lastAccuracy
        val trustSpeed = fixFresh && accuracy != null &&
            accuracy.isFinite() && accuracy <= AutoDetectionPolicy.GPS_SPEED_MAX_ACCURACY_M.toFloat()
        val speed = if (!paused && trustSpeed) lastAcceptedSpeedMps else null
        val result = AutoDetectionPolicy.evaluateAutoAbort(
            AutoAbortInput(
                nowMs = nowWall,
                autoStarted = autoStarted,
                workoutStartMs = autoAbortStartMs,
                activityKind = activityKind,
                vehicleConfidence = vehicleEvidence.freshConfidence(nowWall),
                gpsSpeedMps = speed,
                grade = if (speed != null) currentGrade() else MotionGrade.UNKNOWN,
            ),
            autoAbortState,
        )
        autoAbortState = result.state
        return result.abortReason != null
    }

    private fun recordGradeSample(nowWall: Long, altitudeM: Double?, segmentM: Double) {
        if (altitudeM == null || !altitudeM.isFinite()) return
        val step = if (segmentM.isFinite() && segmentM > 0.0) segmentM else 0.0
        gpsGradeDistanceM += step
        gradeSamples.addLast(GradeSample(nowWall, altitudeM, gpsGradeDistanceM))
        while (gradeSamples.size > 2 && nowWall - gradeSamples.first().atMs > GRADE_WINDOW_MS) {
            gradeSamples.removeFirst()
        }
    }

    /** Terrain gradient over the recent GPS altitude and distance samples. */
    private fun currentGrade(): MotionGrade {
        val newest = gradeSamples.lastOrNull() ?: return MotionGrade.UNKNOWN
        val reference = gradeSamples.firstOrNull {
            newest.atMs - it.atMs <= GRADE_WINDOW_MS &&
                newest.distanceM - it.distanceM >= AutoDetectionPolicy.MIN_GRADE_DISTANCE_M
        } ?: return MotionGrade.UNKNOWN
        return AutoDetectionPolicy.gradeOf(
            altitudeDeltaM = newest.altitudeM - reference.altitudeM,
            horizontalDistanceM = newest.distanceM - reference.distanceM,
        )
    }

    /**
     * Aborts an auto-started session because vehicle motion was detected (or the user tapped
     * "Discard (Vehicle)"). Nothing is saved to Room and nothing is sent to Health Connect.
     */
    private fun discardAutoStartedWorkout() {
        if (!started || !autoStarted) return
        started = false
        running = false
        paused = false
        tickJob?.cancel()
        settingsJob?.cancel()
        synchronized(gpsLock) { pendingPoints.clear() }
        val inFlightFlush = flushJob
        finalizeScope.launch {
            // Any points already flushed for this session must not linger as orphans.
            runCatching { inFlightFlush?.join() }
            runCatching { workoutRepository.cleanupOrphanPoints() }
            controller.publish(
                controller.state.value.copy(
                    running = false,
                    paused = false,
                    autoPaused = false,
                ),
            )
            notifyAutoDetectedWorkoutCancelled()
            cleanupService()
        }
    }

    private fun notifyAutoDetectedWorkoutCancelled() {
        runCatching {
            notificationManager.createNotificationChannel(
                NotificationChannel(
                    ActivityDetectionCoordinator.CHANNEL_DETECTION,
                    getString(com.opentrack.health.R.string.notification_channel_detection),
                    NotificationManager.IMPORTANCE_HIGH,
                ),
            )
            val open = PendingIntent.getActivity(
                this,
                15,
                Intent(this, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notification = NotificationCompat.Builder(this, ActivityDetectionCoordinator.CHANNEL_DETECTION)
                .setSmallIcon(com.opentrack.health.R.drawable.ic_quick_workout)
                .setContentTitle(AutoDetectionPolicy.CANCELLED_NOTIFICATION_TEXT)
                .setContentText("Nothing was saved or synced.")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setTimeoutAfter(CANCELLED_NOTIFICATION_TIMEOUT_MS)
                .setContentIntent(open)
                .build()
            notificationManager.notify(CANCELLED_NOTIFICATION_ID, notification)
        }
    }

    private data class GradeSample(
        val atMs: Long,
        val altitudeM: Double,
        val distanceM: Double,
    )

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(com.opentrack.health.R.string.notification_channel_workout),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Live workout metrics, location status and controls"
            setShowBadge(false)
            setSound(null, null)
        }
        notificationManager.createNotificationChannel(channel)
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "OpenTrack:Workout").apply {
            setReferenceCounted(false)
            acquire(6 * 60 * 60 * 1000L)
        }
    }

    private fun releaseWakeLock() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        wakeLock = null
    }

    private fun finishWorkout() {
        if (!started) return
        val nowElapsed = SystemClock.elapsedRealtime()
        val duration = activeDurationMs(nowElapsed)
        val endTime = System.currentTimeMillis()
        started = false
        running = false
        tickJob?.cancel()
        settingsJob?.cancel()
        val pointsToSave = synchronized(gpsLock) {
            pendingPoints.toList().also { pendingPoints.clear() }
        }
        val finalDistance = currentDistanceM
        val finalSteps = currentSteps
        val finalCalories = currentCalories
        val finalTotal = currentTotalCalories
        val finalElevation = elevationTracker.elevationGainM
        val finalElevationSource = elevationTracker.elevationSource
        val finalFloors = elevationTracker.floorsClimbed
        val avgSpeed = if (duration > 0) finalDistance / (duration / 1000.0) else 0.0
        val catalog = workout

        finalizeScope.launch {
            if (pointsToSave.isNotEmpty()) workoutRepository.appendPoints(pointsToSave)
            val session = WorkoutSessionEntity(
                id = sessionId,
                workoutId = catalog?.id ?: "",
                workoutName = catalog?.name ?: "Workout",
                category = catalog?.category ?: "Other",
                startTimeMs = startTimeMs,
                endTimeMs = maxOf(endTime, startTimeMs + 1),
                activeDurationMs = duration,
                distanceMeters = finalDistance,
                steps = finalSteps,
                activeCalories = finalCalories,
                totalCalories = finalTotal,
                elevationGainM = finalElevation,
                avgSpeedMps = avgSpeed,
                maxSpeedMps = maxSpeedMps,
                avgPaceSecPerKm = WorkoutAnalyzer.pace(duration, finalDistance),
                startLatitude = firstLatitude,
                startLongitude = firstLongitude,
                endLatitude = lastLatitude,
                endLongitude = lastLongitude,
                gpsEnabled = gpsAllowed,
                autoDetected = autoStarted,
                autoPaused = autoPaused,
                notes = "",
                reliabilityTier = catalog?.reliabilityTier?.name ?: "LOW",
                metValue = catalog?.metValue ?: 3.0,
                countsSteps = catalog?.countsSteps ?: true,
                usesGps = catalog?.usesGps ?: false,
                elevationSource = finalElevationSource.name,
                floorsClimbed = finalFloors,
                createdAt = startTimeMs,
                updatedAt = endTime,
                healthConnectVersion = 0,
                healthConnectSyncedAt = null,
            )
            workoutRepository.saveFinalSession(session)
            if (catalog != null && acceptedAccuracyCount > 0 && hardwarePedometer && finalSteps > 0) {
                val avgAccuracy = acceptedAccuracySum / acceptedAccuracyCount
                val calibrated = CalorieAndStrideCalculator.calibrateStride(
                    current = settings.stride,
                    activity = activityKind,
                    gpsDistanceM = finalDistance,
                    steps = finalSteps,
                    avgAccuracyM = avgAccuracy,
                )
                if (calibrated != null) prefs.setStride(calibrated)
            }
            controller.publish(
                controller.state.value.copy(
                    running = false,
                    paused = false,
                    activeDurationMs = duration,
                    distanceMeters = finalDistance,
                    steps = finalSteps,
                    activeCalories = finalCalories,
                    totalCalories = finalTotal,
                    elevationGainM = finalElevation,
                    paceSecPerKm = WorkoutAnalyzer.pace(duration, finalDistance),
                ),
            )
            controller.publishCompleted(sessionId)
            if (settings.health.writeEnabled) healthSyncScheduler.requestImmediateSync()
            cleanupService()
        }
    }

    private fun stopWithoutSession(): Int {
        started = false
        cleanupService()
        return android.app.Service.START_NOT_STICKY
    }

    private fun cleanupService() {
        stopSensors()
        detachGps()
        releaseWakeLock()
        runCatching { unregisterReceiver(providerReceiver) }
        ttsReady = false
        runCatching { tts?.shutdown() }
        tts = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun stopSensors() {
        runCatching { sensorManager.unregisterListener(this) }
        hardwarePedometer = false
        accelFallback = false
    }

    override fun onDestroy() {
        tickJob?.cancel()
        settingsJob?.cancel()
        if (started) {
            // Last-resort save if the system destroys us mid-workout. finishWorkout hands the
            // write to finalizeScope, which is intentionally not cancelled here.
            finishWorkout()
        }
        cleanupService()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun activityKindOf(workout: CatalogWorkout): ActivityKind = when {
        workout.category == "Running" -> ActivityKind.RUN
        workout.category == "Cycling" -> ActivityKind.CYCLE
        workout.category == "Walking" || workout.category == "Hiking & Outdoors" -> ActivityKind.WALK
        else -> ActivityKind.OTHER
    }

    companion object {
        /** How often the provider attachment is re-evaluated while a session runs. */
        private const val GPS_REFRESH_INTERVAL_MS = 1_000L

        const val ACTION_START = "com.opentrack.health.action.START_WORKOUT"
        const val ACTION_PAUSE = "com.opentrack.health.action.PAUSE_WORKOUT"
        const val ACTION_RESUME = "com.opentrack.health.action.RESUME_WORKOUT"
        const val ACTION_STOP = "com.opentrack.health.action.STOP_WORKOUT"
        const val ACTION_DISCARD = "com.opentrack.health.action.DISCARD_WORKOUT"
        const val ACTION_REFRESH = "com.opentrack.health.action.REFRESH_WORKOUT"
        const val EXTRA_WORKOUT_ID = "workout_id"
        const val EXTRA_AUTO_STARTED = "auto_started"
        const val EXTRA_BACKDATED_START = "backdated_start"
        const val EXTRA_INITIAL_STEPS = "initial_steps"
        const val EXTRA_INITIAL_DISTANCE = "initial_distance"
        const val CHANNEL_ID = "active_workout"
        const val NOTIFICATION_ID = 4101
        const val CANCELLED_NOTIFICATION_ID = 4203
        const val CANCELLED_NOTIFICATION_TIMEOUT_MS = 15_000L
        private const val AUTO_ABORT_FIX_TTL_MS = 15_000L
        private const val GRADE_WINDOW_MS = 30_000L
    }
}
