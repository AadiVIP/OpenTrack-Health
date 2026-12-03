package com.opentrack.health.widget

import android.content.Context
import android.content.Intent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.opentrack.health.MainActivity
import com.opentrack.health.data.repository.DashboardRepository
import com.opentrack.health.domain.model.TodaySummary
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.first

@EntryPoint
@InstallIn(SingletonComponent::class)
interface TodayWidgetEntryPoint {
    fun dashboardRepository(): DashboardRepository
    fun userPreferencesRepository(): com.opentrack.health.data.prefs.UserPreferencesRepository
}

class TodayWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val entryPoint = EntryPointAccessors.fromApplication(
            context.applicationContext,
            TodayWidgetEntryPoint::class.java,
        )
        val summary = runCatching {
            entryPoint.dashboardRepository().todaySummary.first()
        }.getOrElse { TodaySummary() }
        // The widget is a fixed-size canvas; honouring the unit preference avoids showing
        // kilometres to someone who has set imperial everywhere else.
        val imperial = runCatching {
            entryPoint.userPreferencesRepository().current().profile.unitSystem ==
                com.opentrack.health.domain.model.UnitSystem.IMPERIAL
        }.getOrDefault(false)
        provideContent {
            WidgetContent(context, summary, imperial)
        }
    }
}

@androidx.compose.runtime.Composable
private fun WidgetContent(context: Context, summary: TodaySummary, imperial: Boolean) {
    val background = ColorProvider(Color(0xFF063D2A))
    val accent = ColorProvider(Color(0xFF7EF0B2))
    val onBackground = ColorProvider(Color(0xFFF6FBF5))
    val muted = ColorProvider(Color(0xFFB6C9BE))

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(background)
            .padding(16.dp)
            .clickable(actionStartActivity(Intent(context, MainActivity::class.java))),
        verticalAlignment = Alignment.Top,
        horizontalAlignment = Alignment.Start,
    ) {
        Text(
            text = "TODAY",
            style = TextStyle(
                color = accent,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
            ),
        )
        Spacer(GlanceModifier.height(6.dp))
        Text(
            text = "%,d".format(summary.totals.steps),
            style = TextStyle(
                color = onBackground,
                fontSize = 30.sp,
                fontWeight = FontWeight.Bold,
            ),
        )
        Text(
            text = "steps",
            style = TextStyle(color = muted, fontSize = 12.sp),
        )
        Spacer(GlanceModifier.height(10.dp))
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = GlanceModifier.defaultWeight()) {
                Text(
                    text = "${summary.totals.activeCalories.toInt()}",
                    style = TextStyle(
                        color = onBackground,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                )
                Text(
                    text = "kcal",
                    style = TextStyle(color = muted, fontSize = 11.sp),
                )
            }
            Column(modifier = GlanceModifier.defaultWeight()) {
                Text(
                    text = "${summary.totals.activeMinutes}",
                    style = TextStyle(
                        color = onBackground,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                )
                Text(
                    text = "min",
                    style = TextStyle(color = muted, fontSize = 11.sp),
                )
            }
            Column(modifier = GlanceModifier.defaultWeight()) {
                Text(
                    text = "%.1f".format(
                        if (imperial) summary.totals.distanceMeters / 1_609.344
                        else summary.totals.distanceMeters / 1_000.0,
                    ),
                    style = TextStyle(
                        color = onBackground,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                )
                Text(
                    text = if (imperial) "mi" else "km",
                    style = TextStyle(color = muted, fontSize = 11.sp),
                )
            }
        }
        Spacer(GlanceModifier.height(8.dp))
        Text(
            text = if (summary.stepStreak > 0) "${summary.stepStreak} day step streak" else "Tap to open OpenTrack",
            style = TextStyle(color = muted, fontSize = 11.sp),
        )
    }
}
