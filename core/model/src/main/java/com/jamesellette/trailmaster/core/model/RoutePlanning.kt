/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import kotlin.math.floor

/**
 * BRouter's routing data comes in 5x5 degree tiles named by their south-west corner: W105_N35 covers
 * 105-100 W and 35-40 N (Session 15).
 */
object RoutingTiles {
    const val SIZE_DEGREES = 5

    fun nameAt(point: GeoPoint): String {
        val lon = (floor(point.longitude / SIZE_DEGREES) * SIZE_DEGREES).toInt().coerceIn(-180, 175)
        val lat = (floor(point.latitude / SIZE_DEGREES) * SIZE_DEGREES).toInt().coerceIn(-90, 85)
        return (if (lon < 0) "W${-lon}" else "E$lon") + "_" + (if (lat < 0) "S${-lat}" else "N$lat")
    }

    /**
     * The tiles a leg between [from] and [to] needs: every tile under the box around them, grown by
     * [marginDegrees] (a route may swing out past its ends to reach a path).
     */
    fun forLeg(from: GeoPoint, to: GeoPoint, marginDegrees: Double = 0.05): Set<String> =
        inBox(
            minOf(from.latitude, to.latitude) - marginDegrees,
            minOf(from.longitude, to.longitude) - marginDegrees,
            maxOf(from.latitude, to.latitude) + marginDegrees,
            maxOf(from.longitude, to.longitude) + marginDegrees,
        )

    /** Tiles under an area, e.g. an offline region. */
    fun forBounds(bounds: BoundingBox): Set<String> = inBox(bounds.south, bounds.west, bounds.north, bounds.east)

    private fun inBox(south: Double, west: Double, north: Double, east: Double): Set<String> {
        val names = linkedSetOf<String>()
        var lat = floor(south / SIZE_DEGREES) * SIZE_DEGREES
        while (lat <= north) {
            var lon = floor(west / SIZE_DEGREES) * SIZE_DEGREES
            while (lon <= east) {
                names += nameAt(GeoPoint(lat + 0.5, lon + 0.5))
                lon += SIZE_DEGREES
            }
            lat += SIZE_DEGREES
        }
        return names
    }
}

/** How a leg of a planned route was drawn. */
enum class LegSource {
    /** Along paths, by the router. */
    ROUTED,

    /** A straight line because the user chose straight-line mode. */
    STRAIGHT,

    /** A straight line standing in for a routed leg: the routing data wasn't on the phone, or no path joins the points. */
    PLACEHOLDER,
}

/** The line from one waypoint to the next. */
data class PlannedLeg(
    val mode: RoutingMode,
    val points: List<GeoPoint>,
    val source: LegSource,
    /** Difficult stretches of a routed leg, from its way tags (Session 16B). */
    val flags: List<LegFlag> = emptyList(),
) {
    val lengthMeters: Double get() = points.zipWithNext { a, b -> distanceMeters(a, b) }.sum()

    companion object {
        fun straight(from: GeoPoint, to: GeoPoint, mode: RoutingMode) = PlannedLeg(
            mode,
            listOf(from, to),
            if (mode == RoutingMode.STRAIGHT_LINE) LegSource.STRAIGHT else LegSource.PLACEHOLDER,
        )
    }
}

/**
 * A route being drawn: its waypoints and, for each waypoint after the first, the leg that reaches it
 * ([legs] has one fewer entry than [points]).
 */
data class RouteDraft(
    val points: List<GeoPoint> = emptyList(),
    val legs: List<PlannedLeg> = emptyList(),
) {
    init {
        require(legs.size == maxOf(points.size - 1, 0)) { "${points.size} points need ${maxOf(points.size - 1, 0)} legs" }
    }

    val line: List<GeoPoint> get() = if (legs.isEmpty()) points else legs.flatMapIndexed { i, leg -> if (i == 0) leg.points else leg.points.drop(1) }
    val lengthMeters: Double get() = legs.sumOf { it.lengthMeters }

    /** Legs still waiting for the router (placeholders). */
    val placeholders: List<Int> get() = legs.indices.filter { legs[it].source == LegSource.PLACEHOLDER }

    /** Adds a waypoint at the end; the new leg starts as a straight placeholder until it's routed. */
    fun append(point: GeoPoint, mode: RoutingMode): RouteDraft =
        if (points.isEmpty()) RouteDraft(listOf(point), emptyList())
        else RouteDraft(points + point, legs + PlannedLeg.straight(points.last(), point, mode))

    /** Moves waypoint [index]; the legs either side become placeholders, keeping their modes. */
    fun move(index: Int, point: GeoPoint): RouteDraft {
        val newPoints = points.toMutableList().also { it[index] = point }
        val newLegs = legs.mapIndexed { i, leg ->
            if (i == index - 1 || i == index) PlannedLeg.straight(newPoints[i], newPoints[i + 1], leg.mode) else leg
        }
        return RouteDraft(newPoints, newLegs)
    }

    /**
     * Deletes waypoint [index]. Inside the route, its two legs become one placeholder (in the mode of
     * the leg that reached it); at either end, the leg to it just goes.
     */
    fun delete(index: Int): RouteDraft {
        val newPoints = points.filterIndexed { i, _ -> i != index }
        val newLegs = when {
            points.size <= 1 -> emptyList()
            index == 0 -> legs.drop(1)
            index == points.lastIndex -> legs.dropLast(1)
            else -> legs.take(index - 1) + PlannedLeg.straight(points[index - 1], points[index + 1], legs[index - 1].mode) + legs.drop(index + 1)
        }
        return RouteDraft(newPoints, newLegs)
    }

    /** Draws leg [index] as [mode] (a placeholder until routed). */
    fun withLegMode(index: Int, mode: RoutingMode) =
        copy(legs = legs.mapIndexed { i, leg -> if (i == index) PlannedLeg.straight(points[i], points[i + 1], mode) else leg })

    /** Puts the router's [leg] in place of leg [index], if the waypoints haven't moved since it was asked for. */
    fun withRoutedLeg(index: Int, from: GeoPoint, to: GeoPoint, leg: PlannedLeg): RouteDraft {
        if (index !in legs.indices || points[index] != from || points[index + 1] != to || legs[index].mode != leg.mode) return this
        return copy(legs = legs.mapIndexed { i, old -> if (i == index) leg else old })
    }

    /**
     * Leg [index] kept as drawn by a finger (Session 15B): [points] between its waypoints, as a
     * straight-line-mode leg, if the waypoints haven't moved since.
     */
    fun withFreehandLeg(index: Int, from: GeoPoint, to: GeoPoint, points: List<GeoPoint>): RouteDraft {
        if (index !in legs.indices || this.points[index] != from || this.points[index + 1] != to) return this
        val line = listOf(from) + points.drop(1).dropLast(1) + to
        return copy(legs = legs.mapIndexed { i, old -> if (i == index) PlannedLeg(RoutingMode.STRAIGHT_LINE, line, LegSource.STRAIGHT) else old })
    }

    /** The route the other way round. */
    fun reversed(): RouteDraft = RouteDraft(
        points.reversed(),
        legs.reversed().map { it.copy(points = it.points.reversed(), flags = WayFlags.reversed(it.flags, it.points.size)) },
    )
}

/** Undo and redo for the route editor: every edit pushes the draft it replaced. */
class EditHistory<T>(initial: T, private val limit: Int = 100) {
    private val undo = ArrayDeque<T>()
    private val redo = ArrayDeque<T>()

    var current: T = initial
        private set

    val canUndo: Boolean get() = undo.isNotEmpty()
    val canRedo: Boolean get() = redo.isNotEmpty()

    /** A change the user made: undoable. */
    fun edit(next: T) {
        if (next == current) return
        undo.addLast(current)
        if (undo.size > limit) undo.removeFirst()
        redo.clear()
        current = next
    }

    /** A change that finishes an edit (a routed leg arriving): not a step of its own. */
    fun replace(next: T) {
        current = next
    }

    fun undo(): T {
        if (undo.isNotEmpty()) {
            redo.addLast(current)
            current = undo.removeLast()
        }
        return current
    }

    fun redo(): T {
        if (redo.isNotEmpty()) {
            undo.addLast(current)
            current = redo.removeLast()
        }
        return current
    }
}

/** Between saved routes and the editor's drafts. */
object RouteDrafts {
    /**
     * The draft for a saved route. Waypoints saved by the editor keep their legs; for older and imported
     * routes, the saved line is cut at the waypoints and kept as it was drawn.
     */
    fun of(route: Route): RouteDraft {
        val waypoints = route.waypoints.sortedBy { it.order }
        if (waypoints.isEmpty()) {
            // An imported line with no waypoints: its ends become waypoints.
            if (route.geometry.size < 2) return RouteDraft()
            return RouteDraft(listOf(route.geometry.first(), route.geometry.last()), listOf(PlannedLeg(route.routingMode, route.geometry, LegSource.ROUTED)))
        }
        val points = waypoints.map { it.point }
        if (points.size < 2) return RouteDraft(points, emptyList())
        if (waypoints.drop(1).all { it.leg != null }) return RouteDraft(points, waypoints.drop(1).map { it.leg!! })
        // Cut the saved line at the vertex nearest each waypoint, in order along the line.
        val line = route.geometry
        if (line.size < 2) return RouteDraft(points, points.zipWithNext { a, b -> PlannedLeg.straight(a, b, route.routingMode) })
        val cuts = mutableListOf<Int>()
        var from = 0
        for (p in points) {
            val i = (from until line.size).minByOrNull { distanceMeters(line[it], p) } ?: from
            cuts += i
            from = i
        }
        val legs = cuts.zipWithNext { a, b ->
            val slice = if (b > a) line.subList(a, b + 1) else listOf(line[a], line[b])
            PlannedLeg(route.routingMode, slice, LegSource.ROUTED)
        }
        return RouteDraft(points, legs)
    }

    /** The waypoints to save for [draft]: each after the first carries the leg that reaches it. */
    fun waypoints(draft: RouteDraft): List<Waypoint> = draft.points.mapIndexed { i, p ->
        Waypoint(order = i, point = p, leg = draft.legs.getOrNull(i - 1))
    }
}

/**
 * A route sketched with a finger (Session 15B): the sketch becomes waypoints a few hundred metres apart,
 * each stretch is routed, and the routed line is kept only where it follows what was drawn; elsewhere
 * the stretch stays as drawn.
 */
object Sketches {
    /** Distance between the waypoints a sketch is cut into. */
    const val SPACING_METERS = 250.0

    /** How far a routed stretch may stray from the sketch and still count as following it. */
    const val MAX_DEVIATION_METERS = 60.0

    /** A sketch starting this close to the route's last waypoint carries on from it. */
    const val JOIN_METERS = 40.0

    /**
     * Where to put waypoints along [sketch], as indexes into it: the start, then one every [spacing]
     * metres along the line, and the end (a last stretch under half of [spacing] joins the one before).
     * Empty when the sketch is too short to be a line.
     */
    fun waypoints(sketch: List<GeoPoint>, spacing: Double = SPACING_METERS): List<Int> {
        if (sketch.size < 2) return emptyList()
        val total = sketch.zipWithNext { a, b -> distanceMeters(a, b) }.sum()
        if (total < MIN_SKETCH_METERS) return emptyList()
        val out = mutableListOf(0)
        var run = 0.0
        for (i in 1 until sketch.size) {
            run += distanceMeters(sketch[i - 1], sketch[i])
            if (run >= spacing && i < sketch.lastIndex) {
                out += i
                run = 0.0
            }
        }
        if (out.size > 1 && run < spacing * 0.5) out.removeAt(out.lastIndex)
        out += sketch.lastIndex
        return out
    }

    /**
     * True if [routed] keeps within [maxDeviation] of the drawn [stretch] all the way and isn't a long
     * way round (no more than twice the drawn length, plus a little for reaching the path).
     */
    fun follows(routed: List<GeoPoint>, stretch: List<GeoPoint>, maxDeviation: Double = MAX_DEVIATION_METERS): Boolean {
        if (routed.size < 2 || stretch.size < 2) return false
        val drawn = stretch.zipWithNext { a, b -> distanceMeters(a, b) }.sum()
        val length = routed.zipWithNext { a, b -> distanceMeters(a, b) }.sum()
        if (length > drawn * 2 + 100) return false
        return densify(routed, maxDeviation / 2).all { distanceToLine(it, stretch) <= maxDeviation }
    }

    /** [points] with near-straight runs dropped (Douglas-Peucker), keeping the drawn shape within [tolerance] metres. */
    fun simplify(points: List<GeoPoint>, tolerance: Double = 10.0): List<GeoPoint> {
        if (points.size <= 2) return points
        val keep = BooleanArray(points.size).also { it[0] = true; it[points.lastIndex] = true }
        val stack = ArrayDeque<Pair<Int, Int>>().apply { addLast(0 to points.lastIndex) }
        while (stack.isNotEmpty()) {
            val (a, b) = stack.removeLast()
            var worst = -1
            var worstD = tolerance
            for (i in a + 1 until b) {
                val d = distanceToSegment(points[i], points[a], points[b])
                if (d > worstD) {
                    worst = i
                    worstD = d
                }
            }
            if (worst >= 0) {
                keep[worst] = true
                stack.addLast(a to worst)
                stack.addLast(worst to b)
            }
        }
        return points.filterIndexed { i, _ -> keep[i] }
    }

    /** Metres from [p] to the nearest point of [line]. */
    fun distanceToLine(p: GeoPoint, line: List<GeoPoint>): Double =
        if (line.size == 1) distanceMeters(p, line[0]) else line.zipWithNext { a, b -> distanceToSegment(p, a, b) }.min()

    private const val MIN_SKETCH_METERS = 30.0

    /** [line] with extra points so no gap is longer than [step] metres (so a long straight routed segment is checked along its length). */
    private fun densify(line: List<GeoPoint>, step: Double): List<GeoPoint> = buildList {
        line.zipWithNext { a, b ->
            add(a)
            val n = (distanceMeters(a, b) / step).toInt()
            for (k in 1..n) {
                val t = k.toDouble() / (n + 1)
                add(GeoPoint(a.latitude + (b.latitude - a.latitude) * t, a.longitude + (b.longitude - a.longitude) * t))
            }
        }
        add(line.last())
    }

    /** Metres from [p] to the segment [a]-[b], on a local flat projection (fine at sketch scale). */
    private fun distanceToSegment(p: GeoPoint, a: GeoPoint, b: GeoPoint): Double {
        val mPerLat = 111_320.0
        val mPerLon = 111_320.0 * kotlin.math.cos(Math.toRadians(p.latitude))
        val ax = (a.longitude - p.longitude) * mPerLon
        val ay = (a.latitude - p.latitude) * mPerLat
        val bx = (b.longitude - p.longitude) * mPerLon
        val by = (b.latitude - p.latitude) * mPerLat
        val dx = bx - ax
        val dy = by - ay
        val len2 = dx * dx + dy * dy
        val t = if (len2 == 0.0) 0.0 else (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0)
        return kotlin.math.hypot(ax + t * dx, ay + t * dy)
    }
}

/** Distance along the route at each waypoint (Session 17A). */
val RouteDraft.waypointMeters: DoubleArray
    get() {
        val out = DoubleArray(points.size)
        for (i in 1 until points.size) out[i] = out[i - 1] + (legs.getOrNull(i - 1)?.lengthMeters ?: 0.0)
        return out
    }

/** The line of the legs from waypoint [from] to waypoint [to] (a day of a multi-day route). */
fun RouteDraft.lineBetween(from: Int, to: Int): List<GeoPoint> =
    if (to <= from) listOfNotNull(points.getOrNull(from))
    else legs.subList(from, to).flatMapIndexed { i, leg -> if (i == 0) leg.points else leg.points.drop(1) }

/**
 * Puts a waypoint [meters] along the route, splitting the leg there into two that keep its mode, shape
 * and flags, and returns the new draft and the waypoint's index. Within [snapMeters] of an existing
 * waypoint, that one is used instead (Session 17A: ending a day at a campsite or shelter on the line).
 */
fun RouteDraft.splitAt(meters: Double, snapMeters: Double = 30.0): Pair<RouteDraft, Int> {
    val at = waypointMeters
    if (points.isEmpty()) return this to -1
    at.indices.minByOrNull { kotlin.math.abs(at[it] - meters) }?.let { nearest ->
        if (kotlin.math.abs(at[nearest] - meters) <= snapMeters) return this to nearest
    }
    val legIndex = (0 until legs.size).firstOrNull { meters > at[it] && meters < at[it + 1] } ?: return this to points.lastIndex
    val leg = legs[legIndex]
    var run = at[legIndex]
    var j = 0
    while (j < leg.points.size - 2 && run + distanceMeters(leg.points[j], leg.points[j + 1]) < meters) {
        run += distanceMeters(leg.points[j], leg.points[j + 1])
        j++
    }
    val a = leg.points[j]
    val b = leg.points[j + 1]
    val seg = distanceMeters(a, b)
    val t = if (seg > 0) ((meters - run) / seg).coerceIn(0.0, 1.0) else 0.0
    val elevation = if (a.elevationMeters != null && b.elevationMeters != null) a.elevationMeters + (b.elevationMeters - a.elevationMeters) * t else null
    val p = GeoPoint(a.latitude + (b.latitude - a.latitude) * t, a.longitude + (b.longitude - a.longitude) * t, elevation)
    // First part: points 0..j then p (index j + 1). Second: p then points j + 1.. (old index m is m - j).
    val first = leg.copy(points = leg.points.subList(0, j + 1) + p, flags = leg.flags.mapNotNull { f ->
        when {
            f.from > j -> null
            else -> f.copy(to = minOf(f.to, j + 1))
        }
    })
    val second = leg.copy(points = listOf(p) + leg.points.subList(j + 1, leg.points.size), flags = leg.flags.mapNotNull { f ->
        when {
            f.to <= j -> null
            else -> f.copy(from = maxOf(f.from - j, 0), to = f.to - j)
        }
    })
    val newPoints = points.toMutableList().also { it.add(legIndex + 1, p) }
    val newLegs = legs.toMutableList().also {
        it[legIndex] = first
        it.add(legIndex + 1, second)
    }
    return RouteDraft(newPoints, newLegs) to legIndex + 1
}
