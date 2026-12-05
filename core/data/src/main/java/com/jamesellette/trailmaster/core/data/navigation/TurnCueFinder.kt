/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.navigation

import com.jamesellette.trailmaster.core.data.routing.RoutePlanner
import com.jamesellette.trailmaster.core.data.routing.RoutedStretch
import com.jamesellette.trailmaster.core.model.CueMatching
import com.jamesellette.trailmaster.core.model.CuePlan
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.JunctionFilter
import com.jamesellette.trailmaster.core.model.LineCoverage
import com.jamesellette.trailmaster.core.model.RouteWarning
import com.jamesellette.trailmaster.core.model.RoutingMode
import com.jamesellette.trailmaster.core.model.TurnCue
import com.jamesellette.trailmaster.core.model.alongLine
import com.jamesellette.trailmaster.core.model.distanceMeters
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Junction cues for a followed line (Session 20B), from the downloaded trail network: the line is routed
 * on the phone a short stretch at a time with BRouter's turn instructions, and a stretch counts only where
 * the router's way keeps to the line (so a route, a trail or an old GPX track alike). Where it doesn't,
 * or the routing data isn't here, there are no cues: a wrong cue is worse than none. The ways' tags give
 * the difficult sections too, for lines that don't carry their own (trails and recordings).
 */
@Singleton
class TurnCueFinder @Inject constructor(private val planner: RoutePlanner) {
    /** What matching found between two distances along the line. */
    data class Found(
        val plan: CuePlan,
        /** Hazards from the matched ways' tags, in metres along the line. */
        val hazards: List<RouteWarning>,
        /** Some stretch had no routing data on the phone. */
        val missingData: Boolean,
        /** Stretches tried. */
        val tried: Int,
    )

    suspend fun find(line: List<GeoPoint>, from: Double, to: Double): Found {
        if (line.size < 2) return Found(CuePlan.EMPTY, emptyList(), false, 0)
        val along = DoubleArray(line.size)
        for (i in 1 until line.size) along[i] = along[i - 1] + distanceMeters(line[i - 1], line[i])
        val length = along.last()
        var plan = CuePlan.EMPTY
        val hazards = mutableListOf<RouteWarning>()
        var missing = false
        val stretches = CueMatching.stretches(from, to, length)
        for (s in stretches) {
            currentCoroutineContext().ensureActive()
            val slice = LineCoverage.slice(line, along, s.start, s.endInclusive)
            val a = slice.first()
            val b = slice.last()
            if (distanceMeters(a, b) < MIN_STRETCH_METERS && s.endInclusive - s.start < MIN_STRETCH_METERS) continue
            if (!planner.hasDataFor(a, b)) {
                missing = true
                continue
            }
            // Held to the drawn line by points along it, paths first; then the profile as it is, for a line
            // that follows roads or tracks; then without the points (one may have landed on a parallel way).
            val vias = CueMatching.vias(slice)
            val routed = (MODES.map { it to vias } + MODES.map { it to emptyList() }).firstNotNullOfOrNull { (mode, v) ->
                planner.routeStretch(a, b, mode, v)?.takeIf { CueMatching.follows(it.points, slice) }
            } ?: continue
            val trusted = CueMatching.trusted(s.start, s.endInclusive, length)
            plan = plan.plus(CuePlan(cuesOf(routed, slice, s.start, trusted), listOf(trusted)))
            hazards += hazardsOf(routed, slice, s.start)
        }
        return Found(plan, joinHazards(hazards), missing, stretches.size)
    }

    private fun cuesOf(routed: RoutedStretch, slice: List<GeoPoint>, offset: Double, trusted: ClosedFloatingPointRange<Double>): List<TurnCue> =
        routed.junctions.mapNotNull { j ->
            val turn = JunctionFilter.cue(j) ?: return@mapNotNull null
            val at = routed.points.getOrNull(j.indexInTrack) ?: return@mapNotNull null
            val m = offset + (alongLine(slice, at)?.alongMeters ?: return@mapNotNull null)
            if (m in trusted) TurnCue(m, turn, at) else null
        }

    /** The routed ways' hazards (scrambles, faint paths, fords) placed along the line. */
    private fun hazardsOf(routed: RoutedStretch, slice: List<GeoPoint>, offset: Double): List<RouteWarning> =
        routed.flags.mapNotNull { f ->
            val start = routed.points.getOrNull(f.from) ?: return@mapNotNull null
            val end = routed.points.getOrNull(f.to) ?: start
            val a = alongLine(slice, start)?.alongMeters ?: return@mapNotNull null
            val b = alongLine(slice, end)?.alongMeters ?: a
            RouteWarning(f.hazard, offset + minOf(a, b), offset + maxOf(a, b), start, grade = f.grade)
        }

    /** The same hazard seen from overlapping stretches is one section. */
    private fun joinHazards(found: List<RouteWarning>): List<RouteWarning> {
        val out = mutableListOf<RouteWarning>()
        for (w in found.sortedBy { it.fromMeters }) {
            val i = out.indexOfLast { it.hazard == w.hazard && it.grade == w.grade }
            val prev = out.getOrNull(i)
            if (prev != null && w.fromMeters <= prev.toMeters + JOIN_METERS) {
                out[i] = prev.copy(toMeters = maxOf(prev.toMeters, w.toMeters))
            } else {
                out += w
            }
        }
        return out
    }

    private companion object {
        val MODES = listOf(RoutingMode.SNAP_TO_TRAILS, RoutingMode.SNAP_TO_ROADS)
        const val MIN_STRETCH_METERS = 20.0
        const val JOIN_METERS = 30.0
    }
}
