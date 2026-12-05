package com.opentrack.health.health

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * The "editing notes must update Health Connect in place" contract.
 *
 * Health Connect ignores a write whose `clientRecordVersion` equals the one it already holds for
 * that `clientRecordId`, so a bump that does not actually change the number is indistinguishable
 * from no bump at all. That failure is invisible on the device — the workout simply keeps its old
 * title and notes forever — which is why the arithmetic is pinned here rather than trusted.
 */
class HealthSyncRevisionTest {

    @Test
    fun firstPushUsesVersionOne() {
        assertThat(HealthSyncRevision.publishable(0L)).isEqualTo(1L)
        assertThat(HealthSyncRevision.publishable(1L)).isEqualTo(1L)
        assertThat(HealthSyncRevision.publishable(7L)).isEqualTo(7L)
    }

    @Test
    fun anEditAlwaysRaisesThePublishedVersion() {
        // The regression this guards: a never-synced session stores 0, so its first push publishes
        // 1. A naive `stored + 1` leaves it at 1 and the edit is silently dropped.
        listOf(0L, 1L, 2L, 41L).forEach { stored ->
            val publishedBefore = HealthSyncRevision.publishable(stored)
            val publishedAfter = HealthSyncRevision.publishable(HealthSyncRevision.next(stored))
            assertThat(publishedAfter).isGreaterThan(publishedBefore)
        }
    }

    @Test
    fun editingATwiceEditedSessionKeepsClimbing() {
        var stored = 0L
        val published = mutableListOf<Long>()
        repeat(5) {
            published += HealthSyncRevision.publishable(stored)
            stored = HealthSyncRevision.next(stored)
        }

        // Strictly ascending, all valid, and no repeats — each edit is a distinct write.
        assertThat(published).isInOrder()
        assertThat(published).containsNoDuplicates()
        published.forEach { assertThat(it).isAtLeast(HealthSyncRevision.MIN_VERSION) }
    }

    @Test
    fun successiveEditsFromOneStoredValueStrictlyIncrease() {
        // Each edit is applied to the value the previous edit stored, so the chain must climb
        // monotonically with no repeats.
        var stored = 0L
        val published = (0 until 20).map {
            val now = HealthSyncRevision.publishable(stored)
            stored = HealthSyncRevision.next(stored)
            now
        }
        assertThat(published).isInOrder()
        assertThat(published).containsNoDuplicates()
    }

    // -------------------------------------------------------- title / notes

    @Test
    fun titleIsNeverBlank() {
        assertThat(HealthSessionInfo.publishedTitle("Morning Run")).isEqualTo("Morning Run")
        assertThat(HealthSessionInfo.publishedTitle("  Morning Run  ")).isEqualTo("Morning Run")
        assertThat(HealthSessionInfo.publishedTitle("")).isEqualTo(HealthSessionInfo.FALLBACK_TITLE)
        assertThat(HealthSessionInfo.publishedTitle("   ")).isEqualTo(HealthSessionInfo.FALLBACK_TITLE)
        assertThat(HealthSessionInfo.publishedTitle(null)).isEqualTo(HealthSessionInfo.FALLBACK_TITLE)
    }

    @Test
    fun notesAreTrimmedAndEmptyBecomesAbsent() {
        assertThat(HealthSessionInfo.publishedNotes("Felt strong")).isEqualTo("Felt strong")
        assertThat(HealthSessionInfo.publishedNotes("  Felt strong \n")).isEqualTo("Felt strong")
        // Null, not "": an empty string creates a visible blank note on the other side.
        assertThat(HealthSessionInfo.publishedNotes("")).isNull()
        assertThat(HealthSessionInfo.publishedNotes("  \n\t ")).isNull()
        assertThat(HealthSessionInfo.publishedNotes(null)).isNull()
    }

    @Test
    fun editedNotesProduceADifferentPayload() {
        // Two payloads from the same session identity must differ only when the content did.
        val original = HealthSessionInfo.publishedNotes("old note")
        val edited = HealthSessionInfo.publishedNotes("new note")
        assertThat(edited).isNotEqualTo(original)
    }
}
