package com.opentrack.health.domain.engine

import java.security.MessageDigest

/**
 * A single weigh-in read from Health Connect that did not originate from this app.
 *
 * [sourcePackage] and [externalRecordId] together identify the writing app's record. Both are
 * kept so a re-sync can recognise a weigh-in it has already stored.
 */
data class ExternalWeightReading(
    val sourcePackage: String,
    val externalRecordId: String,
    val timestampMs: Long,
    val weightKg: Double,
)

/** Why a reading was accepted or rejected. Kept explicit so the pull can count each outcome. */
sealed interface WeightAdoption {
    data class Adopt(val reason: String) : WeightAdoption
    data class Reject(val reason: String) : WeightAdoption
}

/**
 * Pure decision logic for adopting a smart-scale weigh-in as the active profile weight.
 *
 * The rules exist to protect the user's own data:
 *  - A reading older than the weight the user already has must never win. Without this, the
 *    first pull would quietly replace a freshly typed weight with a three-week-old scale entry.
 *  - Only the newest eligible reading in a batch may be adopted; processing them in order
 *    would let an older entry in the same batch overwrite a newer one.
 *  - Values outside the physiological range are refused, because a scale that reports 0 kg or a
 *    half-paired BLE packet is common and would poison BMR and the hydration goal.
 */
object WeightImportPolicy {

    const val MIN_KG = 25.0
    const val MAX_KG = 350.0

    /**
     * Stable local id for an imported weigh-in, used as the Room primary key so a repeated
     * sync updates in place instead of inserting a duplicate.
     *
     * The `hc_` prefix is load-bearing: `HealthRecordIds.localOnly` keys off it, and the
     * Health Connect pusher skips every id it recognises as local-only. That is what prevents
     * another app's weigh-in being written back out as if OpenTrack had measured it.
     */
    fun localIdFor(sourcePackage: String, externalRecordId: String): String {
        val key = "$sourcePackage|$externalRecordId"
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
        val hash = digest.take(12).joinToString("") { "%02x".format(it) }
        return "hc_w_$hash"
    }

    fun isPlausible(weightKg: Double): Boolean = weightKg.isFinite() && weightKg in MIN_KG..MAX_KG

    /**
     * @param currentWeightUpdatedAtMs when the profile weight last changed, or 0 when unknown.
     */
    fun evaluate(
        reading: ExternalWeightReading,
        ownPackageName: String,
        currentWeightUpdatedAtMs: Long,
    ): WeightAdoption = when {
        reading.sourcePackage == ownPackageName ->
            WeightAdoption.Reject("Written by OpenTrack itself")
        !isPlausible(reading.weightKg) ->
            WeightAdoption.Reject("Weight ${reading.weightKg} kg is outside $MIN_KG..$MAX_KG kg")
        reading.timestampMs > currentWeightUpdatedAtMs ->
            WeightAdoption.Adopt("Newer than the current profile weight")
        else ->
            WeightAdoption.Reject("Older than the current profile weight")
    }

    /** Newest reading wins; ties are broken deterministically so a re-run is stable. */
    fun newestFirst(readings: List<ExternalWeightReading>): List<ExternalWeightReading> =
        readings.sortedWith(
            compareByDescending<ExternalWeightReading> { it.timestampMs }
                .thenBy { it.sourcePackage }
                .thenBy { it.externalRecordId },
        )
}
