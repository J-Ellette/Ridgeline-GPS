/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.interop

import com.jamesellette.trailmaster.core.model.distanceMeters
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import org.xml.sax.Attributes

/**
 * Garmin Training Center XML (TCX): activities (laps of tracks of trackpoints, with time, position,
 * altitude, heart rate and cadence) and courses (a named track, plus course points as waypoints).
 * Each `Track` element becomes a segment; trackpoints without a position (indoor or lost signal) are skipped.
 */
internal object TcxFormat {
    fun read(input: InputStream): GeoFile {
        val h = Handler()
        Xml.parse(input, h)
        return GeoFile(h.courseName, h.tracks, emptyList(), h.waypoints)
    }

    /**
     * Writes the file's tracks as one activity (Session 19A), a lap per segment so pauses stay apart, with
     * distance, altitude, heart rate and cadence on each point. TCX has no hiking sport: "Other" is what
     * Garmin Connect and Strava take for a hike. Points without a time are left out (TCX needs one).
     */
    fun write(file: GeoFile, output: OutputStream) {
        val segments = file.tracks.flatMap { it.segments }.map { seg -> seg.filter { it.time != null } }.filter { it.isNotEmpty() }
        require(segments.isNotEmpty()) { "TCX needs a track with times" }
        val w = output.bufferedWriter(Charsets.UTF_8)
        w.write("""<?xml version="1.0" encoding="UTF-8"?>""")
        w.write("\n")
        w.write("""<TrainingCenterDatabase xmlns="http://www.garmin.com/xmlschemas/TrainingCenterDatabase/v2" """)
        w.write("""xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" """)
        w.write("""xsi:schemaLocation="http://www.garmin.com/xmlschemas/TrainingCenterDatabase/v2 http://www.garmin.com/xmlschemas/TrainingCenterDatabasev2.xsd">""")
        w.write("\n<Activities><Activity Sport=\"Other\">")
        w.write("<Id>${Xml.time(segments.first().first().time!!)}</Id>\n")
        var distance = 0.0
        for (seg in segments) {
            val lapStart = distance
            val lines = StringBuilder()
            var previous: TrackPoint? = null
            for (p in seg) {
                previous?.let { distance += distanceMeters(it.point, p.point) }
                lines.append("<Trackpoint><Time>").append(Xml.time(p.time!!)).append("</Time>")
                lines.append("<Position><LatitudeDegrees>").append(p.point.latitude).append("</LatitudeDegrees>")
                lines.append("<LongitudeDegrees>").append(p.point.longitude).append("</LongitudeDegrees></Position>")
                p.point.elevationMeters?.let { lines.append("<AltitudeMeters>").append(it).append("</AltitudeMeters>") }
                lines.append("<DistanceMeters>").append(GpxFormat.num(distance, 2)).append("</DistanceMeters>")
                p.heartRate?.let { lines.append("<HeartRateBpm><Value>").append(it).append("</Value></HeartRateBpm>") }
                p.cadence?.let { lines.append("<Cadence>").append(it.coerceAtMost(254)).append("</Cadence>") }
                lines.append("</Trackpoint>\n")
                previous = p
            }
            val seconds = java.time.Duration.between(seg.first().time, seg.last().time).toMillis() / 1000.0
            w.write("<Lap StartTime=\"${Xml.time(seg.first().time!!)}\">")
            w.write("<TotalTimeSeconds>${GpxFormat.num(seconds, 3)}</TotalTimeSeconds>")
            w.write("<DistanceMeters>${GpxFormat.num(distance - lapStart, 2)}</DistanceMeters>")
            w.write("<Calories>0</Calories><Intensity>Active</Intensity><TriggerMethod>Manual</TriggerMethod>\n<Track>\n")
            w.write(lines.toString())
            w.write("</Track></Lap>\n")
        }
        file.tracks.firstNotNullOfOrNull { it.name ?: file.name }?.let { w.write("<Notes>${Xml.escape(it)}</Notes>") }
        w.write("<Creator xsi:type=\"Device_t\"><Name>Ridgeline GPS</Name><UnitId>0</UnitId><ProductID>0</ProductID>")
        w.write("<Version><VersionMajor>1</VersionMajor><VersionMinor>0</VersionMinor></Version></Creator>")
        w.write("</Activity></Activities>\n</TrainingCenterDatabase>\n")
        w.flush()
    }

    private class Handler : PathHandler() {
        var courseName: String? = null
        val tracks = mutableListOf<Track>()
        val waypoints = mutableListOf<FileWaypoint>()

        private val segments = mutableListOf<List<TrackPoint>>()
        private val segment = mutableListOf<TrackPoint>()
        private var name: String? = null
        private var time: Instant? = null
        private var lat: Double? = null
        private var lon: Double? = null
        private var alt: Double? = null
        private var hr: Int? = null
        private var cad: Int? = null
        private var pointName: String? = null

        override fun start(tag: String, attributes: Attributes) {
            when (tag) {
                "Activity", "Course" -> { segments.clear(); name = null }
                "Track" -> segment.clear()
                "Trackpoint", "CoursePoint" -> { time = null; lat = null; lon = null; alt = null; hr = null; cad = null; pointName = null }
            }
        }

        override fun end(tag: String, text: String) {
            val inPoint = path.any { it == "Trackpoint" || it == "CoursePoint" }
            when {
                tag == "Time" && inPoint -> time = Xml.parseTime(text)
                tag == "LatitudeDegrees" -> lat = text.toDoubleOrNull()
                tag == "LongitudeDegrees" -> lon = text.toDoubleOrNull()
                tag == "AltitudeMeters" && inPoint -> alt = text.toDoubleOrNull()
                tag == "Value" && parent == "HeartRateBpm" && inPoint -> hr = text.toIntOrNull()
                tag == "Cadence" && inPoint -> cad = text.toIntOrNull()
                tag == "Name" && parent == "CoursePoint" -> pointName = text.ifBlank { null }
                tag == "Name" && parent == "Course" -> { name = text.ifBlank { null }; if (courseName == null) courseName = name }
                tag == "Trackpoint" -> {
                    val la = lat
                    val lo = lon
                    if (la != null && lo != null) segment += TrackPoint(geoPoint(la, lo, alt), time, hr, cad)
                }
                tag == "CoursePoint" -> {
                    val la = lat
                    val lo = lon
                    if (la != null && lo != null) waypoints += FileWaypoint(pointName, geoPoint(la, lo, alt), time = time)
                }
                tag == "Track" -> if (segment.size >= 1) segments += segment.toList()
                tag == "Activity" || tag == "Course" -> if (segments.isNotEmpty()) tracks += Track(name, segments.toList())
            }
        }
    }
}
