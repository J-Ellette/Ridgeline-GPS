/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.io.InputStream
import javax.xml.parsers.SAXParserFactory
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import org.xml.sax.Attributes
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler

/** A line read from a GPX file: its name and points in order. */
data class GpxRoute(val name: String?, val points: List<GeoPoint>) {
    val lengthMeters: Double get() = points.zipWithNext { a, b -> distanceMeters(a, b) }.sum()

    /** Total climb from the points' elevations, or null if the file has none. */
    val ascentMeters: Double?
        get() {
            val elevations = points.mapNotNull { it.elevationMeters }
            if (elevations.size < 2) return null
            return elevations.zipWithNext { a, b -> (b - a).coerceAtLeast(0.0) }.sum()
        }
}

class GpxFormatException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Reads the line from a GPX 1.0/1.1 file: track points (`trkpt`) if there are any, otherwise
 * route points (`rtept`). Multiple tracks or segments are joined in file order. Waypoints are
 * ignored here; the full import engine arrives in Session 14.
 */
object GpxParser {
    fun parse(input: InputStream): GpxRoute {
        val handler = Handler()
        try {
            val factory = SAXParserFactory.newInstance().apply {
                isNamespaceAware = true
                // GPX never needs external entities; refusing them blocks XXE attacks from crafted files.
                setFeatureIfSupported("http://apache.org/xml/features/disallow-doctype-decl", true)
                setFeatureIfSupported("http://xml.org/sax/features/external-general-entities", false)
                setFeatureIfSupported("http://xml.org/sax/features/external-parameter-entities", false)
            }
            factory.newSAXParser().parse(input, handler)
        } catch (e: SAXException) {
            throw GpxFormatException("Not a readable GPX file: ${e.message}", e)
        }
        val points = handler.trackPoints.ifEmpty { handler.routePoints }
        if (points.size < 2) throw GpxFormatException("The GPX file has no track or route with at least two points")
        return GpxRoute(handler.name?.trim()?.takeIf { it.isNotEmpty() }, points)
    }

    private fun SAXParserFactory.setFeatureIfSupported(name: String, value: Boolean) {
        runCatching { setFeature(name, value) }
    }

    private class Handler : DefaultHandler() {
        val trackPoints = mutableListOf<GeoPoint>()
        val routePoints = mutableListOf<GeoPoint>()
        var name: String? = null

        private var lat = 0.0
        private var lon = 0.0
        private var ele: Double? = null
        private var inPoint: String? = null
        private val text = StringBuilder()
        private val path = ArrayDeque<String>()

        override fun startElement(uri: String?, localName: String, qName: String?, attributes: Attributes) {
            val tag = localName.ifEmpty { qName.orEmpty() }
            path.addLast(tag)
            text.setLength(0)
            if (tag == "trkpt" || tag == "rtept") {
                lat = attributes.getValue("lat")?.toDoubleOrNull() ?: throw SAXException("$tag without lat")
                lon = attributes.getValue("lon")?.toDoubleOrNull() ?: throw SAXException("$tag without lon")
                ele = null
                inPoint = tag
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            text.appendRange(ch, start, start + length)
        }

        override fun endElement(uri: String?, localName: String, qName: String?) {
            val tag = localName.ifEmpty { qName.orEmpty() }
            path.removeLastOrNull()
            when {
                tag == "ele" && inPoint != null -> ele = text.toString().trim().toDoubleOrNull()
                tag == "trkpt" || tag == "rtept" -> {
                    if (lat !in -90.0..90.0 || lon !in -180.0..180.0) throw SAXException("$tag out of range: $lat,$lon")
                    val point = GeoPoint(lat, lon, ele)
                    if (tag == "trkpt") trackPoints += point else routePoints += point
                    inPoint = null
                }
                // The first name of the file, track or route (not a waypoint's).
                tag == "name" && name == null && path.lastOrNull() in setOf("metadata", "trk", "rte", "gpx") ->
                    name = text.toString()
            }
        }
    }
}

private const val EARTH_RADIUS_METERS = 6_371_008.8

/** Great-circle distance in metres (haversine). */
fun distanceMeters(a: GeoPoint, b: GeoPoint): Double {
    val lat1 = Math.toRadians(a.latitude)
    val lat2 = Math.toRadians(b.latitude)
    val dLat = lat2 - lat1
    val dLon = Math.toRadians(b.longitude - a.longitude)
    val h = sin(dLat / 2).pow(2) + cos(lat1) * cos(lat2) * sin(dLon / 2).pow(2)
    return 2 * EARTH_RADIUS_METERS * asin(sqrt(h.coerceIn(0.0, 1.0)))
}
