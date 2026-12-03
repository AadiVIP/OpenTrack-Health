package com.opentrack.health.domain.engine

import com.opentrack.health.domain.model.ActivityKind
import com.opentrack.health.domain.model.BiologicalSex
import com.opentrack.health.domain.model.StrideSettings
import com.opentrack.health.domain.model.UserProfile
import kotlin.math.max
import kotlin.math.roundToInt

data class CalorieResult(
    val activeCalories: Double,
    val restingCalories: Double,
    val totalCalories: Double,
    val adjustedMet: Double,
)

object CalorieAndStrideCalculator {

    fun bmrMifflinStJeor(
        weightKg: Double,
        heightCm: Double,
        age: Int,
        sex: BiologicalSex,
    ): Double {
        val base = 10 * weightKg + 6.25 * heightCm - 5 * age
        return when (sex) {
            BiologicalSex.MALE -> base + 5
            BiologicalSex.FEMALE -> base - 161
            BiologicalSex.UNSPECIFIED -> {
                // Mean of the two equations is the least-assumptive estimate.
                ((base + 5) + (base - 161)) / 2.0
            }
        }.coerceAtLeast(500.0)
    }

    fun bmr(profile: UserProfile): Double =
        bmrMifflinStJeor(profile.weightKg, profile.heightCm, profile.age, profile.sex)

    /**
     * Adjusts the catalog's Compendium MET value for actual measured speed while preserving
     * activity-specific load (hiking at 1.2 m/s is not the same as walking at 1.2 m/s).
     */
    fun adjustedMet(activity: ActivityKind, baseMet: Double, speedMps: Double): Double {
        if (speedMps <= 0.15 || baseMet <= 0.0) return baseMet
        val reference = when (activity) {
            ActivityKind.WALK -> 1.3 to 4.3
            ActivityKind.RUN -> 2.7 to 9.8
            ActivityKind.CYCLE -> 5.5 to 6.8
            ActivityKind.OTHER -> return baseMet
        }
        val measured = interpolateSpeedMet(activity, speedMps)
        val factor = (measured / reference.second).coerceIn(0.6, 1.8)
        return (baseMet * factor).coerceIn(1.0, 23.0)
    }

    private fun interpolateSpeedMet(activity: ActivityKind, speedMps: Double): Double {
        val table = when (activity) {
            ActivityKind.WALK -> listOf(
                0.8 to 2.5, 1.0 to 3.0, 1.2 to 3.8, 1.4 to 4.6,
                1.6 to 5.3, 1.8 to 6.3, 2.0 to 7.0, 2.2 to 8.0,
            )
            ActivityKind.RUN -> listOf(
                1.8 to 6.8, 2.2 to 8.3, 2.5 to 9.0, 2.7 to 9.8,
                3.0 to 10.5, 3.3 to 11.8, 3.8 to 13.5, 4.5 to 16.0, 5.2 to 19.0,
            )
            ActivityKind.CYCLE -> listOf(
                3.5 to 3.5, 4.5 to 5.8, 5.5 to 6.8, 7.0 to 8.0,
                9.0 to 10.0, 11.0 to 12.0, 13.0 to 15.0,
            )
            ActivityKind.OTHER -> emptyList()
        }
        if (table.isEmpty()) return 0.0
        if (speedMps <= table.first().first) return table.first().second
        if (speedMps >= table.last().first) return table.last().second
        for (i in 0 until table.lastIndex) {
            val (s1, m1) = table[i]
            val (s2, m2) = table[i + 1]
            if (speedMps in s1..s2) {
                val t = (speedMps - s1) / (s2 - s1)
                return m1 + t * (m2 - m1)
            }
        }
        return table.last().second
    }

    fun calories(
        profile: UserProfile,
        baseMet: Double,
        activity: ActivityKind,
        speedMps: Double,
        activeDurationMs: Long,
    ): CalorieResult {
        val activeHours = activeDurationMs / 3_600_000.0
        val met = adjustedMet(activity, baseMet, speedMps)
        val active = met * profile.weightKg * activeHours
        val resting = bmr(profile) * activeHours
        return CalorieResult(
            activeCalories = active.coerceAtLeast(0.0),
            restingCalories = resting.coerceAtLeast(0.0),
            totalCalories = (active + resting).coerceAtLeast(0.0),
            adjustedMet = met,
        )
    }

    fun activeCalories(
        weightKg: Double,
        baseMet: Double,
        activity: ActivityKind,
        speedMps: Double,
        activeDurationMs: Long,
    ): Double {
        val hours = activeDurationMs / 3_600_000.0
        return adjustedMet(activity, baseMet, speedMps) * weightKg * hours
    }

    fun bmi(weightKg: Double, heightCm: Double): Double {
        if (heightCm <= 0.0) return 0.0
        val meters = heightCm / 100.0
        return weightKg / (meters * meters)
    }

    /**
     * Returns an updated rolling stride only for trustworthy GPS segments. The caller persists it.
     */
    fun calibrateStride(
        current: StrideSettings,
        activity: ActivityKind,
        gpsDistanceM: Double,
        steps: Long,
        avgAccuracyM: Double,
    ): StrideSettings? {
        if (current.manualOverride) return null
        if (activity != ActivityKind.WALK && activity != ActivityKind.RUN) return null
        if (gpsDistanceM < 500.0 || steps < 100 || avgAccuracyM > 15.0) return null
        val candidate = gpsDistanceM / steps
        val plausible = when (activity) {
            ActivityKind.WALK -> candidate in 0.35..1.05
            ActivityKind.RUN -> candidate in 0.6..1.8
            else -> false
        }
        if (!plausible) return null
        val old = if (activity == ActivityKind.WALK) current.walkingMeters else current.runningMeters
        val updated = old * 0.8 + candidate * 0.2
        return when (activity) {
            ActivityKind.WALK -> current.copy(walkingMeters = updated, calibrationSamples = current.calibrationSamples + 1)
            ActivityKind.RUN -> current.copy(runningMeters = updated, calibrationSamples = current.calibrationSamples + 1)
            else -> null
        }
    }

    fun estimatedCaloriesForSteps(weightKg: Double, steps: Long): Double {
        // ~0.04 kcal per step for an average adult, scaled to body mass; used only for
        // standalone daily totals when no workout records exist.
        return steps * 0.04 * (weightKg / 70.0)
    }

    fun currentStride(settings: StrideSettings, activity: ActivityKind): Double = when (activity) {
        ActivityKind.RUN -> settings.runningMeters
        else -> settings.walkingMeters
    }

    fun formatPace(secPerKm: Double): String {
        if (!secPerKm.isFinite() || secPerKm <= 0.0) return "—"
        val total = secPerKm.roundToInt().coerceAtLeast(7200)
        if (total >= 7200) return "—"
        val minutes = total / 60
        val seconds = total % 60
        return "%d:%02d".format(minutes, seconds)
    }

    fun metToKcalPerMin(met: Double, weightKg: Double): Double = met * 3.5 * weightKg / 200.0

    fun maxHr(age: Int): Int = max(120, 220 - age)
}
