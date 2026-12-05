package com.opentrack.health.health

import com.google.common.truth.Truth.assertThat
import com.opentrack.health.domain.engine.ElevationFilter
import com.opentrack.health.domain.engine.ElevationSource
import com.opentrack.health.domain.engine.WorkoutSplit
import org.junit.Test

/**
 * The Health Connect payload is the part a reviewer cannot see on the phone: a route whose
 * timestamps are not strictly ascending fails the whole insert, and a step window that overlaps
 * the passive bucket silently double-counts every walk. Both are tested here rather than
 * discovered in production.
 */
class HealthWorkoutMapperTest {

    private val sessionStart = 1_700_000_000_000L
    private val sessionEnd = sessionStart + 30 * 60 * 1_000L

    private fun session(
        start: Long = sessionStart,
        end: Long = sessionEnd,
        distance: Double = 3_000.0,
        steps: Long = 3_800L,
        countsSteps: Boolean = true,
        usesGps: Boolean = true,
        paused: Boolean = false,
        elevation: Double = 42.0,
    ) = HealthSessionInfo(
        startTimeMs = start,
        endTimeMs = end,
        activeDurationMs = end - start,
        distanceM = distance,
        steps = steps,
        countsSteps = countsSteps,
        usesGps = usesGps,
        paused = paused,
        elevationGainM = elevation,
    )

    private fun point(
        timeMs: Long,
        lat: Double = 51.5,
        lon: Double = -0.12,
        altitude: Double? = 30.0,
        accuracy: Double = 6.0,
        speed: Double = 1.4,
        distance: Double = 0.0,
        steps: Long = 0L,
    ) = HealthTrackPoint(
        timestampMs = timeMs,
        latitude = lat,
        longitude = lon,
        altitudeM = altitude,
        accuracyM = accuracy,
        speedMps = speed,
        cumulativeDistanceM = distance,
        cumulativeSteps = steps,
        activeElapsedMs = 0L,
    )

    /** A steady 1.4 m/s walk, one point every two seconds. */
    private fun track(
        points: Int = 900,
        start: Long = sessionStart,
        stepMs: Long = 2_000L,
    ): List<HealthTrackPoint> {
        var distance = 0.0
        var steps = 0L
        return (0 until points).map { i ->
            distance += 1.4 * (stepMs / 1000.0)
            steps += 3
            HealthTrackPoint(
                timestampMs = start + i * stepMs,
                latitude = 51.5 + distance / 111_320.0,
                longitude = -0.12,
                altitudeM = 30.0 + 10.0 * kotlin.math.sin(i / 90.0),
                accuracyM = 6.0,
                speedMps = 1.4,
                cumulativeDistanceM = distance,
                cumulativeSteps = steps,
                activeElapsedMs = i * stepMs,
            )
        }
    }

    private fun split(index: Int, distance: Double, duration: Long) = WorkoutSplit(
        index = index,
        distanceM = distance,
        durationMs = duration,
        paceSecPerKm = 700.0,
        elevationDeltaM = 3.0,
        isPartial = false,
    )

    // ------------------------------------------------------------------ route

    @Test
    fun routeTimestampsAreStrictlyAscending() {
        val route = HealthWorkoutMapper.buildRoute(track(), session())

        assertThat(route).isNotEmpty()
        route.zipWithNext().forEach { (a, b) ->
            assertThat(b.timeMs).isGreaterThan(a.timeMs)
        }
    }

    @Test
    fun duplicateTimestampsAreDropped() {
        val points = listOf(
            point(sessionStart + 1_000L),
            point(sessionStart + 1_000L),
            point(sessionStart + 3_000L),
        )
        val route = HealthWorkoutMapper.buildRoute(points, session())

        assertThat(route).hasSize(2)
        assertThat(route.map { it.timeMs }).containsExactly(sessionStart + 1_000L, sessionStart + 3_000L).inOrder()
    }

    @Test
    fun outOfOrderPointsAreSortedAndClampedToTheSession() {
        val points = listOf(
            point(sessionStart + 5_000L),
            point(sessionStart - 60_000L), // before the session
            point(sessionEnd + 60_000L), // after the session
            point(sessionStart + 2_000L),
        )
        val route = HealthWorkoutMapper.buildRoute(points, session())

        assertThat(route.map { it.timeMs })
            .containsExactly(sessionStart + 2_000L, sessionStart + 5_000L)
            .inOrder()
        route.forEach {
            assertThat(it.timeMs).isAtLeast(sessionStart)
            assertThat(it.timeMs).isAtMost(sessionEnd)
        }
    }

    @Test
    fun routeIsDecimatedUnderTheBinderBudget() {
        val huge = track(points = 8_000, stepMs = 250L)
        val route = HealthWorkoutMapper.buildRoute(huge, session())

        assertThat(route.size).isAtMost(HealthWorkoutMapper.MAX_ROUTE_POINTS)
        // The ends must survive decimation: they define the map extent. The track runs past the
        // session window, so the ends are the clamped window boundaries, not the track's own.
        assertThat(route.first().timeMs).isEqualTo(sessionStart)
        assertThat(route.last().timeMs).isEqualTo(sessionEnd)
    }

    @Test
    fun invalidCoordinatesAreFilteredOut() {
        val points = listOf(
            point(sessionStart + 1_000L, lat = 91.0),
            point(sessionStart + 3_000L, lon = 200.0),
            point(sessionStart + 5_000L, lat = 51.5),
        )
        val route = HealthWorkoutMapper.buildRoute(points, session())

        assertThat(route).hasSize(1)
        assertThat(route.single().latitude).isEqualTo(51.5)
    }

    @Test
    fun nonsensicalAltitudeIsDroppedButThePointSurvives() {
        val points = listOf(
            point(sessionStart + 1_000L, altitude = -9999.0),
            point(sessionStart + 3_000L, altitude = 30.0),
        )
        val route = HealthWorkoutMapper.buildRoute(points, session())

        assertThat(route).hasSize(2)
        assertThat(route.first().altitudeM).isNull()
        assertThat(route.last().altitudeM).isEqualTo(30.0)
    }

    @Test
    fun routeIsEmptyWithoutGpsPermission() {
        val payload = HealthWorkoutMapper.build(
            session = session(),
            points = track(),
            splits = emptyList(),
            routeGranted = false,
            stepsGranted = true,
            cadenceGranted = true,
            speedGranted = true,
        )

        assertThat(payload.route).isEmpty()
        // The other payloads must still be there: refusing routes is not refusing the workout.
        assertThat(payload.speedSamples).isNotEmpty()
        assertThat(payload.cadenceSamples).isNotEmpty()
    }

    @Test
    fun routeIsEmptyForANonGpsWorkout() {
        val payload = HealthWorkoutMapper.build(
            session = session(usesGps = false),
            points = track(),
            splits = emptyList(),
            routeGranted = true,
            stepsGranted = true,
            cadenceGranted = true,
            speedGranted = true,
        )

        assertThat(payload.route).isEmpty()
    }

    // ------------------------------------------------------------------ laps

    @Test
    fun lapsFollowTheSplitsAndStayInsideTheSession() {
        val splits = listOf(
            split(1, 1_000.0, 11 * 60 * 1_000L),
            split(2, 1_000.0, 12 * 60 * 1_000L),
            split(3, 1_000.0, 13 * 60 * 1_000L),
        )
        val laps = HealthWorkoutMapper.buildLaps(splits, session())

        assertThat(laps).hasSize(3)
        assertThat(laps.first().startTimeMs).isEqualTo(sessionStart)
        laps.forEach {
            assertThat(it.endTimeMs).isGreaterThan(it.startTimeMs)
            assertThat(it.startTimeMs).isAtLeast(sessionStart)
            assertThat(it.endTimeMs).isAtMost(sessionEnd)
        }
        // Contiguous: each lap starts exactly where the previous one ended.
        laps.zipWithNext().forEach { (a, b) -> assertThat(b.startTimeMs).isEqualTo(a.endTimeMs) }
        assertThat(laps.map { it.lengthM }).containsExactly(1_000.0, 1_000.0, 1_000.0).inOrder()
    }

    @Test
    fun lapsAreClampedWhenSplitsOverrunTheSession() {
        // 20 minutes of splits inside a 10-minute session.
        val splits = listOf(
            split(1, 1_000.0, 10 * 60 * 1_000L),
            split(2, 1_000.0, 10 * 60 * 1_000L),
        )
        val short = session(end = sessionStart + 10 * 60 * 1_000L)
        val laps = HealthWorkoutMapper.buildLaps(splits, short)

        laps.forEach { assertThat(it.endTimeMs).isAtMost(short.endTimeMs) }
        // The second lap collapses to zero length and is therefore dropped rather than emitted.
        assertThat(laps).hasSize(1)
    }

    @Test
    fun tinyTrailingLapIsDropped() {
        val splits = listOf(
            split(1, 1_000.0, 10 * 60 * 1_000L),
            split(2, 4.0, 3_000L),
        )
        val laps = HealthWorkoutMapper.buildLaps(splits, session())

        assertThat(laps).hasSize(1)
    }

    @Test
    fun noLapsForAReversedSession() {
        val broken = session(start = sessionEnd, end = sessionStart)
        assertThat(HealthWorkoutMapper.buildLaps(listOf(split(1, 1_000.0, 60_000L)), broken)).isEmpty()
    }

    // ------------------------------------------------------------------ segments

    @Test
    fun unpausedWorkoutGetsOneSegmentCoveringTheSession() {
        val segments = HealthWorkoutMapper.buildSegments(track(points = 100), session(paused = false))

        assertThat(segments).hasSize(1)
        assertThat(segments.single().startTimeMs).isEqualTo(sessionStart)
        assertThat(segments.single().endTimeMs).isEqualTo(sessionEnd)
        assertThat(segments.single().pausedMs).isEqualTo(0L)
    }

    @Test
    fun pausedWorkoutSplitsAtTheGap() {
        val points = listOf(
            point(sessionStart + 1_000L),
            point(sessionStart + 3_000L),
            point(sessionStart + 5_000L),
            // Two minutes of nothing: the user paused.
            point(sessionStart + 125_000L),
            point(sessionStart + 127_000L),
        )
        val segments = HealthWorkoutMapper.buildSegments(points, session(paused = true))

        assertThat(segments).hasSize(2)
        assertThat(segments.first().endTimeMs).isEqualTo(sessionStart + 5_000L)
        assertThat(segments.last().startTimeMs).isEqualTo(sessionStart + 125_000L)
        // The gap is recorded as paused time, minus one normal sample interval.
        assertThat(segments.first().pausedMs).isEqualTo(120_000L - 2_000L)
    }

    @Test
    fun segmentsNeverOverlapOrGoBackwards() {
        val points = (0 until 50).map { point(sessionStart + it * 2_000L) }
        val segments = HealthWorkoutMapper.buildSegments(points, session(paused = true))

        segments.zipWithNext().forEach { (a, b) ->
            assertThat(b.startTimeMs).isAtLeast(a.endTimeMs)
        }
    }

    // ------------------------------------------------------------------ speed & cadence

    @Test
    fun speedSamplesAreDerivedFromTheTrack() {
        val samples = HealthWorkoutMapper.buildSpeedSamples(track(points = 60))

        assertThat(samples).isNotEmpty()
        samples.forEach {
            assertThat(it.value).isWithin(0.3).of(1.4)
            assertThat(it.timeMs).isAtLeast(sessionStart)
        }
        samples.zipWithNext().forEach { (a, b) -> assertThat(b.timeMs).isGreaterThan(a.timeMs) }
    }

    @Test
    fun implausibleSpeedIsRejected() {
        val points = listOf(
            point(sessionStart + 1_000L, speed = 900.0),
            point(sessionStart + 3_000L, speed = 1.4),
        )
        // The derived speed from geometry is plausible, so the wild device value is replaced
        // rather than published, and no sample exceeds a sprint.
        HealthWorkoutMapper.buildSpeedSamples(points).forEach {
            assertThat(it.value).isLessThan(45.0)
        }
    }

    @Test
    fun cadenceComesFromTheStepDelta() {
        // 3 steps per 2 s = 90 spm.
        val samples = HealthWorkoutMapper.buildCadenceSamples(track(points = 30))

        assertThat(samples).isNotEmpty()
        samples.forEach { assertThat(it.value).isWithin(0.5).of(90.0) }
    }

    @Test
    fun cadenceSkipsStationaryStretches() {
        val points = listOf(
            point(sessionStart + 1_000L, steps = 10),
            point(sessionStart + 3_000L, steps = 10), // no advance
            point(sessionStart + 5_000L, steps = 16),
        )
        val samples = HealthWorkoutMapper.buildCadenceSamples(points)

        // Only the sample where the counter advanced is emitted; a zero-cadence stretch is not
        // reported at all, so the receiving graph has no fake flat line.
        assertThat(samples).hasSize(1)
        assertThat(samples.single().timeMs).isEqualTo(sessionStart + 5_000L)
    }

    @Test
    fun cadenceIsSkippedForAWorkoutThatDoesNotCountSteps() {
        val payload = HealthWorkoutMapper.build(
            session = session(countsSteps = false),
            points = track(points = 30),
            splits = emptyList(),
            routeGranted = true,
            stepsGranted = true,
            cadenceGranted = true,
            speedGranted = true,
        )

        assertThat(payload.cadenceSamples).isEmpty()
        assertThat(payload.stepsWindows).isEmpty()
    }

    // ------------------------------------------------------------------ steps

    @Test
    fun workoutStepWindowIsExactlyTheSession() {
        val windows = HealthWorkoutMapper.buildStepsWindows(session())

        assertThat(windows).hasSize(1)
        assertThat(windows.single().startTimeMs).isEqualTo(sessionStart)
        assertThat(windows.single().endTimeMs).isEqualTo(sessionEnd)
        assertThat(windows.single().count).isEqualTo(3_800L)
    }

    @Test
    fun passiveBucketIsSplitAroundTheWorkout() {
        val hourStart = sessionStart
        val hourEnd = hourStart + 3_600_000L
        // The workout occupies the middle 30 minutes of the hour.
        val pieces = HealthWorkoutMapper.splitPassiveBucket(
            bucketStartMs = hourStart,
            bucketEndMs = hourEnd,
            bucketSteps = 600L,
            workouts = listOf(sessionStart to sessionEnd),
        )

        // The workout starts at the top of the hour, so only the half after it is free.
        assertThat(pieces).hasSize(1)
        assertThat(pieces.single().startTimeMs).isEqualTo(sessionEnd)
        assertThat(pieces.single().endTimeMs).isEqualTo(hourEnd)
        // `bucketSteps` is the ambient count — the workout's own steps are already excluded by
        // the caller — so all of it belongs to the free window.
        assertThat(pieces.sumOf { it.count }).isEqualTo(600L)
    }

    @Test
    fun passivePiecesAndWorkoutStepsNeverOverlap() {
        val dayStart = sessionStart
        val dayEnd = dayStart + 86_400_000L
        val windows = listOf(
            sessionStart + 3_600_000L to sessionStart + 5_400_000L,
            sessionStart + 20_000_000L to sessionStart + 21_000_000L,
        )
        val pieces = HealthWorkoutMapper.splitPassiveBucket(dayStart, dayEnd, 9_000L, windows)

        assertThat(pieces).isNotEmpty()
        windows.forEach { (start, end) ->
            pieces.forEach { piece ->
                val overlaps = piece.startTimeMs < end && piece.endTimeMs > start
                assertThat(overlaps).isFalse()
            }
        }
    }

    @Test
    fun overlappingWorkoutWindowsAreMergedBeforeSplitting() {
        val hourStart = sessionStart
        val hourEnd = hourStart + 3_600_000L
        val pieces = HealthWorkoutMapper.splitPassiveBucket(
            bucketStartMs = hourStart,
            bucketEndMs = hourEnd,
            bucketSteps = 1_200L,
            workouts = listOf(
                hourStart + 600_000L to hourStart + 1_800_000L,
                hourStart + 1_200_000L to hourStart + 2_400_000L,
            ),
        )

        // The two windows merge into 600 s .. 2 400 s, leaving two free stretches. The ambient
        // count is apportioned across them and totals exactly what came in.
        assertThat(pieces.sumOf { it.count }).isEqualTo(1_200L)
        pieces.forEach {
            assertThat(it.startTimeMs >= hourStart + 2_400_000L || it.endTimeMs <= hourStart + 600_000L).isTrue()
        }
    }

    @Test
    fun stepTotalIsExactAfterApportioning() {
        val pieces = HealthWorkoutMapper.splitPassiveBucket(
            bucketStartMs = 0L,
            bucketEndMs = 3_600_000L,
            bucketSteps = 1_001L,
            workouts = listOf(1_000_000L to 1_700_000L),
        )

        // Rounding drift is corrected on the largest piece, so no step is invented or lost.
        assertThat(pieces.sumOf { it.count }).isEqualTo(1_001L)
    }

    @Test
    fun emptyBucketProducesNothing() {
        assertThat(HealthWorkoutMapper.splitPassiveBucket(0L, 3_600_000L, 0L, emptyList())).isEmpty()
        assertThat(HealthWorkoutMapper.splitPassiveBucket(0L, 3_600_000L, 100L, emptyList())).hasSize(1)
    }

    // ------------------------------------------------------------------ elevation

    @Test
    fun cleanedElevationIgnoresTheColdStartCliff() {
        val points = mutableListOf<HealthTrackPoint>()
        // The reported bug: -105 m, then ground level, then flat jitter for ten minutes.
        points.add(point(sessionStart, altitude = -105.2))
        var t = sessionStart + 1_000L
        repeat(300) { i ->
            points.add(
                point(
                    timeMs = t,
                    altitude = 8.1 + if (i % 2 == 0) 1.6 else -1.1,
                    accuracy = 6.0,
                ),
            )
            t += 2_000L
        }
        val gain = HealthWorkoutMapper.cleanedElevationGain(points, session(elevation = 241.0))

        // The stored 241 m is discarded in favour of the cleaned track, which is flat.
        assertThat(gain).isLessThan(5.0)
    }

    @Test
    fun cleanedElevationKeepsARealClimb() {
        val points = (0 until 200).map { i ->
            point(
                timeMs = sessionStart + i * 2_000L,
                altitude = 30.0 + i * 0.25, // 50 m of steady climb
                accuracy = 6.0,
            )
        }
        val gain = HealthWorkoutMapper.cleanedElevationGain(points, session(elevation = 0.0))

        assertThat(gain).isAtLeast(30.0)
        assertThat(gain).isAtMost(55.0)
    }

    @Test
    fun elevationFallsBackToTheStoredValueWithoutAltitudeSamples() {
        val points = (0 until 20).map { i ->
            point(timeMs = sessionStart + i * 2_000L, altitude = null)
        }
        val gain = HealthWorkoutMapper.cleanedElevationGain(points, session(elevation = 42.0))

        assertThat(gain).isEqualTo(42.0)
    }

    @Test
    fun payloadSuppressesElevationBelowHalfAMetre() {
        val points = (0 until 20).map { i ->
            point(timeMs = sessionStart + i * 2_000L, altitude = 30.0)
        }
        val payload = HealthWorkoutMapper.build(
            session = session(elevation = 0.2),
            points = points,
            splits = emptyList(),
            routeGranted = true,
            stepsGranted = true,
            cadenceGranted = true,
            speedGranted = true,
        )

        assertThat(payload.elevationGainM).isEqualTo(0.0)
    }

    // ------------------------------------------------------------------ whole payload

    @Test
    fun fullPayloadCarriesEveryPiece() {
        val splits = listOf(split(1, 1_000.0, 12 * 60 * 1_000L))
        val payload = HealthWorkoutMapper.build(
            session = session(),
            points = track(points = 900),
            splits = splits,
            routeGranted = true,
            stepsGranted = true,
            cadenceGranted = true,
            speedGranted = true,
        )

        assertThat(payload.route).isNotEmpty()
        assertThat(payload.laps).hasSize(1)
        assertThat(payload.segments).isNotEmpty()
        assertThat(payload.speedSamples).isNotEmpty()
        assertThat(payload.cadenceSamples).isNotEmpty()
        assertThat(payload.stepsWindows).hasSize(1)
        assertThat(payload.isEmpty).isFalse()
    }

    @Test
    fun everySeriesStaysUnderTheSampleCap() {
        val payload = HealthWorkoutMapper.build(
            session = session(end = sessionStart + 4 * 3_600_000L),
            points = track(points = 7_200, stepMs = 2_000L),
            splits = emptyList(),
            routeGranted = true,
            stepsGranted = true,
            cadenceGranted = true,
            speedGranted = true,
        )

        assertThat(payload.route.size).isAtMost(HealthWorkoutMapper.MAX_ROUTE_POINTS)
        assertThat(payload.speedSamples.size).isAtMost(HealthWorkoutMapper.MAX_SERIES_SAMPLES)
        assertThat(payload.cadenceSamples.size).isAtMost(HealthWorkoutMapper.MAX_SERIES_SAMPLES)
    }

    // ------------------------------------------------------------- floors

    @Test
    fun floorsArePublishedOnlyForABarometricSession() {
        // A GPS session with plenty of climb: the altitude series is not trustworthy enough to
        // publish as a stair count, because multipath on flat ground invents floors.
        val gps = HealthSessionInfo(
            startTimeMs = sessionStart,
            endTimeMs = sessionEnd,
            activeDurationMs = sessionEnd - sessionStart,
            distanceM = 3_000.0,
            steps = 3_800L,
            countsSteps = true,
            usesGps = true,
            paused = false,
            elevationGainM = 60.0,
            elevationSource = ElevationSource.GPS,
            floorsClimbed = 20.0,
        )
        assertThat(HealthWorkoutMapper.floorsClimbed(gps)).isEqualTo(0.0)

        val barometer = gps.copy(
            elevationSource = ElevationSource.BAROMETER,
            floorsClimbed = 20.0,
        )
        assertThat(HealthWorkoutMapper.floorsClimbed(barometer)).isWithin(0.001).of(20.0)
    }

    @Test
    fun subFloorBarometricGainPublishesNoFloorRecord() {
        val session = HealthSessionInfo(
            startTimeMs = sessionStart,
            endTimeMs = sessionEnd,
            activeDurationMs = sessionEnd - sessionStart,
            distanceM = 200.0,
            steps = 250L,
            countsSteps = true,
            usesGps = true,
            paused = false,
            elevationGainM = 2.4,
            elevationSource = ElevationSource.BAROMETER,
            floorsClimbed = 0.8,
        )

        // 2.4 m is 0.8 of a floor: rounding noise, not half a flight of stairs.
        assertThat(HealthWorkoutMapper.floorsClimbed(session)).isEqualTo(0.0)
    }

    @Test
    fun floorsFollowBarometricGainDividedByThree() {
        val gain = 9.0
        val session = HealthSessionInfo(
            startTimeMs = sessionStart,
            endTimeMs = sessionEnd,
            activeDurationMs = sessionEnd - sessionStart,
            distanceM = 0.0,
            steps = 0L,
            countsSteps = false,
            usesGps = false,
            paused = false,
            elevationGainM = gain,
            elevationSource = ElevationSource.BAROMETER,
            floorsClimbed = ElevationFilter.floorsFromGain(gain),
        )

        assertThat(HealthWorkoutMapper.floorsClimbed(session)).isWithin(0.001).of(3.0)
    }

    @Test
    fun defaultSessionIsGpsSourcedWithNoFloors() {
        // The defaults matter: every caller that predates floor tracking constructs this type
        // without the new fields, and must keep publishing exactly what it did before.
        val legacy = HealthSessionInfo(
            startTimeMs = sessionStart,
            endTimeMs = sessionEnd,
            activeDurationMs = sessionEnd - sessionStart,
            distanceM = 1_000.0,
            steps = 1_200L,
            countsSteps = true,
            usesGps = true,
            paused = false,
            elevationGainM = 12.0,
        )

        assertThat(legacy.elevationSource).isEqualTo(ElevationSource.GPS)
        assertThat(legacy.floorsClimbed).isEqualTo(0.0)
        assertThat(HealthWorkoutMapper.floorsClimbed(legacy)).isEqualTo(0.0)
    }

    // --------------------------------------------------- cleaned elevation

    @Test
    fun cleanedElevationRejectsAFlatGpsWalk() {
        // The reported bug: 1.73 km of flat ground with a ±12 m slow wave. A barometric session
        // would never look like this, so it is the GPS profile that has to zero it out.
        var distance = 0.0
        val points = (0 until 620).map { i ->
            distance += 1.4
            HealthTrackPoint(
                timestampMs = sessionStart + i * 1_000L,
                latitude = 51.5,
                longitude = -0.12,
                altitudeM = 50.0 + 12.0 * kotlin.math.sin(2 * kotlin.math.PI * distance / 340.0),
                accuracyM = 6.0,
                speedMps = 1.4,
                cumulativeDistanceM = distance,
                cumulativeSteps = i * 2L,
                activeElapsedMs = i * 1_000L,
            )
        }
        val session = HealthSessionInfo(
            startTimeMs = sessionStart,
            endTimeMs = sessionStart + points.size * 1_000L,
            activeDurationMs = points.size * 1_000L,
            distanceM = distance,
            steps = points.size * 2L,
            countsSteps = true,
            usesGps = true,
            paused = false,
            elevationGainM = 75.0,
        )

        assertThat(HealthWorkoutMapper.cleanedElevationGain(points, session)).isLessThan(1.0)
    }

    @Test
    fun cleanedElevationKeepsARealClimbWithCumulativeDistance() {
        var distance = 0.0
        val points = (0 until 1_000).map { i ->
            distance += 1.4
            val altitude = when {
                distance <= 200.0 -> 50.0
                distance < 780.0 -> 50.0 + 35.0 * (distance - 200.0) / 580.0
                else -> 85.0
            }
            HealthTrackPoint(
                timestampMs = sessionStart + i * 1_000L,
                latitude = 51.5,
                longitude = -0.12,
                altitudeM = altitude,
                accuracyM = 6.0,
                speedMps = 1.4,
                cumulativeDistanceM = distance,
                cumulativeSteps = i * 2L,
                activeElapsedMs = i * 1_000L,
            )
        }
        val session = HealthSessionInfo(
            startTimeMs = sessionStart,
            endTimeMs = sessionStart + points.size * 1_000L,
            activeDurationMs = points.size * 1_000L,
            distanceM = distance,
            steps = points.size * 2L,
            countsSteps = true,
            usesGps = true,
            paused = false,
            elevationGainM = 35.0,
        )

        val cleaned = HealthWorkoutMapper.cleanedElevationGain(points, session)
        assertThat(cleaned).isAtLeast(30.0)
        assertThat(cleaned).isAtMost(36.0)
    }
}
