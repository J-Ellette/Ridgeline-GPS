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

    /** Marks a line that carries elevations too (a character the encoding never uses). */
    private const val WITH_ELEVATION = '!'
    private const val ELEVATION_FACTOR = 10.0

    /**
     * Like [encode], but keeps elevations (to 0.1 m) when every point has one, so a routed leg's climb
     * survives being saved (Session 15). Read with [decodeWithElevation], which also reads [encode]'s lines.
     */
    fun encodeWithElevation(points: List<GeoPoint>): String {
        if (points.isEmpty() || points.any { it.elevationMeters == null }) return encode(points)
        val out = StringBuilder(points.size * 11).append(WITH_ELEVATION)
        var lastLat = 0L
        var lastLon = 0L
        var lastEle = 0L
        for (p in points) {
            val lat = (p.latitude * FACTOR).roundToLong()
            val lon = (p.longitude * FACTOR).roundToLong()
            val ele = (p.elevationMeters!! * ELEVATION_FACTOR).roundToLong()
            encodeValue(lat - lastLat, out)
            encodeValue(lon - lastLon, out)
            encodeValue(ele - lastEle, out)
            lastLat = lat
            lastLon = lon
            lastEle = ele
        }
        return out.toString()
    }

    fun decodeWithElevation(encoded: String): List<GeoPoint> {
        if (!encoded.startsWith(WITH_ELEVATION)) return decode(encoded)
        val points = ArrayList<GeoPoint>(encoded.length / 9)
        var index = 1
        var lat = 0L
        var lon = 0L
        var ele = 0L
        while (index < encoded.length) {
            val (dLat, a) = decodeValue(encoded, index)
            val (dLon, b) = decodeValue(encoded, a)
            val (dEle, c) = decodeValue(encoded, b)
            index = c
            lat += dLat
            lon += dLon
            ele += dEle
            points += GeoPoint(lat / FACTOR, lon / FACTOR, ele / ELEVATION_FACTOR)
        }
        return points
    }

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
