package com.opentrack.health

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.glance.appwidget.updateAll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.opentrack.health.data.prefs.UserPreferencesRepository
import com.opentrack.health.detection.ActivityDetectionCoordinator
import com.opentrack.health.health.WeightSyncTrigger
import com.opentrack.health.domain.model.AppSettings
import com.opentrack.health.steps.PassiveStepTracker
import com.opentrack.health.tracking.AppVisibility
import com.opentrack.health.tracking.WorkoutController
import com.opentrack.health.ui.navigation.AppNavHost
import com.opentrack.health.ui.onboarding.OnboardingScreen
import com.opentrack.health.ui.theme.OpenTrackTheme
import com.opentrack.health.widget.TodayWidget
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var prefs: UserPreferencesRepository
    @Inject lateinit var passiveStepTracker: PassiveStepTracker
    @Inject lateinit var activityDetectionCoordinator: ActivityDetectionCoordinator
    @Inject lateinit var workoutController: WorkoutController
    @Inject lateinit var weightSyncTrigger: WeightSyncTrigger

    private var openLive by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        openLive = intent?.getBooleanExtra(EXTRA_OPEN_ACTIVE_WORKOUT, false) == true ||
            intent?.action == ACTION_OPEN_LIVE
        setContent {
            val settings by prefs.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
            OpenTrackTheme(themeMode = settings.themeMode, dynamicColor = settings.dynamicColor) {
                if (!settings.onboardingComplete) {
                    OnboardingScreen(onCompleted = { })
                } else {
                    AppNavHost(
                        openLive = openLive,
                        onOpenLiveHandled = { openLive = false },
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        AppVisibility.onActivityStarted()
    }

    override fun onStop() {
        AppVisibility.onActivityStopped()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        passiveStepTracker.start()
        activityDetectionCoordinator.ensureRunning()
        // A session that started while the app was in the background could not legally claim the
        // location foreground-service type. Opening the app must upgrade it and attach GNSS.
        if (workoutController.state.value.running) workoutController.refresh()
        lifecycleScope.launch {
            runCatching { TodayWidget().updateAll(this@MainActivity) }
        }
        // A smart scale usually syncs overnight, so the first resume of the day is the moment
        // a new weigh-in becomes visible. Throttled internally.
        weightSyncTrigger.onAppForeground()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_OPEN_ACTIVE_WORKOUT, false) || intent.action == ACTION_OPEN_LIVE) {
            openLive = true
        }
    }

    companion object {
        const val EXTRA_OPEN_ACTIVE_WORKOUT = "open_active_workout"
        const val ACTION_OPEN_LIVE = "com.opentrack.health.action.OPEN_LIVE"
    }
}
