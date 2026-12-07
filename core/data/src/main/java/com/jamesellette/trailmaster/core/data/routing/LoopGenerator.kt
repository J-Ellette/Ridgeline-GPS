/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.routing

import com.jamesellette.trailmaster.core.data.repository.TrailRepository
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.DayPlanning
import com.jamesellette.trailmaster.core.model.Difficulty
import com.jamesellette.trailmaster.core.model.TrailShape
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.LoopPlanning
import com.jamesellette.trailmaster.core.model.PlannedLeg
import com.jamesellette.trailmaster.core.model.RouteDraft
import com.jamesellette.trailmaster.core.model.RoutingMode
import com.jamesellette.trailmaster.core.model.Trail
import com.jamesellette.trailmaster.core.model.TrailAccess
import com.jamesellette.trailmaster.core.model.TrailFilter
import javax.inject.Inject
import kotlin.math.abs
import kotlinx.coroutines.flow.first

/** A generated loop: the route, and the trail it walks to and along, if any (Session 17B). */
data class GeneratedLoop(
    val draft: RouteDraft,
    val trail: Trail?,
    /** How much of the loop is on that trail. */
    val trailMeters: Double = 0.0,
    /** Share of the loop that runs back over itself (0 for a clean ring). */
    val retraced: Double = 0.0,
) {
    val lengthMeters: Double get() = draft.lengthMeters
}

sealed interface LoopOutcome {
    data class Made(val loop: GeneratedLoop) : LoopOutcome

    /** The routing data for the area isn't on the phone. */
    data class NeedsData(val tiles: Set<String>) : LoopOutcome

    /** No loop could be routed from here (e.g. no paths nearby). */
    data object None : LoopOutcome
}

/**
 * "Generate a Hike" (Session 17B): a loop that starts and ends at the same point, of a chosen length,
 * routed by BRouter like the route planner's legs.
 *
 * When a trail in the downloaded trail data is within reach, the loop walks to it, follows it one way
 * (never turning back along it), and comes home by a different way, pushed out to one side through a
 * via point; otherwise it goes round a circle through the start. Each is resized and re-routed until
 * it's within [FITS] of the length, and a loop that runs back over itself for more than [MAX_RETRACED]
 * of its length is passed over for another. [attempt] picks a different loop for "Try another".
 */
class LoopGenerator @Inject constructor(
    private val planner: RoutePlanner,
    private val trails: TrailRepository,
) {
    /**
     * [path] is a path the user tapped on the map that isn't in the trail list (Session 22B): it's tried
     * first, as if it were a trail, so the loop follows it rather than the nearest listed trail or a road.
     */
    suspend fun generate(start: GeoPoint, targetMeters: Double, mode: RoutingMode, attempt: Int, path: List<GeoPoint>? = null): LoopOutcome {
        var closest: GeneratedLoop? = null
        fun score(l: GeneratedLoop) = abs(l.lengthMeters - targetMeters) / targetMeters + l.retraced
        fun keep(l: GeneratedLoop) {
            if (closest == null || score(l) < score(closest!!)) closest = l
        }
        fun good(l: GeneratedLoop) = abs(l.lengthMeters - targetMeters) <= targetMeters * FITS && l.retraced <= MAX_RETRACED

        // A trail within reach first: each trail each way along it and home on each side, starting where [attempt] says.
        val tapped = path?.takeIf { it.size >= 2 }?.let { line ->
            LoopPlanning.trailsWithinReach(start, listOf(pathAsTrail(line)), targetMeters * MAX_ACCESS_SHARE, minTrailMeters = MIN_PATH)
        }.orEmpty()
        val reach = tapped + trailsWithinReach(start, targetMeters)
        val options = reach.flatMap { a -> listOf(true, false).flatMap { forward -> listOf(1, -1).map { side -> Triple(a, forward, side) } } }
        for (k in 0 until minOf(options.size, MAX_TRAIL_TRIES)) {
            val (access, forward, side) = options[(attempt + k) % options.size]
            when (val made = trailLoop(start, access, forward, side, targetMeters, mode)) {
                is LoopOutcome.NeedsData -> return made
                is LoopOutcome.Made -> if (good(made.loop)) return made else keep(made.loop)
                LoopOutcome.None -> Unit
            }
        }
        // Only when no trail loop fits: round a circle, a few ways.
        for (k in 0 until CIRCLE_TRIES) {
            when (val made = circleLoop(start, targetMeters, mode, attempt + k)) {
                is LoopOutcome.NeedsData -> return made
                is LoopOutcome.Made -> if (good(made.loop)) return made else keep(made.loop)
                LoopOutcome.None -> Unit
            }
        }
        return closest?.let { LoopOutcome.Made(it) } ?: LoopOutcome.None
    }

    /** A tapped path as a trail the loop can walk along. */
    private fun pathAsTrail(line: List<GeoPoint>) = Trail(
        id = TAPPED_PATH_ID,
        name = "",
        lengthMeters = DayPlanning.cumulative(line).last(),
        ascentMeters = 0.0,
        descentMeters = 0.0,
        shape = TrailShape.POINT_TO_POINT,
        difficulty = Difficulty.MODERATE,
        start = line.first(),
        bounds = BoundingBox(line.minOf { it.latitude }, line.minOf { it.longitude }, line.maxOf { it.latitude }, line.maxOf { it.longitude }),
        geometry = line,
        updatedAt = java.time.Instant.EPOCH,
    )

    /** Trails close enough that walking there and back leaves room for some of the trail. */
    private suspend fun trailsWithinReach(start: GeoPoint, targetMeters: Double): List<TrailAccess> {
        val maxAccess = targetMeters * MAX_ACCESS_SHARE
        val box = boxAround(start, maxAccess + 2_000.0)
        val nearby = runCatching { trails.find(TrailFilter(), area = box, limit = 200).first() }.getOrDefault(emptyList())
        return LoopPlanning.trailsWithinReach(start, nearby, maxAccess).take(MAX_TRAILS)
    }

    /**
     * Start → the nearest point of the trail → along it one way → home through a via point out to [side].
     * The stretch on the trail grows first; once the trail runs out, the way home bulges out further.
     */
    private suspend fun trailLoop(start: GeoPoint, access: TrailAccess, forward: Boolean, side: Int, targetMeters: Double, mode: RoutingMode): LoopOutcome {
        val line = access.trail.geometry
        val room = LoopPlanning.roomAlong(line, access.entryAlongMeters, forward)
        // A tapped path may be short; a listed trail needs some length to be worth walking to.
        val minOnTrail = if (access.trail.id == TAPPED_PATH_ID) minOf(MIN_ON_TRAIL, room) else MIN_ON_TRAIL
        if (room < minOnTrail || room < MIN_PATH / 2) return LoopOutcome.None
        var onTrail = (targetMeters - 2.4 * access.accessMeters).coerceIn(minOnTrail, room)
        var bulge = START_BULGE
        var best: GeneratedLoop? = null
        repeat(ITERATIONS) {
            val (along, went) = LoopPlanning.walkAlongOneWay(line, access.entryAlongMeters, onTrail, forward)
            if (along.isEmpty()) return best?.let { LoopOutcome.Made(it) } ?: LoopOutcome.None
            val exit = along.last()
            val via = LoopPlanning.returnVia(exit, start, side, bulge)
            val points = listOf(start, access.entry) + along + via + start
            val draft = when (val routed = route(points, mode)) {
                is Routed.Ok -> routed.draft
                is Routed.Missing -> return LoopOutcome.NeedsData(routed.tiles)
                Routed.Failed -> return best?.let { LoopOutcome.Made(it) } ?: LoopOutcome.None
            }
            val loop = GeneratedLoop(draft, access.trail, went, LoopPlanning.retraced(draft.line))
            if (best == null || better(loop, best!!, targetMeters)) best = loop
            val error = loop.lengthMeters - targetMeters
            if (abs(error) <= targetMeters * TOLERANCE && loop.retraced <= MAX_RETRACED) return LoopOutcome.Made(loop)
            when {
                // Too short: more of the trail if there's any left, else a wider way home.
                error < 0 && went < room - 1 -> onTrail = (onTrail - error * 0.8).coerceAtMost(room)
                error < 0 -> bulge += BULGE_STEP
                // Too long: a narrower way home first, then less of the trail.
                bulge > MIN_BULGE + 1e-6 -> bulge = (bulge - BULGE_STEP).coerceAtLeast(MIN_BULGE)
                else -> onTrail = (onTrail - error * 0.8).coerceAtLeast(minOnTrail)
            }
            // A way home that runs back along the way out: push it further out.
            if (loop.retraced > MAX_RETRACED) bulge += BULGE_STEP
        }
        return best?.let { LoopOutcome.Made(it) } ?: LoopOutcome.None
    }

    /** Round a circle through the start, its centre on a different bearing for each attempt. */
    private suspend fun circleLoop(start: GeoPoint, targetMeters: Double, mode: RoutingMode, attempt: Int): LoopOutcome {
        val bearing = (attempt * GOLDEN_ANGLE) % 360
        var circle = targetMeters * CIRCLE_START
        var best: GeneratedLoop? = null
        // The routed length jumps as the circle crosses onto other paths: narrow in between the last
        // circle that came out too short and the last too long.
        var tooShort: Double? = null
        var tooLong: Double? = null
        repeat(CIRCLE_ITERATIONS) {
            val points = listOf(start) + LoopPlanning.circle(start, circle, bearing) + start
            val draft = when (val routed = route(points, mode)) {
                is Routed.Ok -> routed.draft
                is Routed.Missing -> return LoopOutcome.NeedsData(routed.tiles)
                Routed.Failed -> return best?.let { LoopOutcome.Made(it) } ?: LoopOutcome.None
            }
            val loop = GeneratedLoop(draft, null, retraced = LoopPlanning.retraced(draft.line))
            if (best == null || better(loop, best!!, targetMeters)) best = loop
            if (abs(loop.lengthMeters - targetMeters) <= targetMeters * TOLERANCE && loop.retraced <= MAX_RETRACED) return LoopOutcome.Made(loop)
            if (loop.lengthMeters < targetMeters) tooShort = circle else tooLong = circle
            val lo = tooShort
            val hi = tooLong
            circle = if (lo != null && hi != null) (lo + hi) / 2 else circle * targetMeters / loop.lengthMeters
        }
        return best?.let { LoopOutcome.Made(it) } ?: LoopOutcome.None
    }

    private fun better(a: GeneratedLoop, b: GeneratedLoop, target: Double) =
        abs(a.lengthMeters - target) / target + a.retraced < abs(b.lengthMeters - target) / target + b.retraced

    private sealed interface Routed {
        data class Ok(val draft: RouteDraft) : Routed
        data class Missing(val tiles: Set<String>) : Routed
        data object Failed : Routed
    }

    /**
     * Routes each leg between [points]; a leg no path joins fails the loop. The first and last legs are
     * joined to the exact start, so the line begins and ends where the user does, not on the nearest path.
     */
    private suspend fun route(points: List<GeoPoint>, mode: RoutingMode): Routed {
        val legs = mutableListOf<PlannedLeg>()
        val missing = mutableSetOf<String>()
        for ((from, to) in points.zipWithNext()) {
            when (val o = planner.route(from, to, mode)) {
                is LegOutcome.Routed -> legs += o.leg
                is LegOutcome.NeedsData -> missing += o.tiles
                is LegOutcome.NoPath -> return Routed.Failed
            }
        }
        if (missing.isNotEmpty()) return Routed.Missing(missing)
        val start = points.first()
        val closed = legs.mapIndexed { i, leg ->
            var p = leg.points
            if (i == 0 && p.first() != start) p = listOf(start) + p
            if (i == legs.lastIndex && p.last() != start) p = p + start
            if (p === leg.points) leg else leg.copy(points = p, flags = leg.flags.map { f -> if (i == 0 && leg.points.first() != start) f.copy(from = f.from + 1, to = f.to + 1) else f })
        }
        return Routed.Ok(LoopPlanning.trimSpurs(RouteDraft(points, closed)))
    }

    private fun boxAround(p: GeoPoint, meters: Double): BoundingBox {
        val n = LoopPlanning.destination(p, meters, 0.0)
        val e = LoopPlanning.destination(p, meters, 90.0)
        val s = LoopPlanning.destination(p, meters, 180.0)
        val w = LoopPlanning.destination(p, meters, 270.0)
        return BoundingBox(s.latitude, w.longitude, n.latitude, e.longitude)
    }

    companion object {
        /** A loop this close to the length stops the search for that option. */
        const val TOLERANCE = 0.08

        /** A loop within this of the length, retracing no more than [MAX_RETRACED], is the one shown. */
        const val FITS = 0.10
        const val MAX_RETRACED = 0.25
        private const val ITERATIONS = 6
        private const val CIRCLE_ITERATIONS = 8
        private const val MAX_TRAIL_TRIES = 8
        private const val CIRCLE_TRIES = 3
        private const val MAX_ACCESS_SHARE = 0.3
        private const val MAX_TRAILS = 4
        private const val MIN_ON_TRAIL = 300.0
        /** A tapped path shorter than this isn't worth building the loop around. */
        private const val MIN_PATH = 150.0
        const val TAPPED_PATH_ID = "tapped-path"
        private const val START_BULGE = 0.35
        private const val MIN_BULGE = 0.15
        private const val BULGE_STEP = 0.25

        /** A routed circle comes out longer than the circle: start a little small. */
        private const val CIRCLE_START = 0.8
        private const val GOLDEN_ANGLE = 137.5
    }
}
