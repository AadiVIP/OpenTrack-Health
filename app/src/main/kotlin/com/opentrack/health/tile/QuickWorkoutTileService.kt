package com.opentrack.health.tile

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.opentrack.health.MainActivity
import com.opentrack.health.R
import com.opentrack.health.data.prefs.UserPreferencesRepository
import com.opentrack.health.tracking.WorkoutController
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

@EntryPoint
@InstallIn(SingletonComponent::class)
interface QuickTileEntryPoint {
    fun workoutController(): WorkoutController
    fun userPreferencesRepository(): UserPreferencesRepository
}

class QuickWorkoutTileService : TileService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val entryPoint: QuickTileEntryPoint
        get() = EntryPointAccessors.fromApplication(applicationContext, QuickTileEntryPoint::class.java)

    override fun onStartListening() {
        super.onStartListening()
        updateTile()
    }

    override fun onTileAdded() {
        super.onTileAdded()
        updateTile()
    }

    override fun onClick() {
        super.onClick()
        val controller = entryPoint.workoutController()
        if (controller.state.value.running) {
            openLive()
            return
        }
        scope.launch {
            val settings = runCatching { entryPoint.userPreferencesRepository().current() }.getOrNull()
            val workoutId = settings?.recentWorkoutIds?.firstOrNull()
                ?: settings?.favoriteWorkoutIds?.firstOrNull()
                ?: "walking"
            val started = controller.start(workoutId)
            if (started) {
                updateTile()
                openLive()
            } else {
                openApp()
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun updateTile() {
        val running = entryPoint.workoutController().state.value.running
        val tile = qsTile ?: return
        tile.state = if (running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = if (running) "Workout running" else "Start workout"
        tile.icon = Icon.createWithResource(this, R.drawable.ic_quick_workout)
        // Tile.updateTile() is the framework method that pushes the state to the shade. Without
        // it the label and active state are written to a detached object and never appear.
        tile.updateTile()
    }

    private fun openLive() {
        val intent = Intent(this, MainActivity::class.java).apply {
            action = MainActivity.ACTION_OPEN_LIVE
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        collapseAndStart(intent)
    }

    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        collapseAndStart(intent)
    }

    private fun collapseAndStart(intent: Intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pending = PendingIntent.getActivity(
                this,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            startActivityAndCollapse(pending)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
