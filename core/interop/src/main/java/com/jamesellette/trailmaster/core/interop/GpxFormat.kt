/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.interop

import com.jamesellette.trailmaster.core.interop.Xml.element
import com.jamesellette.trailmaster.core.model.GeoPoint
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.util.Locale
import org.xml.sax.Attributes
import org.xml.sax.SAXException

/**
 * GPX 1.0 and 1.1: tracks (`trk`/`trkseg`/`trkpt`, with times and Garmin's heart rate and cadence
 * extensions), routes (`rte`/`rtept`) and waypoints (`wpt`). Writes GPX 1.1 with Garmin's
 * TrackPointExtension v1, which AllTrails, Strava, Gaia GPS and Garmin read.
 */
internal object GpxFormat {
    fun read(input: InputStream): GeoFile {
        val h = Handler()
        Xml.parse(input, h)
        return GeoFile(h.fileName, h.tracks, h.routes, h.waypoints, staged = h.staged)
    }

    private class Handler : PathHandler() {
        var fileName: String? = null
        var staged = false
        val tracks = mutableListOf<Track>()
        val routes = mutableListOf<PlannedLine>()
        val waypoints = mutableListOf<FileWaypoint>()

        private var lat = 0.0
        private var lon = 0.0
        private var ele: Double? = null
        private var time: Instant? = null
        private var hr: Int? = null
        private var cad: Int? = null
        private var temperature: Double? = null
        private var humidity: Double? = null
        private var pressure: Double? = null
        private var pointName: String? = null
        private var pointDesc: String? = null
        private var pointSym: String? = null

        private var trackName: String? = null
        private val segments = mutableListOf<List<TrackPoint>>()
        private val segment = mutableListOf<TrackPoint>()
        private var routeName: String? = null
        private var routeDesc: String? = null
        private val routePoints = mutableListOf<GeoPoint>()

        override fun start(tag: String, attributes: Attributes) {
            when (tag) {
                "wpt", "rtept", "trkpt" -> {
                    lat = attributes.getValue("lat")?.toDoubleOrNull() ?: throw SAXException("$tag without lat")
                    lon = attributes.getValue("lon")?.toDoubleOrNull() ?: throw SAXException("$tag without lon")
                    ele = null; time = null; hr = null; cad = null; pointName = null; pointDesc = null; pointSym = null
                    temperature = null; humidity = null; pressure = null
                }
                "trk" -> { trackName = null; segments.clear() }
                "trkseg" -> segment.clear()
                "rte" -> { routeName = null; routeDesc = null; routePoints.clear() }
            }
        }

        override fun end(tag: String, text: String) {
            val inPoint = path.any { it == "wpt" || it == "rtept" || it == "trkpt" }
            when {
                tag == "ele" && inPoint -> ele = text.toDoubleOrNull()
                tag == "time" && inPoint -> time = Xml.parseTime(text)
                tag == "hr" && inPoint -> hr = text.toDoubleOrNull()?.toInt()
                tag == "cad" && inPoint -> cad = text.toDoubleOrNull()?.toInt()
                tag == "temperature_c" && inPoint -> temperature = text.toDoubleOrNull()
                tag == "humidity_pct" && inPoint -> humidity = text.toDoubleOrNull()
                tag == "pressure_hpa" && inPoint -> pressure = text.toDoubleOrNull()
                tag == "name" && inPoint -> pointName = text
                tag == "desc" && inPoint -> pointDesc = text
                tag == "sym" && inPoint -> pointSym = text
                tag == "wpt" -> waypoints += FileWaypoint(pointName?.ifBlank { null }, geoPoint(lat, lon, ele), pointDesc?.ifBlank { null }, time, pointSym?.ifBlank { null })
                tag == "rtept" -> routePoints += geoPoint(lat, lon, ele)
                tag == "trkpt" -> segment += TrackPoint(geoPoint(lat, lon, ele), time, hr, cad, temperature, humidity, pressure)
                tag == "name" && parent == "trk" -> trackName = text
                tag == "name" && parent == "rte" -> routeName = text
                tag == "desc" && parent == "rte" -> routeDesc = text
                tag == "name" && (parent == "metadata" || parent == "gpx") -> if (fileName == null) fileName = text.ifBlank { null }
                tag == "keywords" && parent == "metadata" -> if (text.split(',').any { it.trim() == STAGED_KEYWORD }) staged = true
                tag == "trkseg" -> if (segment.isNotEmpty()) segments += segment.toList()
                tag == "trk" -> if (segments.isNotEmpty()) tracks += Track(trackName?.ifBlank { null }, segments.toList())
                tag == "rte" -> if (routePoints.isNotEmpty()) routes += PlannedLine(routeName?.ifBlank { null }, routePoints.toList(), routeDesc?.ifBlank { null })
            }
        }
    }

    fun write(file: GeoFile, output: OutputStream) {
        val w = output.bufferedWriter(Charsets.UTF_8)
        w.write("""<?xml version="1.0" encoding="UTF-8"?>""")
        w.write("\n")
        w.write(
            """<gpx version="1.1" creator="Ridgeline GPS" xmlns="http://www.topografix.com/GPX/1/1" """ +
                """xmlns:gpxtpx="http://www.garmin.com/xmlschemas/TrackPointExtension/v1" """ +
                """xmlns:ridgeline="https://ridgelinegps.com/gpx/environment/1" """ +
                """xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" """ +
                """xsi:schemaLocation="http://www.topografix.com/GPX/1/1 http://www.topografix.com/GPX/1/1/gpx.xsd">""",
        )
        w.write("\n")
        if (file.name != null || file.staged) {
            w.write("<metadata>")
            w.element("name", file.name)
            if (file.staged) w.element("keywords", STAGED_KEYWORD)
            w.write("</metadata>\n")
        }
        for (p in file.waypoints) {
            w.write("""<wpt lat="${num(p.point.latitude)}" lon="${num(p.point.longitude)}">""")
            p.point.elevationMeters?.let { w.write("<ele>${num(it, 1)}</ele>") }
            p.time?.let { w.write("<time>${Xml.time(it)}</time>") }
            w.element("name", p.name)
            w.element("desc", p.description)
            // Session 23G: a photo waypoint links to its file beside the GPX in the zip.
            p.link?.let { w.write("""<link href="${Xml.escape(it)}"/>""") }
            w.element("sym", p.symbol)
            w.write("</wpt>\n")
        }
        for (r in file.routes) {
            w.write("<rte>")
            w.element("name", r.name)
            w.element("desc", r.description)
            w.write("\n")
            for (p in r.points) {
                w.write("""<rtept lat="${num(p.latitude)}" lon="${num(p.longitude)}">""")
                p.elevationMeters?.let { w.write("<ele>${num(it, 1)}</ele>") }
                w.write("</rtept>\n")
            }
            w.write("</rte>\n")
        }
        for (t in file.tracks) {
            w.write("<trk>")
            w.element("name", t.name)
            w.write("\n")
            for (seg in t.segments) {
                w.write("<trkseg>\n")
                for (p in seg) {
                    w.write("""<trkpt lat="${num(p.point.latitude)}" lon="${num(p.point.longitude)}">""")
                    p.point.elevationMeters?.let { w.write("<ele>${num(it, 1)}</ele>") }
                    p.time?.let { w.write("<time>${Xml.time(it)}</time>") }
                    if (p.heartRate != null || p.cadence != null || p.temperatureC != null || p.humidityPercent != null || p.pressureHpa != null) {
                        w.write("<extensions>")
                        if (p.heartRate != null || p.cadence != null) {
                            w.write("<gpxtpx:TrackPointExtension>")
                            p.heartRate?.let { w.write("<gpxtpx:hr>$it</gpxtpx:hr>") }
                            p.cadence?.let { w.write("<gpxtpx:cad>$it</gpxtpx:cad>") }
                            w.write("</gpxtpx:TrackPointExtension>")
                        }
                        p.temperatureC?.let { w.write("<ridgeline:temperature_c>$it</ridgeline:temperature_c>") }
                        p.humidityPercent?.let { w.write("<ridgeline:humidity_pct>$it</ridgeline:humidity_pct>") }
                        p.pressureHpa?.let { w.write("<ridgeline:pressure_hpa>$it</ridgeline:pressure_hpa>") }
                        w.write("</extensions>")
                    }
                    w.write("</trkpt>\n")
                }
                w.write("</trkseg>\n")
            }
            w.write("</trk>\n")
        }
        w.write("</gpx>\n")
        w.flush()
    }

    /** Marks a file whose tracks are the days of one route (GPX's own metadata keywords, which other apps ignore). */
    const val STAGED_KEYWORD = "ridgeline-days"

    /** Seven decimals (~1 cm) for coordinates, without a locale's comma. */
    internal fun num(v: Double, decimals: Int = 7): String =
        String.format(Locale.ROOT, "%.${decimals}f", v).trimEnd('0').trimEnd('.').ifEmpty { "0" }
}
