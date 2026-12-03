/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.interop

import java.io.InputStream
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
