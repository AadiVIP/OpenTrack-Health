package com.opentrack.health.ui.common

/** Small pluralisation helpers. English-only by design; the app ships one locale. */
object Plural {

    /**
     * "1 workout" vs "2 workouts". Handles 0 as plural, which is correct in English and is the
     * case that reads worst when it is wrong ("0 workout").
     */
    fun of(count: Int, singular: String, plural: String = "${singular}s"): String =
        "$count ${if (count == 1) singular else plural}"

    /** "1 workout recorded on this device" / "3 workouts recorded on this device". */
    fun workoutsRecorded(count: Int): String =
        "${of(count, "workout")} recorded on this device"

    /** "1 day" / "5 days". */
    fun days(count: Int): String = of(count, "day")

    /** "1 track point" / "1,204 track points". Grouped because these counts are large. */
    fun trackPoints(count: Int): String =
        "${"%,d".format(count)} ${if (count == 1) "track point" else "track points"}"

    /** "1 workout" / "4 workouts", for the restore summary. */
    fun workouts(count: Int): String = of(count, "workout")
}
