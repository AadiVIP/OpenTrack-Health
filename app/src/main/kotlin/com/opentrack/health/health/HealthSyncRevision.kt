package com.opentrack.health.health

/**
 * The one arithmetic behind "editing a workout updates Health Connect instead of doing nothing".
 *
 * Health Connect treats an unchanged `clientRecordVersion` for an existing `clientRecordId` as
 * "no work to do" and silently keeps the old record. That is why a note edit, a type change or a
 * trim has to *raise* the version, and why every write must publish a version of at least 1 —
 * zero is not a version Health Connect will accept.
 *
 * Deterministic IDs plus this counter are what make an edit an in-place update rather than a
 * duplicate workout on the other side.
 */
object HealthSyncRevision {

    /** The lowest version Health Connect accepts. */
    const val MIN_VERSION = 1L

    /**
     * The version to publish for a stored revision.
     *
     * A session that has never been pushed stores 0; publishing `maxOf(0, 1) = 1` is the first
     * write. Anything higher is passed through untouched, so an old record keeps its history.
     */
    fun publishable(stored: Long): Long = maxOf(stored, MIN_VERSION)

    /**
     * The next stored revision after a content change.
     *
     * Strictly greater than both the stored value and [MIN_VERSION], so the very first edit of a
     * never-synced workout still produces a version Health Connect will accept — and produces a
     * different one from the initial push, which is what makes the edit land.
     */
    fun next(stored: Long): Long = publishable(stored) + 1L
}
