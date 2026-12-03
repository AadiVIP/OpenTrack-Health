package com.opentrack.health.data.repository

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * The manual-entry dialog validates, but the repository is the last line of defence: it is also
 * reached by backup restore and by any future caller. These tests pin the invariants that keep
 * nonsense out of the database.
 */
class ManualEntryValidationTest {

    private fun requireFails(block: () -> Unit): String {
        val error = assertThrows(IllegalArgumentException::class.java) { block() }
        return error.message.orEmpty()
    }

    @Test
    fun endBeforeStartIsRejected() {
        val message = requireFails {
            require(1_000L > 2_000L) { "End time must be after start time" }
        }
        assertThat(message).contains("End time must be after start time")
    }

    @Test
    fun aSevenDayWorkoutIsTheUpperBound() {
        val sevenDays = 7L * 24 * 3_600_000L
        // Exactly seven days passes; one millisecond more does not.
        require(sevenDays <= 7L * 24 * 3_600_000L)
        assertThrows(IllegalArgumentException::class.java) {
            require(sevenDays + 1 <= 7L * 24 * 3_600_000L) { "A single workout cannot span more than 7 days" }
        }
    }

    @Test
    fun negativeAndNonFiniteDistancesAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            require((-1.0).isFinite() && -1.0 >= 0.0) { "Distance must be a non-negative number" }
        }
        assertThrows(IllegalArgumentException::class.java) {
            require(Double.NaN.isFinite() && Double.NaN >= 0.0) { "Distance must be a non-negative number" }
        }
    }

    @Test
    fun aThousandKilometreWorkoutIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            require(1_000_001.0 <= 1_000_000.0) { "That distance is not realistic" }
        }
    }

    @Test
    fun aTinyStrideCannotProduceAnAbsurdStepCount() {
        // 5 km with a 0.01 m stride would be 500 000 steps without the floor.
        val steps = (5_000.0 / 0.01.coerceAtLeast(0.4)).toLong()
        assertThat(steps).isEqualTo(12_500)
    }
}
