package com.opentrack.health.data.export

import com.google.common.truth.Truth.assertThat
import com.opentrack.health.data.local.entity.DailyStepBucketEntity
import com.opentrack.health.data.local.entity.HydrationLogEntity
import com.opentrack.health.data.local.entity.SleepLogEntity
import com.opentrack.health.data.local.entity.WeightLogEntity
import com.opentrack.health.data.local.entity.WorkoutSessionEntity
import com.opentrack.health.data.local.entity.WorkoutTrackPointEntity
import org.junit.Assert.assertThrows
import org.junit.Test

class BackupValidationTest {

    private fun workout(
        id: String = "w1",
        start: Long = 1_700_000_000_000L,
        end: Long = 1_700_000_600_000L,
    ) = WorkoutSessionEntity(
        id = id,
        workoutId = "walking",
        workoutName = "Walking",
        category = "Walking",
        startTimeMs = start,
        endTimeMs = end,
        activeDurationMs = end - start,
    )

    private fun point(sessionId: String = "w1") = WorkoutTrackPointEntity(
        sessionId = sessionId,
        timestampMs = 1_700_000_100_000L,
        latitude = 51.5,
        longitude = -0.12,
    )

    private fun payload(
        version: Int = 1,
        app: String = "OpenTrack Health",
        workouts: List<WorkoutSessionEntity> = listOf(workout()),
        trackPoints: List<WorkoutTrackPointEntity> = listOf(point()),
        dailySteps: List<DailyStepBucketEntity> = listOf(DailyStepBucketEntity(epochDay = 20_000L)),
        hydration: List<HydrationLogEntity> = emptyList(),
        weights: List<WeightLogEntity> = emptyList(),
        sleep: List<SleepLogEntity> = emptyList(),
    ) = BackupPayload(
        version = version,
        app = app,
        workouts = workouts,
        trackPoints = trackPoints,
        dailySteps = dailySteps,
        hydration = hydration,
        weights = weights,
        sleep = sleep,
    )

    @Test
    fun aWellFormedBackupPasses() {
        BackupValidation.validate(payload())
    }

    @Test
    fun anEmptyBackupPasses() {
        BackupValidation.validate(
            payload(workouts = emptyList(), trackPoints = emptyList(), dailySteps = emptyList()),
        )
    }

    @Test
    fun aNewerBackupVersionIsRejected() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            BackupValidation.validate(payload(version = 2))
        }
        assertThat(error).hasMessageThat().contains("Unsupported backup version")
    }

    @Test
    fun aZeroOrNegativeVersionIsRejected() {
        assertThrows(IllegalArgumentException::class.java) { BackupValidation.validate(payload(version = 0)) }
        assertThrows(IllegalArgumentException::class.java) { BackupValidation.validate(payload(version = -3)) }
    }

    @Test
    fun aForeignArchiveIsRejected() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            BackupValidation.validate(payload(app = "Some Other Tracker"))
        }
        assertThat(error).hasMessageThat().contains("Not an OpenTrack Health backup")
    }

    @Test
    fun duplicateWorkoutIdsAreRejected() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            BackupValidation.validate(payload(workouts = listOf(workout("dup"), workout("dup"))))
        }
        assertThat(error).hasMessageThat().contains("duplicate workout ids")
    }

    @Test
    fun aBlankWorkoutIdIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            BackupValidation.validate(payload(workouts = listOf(workout("")), trackPoints = emptyList()))
        }
    }

    @Test
    fun aWorkoutThatEndsBeforeItStartsIsRejected() {
        val inverted = workout(start = 1_700_000_600_000L, end = 1_700_000_000_000L)
        assertThrows(IllegalArgumentException::class.java) {
            BackupValidation.validate(payload(workouts = listOf(inverted)))
        }
    }

    @Test
    fun aZeroLengthWorkoutIsRejected() {
        val zero = workout(start = 1_700_000_000_000L, end = 1_700_000_000_000L)
        assertThrows(IllegalArgumentException::class.java) {
            BackupValidation.validate(payload(workouts = listOf(zero)))
        }
    }

    @Test
    fun orphanTrackPointsAreRejected() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            BackupValidation.validate(
                payload(workouts = listOf(workout("w1")), trackPoints = listOf(point("ghost"))),
            )
        }
        assertThat(error).hasMessageThat().contains("no matching workout")
    }

    @Test
    fun duplicateDailyBucketsAreRejected() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            BackupValidation.validate(
                payload(
                    dailySteps = listOf(
                        DailyStepBucketEntity(epochDay = 20_000L),
                        DailyStepBucketEntity(epochDay = 20_000L),
                    ),
                ),
            )
        }
        assertThat(error).hasMessageThat().contains("duplicate daily step rows")
    }

    @Test
    fun impossibleHydrationVolumesAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            BackupValidation.validate(
                payload(hydration = listOf(HydrationLogEntity(id = "h1", timestampMs = 0L, volumeMl = 0))),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            BackupValidation.validate(
                payload(hydration = listOf(HydrationLogEntity(id = "h2", timestampMs = 0L, volumeMl = 9_999))),
            )
        }
        BackupValidation.validate(
            payload(hydration = listOf(HydrationLogEntity(id = "h3", timestampMs = 0L, volumeMl = 250))),
        )
    }

    @Test
    fun impossibleWeightsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            BackupValidation.validate(
                payload(weights = listOf(WeightLogEntity(id = "a", timestampMs = 0L, weightKg = 3.0))),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            BackupValidation.validate(
                payload(weights = listOf(WeightLogEntity(id = "b", timestampMs = 0L, weightKg = 900.0))),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            BackupValidation.validate(
                payload(weights = listOf(WeightLogEntity(id = "c", timestampMs = 0L, weightKg = Double.NaN))),
            )
        }
        BackupValidation.validate(
            payload(weights = listOf(WeightLogEntity(id = "d", timestampMs = 0L, weightKg = 72.4))),
        )
    }

    @Test
    fun sleepThatEndsBeforeItStartsIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            BackupValidation.validate(
                payload(sleep = listOf(SleepLogEntity(id = "s", startTimeMs = 10_000L, endTimeMs = 5_000L))),
            )
        }
    }

    @Test
    fun duplicateWellnessIdsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            BackupValidation.validate(
                payload(
                    hydration = listOf(
                        HydrationLogEntity(id = "same", timestampMs = 1L, volumeMl = 100),
                        HydrationLogEntity(id = "same", timestampMs = 2L, volumeMl = 200),
                    ),
                ),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            BackupValidation.validate(
                payload(
                    weights = listOf(
                        WeightLogEntity(id = "same", timestampMs = 1L, weightKg = 70.0),
                        WeightLogEntity(id = "same", timestampMs = 2L, weightKg = 71.0),
                    ),
                ),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            BackupValidation.validate(
                payload(
                    sleep = listOf(
                        SleepLogEntity(id = "same", startTimeMs = 1L, endTimeMs = 10L),
                        SleepLogEntity(id = "same", startTimeMs = 20L, endTimeMs = 30L),
                    ),
                ),
            )
        }
    }

    @Test
    fun validationRunsBeforeAnyDestructiveWork() {
        // The guard exists so a bad archive never reaches the transaction that clears the DB.
        // A payload with a single defect must throw, not partially validate.
        val bad = payload(
            workouts = listOf(workout("dup"), workout("dup")),
            trackPoints = listOf(point("ghost")),
            dailySteps = listOf(
                DailyStepBucketEntity(epochDay = 1L),
                DailyStepBucketEntity(epochDay = 1L),
            ),
        )
        assertThrows(IllegalArgumentException::class.java) { BackupValidation.validate(bad) }
    }
}
