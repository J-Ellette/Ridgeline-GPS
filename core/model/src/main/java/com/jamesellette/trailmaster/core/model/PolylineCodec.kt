/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import kotlin.math.roundToLong

/**
 * Encoded polyline format (the Google algorithm) at 6 decimal places, about 0.1 m precision.
 * Encodes latitude/longitude only; elevation is not stored.
 */
object PolylineCodec {
    private const val FACTOR = 1e6

    fun encode(points: List<GeoPoint>): String {
        val out = StringBuilder(points.size * 8)
        var lastLat = 0L
        var lastLon = 0L
        for (p in points) {
            val lat = (p.latitude * FACTOR).roundToLong()
            val lon = (p.longitude * FACTOR).roundToLong()
            encodeValue(lat - lastLat, out)
            encodeValue(lon - lastLon, out)
            lastLat = lat
            lastLon = lon
        }
        return out.toString()
    }

    /** Several lines in one string, separated by spaces (a character the encoding never uses). */
    fun encodeParts(parts: List<List<GeoPoint>>): String =
        parts.filter { it.isNotEmpty() }.joinToString(PART_SEPARATOR.toString()) { encode(it) }

    fun decodeParts(encoded: String): List<List<GeoPoint>> =
        encoded.split(PART_SEPARATOR).filter { it.isNotEmpty() }.map { decode(it) }

    private const val PART_SEPARATOR = ' '

    fun decode(encoded: String): List<GeoPoint> {
        val points = ArrayList<GeoPoint>(encoded.length / 6)
        var index = 0
        var lat = 0L
        var lon = 0L
        while (index < encoded.length) {
            val (dLat, next) = decodeValue(encoded, index)
            val (dLon, after) = decodeValue(encoded, next)
            index = after
            lat += dLat
            lon += dLon
            points += GeoPoint(lat / FACTOR, lon / FACTOR)
        }
        return points
    }

    private fun encodeValue(value: Long, out: StringBuilder) {
        var v = if (value < 0) (value shl 1).inv() else value shl 1
        while (v >= 0x20) {
            out.append(((0x20L or (v and 0x1f)) + 63).toInt().toChar())
            v = v shr 5
        }
        out.append((v + 63).toInt().toChar())
    }

    private fun decodeValue(encoded: String, start: Int): Pair<Long, Int> {
        var result = 0L
        var shift = 0
        var index = start
        while (true) {
            require(index < encoded.length) { "Truncated polyline at index $index" }
            val b = encoded[index++].code - 63
            result = result or ((b and 0x1f).toLong() shl shift)
            shift += 5
            if (b < 0x20) break
        }
        val value = if (result and 1L != 0L) (result shr 1).inv() else result shr 1
        return value to index
    }
}
