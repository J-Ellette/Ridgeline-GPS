/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** A trail within reach of a loop's start: where to join it and how far that is (Session 17B). */
data class TrailAccess(val trail: Trail, val entry: GeoPoint, val entryAlongMeters: Double, val accessMeters: Double, val trailLengthMeters: Double)

/** Geometry for "Generate a Hike" loops (Session 17B). */
object LoopPlanning {
    private const val EARTH_RADIUS = 6_371_008.8

    /** The point [meters] from [from] on [bearingDegrees] (0 north, 90 east). */
    fun destination(from: GeoPoint, meters: Double, bearingDegrees: Double): GeoPoint {
        val d = meters / EARTH_RADIUS
        val b = Math.toRadians(bearingDegrees)
        val lat1 = Math.toRadians(from.latitude)
        val lon1 = Math.toRadians(from.longitude)
        val lat2 = asin(sin(lat1) * cos(d) + cos(lat1) * sin(d) * cos(b))
        val lon2 = lon1 + atan2(sin(b) * sin(d) * cos(lat1), cos(d) - sin(lat1) * sin(lat2))
        return GeoPoint(Math.toDegrees(lat2), (Math.toDegrees(lon2) + 540) % 360 - 180)
    }

    /**
     * Waypoints for a neighbourhood loop: [count] points on a circle that passes through [start], the
     * circle's centre lying on [bearingDegrees] from it, sized so its circumference is [circleMeters].
     * The start itself isn't included.
     */
    fun circle(start: GeoPoint, circleMeters: Double, bearingDegrees: Double, count: Int = 4): List<GeoPoint> {
        val radius = circleMeters / (2 * PI)
        val centre = destination(start, radius, bearingDegrees)
        val startAngle = bearingDegrees + 180 // where the start sits, seen from the centre
        return (1..count).map { i -> destination(centre, radius, startAngle + 360.0 * i / (count + 1)) }
    }

    /**
     * One line from the pieces of a path the map drew (Session 22B). Map tiles cut a path at their edges
     * and each tile keeps a margin, so neighbouring pieces overlap a little: a piece joins the line when an
     * end of the line lies within [joinMeters] of it, and only its part beyond that end is added. Starts
     * from the piece nearest [near]; pieces that don't join are left out.
     */
    fun stitch(pieces: List<List<GeoPoint>>, near: GeoPoint, joinMeters: Double = 25.0): List<GeoPoint> {
        val left = pieces.filter { it.size >= 2 }.toMutableList()
        if (left.isEmpty()) return emptyList()
        val first = left.minBy { Sketches.distanceToLine(near, it) }
        left.remove(first)
        var line = first
        while (left.isNotEmpty()) {
            val next = left.firstNotNullOfOrNull { piece -> extend(line, piece, joinMeters)?.let { piece to it } } ?: break
            left.remove(next.first)
            line = next.second
        }
        return line
    }

    /** [line] carried on along [piece], if one of its ends touches it; null if neither does. */
    private fun extend(line: List<GeoPoint>, piece: List<GeoPoint>, joinMeters: Double): List<GeoPoint>? {
        fun nearestIndex(p: GeoPoint) = piece.indices.minBy { distanceMeters(piece[it], p) }
        // The piece's end that's further from the line is where the line goes on to.
        val firstFar = Sketches.distanceToLine(piece.first(), line) > Sketches.distanceToLine(piece.last(), line)
        val tail = line.last()
        if (Sketches.distanceToLine(tail, piece) <= joinMeters) {
            val k = nearestIndex(tail)
            val beyond = if (firstFar) piece.subList(0, k).reversed() else piece.subList(k + 1, piece.size)
            if (beyond.isNotEmpty()) return line + beyond
        }
        val head = line.first()
        if (Sketches.distanceToLine(head, piece) <= joinMeters) {
            val k = nearestIndex(head)
            val before = if (firstFar) piece.subList(0, k) else piece.subList(k + 1, piece.size).reversed()
            if (before.isNotEmpty()) return before + line
        }
        return null
    }

    /** Trails whose nearest point is within [maxAccessMeters] of [start], nearest first. */
    fun trailsWithinReach(start: GeoPoint, trails: List<Trail>, maxAccessMeters: Double, minTrailMeters: Double = 300.0): List<TrailAccess> =
        trails.mapNotNull { t ->
            val line = t.geometry
            if (line.size < 2) return@mapNotNull null
            val along = DayPlanning.cumulative(line)
            if (along.last() < minTrailMeters) return@mapNotNull null
            val at = DayPlanning.locate(line, along, start) ?: return@mapNotNull null
            if (at.offMeters > maxAccessMeters) return@mapNotNull null
            TrailAccess(t, pointAlong(line, along, at.alongMeters), at.alongMeters, at.offMeters, along.last())
        }.sortedBy { it.accessMeters }

    /** The point [meters] along [line] (cumulative distances [along]). */
    fun pointAlong(line: List<GeoPoint>, along: DoubleArray, meters: Double): GeoPoint {
        val m = meters.coerceIn(0.0, along.last())
        val i = along.indexOfFirst { it >= m }.let { if (it <= 0) 1 else it }
        val seg = along[i] - along[i - 1]
        val t = if (seg > 0) (m - along[i - 1]) / seg else 0.0
        val a = line[i - 1]
        val b = line[i]
        return GeoPoint(a.latitude + (b.latitude - a.latitude) * t, a.longitude + (b.longitude - a.longitude) * t)
    }

    /**
     * Points to walk [meters] along [line] from [fromAlong], [forward] or back, every [stepMeters] (so the
     * router keeps to the trail), turning round at the trail's end if it's shorter than that. The last
     * point is where the walk along the trail ends.
     */
    fun walkAlong(line: List<GeoPoint>, fromAlong: Double, meters: Double, forward: Boolean, stepMeters: Double = 500.0): List<GeoPoint> {
        val along = DayPlanning.cumulative(line)
        val total = along.last()
        val out = mutableListOf<GeoPoint>()
        var position = fromAlong
        var direction = if (forward) 1 else -1
        var left = meters
        var sinceLast = 0.0
        while (left > 1e-6) {
            val room = if (direction > 0) total - position else position
            if (room <= 1e-6) {
                // The trail's end: turn round, marking the end so the router goes all the way to it.
                out += pointAlong(line, along, position)
                direction = -direction
                sinceLast = 0.0
                continue
            }
            val step = minOf(left, room, stepMeters - sinceLast)
            position += direction * step
            left -= step
            sinceLast += step
            if (sinceLast >= stepMeters - 1e-6 || left <= 1e-6) {
                out += pointAlong(line, along, position)
                sinceLast = 0.0
            }
        }
        // Drop back-to-back repeats only (a turn at the end can land on a point already passed).
        return out.filterIndexed { i, p -> i == 0 || p != out[i - 1] }
    }

    /**
     * Points to walk up to [meters] along [line] from [fromAlong], [forward] or back, every [stepMeters],
     * stopping at the trail's end rather than turning back (a loop never retraces the trail). Returns the
     * points and how far along the trail they actually go.
     */
    fun walkAlongOneWay(line: List<GeoPoint>, fromAlong: Double, meters: Double, forward: Boolean, stepMeters: Double = 500.0): Pair<List<GeoPoint>, Double> {
        val along = DayPlanning.cumulative(line)
        val room = if (forward) along.last() - fromAlong else fromAlong
        val go = meters.coerceIn(0.0, room)
        if (go <= 1.0) return emptyList<GeoPoint>() to 0.0
        val steps = kotlin.math.ceil(go / stepMeters).toInt().coerceAtLeast(1)
        val points = (1..steps).map { k ->
            val d = go * k / steps
            pointAlong(line, along, if (forward) fromAlong + d else fromAlong - d)
        }
        return points to go
    }

    /** How far along the trail is left from [fromAlong], [forward] or back. */
    fun roomAlong(line: List<GeoPoint>, fromAlong: Double, forward: Boolean): Double {
        val total = DayPlanning.cumulative(line).last()
        return if (forward) total - fromAlong else fromAlong
    }

    /**
     * A point for the way home that keeps the return off the way out: from the middle of [from]-[to], out to
     * one [side] (+1 right of the direction home, -1 left) by [bulge] times their distance.
     */
    fun returnVia(from: GeoPoint, to: GeoPoint, side: Int, bulge: Double): GeoPoint {
        val mid = GeoPoint((from.latitude + to.latitude) / 2, (from.longitude + to.longitude) / 2)
        val d = distanceMeters(from, to)
        val home = bearing(from, to)
        return destination(mid, d * bulge, home + 90.0 * side)
    }

    /** Initial bearing from [a] to [b], degrees. */
    fun bearing(a: GeoPoint, b: GeoPoint): Double {
        val lat1 = Math.toRadians(a.latitude)
        val lat2 = Math.toRadians(b.latitude)
        val dLon = Math.toRadians(b.longitude - a.longitude)
        val y = sin(dLon) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
        return (Math.toDegrees(atan2(y, x)) + 360) % 360
    }

    /**
     * The share of a loop's length that runs back over another part of itself (within [toleranceMeters]),
     * not counting stretches next to each other along the loop. 0 for a clean ring, about 1 for an out-and-back.
     */
    fun retraced(line: List<GeoPoint>, toleranceMeters: Double = 20.0, stepMeters: Double = 25.0): Double {
        if (line.size < 2) return 0.0
        val along = DayPlanning.cumulative(line)
        val total = along.last()
        if (total <= 0) return 0.0
        val count = (total / stepMeters).toInt().coerceIn(2, 2_000)
        val samples = (0..count).map { k -> pointAlong(line, along, total * k / count) }
        val spacing = total / count
        // Near the start the loop leaves and comes back past the same spot: that's not retracing.
        val ignoreEnds = 150.0
        val k = kotlin.math.cos(Math.toRadians(samples[0].latitude))
        val degTol = toleranceMeters / 111_320.0
        var over = 0
        for (i in samples.indices) {
            val di = i * spacing
            if (di < ignoreEnds || total - di < ignoreEnds) continue
            val p = samples[i]
            for (j in samples.indices) {
                if (kotlin.math.abs(i - j) * spacing < 3 * toleranceMeters + stepMeters) continue
                val q = samples[j]
                val dy = p.latitude - q.latitude
                if (dy > degTol || dy < -degTol) continue
                val dx = (p.longitude - q.longitude) * k
                if (dx * dx + dy * dy <= degTol * degTol) {
                    over++
                    break
                }
            }
        }
        return over.toDouble() / samples.size
    }

    /** [line] closed at [start]: the routed ends (on the nearest path) joined to the exact start point. */
    fun closedAt(start: GeoPoint, line: List<GeoPoint>): List<GeoPoint> {
        if (line.isEmpty()) return line
        val head = if (line.first() != start) listOf(start) else emptyList()
        val tail = if (line.last() != start) listOf(start) else emptyList()
        return head + line + tail
    }

    /**
     * Removes the dead-end spurs at a loop's waypoints: where a leg runs out to its waypoint and the next
     * leg comes straight back the same way (a waypoint that landed on a dead end), both are cut back to
     * where they part and the waypoint moves there. The first and last waypoints (the start) stay.
     */
    fun trimSpurs(draft: RouteDraft, toleranceMeters: Double = 15.0, minSpurMeters: Double = 40.0): RouteDraft {
        if (draft.legs.size < 2) return draft
        val points = draft.points.toMutableList()
        val legs = draft.legs.toMutableList()
        for (k in 0 until legs.size - 1) {
            val into = legs[k].points
            val outOf = legs[k + 1].points
            if (into.size < 2 || outOf.size < 2) continue
            // Walk back along the way in while it stays on the way out.
            var i = into.lastIndex
            while (i > 0 && Sketches.distanceToLine(into[i - 1], outOf) <= toleranceMeters) i--
            var j = 0
            while (j < outOf.lastIndex && Sketches.distanceToLine(outOf[j + 1], into) <= toleranceMeters) j++
            val spur = into.subList(i, into.size).zipWithNext { a, b -> distanceMeters(a, b) }.sum()
            if (i == 0 || j == outOf.lastIndex || spur < minSpurMeters) continue
            val junction = into[i]
            legs[k] = legs[k].copy(
                points = into.subList(0, i + 1),
                flags = legs[k].flags.filter { it.from < i }.map { it.copy(to = minOf(it.to, i)) },
            )
            legs[k + 1] = legs[k + 1].copy(
                points = listOf(junction) + outOf.subList(j + 1, outOf.size),
                flags = legs[k + 1].flags.filter { it.to > j }.map { it.copy(from = maxOf(it.from - j, 0), to = it.to - j) },
            )
            points[k + 1] = junction
        }
        return RouteDraft(points, legs)
    }
}
