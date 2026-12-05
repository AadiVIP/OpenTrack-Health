package com.opentrack.health.domain.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * The auto-pause delay used to be a `10_000L` literal inside the tracking service, and the
 * settings subtitle hard-coded "10 seconds" next to it. These tests pin the replacement: a single
 * clamp/format definition the engine, the store and the UI all read.
 */
class AutoPauseDelayTest {

    @Test
    fun defaultsToTenSeconds() {
        assertThat(AutoPauseDelay.DEFAULT_SECONDS).isEqualTo(10)
        assertThat(SensorSettings().autoPauseDelaySeconds).isEqualTo(10)
    }

    @Test
    fun everyPresetIsInsideTheValidRange() {
        AutoPauseDelay.PRESETS.forEach { preset ->
            assertThat(AutoPauseDelay.isValid(preset)).isTrue()
        }
        assertThat(AutoPauseDelay.PRESETS).isNotEmpty()
    }

    @Test
    fun theValidRangeIsThreeToThreeHundred() {
        assertThat(AutoPauseDelay.MIN_SECONDS).isEqualTo(3)
        assertThat(AutoPauseDelay.MAX_SECONDS).isEqualTo(300)
        assertThat(AutoPauseDelay.isValid(2)).isFalse()
        assertThat(AutoPauseDelay.isValid(3)).isTrue()
        assertThat(AutoPauseDelay.isValid(300)).isTrue()
        assertThat(AutoPauseDelay.isValid(301)).isFalse()
    }

    @Test
    fun tooSmallAValueIsClampedUp() {
        assertThat(AutoPauseDelay.clamp(0)).isEqualTo(3)
        assertThat(AutoPauseDelay.clamp(2)).isEqualTo(3)
        assertThat(AutoPauseDelay.clamp(-30)).isEqualTo(3)
        assertThat(AutoPauseDelay.of(1).seconds).isEqualTo(3)
    }

    @Test
    fun tooLargeAValueIsClampedDown() {
        assertThat(AutoPauseDelay.clamp(301)).isEqualTo(300)
        assertThat(AutoPauseDelay.clamp(9_999)).isEqualTo(300)
        assertThat(AutoPauseDelay.of(1_000).seconds).isEqualTo(300)
    }

    @Test
    fun validCustomValuesSurviveUntouched() {
        listOf(3, 4, 7, 25, 45, 90, 299, 300).forEach { seconds ->
            assertThat(AutoPauseDelay.of(seconds).seconds).isEqualTo(seconds)
        }
    }

    @Test
    fun millisMatchesSeconds() {
        assertThat(AutoPauseDelay.of(10).millis).isEqualTo(10_000L)
        assertThat(AutoPauseDelay.of(45).millis).isEqualTo(45_000L)
        assertThat(AutoPauseDelay.of(300).millis).isEqualTo(300_000L)
    }

    @Test
    fun parseAcceptsOnlyWholeNumbersInRange() {
        assertThat(AutoPauseDelay.parse("25")).isEqualTo(25)
        assertThat(AutoPauseDelay.parse(" 25 ")).isEqualTo(25)
        assertThat(AutoPauseDelay.parse("3")).isEqualTo(3)
        assertThat(AutoPauseDelay.parse("300")).isEqualTo(300)

        assertThat(AutoPauseDelay.parse("")).isNull()
        assertThat(AutoPauseDelay.parse("abc")).isNull()
        assertThat(AutoPauseDelay.parse("2")).isNull()
        assertThat(AutoPauseDelay.parse("301")).isNull()
        assertThat(AutoPauseDelay.parse("12.5")).isNull()
        assertThat(AutoPauseDelay.parse("-20")).isNull()
    }

    @Test
    fun describingReadsAsASentence() {
        // The subtitle is a sentence, so "10 seconds" rather than "10 s".
        assertThat(AutoPauseDelay.of(10).describe()).isEqualTo("10 seconds")
        assertThat(AutoPauseDelay.of(15).describe()).isEqualTo("15 seconds")
        assertThat(AutoPauseDelay.of(60).describe()).isEqualTo("1 min")
        assertThat(AutoPauseDelay.of(90).describe()).isEqualTo("1 min 30 s")
        assertThat(AutoPauseDelay.of(300).describe()).isEqualTo("5 min")
    }

    @Test
    fun compactFormIsUsedForChips() {
        assertThat(AutoPauseDelay.of(5).describeCompact()).isEqualTo("5 s")
        assertThat(AutoPauseDelay.of(60).describeCompact()).isEqualTo("1 min")
        assertThat(com.opentrack.health.domain.model.formatAutoPauseSecondsCompact(90)).isEqualTo("1 min 30 s")
    }

    @Test
    fun aStoredValueOutOfRangeStillDescribesItself() {
        // Corrupt or hand-edited JSON must not produce "0 seconds" or a crash in the subtitle.
        assertThat(AutoPauseDelay.of(0).describe()).isEqualTo("3 seconds")
        assertThat(AutoPauseDelay.of(10_000).describe()).isEqualTo("5 min")
    }

    @Test
    fun formattingNeverProducesAZeroOrSingularOddity() {
        assertThat(formatAutoPauseSeconds(0)).isEqualTo("0 seconds")
        assertThat(formatAutoPauseSeconds(1)).isEqualTo("1 second")
        assertThat(formatAutoPauseSeconds(120)).isEqualTo("2 min")
    }

    @Test
    fun aCustomValueIsDistinguishableFromAPreset() {
        // The Custom chip highlights exactly when the active value is not one of the presets.
        assertThat(AutoPauseDelay.PRESETS).doesNotContain(25)
        assertThat(AutoPauseDelay.PRESETS).contains(30)
        assertThat(AutoPauseDelay.isValid(25)).isTrue()
    }
}
