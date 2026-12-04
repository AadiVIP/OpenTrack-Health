package com.opentrack.health.domain.engine

import com.google.common.truth.Truth.assertThat
import com.opentrack.health.health.HealthRecordIds
import org.junit.Test

/**
 * Covers the pure rules behind importing smart-scale weigh-ins from Health Connect: which
 * readings may be adopted, which must be ignored, and how imported rows stay out of the push.
 */
class WeightImportPolicyTest {

    private val ownPackage = "com.opentrack.health"

    private fun reading(
        packageName: String = "com.withings.wiscale",
        recordId: String = "rec-1",
        timestampMs: Long = 1_000_000L,
        weightKg: Double = 78.4,
    ) = ExternalWeightReading(packageName, recordId, timestampMs, weightKg)

    // --- Filtering the app's own records ------------------------------------------------

    @Test
    fun aRecordWrittenByOpenTrackItselfIsNeverAdopted() {
        // Without this filter the app would re-adopt the weight it just pushed, and a stale
        // profile value could be re-asserted over a newer manual entry forever.
        val result = WeightImportPolicy.evaluate(
            reading = reading(packageName = ownPackage, timestampMs = 5_000L),
            ownPackageName = ownPackage,
            currentWeightUpdatedAtMs = 0L,
        )
        assertThat(result).isInstanceOf(WeightAdoption.Reject::class.java)
        assertThat((result as WeightAdoption.Reject).reason).contains("OpenTrack")
    }

    @Test
    fun anotherAppsRecordIsEligible() {
        val result = WeightImportPolicy.evaluate(
            reading = reading(packageName = "com.withings.wiscale", timestampMs = 5_000L),
            ownPackageName = ownPackage,
            currentWeightUpdatedAtMs = 0L,
        )
        assertThat(result).isInstanceOf(WeightAdoption.Adopt::class.java)
    }

    // --- Newer-than-current rule --------------------------------------------------------

    @Test
    fun anOlderReadingDoesNotOverwriteTheProfileWeight() {
        // The profile was set at t=10_000; the scale entry is from t=9_000.
        val result = WeightImportPolicy.evaluate(
            reading = reading(timestampMs = 9_000L),
            ownPackageName = ownPackage,
            currentWeightUpdatedAtMs = 10_000L,
        )
        assertThat(result).isInstanceOf(WeightAdoption.Reject::class.java)
        assertThat((result as WeightAdoption.Reject).reason).contains("Older")
    }

    @Test
    fun aReadingAtExactlyTheSameInstantDoesNotCountAsNewer() {
        val result = WeightImportPolicy.evaluate(
            reading = reading(timestampMs = 10_000L),
            ownPackageName = ownPackage,
            currentWeightUpdatedAtMs = 10_000L,
        )
        assertThat(result).isInstanceOf(WeightAdoption.Reject::class.java)
    }

    @Test
    fun aStrictlyNewerReadingIsAdopted() {
        val result = WeightImportPolicy.evaluate(
            reading = reading(timestampMs = 10_001L),
            ownPackageName = ownPackage,
            currentWeightUpdatedAtMs = 10_000L,
        )
        assertThat(result).isInstanceOf(WeightAdoption.Adopt::class.java)
    }

    @Test
    fun withNoKnownProfileTimestampAnyPlausibleReadingWins() {
        // weightUpdatedAtMs is 0 for profiles created before this feature existed.
        val result = WeightImportPolicy.evaluate(
            reading = reading(timestampMs = 1L),
            ownPackageName = ownPackage,
            currentWeightUpdatedAtMs = 0L,
        )
        assertThat(result).isInstanceOf(WeightAdoption.Adopt::class.java)
    }

    // --- Plausibility -------------------------------------------------------------------

    @Test
    fun implausibleWeightsAreRejected() {
        listOf(0.0, -5.0, 24.9, 350.1, Double.NaN, Double.POSITIVE_INFINITY).forEach { value ->
            assertThat(WeightImportPolicy.isPlausible(value)).isFalse()
            val result = WeightImportPolicy.evaluate(
                reading = reading(timestampMs = 5_000L, weightKg = value),
                ownPackageName = ownPackage,
                currentWeightUpdatedAtMs = 0L,
            )
            assertThat(result).isInstanceOf(WeightAdoption.Reject::class.java)
        }
    }

    @Test
    fun theBoundariesOfThePlausibleRangeAreAccepted() {
        assertThat(WeightImportPolicy.isPlausible(25.0)).isTrue()
        assertThat(WeightImportPolicy.isPlausible(350.0)).isTrue()
    }

    // --- Ordering -----------------------------------------------------------------------

    @Test
    fun theNewestReadingSortsFirst() {
        val readings = listOf(
            reading(recordId = "old", timestampMs = 100L),
            reading(recordId = "newest", timestampMs = 900L),
            reading(recordId = "middle", timestampMs = 500L),
        )
        assertThat(WeightImportPolicy.newestFirst(readings).map { it.externalRecordId })
            .containsExactly("newest", "middle", "old").inOrder()
    }

    @Test
    fun tiesAreBrokenDeterministically() {
        // Two apps reporting the same instant must sort the same way every run, otherwise the
        // adopted value could flip between pulls.
        val a = reading(packageName = "com.a", recordId = "r", timestampMs = 500L)
        val b = reading(packageName = "com.b", recordId = "r", timestampMs = 500L)
        assertThat(WeightImportPolicy.newestFirst(listOf(b, a)))
            .isEqualTo(WeightImportPolicy.newestFirst(listOf(a, b)))
        assertThat(WeightImportPolicy.newestFirst(listOf(b, a)).first().sourcePackage)
            .isEqualTo("com.a")
    }

    // --- Realistic sequences ------------------------------------------------------------

    @Test
    fun aWeightTypedDuringOnboardingSurvivesTheFirstStalePull() {
        // The user finishes onboarding at t=1000 and types 70 kg. The scale's last sync was
        // three weeks ago at t=400. Adopting it would silently rewrite the profile.
        val onboardingAt = 1_000L
        val staleScaleReading = reading(timestampMs = 400L, weightKg = 82.5)
        val result = WeightImportPolicy.evaluate(
            reading = staleScaleReading,
            ownPackageName = ownPackage,
            currentWeightUpdatedAtMs = onboardingAt,
        )
        assertThat(result).isInstanceOf(WeightAdoption.Reject::class.java)
    }

    @Test
    fun aScaleReadingFromAfterOnboardingIsAdopted() {
        val onboardingAt = 1_000L
        val freshReading = reading(timestampMs = 1_500L, weightKg = 71.2)
        val result = WeightImportPolicy.evaluate(
            reading = freshReading,
            ownPackageName = ownPackage,
            currentWeightUpdatedAtMs = onboardingAt,
        )
        assertThat(result).isInstanceOf(WeightAdoption.Adopt::class.java)
    }

    @Test
    fun onlyTheNewestEligibleReadingInABatchWins() {
        // Pulling a 30-day window can return many readings. Adopting them in ascending order
        // would end on the newest, but adopting in descending order and stopping at the first
        // is the rule actually implemented; this pins that the newest is the one chosen.
        val readings = listOf(
            reading(recordId = "a", timestampMs = 100L, weightKg = 80.0),
            reading(recordId = "b", timestampMs = 300L, weightKg = 79.0),
            reading(recordId = "c", timestampMs = 200L, weightKg = 81.0),
        )
        val winner = WeightImportPolicy.newestFirst(readings).first()
        assertThat(winner.externalRecordId).isEqualTo("b")
        assertThat(winner.weightKg).isEqualTo(79.0)
    }

    // --- Deduplication key --------------------------------------------------------------

    @Test
    fun theLocalIdIsStableForTheSameOriginRecord() {
        val first = WeightImportPolicy.localIdFor("com.withings.wiscale", "abc-123")
        val second = WeightImportPolicy.localIdFor("com.withings.wiscale", "abc-123")
        assertThat(first).isEqualTo(second)
    }

    @Test
    fun differentOriginRecordsGetDifferentLocalIds() {
        val a = WeightImportPolicy.localIdFor("com.withings.wiscale", "abc-123")
        val b = WeightImportPolicy.localIdFor("com.withings.wiscale", "abc-124")
        val c = WeightImportPolicy.localIdFor("com.other.scale", "abc-123")
        assertThat(setOf(a, b, c)).hasSize(3)
    }

    @Test
    fun theLocalIdIsMarkedLocalOnlySoItIsNeverPushedBack() {
        // HealthRecordIds.localOnly keys off the hc_ prefix. If an imported row were treated as
        // ours, the next push would republish another app's weigh-in as an OpenTrack record.
        val id = WeightImportPolicy.localIdFor("com.withings.wiscale", "abc-123")
        assertThat(HealthRecordIds.localOnly(id)).isTrue()
        assertThat(id).startsWith("hc_")
    }

    @Test
    fun theLocalIdStaysASaneLength() {
        val id = WeightImportPolicy.localIdFor("a".repeat(200), "b".repeat(200))
        assertThat(id.length).isEqualTo("hc_w_".length + 24)
    }
}
