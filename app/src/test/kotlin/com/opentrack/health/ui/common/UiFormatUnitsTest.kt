package com.opentrack.health.ui.common

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class UiFormatUnitsTest {

    @Test
    fun weightRoundTripsThroughBothSystems() {
        val kg = 72.4
        val lb = UiFormat.weightValue(kg, imperial = true)
        assertThat(lb).isWithin(0.01).of(159.615)
        assertThat(UiFormat.weightToKg(lb, imperial = true)).isWithin(1e-9).of(kg)
    }

    @Test
    fun metricWeightIsUntouched() {
        assertThat(UiFormat.weightToKg(72.4, imperial = false)).isEqualTo(72.4)
        assertThat(UiFormat.weightValue(72.4, imperial = false)).isEqualTo(72.4)
    }

    @Test
    fun heightRoundTripsThroughInches() {
        val cm = 180.0
        val inches = UiFormat.cmToInches(cm)
        assertThat(inches).isWithin(1e-6).of(70.86614173)
        assertThat(UiFormat.heightToCm(inches)).isWithin(1e-6).of(cm)
    }

    @Test
    fun aTypicalImperialEntryIsNotClampedAsMetric() {
        // 150 lb must be 68 kg, not 150 kg. This was the onboarding bug.
        assertThat(UiFormat.weightToKg(150.0, imperial = true)).isWithin(0.1).of(68.0)
    }
}
