package com.opentrack.health.health

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.LocalDate

class HealthRecordIdsTest {

    @Test
    fun idsAreDeterministicAcrossCalls() {
        assertThat(HealthRecordIds.workout("session-42"))
            .isEqualTo(HealthRecordIds.workout("session-42"))
        assertThat(HealthRecordIds.steps(LocalDate.of(2024, 3, 4)))
            .isEqualTo(HealthRecordIds.steps(19_786L))
    }

    @Test
    fun idsAreNamespacedAndUniquePerDataType() {
        val id = "abc-123"
        val ids = setOf(
            HealthRecordIds.workout(id),
            HealthRecordIds.workoutDistance(id),
            HealthRecordIds.workoutActiveCalories(id),
            HealthRecordIds.workoutTotalCalories(id),
            HealthRecordIds.hydration(id),
            HealthRecordIds.weight(id),
            HealthRecordIds.sleep(id),
        )
        assertThat(ids).hasSize(7)
        ids.forEach { assertThat(it).startsWith(HealthRecordIds.PREFIX) }
    }

    @Test
    fun workoutCompanionIdsAreAllDistinct() {
        val id = "session-abc"
        val ids = setOf(
            HealthRecordIds.workout(id),
            HealthRecordIds.workoutDistance(id),
            HealthRecordIds.workoutActiveCalories(id),
            HealthRecordIds.workoutTotalCalories(id),
            HealthRecordIds.workoutElevation(id),
            HealthRecordIds.workoutFloors(id),
            HealthRecordIds.workoutSpeed(id),
            HealthRecordIds.workoutSteps(id),
            HealthRecordIds.workoutCadence(id),
        )
        // Nine companion records for one workout must not collide, or the second write would
        // overwrite the first.
        assertThat(ids).hasSize(9)
        ids.forEach { assertThat(it.length).isAtMost(HealthRecordIds.MAX_CLIENT_RECORD_ID) }
    }

    @Test
    fun floorsIdIsStableAndDistinctFromElevation() {
        // The two records describe the same climb from different sensors. Sharing an id would make
        // Health Connect treat the floor count as an edit of the elevation record.
        assertThat(HealthRecordIds.workoutFloors("s1"))
            .isEqualTo(HealthRecordIds.workoutFloors("s1"))
        assertThat(HealthRecordIds.workoutFloors("s1"))
            .isNotEqualTo(HealthRecordIds.workoutElevation("s1"))
    }

    @Test
    fun stepWindowZeroKeepsTheLegacyId() {
        // A day already published as one record must be updated in place, not duplicated.
        assertThat(HealthRecordIds.stepsWindow(19_786L, 0))
            .isEqualTo(HealthRecordIds.steps(19_786L))
    }

    @Test
    fun extraStepWindowsGetDistinctIds() {
        val ids = (0..3).map { HealthRecordIds.stepsWindow(19_786L, it) }
        assertThat(ids).hasSize(4)
        assertThat(ids.toSet()).hasSize(4)
        ids.forEach { assertThat(it.length).isAtMost(HealthRecordIds.MAX_CLIENT_RECORD_ID) }
    }

    @Test
    fun longIdsAreTruncatedWithStableHashWithinHealthConnectLimit() {
        val long = "x".repeat(120)
        val a = HealthRecordIds.workout(long)
        val b = HealthRecordIds.workout(long)
        assertThat(a).isEqualTo(b)
        assertThat(a.length).isAtMost(64)
        assertThat(HealthRecordIds.workout(long + "y")).isNotEqualTo(a)
    }

    @Test
    fun everyRecordIdFitsTheHealthConnectLimit() {
        val worstCase = "z".repeat(200)
        val all = listOf(
            HealthRecordIds.steps(Long.MAX_VALUE),
            HealthRecordIds.ambientDistance(Long.MAX_VALUE),
            HealthRecordIds.ambientCalories(Long.MAX_VALUE),
            HealthRecordIds.totalCalories(Long.MAX_VALUE),
            HealthRecordIds.workout(worstCase),
            HealthRecordIds.workoutDistance(worstCase),
            HealthRecordIds.workoutActiveCalories(worstCase),
            HealthRecordIds.workoutTotalCalories(worstCase),
            HealthRecordIds.workoutElevation(worstCase),
            HealthRecordIds.workoutSpeed(worstCase),
            HealthRecordIds.hydration(worstCase),
            HealthRecordIds.weight(worstCase),
            HealthRecordIds.height(),
            HealthRecordIds.sleep(worstCase),
        )
        all.forEach { id ->
            assertThat(id.length).isAtMost(HealthRecordIds.MAX_CLIENT_RECORD_ID)
            assertThat(id).startsWith(HealthRecordIds.PREFIX)
            assertThat(id).doesNotContain(" ")
        }
    }

    @Test
    fun everyComposedIdIsLegalByConstruction() {
        // requireLegal() runs inside every builder, so the invariant cannot be bypassed by
        // adding a new record type with a longer prefix.
        val worstCase = "z".repeat(200)
        val ids = listOf(
            HealthRecordIds.steps(Long.MAX_VALUE),
            HealthRecordIds.workoutActiveCalories(worstCase),
            HealthRecordIds.hydration(worstCase),
            HealthRecordIds.sleep(worstCase),
            HealthRecordIds.height(),
        )
        ids.forEach { assertThat(it.length).isAtMost(HealthRecordIds.MAX_CLIENT_RECORD_ID) }
    }

    @Test
    fun sanitizeReplacesIllegalCharacters() {
        assertThat(HealthRecordIds.sanitize("Session 42/Å")).isEqualTo("session_42")
        assertThat(HealthRecordIds.localOnly("hc_123")).isTrue()
        assertThat(HealthRecordIds.localOnly("opentrack_123")).isFalse()
    }
}
