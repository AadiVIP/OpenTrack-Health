package com.opentrack.health.health

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.opentrack.health.data.local.dao.DailyStepDao
import com.opentrack.health.data.local.dao.SyncLogDao
import com.opentrack.health.data.local.entity.DailyStepBucketEntity
import com.opentrack.health.data.prefs.UserPreferencesRepository
import com.opentrack.health.domain.model.AppSettings
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class HealthSyncScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val workManager get() = WorkManager.getInstance(context)

    fun schedulePeriodic(settings: AppSettings) {
        if (!settings.health.writeEnabled && !settings.health.syncWeightFromHealthConnect) {
            workManager.cancelUniqueWork(WORK_HEALTH_PERIODIC)
            return
        }
        val intervalHours = settings.health.syncIntervalHours.coerceIn(1, 24).toLong()
        val request = PeriodicWorkRequestBuilder<HealthSyncWorker>(intervalHours, TimeUnit.HOURS)
            .setConstraints(Constraints.NONE)
            .build()
        workManager.enqueueUniquePeriodicWork(WORK_HEALTH_PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    fun scheduleDailyRollup() {
        val zone = ZoneId.systemDefault()
        val now = LocalDateTime.now(zone)
        var next = now.toLocalDate().plusDays(1).atTime(0, 10)
        if (Duration.between(now, next).isNegative) next = next.plusDays(1)
        val delay = Duration.between(now, next)
        val request = PeriodicWorkRequestBuilder<DailyRollupWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(delay.toMinutes().coerceAtLeast(1), TimeUnit.MINUTES)
            .build()
        workManager.enqueueUniquePeriodicWork(WORK_DAILY_ROLLUP, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    fun requestImmediateSync() {
        val request = OneTimeWorkRequestBuilder<HealthSyncWorker>()
            .setConstraints(Constraints.NONE)
            .build()
        workManager.enqueueUniqueWork(WORK_HEALTH_NOW, ExistingWorkPolicy.REPLACE, request)
    }

    companion object {
        private const val WORK_HEALTH_PERIODIC = "opentrack_health_periodic"
        private const val WORK_HEALTH_NOW = "opentrack_health_now"
        private const val WORK_DAILY_ROLLUP = "opentrack_daily_rollup"
    }
}

@HiltWorker
class HealthSyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val healthConnectRepository: HealthConnectRepository,
    private val prefs: UserPreferencesRepository,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val settings = runCatching { prefs.current() }.getOrNull() ?: return@withContext Result.success()
        // Imported weigh-ins are pulled even when the write switch is off: reading another app's
        // scale data and publishing our own are separate consents.
        runCatching { healthConnectRepository.pullExternalWeights(isForeground = false) }
        if (!settings.health.writeEnabled) return@withContext Result.success()
        healthConnectRepository.sync(
            trigger = if (runAttemptCount > 0) "Background retry" else "Background sync",
            twoWay = settings.health.twoWaySync,
            isForeground = false,
        )
        // A failed sync is retried on the next period rather than burning retry budget; the
        // audit log and the Sync screen both carry the reason.
        Result.success()
    }
}

@HiltWorker
class DailyRollupWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val dailyStepDao: DailyStepDao,
    private val syncLogDao: SyncLogDao,
    private val prefs: UserPreferencesRepository,
    private val healthConnectRepository: HealthConnectRepository,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val today = LocalDate.now().toEpochDay()
        if (dailyStepDao.getByDay(today) == null) {
            dailyStepDao.upsert(DailyStepBucketEntity(epochDay = today))
        }
        syncLogDao.prune(System.currentTimeMillis() - 90L * 86_400_000L)
        val settings = runCatching { prefs.current() }.getOrNull()
        if (settings?.health?.writeEnabled == true) {
            healthConnectRepository.sync(
                trigger = "Daily rollup",
                twoWay = settings.health.twoWaySync,
                isForeground = false,
            )
        }
        Result.success()
    }
}
