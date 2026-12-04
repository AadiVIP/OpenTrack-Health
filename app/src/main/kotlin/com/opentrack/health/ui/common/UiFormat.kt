package com.opentrack.health.ui.common

import com.opentrack.health.domain.engine.WorkoutAnalyzer
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** One place for every unit conversion and date label in the UI. */
object UiFormat {

    fun distance(meters: Double, imperial: Boolean): String =
        WorkoutAnalyzer.formatDistance(meters, imperial)

    fun distanceValue(meters: Double, imperial: Boolean): String =
        if (imperial) "%.2f".format(Locale.US, meters / 1609.344)
        else "%.2f".format(Locale.US, meters / 1000.0)

    fun distanceUnit(imperial: Boolean): String = if (imperial) "mi" else "km"

    /**
     * Pace as m:ss. An unknown pace already renders as an em dash, so the caller must not append
     * a unit to it — returning a bare "—" keeps "— /km" from ever reaching the screen.
     */
    fun paceWithUnit(secPerKm: Double, imperial: Boolean): String {
        if (secPerKm <= 0.0 || secPerKm.isNaN() || secPerKm.isInfinite()) return UNKNOWN
        return pace(secPerKm, imperial) + " " + paceUnit(imperial)
    }

    /** Placeholder for any value that is not yet known. */
    const val UNKNOWN = "—"

    fun isUnknown(formatted: String): Boolean = formatted == UNKNOWN || formatted.isBlank()

    fun pace(secPerKm: Double, imperial: Boolean): String {
        if (secPerKm <= 0.0 || secPerKm.isNaN() || secPerKm.isInfinite()) return UNKNOWN
        val seconds = (if (imperial) secPerKm * 1.609344 else secPerKm).roundToInt()
        val m = seconds / 60
        val s = seconds % 60
        return "%d:%02d".format(Locale.US, m, s)
    }

    fun paceUnit(imperial: Boolean): String = if (imperial) "/mi" else "/km"

    /**
     * A spoken-cue distance preset, e.g. "500 m", "1.5 km", "0.25 mi".
     *
     * Integer division here is what produced two identical "1 km" labels: 1600 / 1000 and
     * 1000 / 1000 both round to 1. The value is therefore kept in metres and formatted with a
     * fractional part only when one is actually needed.
     */
    fun cueDistance(meters: Int, imperial: Boolean): String {
        val value = if (imperial) meters / METRES_PER_MILE else meters / METRES_PER_KM
        val unit = distanceUnit(imperial)
        // Metres are the natural unit below one kilometre, but a mile is 1609 m, so imperial
        // fractions (0.25 mi, 0.5 mi) must stay in miles rather than switching to feet.
        if (!imperial && meters < METRES_PER_KM) return "$meters m"
        return "${trimTrailingZeros(value)} $unit"
    }

    /** A cue interval preset, e.g. "5 min". */
    fun cueMinutes(minutes: Int): String = "$minutes min"

    /** 1.0 -> "1", 1.5 -> "1.5", 0.25 -> "0.25". Locale-independent on purpose. */
    private fun trimTrailingZeros(value: Double): String {
        if (value == value.toLong().toDouble()) return value.toLong().toString()
        return "%.2f".format(Locale.US, value).trimEnd('0').trimEnd('.')
    }

    const val KG_TO_LB = 2.2046226
    const val CM_PER_INCH = 2.54
    const val METRES_PER_MILE = 1_609.344
    const val METRES_PER_KM = 1_000.0
    const val ML_PER_FL_OZ = 29.5735

    fun speed(mps: Double, imperial: Boolean): String {
        if (mps <= 0.0) return "—"
        return if (imperial) "%.1f mph".format(Locale.US, mps * 2.2369363)
        else "%.1f km/h".format(Locale.US, mps * 3.6)
    }

    fun duration(ms: Long): String = WorkoutAnalyzer.formatDuration(ms)

    fun durationLong(ms: Long): String {
        val total = (ms / 1000).coerceAtLeast(0)
        val h = total / 3600
        val m = (total % 3600) / 60
        return when {
            h > 0 -> "${h}h ${m}m"
            m > 0 -> "${m}m"
            else -> "${total}s"
        }
    }

    fun weight(kg: Double, imperial: Boolean): String =
        if (imperial) "%.1f lb".format(Locale.US, kg * 2.2046226)
        else "%.1f kg".format(Locale.US, kg)

    fun weightValue(kg: Double, imperial: Boolean): Double =
        if (imperial) kg * KG_TO_LB else kg

    fun weightToKg(value: Double, imperial: Boolean): Double =
        if (imperial) value / KG_TO_LB else value

    /** Inches in a centimetre; also used for the profile and onboarding dialogs. */
    fun heightToCm(inches: Double): Double = inches * CM_PER_INCH

    fun cmToInches(cm: Double): Double = cm / CM_PER_INCH

    fun height(cm: Double, imperial: Boolean): String {
        if (!imperial) return "%.0f cm".format(Locale.US, cm)
        val totalInches = cm / 2.54
        val feet = (totalInches / 12).toInt()
        val inches = (totalInches % 12).roundToInt()
        return "$feet' $inches\""
    }

    fun volume(ml: Int, imperial: Boolean): String =
        if (imperial) "%.0f fl oz".format(Locale.US, ml / 29.5735) else "$ml ml"

    fun calories(value: Double): String = value.roundToInt().toString()

    fun steps(value: Long): String = "%,d".format(Locale.US, value)

    fun elevation(meters: Double, imperial: Boolean): String =
        if (imperial) "%.0f ft".format(Locale.US, meters * 3.28084)
        else "%.0f m".format(Locale.US, meters)

    fun elevationValue(meters: Double, imperial: Boolean): Double =
        if (imperial) meters * 3.28084 else meters

    fun date(ms: Long): String = Instant.ofEpochMilli(ms)
        .atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault()))

    fun dateShort(ms: Long): String = Instant.ofEpochMilli(ms)
        .atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()))

    fun time(ms: Long): String = Instant.ofEpochMilli(ms)
        .atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault()))

    fun dateTime(ms: Long): String = Instant.ofEpochMilli(ms)
        .atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.getDefault()))

    fun dayLabel(ms: Long): String {
        val zone = ZoneId.systemDefault()
        val date = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
        val today = LocalDate.now(zone)
        return when {
            date == today -> "Today"
            date == today.minusDays(1) -> "Yesterday"
            date.year == today.year -> date.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault()))
            else -> date.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault()))
        }
    }

    fun greeting(hour: Int = java.time.LocalTime.now().hour): String = when (hour) {
        in 5..11 -> "Good morning"
        in 12..17 -> "Good afternoon"
        in 18..21 -> "Good evening"
        else -> "Late night"
    }

    fun relativeAge(ageMs: Long?): String {
        if (ageMs == null || ageMs < 0) return "no fix yet"
        return when {
            ageMs < 2_000 -> "just now"
            ageMs < 60_000 -> "${ageMs / 1000}s ago"
            ageMs < 3_600_000 -> "${ageMs / 60_000}m ago"
            else -> "${ageMs / 3_600_000}h ago"
        }
    }

    fun signed(value: Double, decimals: Int = 1): String {
        val rounded = if (abs(value) < 0.05) 0.0 else value
        return "%+.${decimals}f".format(Locale.US, rounded)
    }

    /** Best-effort short label used in the bar chart. */
    fun weekdayLetter(epochDay: Long): String {
        val day = LocalDate.ofEpochDay(epochDay).dayOfWeek.value
        return listOf("M", "T", "W", "T", "F", "S", "S")[day - 1]
    }
}
