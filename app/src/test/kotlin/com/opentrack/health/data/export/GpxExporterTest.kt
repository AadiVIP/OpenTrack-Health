package com.opentrack.health.data.export

import com.google.common.truth.Truth.assertThat
import com.opentrack.health.data.local.entity.WorkoutSessionEntity
import com.opentrack.health.data.local.entity.WorkoutTrackPointEntity
import org.junit.Test

class GpxExporterTest {

    private val session = WorkoutSessionEntity(
        id = "session-1",
        workoutId = "running",
        workoutName = "Trail & Road <Run>",
        category = "Running",
        startTimeMs = 1_700_000_000_000L,
        endTimeMs = 1_700_000_600_000L,
        activeDurationMs = 600_000L,
    )

    @Test
    fun writesValidTrackPointsInOrderAndEscapesMetadata() {
        val points = listOf(
            WorkoutTrackPointEntity(
                timestampMs = 1_700_000_100_000L,
                sessionId = "session-1",
                latitude = 37.1234567,
                longitude = -122.7654321,
                altitudeM = 42.5,
            ),
            WorkoutTrackPointEntity(
                timestampMs = 1_700_000_000_000L,
                sessionId = "session-1",
                latitude = 37.1234000,
                longitude = -122.7654000,
            ),
        )
        val xml = GpxExporter.create(session, points)
        assertThat(xml).startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?>")
        assertThat(xml).contains("<gpx version=\"1.1\"")
        assertThat(xml).contains("Trail &amp; Road &lt;Run&gt;")
        assertThat(xml).contains("<trkpt lat=\"37.1234000\" lon=\"-122.7654000\">")
        assertThat(xml).contains("<ele>42.50</ele>")
        assertThat(xml.indexOf("37.1234000")).isLessThan(xml.indexOf("37.1234567"))
        assertThat(xml.trimEnd()).endsWith("</gpx>")
    }

    @Test
    fun dropsPointsOutsideSessionAndInvalidCoordinates() {
        val points = listOf(
            WorkoutTrackPointEntity(
                timestampMs = 1_600_000_000_000L,
                sessionId = "session-1",
                latitude = 1.0,
                longitude = 1.0,
            ),
            WorkoutTrackPointEntity(
                timestampMs = 1_700_000_100_000L,
                sessionId = "session-1",
                latitude = 120.0,
                longitude = 1.0,
            ),
        )
        val xml = GpxExporter.create(session, points)
        assertThat(xml).doesNotContain("<trkpt")
    }

    @Test
    fun fileNameIsFilesystemSafe() {
        val name = GpxExporter.fileName(session)
        assertThat(name).endsWith(".gpx")
        assertThat(name).doesNotContain("&")
        assertThat(name).doesNotContain("<")
        assertThat(name).contains("2023-11-14")
    }
}
