package com.opentrack.health.domain.detection

import com.google.common.truth.Truth.assertThat
import com.opentrack.health.domain.model.ActivityKind
import com.opentrack.health.domain.model.DetectionMode
import com.opentrack.health.domain.model.SensorSettings
import kotlinx.serialization.json.Json
import org.junit.Test

/**
 * The decision layer that keeps a phone on a scooter or motorbike from being recorded as a
 * cycling workout. Every rule is expressed as a pure timeline here so the thresholds can be
 * changed with confidence instead of by riding around in traffic.
 */
class AutoDetectionPolicyTest {

    private companion object {
        const val T0 = 1_000_000L
        const val MINUTE = 60_000L
        const val KMH_20 = 20_000.0 / 3_600.0
        const val KMH_45 = 45_000.0 / 3_600.0
        val legacyJson = Json { ignoreUnknownKeys = true }
    }

    private fun abortInput(
        startMs: Long,
        nowMs: Long,
        speedMps: Double? = null,
        kind: ActivityKind = ActivityKind.CYCLE,
        autoStarted: Boolean = true,
        vehicleConfidence: Int? = null,
        grade: MotionGrade = MotionGrade.UNKNOWN,
    ) = AutoAbortInput(
        nowMs = nowMs,
        autoStarted = autoStarted,
        workoutStartMs = startMs,
        activityKind = kind,
        vehicleConfidence = vehicleConfidence,
        gpsSpeedMps = speedMps,
        grade = grade,
    )

    // ---- 1. IN_VEHICLE report vetoes the batch and starts a five-minute cooldown ---------------

    @Test
    fun vehicleAtThirtyPercentVetoesBicycleAtEightyPercentAndStartsFiveMinuteCooldown() {
        val batch = listOf(
            WeightedActivity(DetectedMovement.IN_VEHICLE, 30),
            WeightedActivity(DetectedMovement.CYCLING, 80),
        )
        assertThat(AutoDetectionPolicy.hasVehicleReport(batch)).isTrue()
        assertThat(AutoDetectionPolicy.candidateFromBatch(batch)).isNull()

        val evaluation = AutoDetectionPolicy.evaluateBatch(batch, T0, cooldownUntilMs = 0L)
        assertThat(evaluation.vehicleReport).isTrue()
        assertThat(evaluation.candidate).isNull()
        assertThat(evaluation.cooldownUntilMs).isEqualTo(T0 + 5 * MINUTE)
        assertThat(AutoDetectionPolicy.isInVehicleCooldown(evaluation.cooldownUntilMs, T0)).isTrue()
        assertThat(AutoDetectionPolicy.isInVehicleCooldown(evaluation.cooldownUntilMs, T0 + 5 * MINUTE - 1)).isTrue()
        assertThat(AutoDetectionPolicy.isInVehicleCooldown(evaluation.cooldownUntilMs, T0 + 5 * MINUTE)).isFalse()
    }

    @Test
    fun vehicleConfidenceThresholdIsTwentyFivePercent() {
        assertThat(AutoDetectionPolicy.isVehicleReport(24)).isFalse()
        assertThat(AutoDetectionPolicy.isVehicleReport(25)).isTrue()
        assertThat(
            AutoDetectionPolicy.evaluateBatch(
                listOf(WeightedActivity(DetectedMovement.IN_VEHICLE, 24)),
                T0,
                0L,
            ).vehicleReport,
        ).isFalse()
        val atThreshold = AutoDetectionPolicy.evaluateBatch(
            listOf(WeightedActivity(DetectedMovement.IN_VEHICLE, 25)),
            T0,
            0L,
        )
        assertThat(atThreshold.vehicleReport).isTrue()
        assertThat(atThreshold.cooldownUntilMs).isEqualTo(T0 + 5 * MINUTE)
    }

    // ---- 2. Slow traffic jam: a bicycle report two minutes later is still blocked --------------

    @Test
    fun bicycleReportTwoMinutesAfterVehicleIsStillBlockedByCooldown() {
        val veto = AutoDetectionPolicy.evaluateBatch(
            listOf(WeightedActivity(DetectedMovement.IN_VEHICLE, 30)),
            T0,
            cooldownUntilMs = 0L,
        )
        val twoMinutesLater = T0 + 2 * MINUTE
        val batch = listOf(
            WeightedActivity(DetectedMovement.CYCLING, 90),
            WeightedActivity(DetectedMovement.IN_VEHICLE, 0),
        )
        val later = AutoDetectionPolicy.evaluateBatch(batch, twoMinutesLater, veto.cooldownUntilMs)
        // The batch itself looks like a confident bicycle ride...
        assertThat(later.vehicleReport).isFalse()
        assertThat(later.candidate).isEqualTo(DetectedMovement.CYCLING)
        // ...but the five-minute cooldown still refuses to open a candidate for it.
        val sensors = SensorSettings(autoDetectCycling = true)
        assertThat(
            AutoDetectionPolicy.gateRejection(
                DetectedMovement.CYCLING,
                sensors,
                later.cooldownUntilMs,
                twoMinutesLater,
            ),
        ).isEqualTo(CandidateRejection.VEHICLE_COOLDOWN)
        assertThat(
            AutoDetectionPolicy.gateRejection(
                DetectedMovement.CYCLING,
                sensors,
                later.cooldownUntilMs,
                T0 + 5 * MINUTE - 1,
            ),
        ).isEqualTo(CandidateRejection.VEHICLE_COOLDOWN)
        assertThat(
            AutoDetectionPolicy.gateRejection(
                DetectedMovement.CYCLING,
                sensors,
                later.cooldownUntilMs,
                T0 + 5 * MINUTE,
            ),
        ).isNull()
    }

    @Test
    fun repeatedVehicleReportsRestartTheCooldownFromTheLatestReport() {
        val first = AutoDetectionPolicy.evaluateBatch(
            listOf(WeightedActivity(DetectedMovement.IN_VEHICLE, 80)),
            T0,
            0L,
        )
        val second = AutoDetectionPolicy.evaluateBatch(
            listOf(WeightedActivity(DetectedMovement.IN_VEHICLE, 80)),
            T0 + 2 * MINUTE,
            first.cooldownUntilMs,
        )
        assertThat(second.cooldownUntilMs).isEqualTo(T0 + 7 * MINUTE)
    }

    // ---- Bicycle confidence gate ---------------------------------------------------------------

    @Test
    fun bicycleNeedsSeventyFivePercentAndLessThanFifteenPercentVehicleInTheSameBatch() {
        fun cycling(vararg entries: Pair<DetectedMovement, Int>) =
            AutoDetectionPolicy.candidateFromBatch(entries.map { WeightedActivity(it.first, it.second) })

        assertThat(cycling(DetectedMovement.CYCLING to 75)).isEqualTo(DetectedMovement.CYCLING)
        assertThat(cycling(DetectedMovement.CYCLING to 74)).isNull()
        assertThat(
            cycling(DetectedMovement.CYCLING to 80, DetectedMovement.IN_VEHICLE to 14),
        ).isEqualTo(DetectedMovement.CYCLING)
        assertThat(
            cycling(DetectedMovement.CYCLING to 80, DetectedMovement.IN_VEHICLE to 15),
        ).isNull()
        // 24% vehicle is below the veto threshold but still too ambiguous for cycling.
        assertThat(
            cycling(DetectedMovement.CYCLING to 80, DetectedMovement.IN_VEHICLE to 24),
        ).isNull()
        assertThat(
            cycling(DetectedMovement.CYCLING to 80, DetectedMovement.IN_VEHICLE to 25),
        ).isNull()
    }

    @Test
    fun walkingAndRunningBatchesAreCandidatesWhenTheyAreTheTopActivity() {
        assertThat(
            AutoDetectionPolicy.candidateFromBatch(
                listOf(
                    WeightedActivity(DetectedMovement.WALKING, 80),
                    WeightedActivity(DetectedMovement.STILL, 20),
                ),
            ),
        ).isEqualTo(DetectedMovement.WALKING)
        assertThat(
            AutoDetectionPolicy.candidateFromBatch(
                listOf(
                    WeightedActivity(DetectedMovement.RUNNING, 85),
                    WeightedActivity(DetectedMovement.WALKING, 15),
                ),
            ),
        ).isEqualTo(DetectedMovement.RUNNING)
        assertThat(
            AutoDetectionPolicy.candidateFromBatch(
                listOf(WeightedActivity(DetectedMovement.STILL, 90)),
            ),
        ).isNull()
        assertThat(
            AutoDetectionPolicy.candidateFromBatch(
                listOf(WeightedActivity(DetectedMovement.WALKING, 0)),
            ),
        ).isNull()
        assertThat(AutoDetectionPolicy.candidateFromBatch(emptyList())).isNull()
    }

    // ---- 3. Ghost steps and impossible walking speed -------------------------------------------

    @Test
    fun ghostStepsAtTwentyFiveStepsPerMinuteAreRejected() {
        val ghost = CandidateKinematics(
            gpsSpeedMps = 1.4,
            gpsAccuracyM = 8.0,
            stepCadenceSpm = 25.0,
        )
        assertThat(AutoDetectionPolicy.kinematicsRejection(DetectedMovement.WALKING, ghost))
            .isEqualTo(CandidateRejection.LOW_CADENCE)
        assertThat(AutoDetectionPolicy.isCandidateAllowed(DetectedMovement.WALKING, ghost)).isFalse()
        // Boundary: 55 spm is accepted, anything lower is not.
        assertThat(
            AutoDetectionPolicy.kinematicsRejection(
                DetectedMovement.WALKING,
                CandidateKinematics(stepCadenceSpm = 54.9),
            ),
        ).isEqualTo(CandidateRejection.LOW_CADENCE)
        assertThat(
            AutoDetectionPolicy.kinematicsRejection(
                DetectedMovement.WALKING,
                CandidateKinematics(stepCadenceSpm = 55.0),
            ),
        ).isNull()
    }

    @Test
    fun walkingAtTwentyKilometresPerHourIsRejected() {
        val driving = CandidateKinematics(
            gpsSpeedMps = KMH_20,
            gpsAccuracyM = 10.0,
            stepCadenceSpm = 160.0,
        )
        assertThat(AutoDetectionPolicy.kinematicsRejection(DetectedMovement.WALKING, driving))
            .isEqualTo(CandidateRejection.SPEED_TOO_HIGH)
        assertThat(
            AutoDetectionPolicy.kinematicsRejection(
                DetectedMovement.WALKING,
                CandidateKinematics(gpsSpeedMps = 2.5, gpsAccuracyM = 10.0),
            ),
        ).isNull()
        assertThat(
            AutoDetectionPolicy.kinematicsRejection(
                DetectedMovement.WALKING,
                CandidateKinematics(gpsSpeedMps = 2.51, gpsAccuracyM = 10.0),
            ),
        ).isEqualTo(CandidateRejection.SPEED_TOO_HIGH)
        // An inaccurate fix is not trusted, so it cannot reject an otherwise plausible walk.
        assertThat(
            AutoDetectionPolicy.kinematicsRejection(
                DetectedMovement.WALKING,
                CandidateKinematics(gpsSpeedMps = 8.0, gpsAccuracyM = 31.0),
            ),
        ).isNull()
        // Missing inputs never reject.
        assertThat(
            AutoDetectionPolicy.kinematicsRejection(DetectedMovement.WALKING, CandidateKinematics()),
        ).isNull()
    }

    @Test
    fun runningNeedsSixMetresPerSecondAtMostAndAtLeastOneHundredTwentyStepsPerMinute() {
        assertThat(
            AutoDetectionPolicy.kinematicsRejection(
                DetectedMovement.RUNNING,
                CandidateKinematics(gpsSpeedMps = 6.0, gpsAccuracyM = 12.0, stepCadenceSpm = 120.0),
            ),
        ).isNull()
        assertThat(
            AutoDetectionPolicy.kinematicsRejection(
                DetectedMovement.RUNNING,
                CandidateKinematics(gpsSpeedMps = 6.1, gpsAccuracyM = 12.0, stepCadenceSpm = 160.0),
            ),
        ).isEqualTo(CandidateRejection.SPEED_TOO_HIGH)
        assertThat(
            AutoDetectionPolicy.kinematicsRejection(
                DetectedMovement.RUNNING,
                CandidateKinematics(gpsSpeedMps = 4.0, gpsAccuracyM = 12.0, stepCadenceSpm = 119.0),
            ),
        ).isEqualTo(CandidateRejection.LOW_CADENCE)
    }

    @Test
    fun cyclingRejectsSpeedsOverElevenMetresPerSecondAndMotorisedAcceleration() {
        assertThat(
            AutoDetectionPolicy.kinematicsRejection(
                DetectedMovement.CYCLING,
                CandidateKinematics(gpsSpeedMps = 11.0, gpsAccuracyM = 10.0),
            ),
        ).isNull()
        assertThat(
            AutoDetectionPolicy.kinematicsRejection(
                DetectedMovement.CYCLING,
                CandidateKinematics(gpsSpeedMps = 11.1, gpsAccuracyM = 10.0),
            ),
        ).isEqualTo(CandidateRejection.SPEED_TOO_HIGH)
        assertThat(
            AutoDetectionPolicy.kinematicsRejection(
                DetectedMovement.CYCLING,
                CandidateKinematics(sustainedAccelerationMps2 = 2.2),
            ),
        ).isNull()
        assertThat(
            AutoDetectionPolicy.kinematicsRejection(
                DetectedMovement.CYCLING,
                CandidateKinematics(sustainedAccelerationMps2 = 2.21),
            ),
        ).isEqualTo(CandidateRejection.ACCELERATION_TOO_HIGH)

        val braking = AutoDetectionPolicy.sustainedAccelerationMps2(
            listOf(SpeedSample(0L, 8.0), SpeedSample(1_000L, 6.0), SpeedSample(2_000L, 4.0)),
        )
        assertThat(braking).isWithin(1e-9).of(-2.0)
        val scooterLaunch = AutoDetectionPolicy.sustainedAccelerationMps2(
            listOf(SpeedSample(0L, 0.0), SpeedSample(1_000L, 2.5), SpeedSample(2_000L, 5.0)),
        )
        assertThat(scooterLaunch).isWithin(1e-9).of(2.5)
        assertThat(
            AutoDetectionPolicy.kinematicsRejection(
                DetectedMovement.CYCLING,
                CandidateKinematics(sustainedAccelerationMps2 = scooterLaunch),
            ),
        ).isEqualTo(CandidateRejection.ACCELERATION_TOO_HIGH)
        // A pair of samples closer than two seconds is not sustained acceleration.
        assertThat(
            AutoDetectionPolicy.sustainedAccelerationMps2(
                listOf(SpeedSample(0L, 0.0), SpeedSample(1_999L, 6.0)),
            ),
        ).isNull()
    }

    // ---- 4. Auto-started sessions abort within the first five minutes; manual never does ------

    @Test
    fun autoStartedCyclingAtFortyFiveKilometresPerHourForTenSecondsIsAborted() {
        val start = T0
        val first = AutoDetectionPolicy.evaluateAutoAbort(
            abortInput(start, start, speedMps = KMH_45),
        )
        assertThat(first.abortReason).isNull()
        assertThat(first.state.highSpeedSinceMs).isEqualTo(start)

        val tooEarly = AutoDetectionPolicy.evaluateAutoAbort(
            abortInput(start, start + 7_999L, speedMps = KMH_45),
            first.state,
        )
        assertThat(tooEarly.abortReason).isNull()

        val aborted = AutoDetectionPolicy.evaluateAutoAbort(
            abortInput(start, start + 10_000L, speedMps = KMH_45),
            tooEarly.state,
        )
        assertThat(aborted.abortReason).isEqualTo(AutoAbortReason.VEHICLE_SPEED)
    }

    @Test
    fun manualCyclingAtFortyFiveKilometresPerHourIsNeverAborted() {
        val start = T0
        var state = AutoAbortState()
        for (offset in listOf(0L, 4_000L, 8_000L, 10_000L, 20_000L)) {
            val result = AutoDetectionPolicy.evaluateAutoAbort(
                abortInput(start, start + offset, speedMps = KMH_45, autoStarted = false),
                state,
            )
            assertThat(result.abortReason).isNull()
            state = result.state
            assertThat(state.monitoring).isFalse()
        }
        val vehicleReport = AutoDetectionPolicy.evaluateAutoAbort(
            abortInput(
                start,
                start + 1_000L,
                speedMps = KMH_45,
                autoStarted = false,
                vehicleConfidence = 100,
            ),
        )
        assertThat(vehicleReport.abortReason).isNull()
    }

    @Test
    fun autoStartedCyclingIsAbortedImmediatelyOnSixtyPercentVehicleConfidence() {
        val start = T0
        val reported = AutoDetectionPolicy.evaluateAutoAbort(
            abortInput(start, start + 1_000L, vehicleConfidence = 60),
        )
        assertThat(reported.abortReason).isEqualTo(AutoAbortReason.VEHICLE)
        val below = AutoDetectionPolicy.evaluateAutoAbort(
            abortInput(start, start + 1_000L, vehicleConfidence = 59),
        )
        assertThat(below.abortReason).isNull()
    }

    @Test
    fun autoStartedWalkingOverFourMetresPerSecondForEightSecondsIsAborted() {
        val start = T0
        val atExactlyFour = AutoDetectionPolicy.evaluateAutoAbort(
            abortInput(start, start, speedMps = 4.0, kind = ActivityKind.WALK),
        )
        assertThat(atExactlyFour.abortReason).isNull()
        val started = AutoDetectionPolicy.evaluateAutoAbort(
            abortInput(start, start, speedMps = 4.5, kind = ActivityKind.WALK),
        )
        assertThat(started.abortReason).isNull()
        val aborted = AutoDetectionPolicy.evaluateAutoAbort(
            abortInput(start, start + 8_000L, speedMps = 4.5, kind = ActivityKind.WALK),
            started.state,
        )
        assertThat(aborted.abortReason).isEqualTo(AutoAbortReason.WALKING_SPEED)
        // The same speed in a cycling workout is not a walking-speed violation.
        val cycling = AutoDetectionPolicy.evaluateAutoAbort(
            abortInput(start, start, speedMps = 4.5, kind = ActivityKind.CYCLE),
        )
        val later = AutoDetectionPolicy.evaluateAutoAbort(
            abortInput(start, start + 8_000L, speedMps = 4.5, kind = ActivityKind.CYCLE),
            cycling.state,
        )
        assertThat(later.abortReason).isNull()
    }

    @Test
    fun highSpeedOnADownhillIsAllowedButFlatUphillAndUnknownAreAborted() {
        val start = T0
        val downhill = AutoDetectionPolicy.evaluateAutoAbort(
            abortInput(start, start, speedMps = 15.0, grade = MotionGrade.DOWNHILL),
        )
        val downhillLater = AutoDetectionPolicy.evaluateAutoAbort(
            abortInput(start, start + 10_000L, speedMps = 15.0, grade = MotionGrade.DOWNHILL),
            downhill.state,
        )
        assertThat(downhillLater.abortReason).isNull()

        listOf(MotionGrade.FLAT, MotionGrade.UPHILL, MotionGrade.UNKNOWN).forEach { grade ->
            val first = AutoDetectionPolicy.evaluateAutoAbort(
                abortInput(start, start, speedMps = 12.0, grade = grade),
            )
            val second = AutoDetectionPolicy.evaluateAutoAbort(
                abortInput(start, start + 8_000L, speedMps = 12.0, grade = grade),
                first.state,
            )
            assertThat(second.abortReason).isEqualTo(AutoAbortReason.VEHICLE_SPEED)
        }
    }

    @Test
    fun sustainedSpeedMustBeContinuousAndInsideTheFiveMinuteWindow() {
        val start = T0
        val first = AutoDetectionPolicy.evaluateAutoAbort(abortInput(start, start, speedMps = 12.5))
        val slowed = AutoDetectionPolicy.evaluateAutoAbort(
            abortInput(start, start + 5_000L, speedMps = 2.0),
            first.state,
        )
        assertThat(slowed.abortReason).isNull()
        assertThat(slowed.state.highSpeedSinceMs).isNull()
        val restarted = AutoDetectionPolicy.evaluateAutoAbort(
            abortInput(start, start + 6_000L, speedMps = 12.5),
            slowed.state,
        )
        assertThat(restarted.state.highSpeedSinceMs).isEqualTo(start + 6_000L)
        val sevenSeconds = AutoDetectionPolicy.evaluateAutoAbort(
            abortInput(start, start + 13_000L, speedMps = 12.5),
            restarted.state,
        )
        assertThat(sevenSeconds.abortReason).isNull()
        val eightSeconds = AutoDetectionPolicy.evaluateAutoAbort(
            abortInput(start, start + 14_000L, speedMps = 12.5),
            sevenSeconds.state,
        )
        assertThat(eightSeconds.abortReason).isEqualTo(AutoAbortReason.VEHICLE_SPEED)

        // Past five minutes the guard has closed and no longer aborts.
        val afterWindow = AutoDetectionPolicy.evaluateAutoAbort(
            abortInput(start, start + 5 * MINUTE + 1, speedMps = 20.0),
        )
        assertThat(afterWindow.abortReason).isNull()
        assertThat(afterWindow.state.monitoring).isFalse()
    }

    @Test
    fun gradeClassificationUsesAltitudeOverHorizontalDistance() {
        assertThat(AutoDetectionPolicy.gradeOf(5.0, 100.0)).isEqualTo(MotionGrade.UPHILL)
        assertThat(AutoDetectionPolicy.gradeOf(-5.0, 100.0)).isEqualTo(MotionGrade.DOWNHILL)
        assertThat(AutoDetectionPolicy.gradeOf(1.0, 100.0)).isEqualTo(MotionGrade.FLAT)
        assertThat(AutoDetectionPolicy.gradeOf(5.0, 4.9)).isEqualTo(MotionGrade.UNKNOWN)
        assertThat(AutoDetectionPolicy.gradeOf(null, 100.0)).isEqualTo(MotionGrade.UNKNOWN)
        assertThat(AutoDetectionPolicy.gradeOf(5.0, null)).isEqualTo(MotionGrade.UNKNOWN)
    }

    // ---- 5. Per-activity toggles and Suggest versus Auto-start --------------------------------

    @Test
    fun defaultsEnableWalkingAndRunningAndKeepCyclingOff() {
        val sensors = SensorSettings()
        assertThat(sensors.autoDetectWalking).isTrue()
        assertThat(sensors.autoDetectRunning).isTrue()
        assertThat(sensors.autoDetectCycling).isFalse()
        assertThat(sensors.detectionMode).isEqualTo(DetectionMode.AUTO_START)

        assertThat(AutoDetectionPolicy.gateRejection(DetectedMovement.WALKING, sensors, 0L, T0)).isNull()
        assertThat(AutoDetectionPolicy.gateRejection(DetectedMovement.RUNNING, sensors, 0L, T0)).isNull()
        assertThat(AutoDetectionPolicy.gateRejection(DetectedMovement.CYCLING, sensors, 0L, T0))
            .isEqualTo(CandidateRejection.ACTIVITY_DISABLED)
    }

    @Test
    fun eachActivityToggleIsIndependent() {
        val onlyCycling = SensorSettings(
            autoDetectWalking = false,
            autoDetectRunning = false,
            autoDetectCycling = true,
        )
        assertThat(AutoDetectionPolicy.gateRejection(DetectedMovement.WALKING, onlyCycling, 0L, T0))
            .isEqualTo(CandidateRejection.ACTIVITY_DISABLED)
        assertThat(AutoDetectionPolicy.gateRejection(DetectedMovement.RUNNING, onlyCycling, 0L, T0))
            .isEqualTo(CandidateRejection.ACTIVITY_DISABLED)
        assertThat(AutoDetectionPolicy.gateRejection(DetectedMovement.CYCLING, onlyCycling, 0L, T0)).isNull()

        val walkingAndCycling = onlyCycling.copy(autoDetectWalking = true, autoDetectRunning = true)
        assertThat(AutoDetectionPolicy.gateRejection(DetectedMovement.WALKING, walkingAndCycling, 0L, T0)).isNull()
        assertThat(AutoDetectionPolicy.gateRejection(DetectedMovement.RUNNING, walkingAndCycling, 0L, T0)).isNull()
        assertThat(AutoDetectionPolicy.gateRejection(DetectedMovement.CYCLING, walkingAndCycling, 0L, T0)).isNull()

        assertThat(AutoDetectionPolicy.isActivityEnabled(DetectedMovement.STILL, walkingAndCycling)).isFalse()
        assertThat(AutoDetectionPolicy.isActivityEnabled(DetectedMovement.IN_VEHICLE, walkingAndCycling)).isFalse()
    }

    @Test
    fun disabledActivityWinsOverAnActiveCooldown() {
        // Either refusal blocks the candidate; the disabled toggle is the more permanent one.
        val result = AutoDetectionPolicy.gateRejection(
            DetectedMovement.CYCLING,
            SensorSettings(autoDetectCycling = false),
            cooldownUntilMs = T0 + 5 * MINUTE,
            nowMs = T0,
        )
        assertThat(result).isEqualTo(CandidateRejection.ACTIVITY_DISABLED)
    }

    @Test
    fun suggestModeNotifiesWhileAutoStartModeStartsRecording() {
        assertThat(AutoDetectionPolicy.promptAction(DetectionMode.SUGGEST, confirmed = false))
            .isEqualTo(CandidateAction.SUGGEST)
        assertThat(AutoDetectionPolicy.promptAction(DetectionMode.AUTO_START, confirmed = false))
            .isEqualTo(CandidateAction.START)
        // An explicit tap on Start from the suggestion is a confirmation, not another suggestion.
        assertThat(AutoDetectionPolicy.promptAction(DetectionMode.SUGGEST, confirmed = true))
            .isEqualTo(CandidateAction.START)
        assertThat(AutoDetectionPolicy.suggestionText(DetectedMovement.CYCLING))
            .isEqualTo("Looks like you're cycling — Start?")
        assertThat(AutoDetectionPolicy.suggestionText(DetectedMovement.WALKING))
            .isEqualTo("Looks like you're walking — Start?")
        assertThat(AutoDetectionPolicy.CANCELLED_NOTIFICATION_TEXT)
            .isEqualTo("Cancelled auto-detected workout (vehicle motion detected)")
    }

    @Test
    fun olderStoredSettingsDecodeWithTheNewDetectionDefaults() {
        val legacy = """
            {
              "usePlayServicesDetection": true,
              "autoDetectionEnabled": true,
              "minimumSustainedMinutes": 2,
              "autoPauseEnabled": true,
              "autoPauseDelaySeconds": 10,
              "autoEndMinutes": 10,
              "sensorOverride": "AUTO_FUSION",
              "pedometerEnabled": true,
              "gpsMinTimeMs": 1000,
              "gpsMinDistanceM": 1.0,
              "maxGpsAccuracyM": 35.0
            }
        """.trimIndent()
        val decoded = legacyJson.decodeFromString<SensorSettings>(legacy)
        assertThat(decoded.detectionMode).isEqualTo(DetectionMode.AUTO_START)
        assertThat(decoded.autoDetectWalking).isTrue()
        assertThat(decoded.autoDetectRunning).isTrue()
        assertThat(decoded.autoDetectCycling).isFalse()
    }
}
