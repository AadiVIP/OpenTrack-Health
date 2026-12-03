package com.opentrack.health.ui.components

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ChartsAxisTest {

    @Test
    fun aSingleBarGetsNoAxisLabel() {
        assertThat(axisTicks(0)).isEmpty()
        assertThat(axisTicks(1)).isEmpty()
    }

    @Test
    fun shortRangesLabelEveryBar() {
        assertThat(axisTicks(2)).containsExactly(0, 1).inOrder()
        assertThat(axisTicks(7)).containsExactly(0, 1, 2, 3, 4, 5, 6).inOrder()
    }

    @Test
    fun longRangesAreThinnedToSevenEvenTicks() {
        val ticks = axisTicks(90)
        assertThat(ticks).hasSize(7)
        assertThat(ticks.first()).isEqualTo(0)
        assertThat(ticks.last()).isEqualTo(89)
        assertThat(ticks).isInOrder()
    }

    @Test
    fun ticksNeverRepeatAndAlwaysFitTheSeries() {
        for (count in 8..120) {
            val ticks = axisTicks(count)
            assertThat(ticks).isNotEmpty()
            assertThat(ticks).containsNoDuplicates()
            assertThat(ticks.first()).isEqualTo(0)
            assertThat(ticks.last()).isEqualTo(count - 1)
            ticks.forEach { index ->
                assertThat(index).isAtLeast(0)
                assertThat(index).isLessThan(count)
            }
        }
    }
}
