package com.opentrack.health.ui.common

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class UiFormatPaceTest {

    @Test
    fun aKnownPaceCarriesItsUnit() {
        assertThat(UiFormat.paceWithUnit(300.0, imperial = false)).isEqualTo("5:00 /km")
    }

    @Test
    fun imperialPaceIsConvertedAndLabelled() {
        // 300 s/km is 483 s/mi.
        assertThat(UiFormat.paceWithUnit(300.0, imperial = true)).isEqualTo("8:03 /mi")
    }

    @Test
    fun anUnknownPaceNeverGetsAUnit() {
        assertThat(UiFormat.paceWithUnit(0.0, imperial = false)).isEqualTo(UiFormat.UNKNOWN)
        assertThat(UiFormat.paceWithUnit(Double.NaN, imperial = true)).isEqualTo(UiFormat.UNKNOWN)
        assertThat(UiFormat.paceWithUnit(Double.POSITIVE_INFINITY, imperial = false)).isEqualTo(UiFormat.UNKNOWN)
    }

    @Test
    fun theUnknownPlaceholderIsRecognised() {
        assertThat(UiFormat.isUnknown(UiFormat.UNKNOWN)).isTrue()
        assertThat(UiFormat.isUnknown("")).isTrue()
        assertThat(UiFormat.isUnknown("5:00 /km")).isFalse()
    }
}
