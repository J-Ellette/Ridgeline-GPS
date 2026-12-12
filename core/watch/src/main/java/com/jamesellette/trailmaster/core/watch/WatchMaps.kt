/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.watch

import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.NamedPoint
import com.jamesellette.trailmaster.core.model.PolylineCodec
import com.jamesellette.trailmaster.core.model.Sketches
import com.jamesellette.trailmaster.core.model.distanceMeters
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max

/**
 * Makes the watch's [WatchMap] (Session 24C). A line of up to [WHOLE_METERS] goes whole; a longer one (the PCT)
 * goes as a [WINDOW_METERS] stretch around the hiker that moves on in [STEP_METERS] steps. The track goes as
 * its last [TRACK_METERS]. Both are simplified to fit one message, so the watch never waits long for it.
 */
object WatchMaps {
    const val WHOLE_METERS = 50_000.0
    const val WINDOW_METERS = 40_000.0
    const val STEP_METERS = 10_000.0
    const val TRACK_METERS = 30_000.0

    /** The map is asked for again after this much more walking, for the track; the watch draws the rest live. */
    const val TRACK_STEP_METERS = 500.0

    /** Under the Data Layer's 100 KB a message. */
    const val MAX_BYTES = 90_000

    private const val LINE_POINTS = 2_500
    private const val TRACK_POINTS = 1_500
    private const val TOLERANCE_METERS = 3.0

    /** Places this far beyond the stretch sent are kept, so the next one ahead still shows. */
    private const val PLACE_MARGIN_METERS = 1_000.0

    /** Where the stretch sent starts, in metres along a line [lengthMeters] long, with the hiker [alongMeters] along it. */
    fun windowStart(lengthMeters: Double, alongMeters: Double?): Double {
        if (lengthMeters <= WHOLE_METERS) return 0.0
        val stepped = floor(((alongMeters ?: 0.0) - WINDOW_METERS / 2) / STEP_METERS) * STEP_METERS
        return stepped.coerceIn(0.0, max(0.0, lengthMeters - WINDOW_METERS))
    }

    /**
     * Names the map that goes with a hike: it changes when the line, its stretch, or the track's
     * [TRACK_STEP_METERS] does, which is when the watch asks again. Null with nothing to map.
     */
    fun key(lineId: String?, windowStart: Double, walkedMeters: Double): String =
        "${lineId ?: "-"}|${windowStart.toLong()}|${floor(walkedMeters / TRACK_STEP_METERS).toLong()}"

    fun lengthOf(points: List<GeoPoint>): Double = points.zipWithNext { a, b -> distanceMeters(a, b) }.sum()

    /** The part of [points] from [from] to [to] metres along, with the points either side so it reaches both ends. */
    fun cut(points: List<GeoPoint>, from: Double, to: Double): List<GeoPoint> {
        if (points.size < 2) return points
        val out = ArrayList<GeoPoint>()
        var along = 0.0
        var previous: GeoPoint? = null
        for (p in points) {
            if (previous != null) along += distanceMeters(previous, p)
            val inside = along in from..to
            if (inside && out.isEmpty() && previous != null) out += previous
            if (inside) out += p
            if (along > to) {
                // One long segment can span the whole stretch.
                if (out.isEmpty() && previous != null) out += previous
                out += p
                break
            }
            previous = p
        }
        return out
    }

    /** The last [meters] of [points]. */
    fun tail(points: List<GeoPoint>, meters: Double): List<GeoPoint> {
        if (points.size < 2) return points
        var walked = 0.0
        var i = points.lastIndex
        while (i > 0 && walked < meters) {
            walked += distanceMeters(points[i - 1], points[i])
            i--
        }
        return points.subList(i, points.size)
    }

    /** Fewer points, the shape kept within a few metres, then more loosely until at most [limit]. */
    fun fit(points: List<GeoPoint>, limit: Int): List<GeoPoint> {
        var tolerance = TOLERANCE_METERS
        var out = Sketches.simplify(points, tolerance).map { GeoPoint(it.latitude, it.longitude) }
        while (out.size > limit) {
            tolerance *= 2
            out = Sketches.simplify(points, tolerance).map { GeoPoint(it.latitude, it.longitude) }
        }
        return out
    }

    /**
     * The map for a hike following [line] (empty for none) with its [waypoints], [alongMeters] along it, having
     * walked [track]. Halves what it sends until it fits in [MAX_BYTES].
     */
    fun build(
        key: String,
        name: String?,
        line: List<GeoPoint>,
        waypoints: List<NamedPoint>,
        alongMeters: Double?,
        track: List<GeoPoint>,
    ): WatchMap {
        val length = lengthOf(line)
        val start = windowStart(length, alongMeters)
        val stretch = if (length <= WHOLE_METERS) line else cut(line, start, start + WINDOW_METERS)
        val recent = tail(track, TRACK_METERS)
        val places = near(waypoints, stretch.ifEmpty { recent })
        var lineLimit = LINE_POINTS
        var trackLimit = TRACK_POINTS
        while (true) {
            val map = WatchMap(
                key = key,
                name = name,
                line = PolylineCodec.encodeParts(listOf(fit(stretch, lineLimit))),
                track = PolylineCodec.encodeParts(listOf(fit(recent, trackLimit))),
                places = places,
            )
            if (WatchJson.encode(map).size <= MAX_BYTES || lineLimit < 50) return map
            lineLimit /= 2
            trackLimit /= 2
        }
    }

    /** The places within [PLACE_MARGIN_METERS] of the box round [shape], or all of them with no shape. */
    private fun near(waypoints: List<NamedPoint>, shape: List<GeoPoint>): List<WatchMapPlace> {
        val kept = if (shape.isEmpty()) {
            waypoints
        } else {
            val lat = PLACE_MARGIN_METERS / 111_320.0
            val lon = lat / max(0.05, cos(Math.toRadians(shape.first().latitude)))
            val south = shape.minOf { it.latitude } - lat
            val north = shape.maxOf { it.latitude } + lat
            val west = shape.minOf { it.longitude } - lon
            val east = shape.maxOf { it.longitude } + lon
            waypoints.filter { it.point.latitude in south..north && it.point.longitude in west..east }
        }
        return kept.take(MAX_PLACES).map { WatchMapPlace(it.name, it.point.latitude, it.point.longitude) }
    }

    private const val MAX_PLACES = 200
}
