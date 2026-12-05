package com.opentrack.health.domain.model

/**
 * The auto-pause standstill threshold, in one place.
 *
 * The service used to compare against a bare `10_000L`, which meant the time was (a) untunable and
 * (b) untestable — the only way to exercise the threshold was to run a real workout for ten
 * seconds. The arithmetic lives here instead so the engine and the settings UI read the same
 * definition and unit tests can assert it directly.
 *
 * Range is 3–300 s. Below three seconds a single dropped GPS fix or a paused step-counter batch
 * reads as "stopped" and the session auto-pauses while the user is still walking; above five
 * minutes the feature stops doing anything useful and the session just looks frozen.
 */
@JvmInline
value class AutoPauseDelay(val seconds: Int) {

    val millis: Long get() = seconds * 1_000L

    /** "15 seconds", "1 min 30 s", "5 min" — used verbatim in the settings subtitle. */
    fun describe(): String = formatAutoPauseSeconds(seconds)

    /**
     * Compact form for a chip label: "15 s", "1 min 30 s", "5 min".
     *
     * Chips are measured with very little width at 320 dp, so the long "seconds" wording is
     * reserved for the one-line subtitle where it reads as a sentence.
     */
    fun describeCompact(): String = formatAutoPauseSecondsCompact(seconds)

    companion object {
        const val MIN_SECONDS = 3
        const val MAX_SECONDS = 300
        const val DEFAULT_SECONDS = 10

        /** Presets offered as chips, in seconds. All must be inside the valid range. */
        val PRESETS: List<Int> = listOf(5, 10, 15, 30, 60)

        /** Clamps [seconds] into [MIN_SECONDS]..[MAX_SECONDS]. */
        fun clamp(seconds: Int): Int = seconds.coerceIn(MIN_SECONDS, MAX_SECONDS)

        /** True when [seconds] is a legal value, used for inline dialog validation. */
        fun isValid(seconds: Int): Boolean = seconds in MIN_SECONDS..MAX_SECONDS

        /**
         * Parses dialog input. Returns null for anything that is not a whole number in range,
         * which the dialog renders as inline validation rather than silently saving.
         */
        fun parse(raw: String): Int? = raw.trim().toIntOrNull()?.takeIf(::isValid)

        /** Reads a stored value defensively: a corrupt or hand-edited blob still yields a threshold. */
        fun of(seconds: Int): AutoPauseDelay = AutoPauseDelay(clamp(seconds))
    }
}

/**
 * Formats a seconds count for the human reading it.
 *
 * Deliberately not `String.format("%d:%02d")`: "1 min 30 s" is read at a glance in a settings
 * subtitle and in a chip, whereas "01:30" reads like a timer that is counting down.
 */
fun formatAutoPauseSeconds(seconds: Int): String {
    val safe = seconds.coerceAtLeast(0)
    return when {
        safe < 60 -> "$safe ${if (safe == 1) "second" else "seconds"}"
        safe % 60 == 0 -> "${safe / 60} min"
        else -> "${safe / 60} min ${safe % 60} s"
    }
}

/** Short form for chips: "5 s", "1 min 30 s", "5 min". */
fun formatAutoPauseSecondsCompact(seconds: Int): String {
    val safe = seconds.coerceAtLeast(0)
    return when {
        safe < 60 -> "$safe s"
        safe % 60 == 0 -> "${safe / 60} min"
        else -> "${safe / 60} min ${safe % 60} s"
    }
}
