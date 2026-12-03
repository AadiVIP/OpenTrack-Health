package com.opentrack.health.data.export

import com.opentrack.health.data.local.entity.WorkoutSessionEntity
import com.opentrack.health.data.local.entity.WorkoutTrackPointEntity
import java.time.Instant

/** Standard GPX 1.1 serialization, pure Kotlin and unit-tested. */
object GpxExporter {

    fun create(session: WorkoutSessionEntity, points: List<WorkoutTrackPointEntity>): String {
        val builder = StringBuilder(2048)
        builder.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        builder.append("<gpx version=\"1.1\" creator=\"OpenTrack Health\" ")
        builder.append("xmlns=\"http://www.topografix.com/GPX/1/1\" ")
        builder.append("xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\" ")
        builder.append("xsi:schemaLocation=\"http://www.topografix.com/GPX/1/1 http://www.topografix.com/GPX/1/1/gpx.xsd\">\n")
        builder.append("  <metadata>\n")
        builder.append("    <name>").append(escape(session.workoutName)).append("</name>\n")
        builder.append("    <time>").append(Instant.ofEpochMilli(session.startTimeMs)).append("</time>\n")
        builder.append("  </metadata>\n")
        builder.append("  <trk>\n")
        builder.append("    <name>").append(escape(session.workoutName)).append("</name>\n")
        builder.append("    <type>").append(escape(session.category)).append("</type>\n")
        builder.append("    <trkseg>\n")
        for (point in points.sortedBy { it.timestampMs }) {
            if (point.timestampMs < session.startTimeMs || point.timestampMs > session.endTimeMs) continue
            if (point.latitude !in -90.0..90.0 || point.longitude !in -180.0..180.0) continue
            builder.append("      <trkpt lat=\"").append(formatCoordinate(point.latitude))
                .append("\" lon=\"").append(formatCoordinate(point.longitude)).append("\">\n")
            point.altitudeM?.let {
                builder.append("        <ele>").append("%.2f".format(java.util.Locale.US, it)).append("</ele>\n")
            }
            builder.append("        <time>").append(Instant.ofEpochMilli(point.timestampMs)).append("</time>\n")
            builder.append("      </trkpt>\n")
        }
        builder.append("    </trkseg>\n")
        builder.append("  </trk>\n")
        builder.append("</gpx>\n")
        return builder.toString()
    }

    fun fileName(session: WorkoutSessionEntity): String {
        val date = Instant.ofEpochMilli(session.startTimeMs)
            .atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()
        val slug = session.workoutName.lowercase()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .ifBlank { "workout" }
        return "opentrack-$date-$slug.gpx"
    }

    private fun formatCoordinate(value: Double): String =
        "%.7f".format(java.util.Locale.US, value)

    private fun escape(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")
}
