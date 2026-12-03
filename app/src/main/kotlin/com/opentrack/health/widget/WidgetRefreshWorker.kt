package com.opentrack.health.widget

import android.content.Context
import androidx.glance.appwidget.updateAll
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.concurrent.TimeUnit

/**
 * Keeps the home-screen widget honest.
 *
 * The widget renders a snapshot, and a snapshot taken only when the user last opened the app
 * goes stale within minutes: passive steps keep accruing in the background. Fifteen minutes is
 * the shortest period WorkManager allows, which matches how often a user glances at it.
 */
@HiltWorker
class WidgetRefreshWorker @AssistedInject constructor(
    @Assisted private val context: Context,
    @Assisted params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        runCatching { TodayWidget().updateAll(context) }
        return Result.success()
    }

    companion object {
        private const val WORK_WIDGET_REFRESH = "opentrack_widget_refresh"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<WidgetRefreshWorker>(15, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_WIDGET_REFRESH,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }
    }
}
