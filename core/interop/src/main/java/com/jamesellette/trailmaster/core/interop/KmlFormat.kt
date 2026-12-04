/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.interop

import com.jamesellette.trailmaster.core.interop.GpxFormat.num
import com.jamesellette.trailmaster.core.interop.Xml.element
import com.jamesellette.trailmaster.core.model.GeoPoint
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.xml.sax.Attributes

/**
 * KML (Google Earth, CalTopo, onX, Gaia GPS): Placemarks with a Point (waypoint), a LineString or
 * MultiGeometry of them (planned line), or a `gx:Track` / `gx:MultiTrack` (a recorded track with
 * times). KMZ is a zip with the KML inside (`doc.kml` or the first `.kml`).
 */
internal object KmlFormat {
    /** KMZ files from Google Earth are small; this guards against zip bombs. */
    private const val MAX_KML_BYTES = 64L * 1024 * 1024

    fun readKmz(input: InputStream): GeoFile {
        ZipInputStream(input).use { zip ->
            var best: ByteArray? = null
            var bestIsDoc = false
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory || !entry.name.endsWith(".kml", ignoreCase = true)) continue
                val isDoc = entry.name.substringAfterLast('/').equals("doc.kml", ignoreCase = true)
                if (best != null && (bestIsDoc || !isDoc)) continue
                best = readLimited(zip)
                bestIsDoc = isDoc
            }
            val kml = best ?: throw GeoFormatException("The KMZ file has no KML inside")
            return read(ByteArrayInputStream(kml))
        }
    }

    private fun readLimited(input: InputStream): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            total += n
            if (total > MAX_KML_BYTES) throw GeoFormatException("The KML inside the KMZ is too large")
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    fun read(input: InputStream): GeoFile {
        val h = Handler()
        Xml.parse(input, h)
        return GeoFile(h.documentName, h.tracks, h.lines, h.points)
    }

    private class Handler : PathHandler() {
        var documentName: String? = null
        val tracks = mutableListOf<Track>()
        val lines = mutableListOf<PlannedLine>()
        val points = mutableListOf<FileWaypoint>()

        private var name: String? = null
        private var description: String? = null
        private var timeStamp: Instant? = null
        private val placemarkLines = mutableListOf<List<GeoPoint>>()
        private var placemarkPoint: GeoPoint? = null
        private val segments = mutableListOf<List<TrackPoint>>()
        private val whens = mutableListOf<Instant?>()
        private val coords = mutableListOf<GeoPoint>()

        override fun start(tag: String, attributes: Attributes) {
            when (tag) {
                "Placemark" -> {
                    name = null; description = null; timeStamp = null; placemarkPoint = null
                    placemarkLines.clear(); segments.clear()
                }
                "Track" -> { whens.clear(); coords.clear() }
            }
        }

        override fun end(tag: String, text: String) {
            val inPlacemark = "Placemark" in path
            when {
                tag == "name" && parent == "Placemark" -> name = text.ifBlank { null }
                tag == "name" && (parent == "Document" || parent == "kml") -> if (documentName == null) documentName = text.ifBlank { null }
                tag == "description" && parent == "Placemark" -> description = text.ifBlank { null }
                tag == "when" && parent == "TimeStamp" && inPlacemark -> timeStamp = Xml.parseTime(text)
                tag == "when" && parent == "Track" -> whens += Xml.parseTime(text)
                tag == "coord" && parent == "Track" -> coords += gxCoord(text)
                tag == "coordinates" && parent == "Point" && inPlacemark -> placemarkPoint = coordinates(text).firstOrNull()
                tag == "coordinates" && parent == "LineString" && inPlacemark -> coordinates(text).takeIf { it.size >= 2 }?.let { placemarkLines += it }
                tag == "Track" && inPlacemark -> {
                    val seg = coords.mapIndexed { i, p -> TrackPoint(p, whens.getOrNull(i)) }
                    if (seg.isNotEmpty()) segments += seg
                }
                tag == "Placemark" -> {
                    if (segments.isNotEmpty()) tracks += Track(name, segments.toList())
                    if (placemarkLines.size == 1) lines += PlannedLine(name, placemarkLines[0], description)
                    else placemarkLines.forEachIndexed { i, l -> lines += PlannedLine(name?.let { "$it (${i + 1})" }, l, description) }
                    placemarkPoint?.let { if (segments.isEmpty() && placemarkLines.isEmpty()) points += FileWaypoint(name, it, description, timeStamp) }
                }
            }
        }

        /** "lon,lat[,alt] lon,lat[,alt] ..." */
        private fun coordinates(text: String): List<GeoPoint> = text.split(Regex("\\s+")).filter { it.isNotBlank() }.mapNotNull { tuple ->
            val v = tuple.split(',').mapNotNull { it.trim().toDoubleOrNull() }
            if (v.size < 2) null else geoPoint(v[1], v[0], v.getOrNull(2))
        }

        /** gx:coord is "lon lat alt", space-separated. */
        private fun gxCoord(text: String): GeoPoint {
            val v = text.split(Regex("\\s+")).mapNotNull { it.toDoubleOrNull() }
            if (v.size < 2) throw GeoFormatException("Bad gx:coord: $text")
            return geoPoint(v[1], v[0], v.getOrNull(2))
        }
    }

    fun write(file: GeoFile, output: OutputStream) {
        val w = output.bufferedWriter(Charsets.UTF_8)
        w.write("""<?xml version="1.0" encoding="UTF-8"?>""")
        w.write("\n<kml xmlns=\"http://www.opengis.net/kml/2.2\" xmlns:gx=\"http://www.google.com/kml/ext/2.2\"><Document>")
        w.element("name", file.name)
        if (file.staged) w.write("<ExtendedData><Data name=\"${GpxFormat.STAGED_KEYWORD}\"><value>1</value></Data></ExtendedData>")
        // Line styles so Google Earth draws them clearly.
        w.write("<Style id=\"track\"><LineStyle><color>ff006dff</color><width>4</width></LineStyle></Style>")
        w.write("<Style id=\"route\"><LineStyle><color>ffcc4b2e</color><width>4</width></LineStyle></Style>\n")
        for (p in file.waypoints) {
            w.write("<Placemark>")
            w.element("name", p.name)
            w.element("description", p.description)
            p.time?.let { w.write("<TimeStamp><when>${Xml.time(it)}</when></TimeStamp>") }
            w.write("<Point><coordinates>${tuple(p.point)}</coordinates></Point></Placemark>\n")
        }
        for (r in file.routes) {
            w.write("<Placemark>")
            w.element("name", r.name)
            w.element("description", r.description)
            w.write("<styleUrl>#route</styleUrl><LineString><tessellate>1</tessellate><coordinates>")
            r.points.forEach { w.write(tuple(it)); w.write(" ") }
            w.write("</coordinates></LineString></Placemark>\n")
        }
        for (t in file.tracks) {
            w.write("<Placemark>")
            w.element("name", t.name)
            w.write("<styleUrl>#track</styleUrl>")
            if (t.hasTimes) {
                // gx:Track keeps the times; one per segment inside a gx:MultiTrack.
                w.write("<gx:MultiTrack><altitudeMode>clampToGround</altitudeMode>")
                for (seg in t.segments) {
                    w.write("<gx:Track>")
                    seg.forEach { p -> w.write("<when>${p.time?.let { Xml.time(it) }.orEmpty()}</when>") }
                    seg.forEach { p ->
                        // No height is left out rather than written as 0 m.
                        w.write("<gx:coord>${num(p.point.longitude)} ${num(p.point.latitude)}${p.point.elevationMeters?.let { " " + num(it, 1) }.orEmpty()}</gx:coord>")
                    }
                    w.write("</gx:Track>")
                }
                w.write("</gx:MultiTrack>")
            } else {
                w.write("<MultiGeometry>")
                for (seg in t.segments) {
                    w.write("<LineString><tessellate>1</tessellate><coordinates>")
                    seg.forEach { w.write(tuple(it.point)); w.write(" ") }
                    w.write("</coordinates></LineString>")
                }
                w.write("</MultiGeometry>")
            }
            w.write("</Placemark>\n")
        }
        w.write("</Document></kml>\n")
        w.flush()
    }

    fun writeKmz(file: GeoFile, output: OutputStream) {
        val zip = ZipOutputStream(output)
        zip.putNextEntry(ZipEntry("doc.kml"))
        val bytes = java.io.ByteArrayOutputStream().also { write(file, it) }.toByteArray()
        zip.write(bytes)
        zip.closeEntry()
        zip.finish()
        zip.flush()
    }

    private fun tuple(p: GeoPoint) = "${num(p.longitude)},${num(p.latitude)}" + (p.elevationMeters?.let { "," + num(it, 1) } ?: "")
}
