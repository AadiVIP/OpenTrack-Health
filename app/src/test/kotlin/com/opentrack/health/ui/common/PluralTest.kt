package com.opentrack.health.ui.common

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PluralTest {

    @Test
    fun singularWorkoutReadsCorrectly() {
        // The exact bug reported: "1 workouts recorded on this device".
        assertThat(Plural.workoutsRecorded(1)).isEqualTo("1 workout recorded on this device")
    }

    @Test
    fun pluralWorkoutReadsCorrectly() {
        assertThat(Plural.workoutsRecorded(2)).isEqualTo("2 workouts recorded on this device")
        assertThat(Plural.workoutsRecorded(37)).isEqualTo("37 workouts recorded on this device")
    }

    @Test
    fun zeroIsPlural() {
        // "0 workout" is wrong in English, and this is the state a fresh install shows.
        assertThat(Plural.workoutsRecorded(0)).isEqualTo("0 workouts recorded on this device")
        assertThat(Plural.days(0)).isEqualTo("0 days")
    }

    @Test
    fun daysSingularAndPlural() {
        assertThat(Plural.days(1)).isEqualTo("1 day")
        assertThat(Plural.days(5)).isEqualTo("5 days")
    }

    @Test
    fun trackPointsAreGroupedAndPluralised() {
        assertThat(Plural.trackPoints(1)).isEqualTo("1 track point")
        assertThat(Plural.trackPoints(1_204)).isEqualTo("1,204 track points")
    }

    @Test
    fun workoutsSingularAndPlural() {
        assertThat(Plural.workouts(1)).isEqualTo("1 workout")
        assertThat(Plural.workouts(4)).isEqualTo("4 workouts")
    }

    @Test
    fun ofUsesCustomPluralWhenSupplied() {
        assertThat(Plural.of(1, "entry", "entries")).isEqualTo("1 entry")
        assertThat(Plural.of(3, "entry", "entries")).isEqualTo("3 entries")
    }
}
