/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import kotlin.math.abs

/** Where a point sits relative to a route: how far off the line, and how far along it. */
data class OnRoute(val offMeters: Double, val alongMeters: Double)

/** A day of a multi-day route with its place along the route (Session 17A). */
data class RouteDay(
    val number: Int,
    val stage: Stage,
    val fromMeters: Double,
    val toMeters: Double,
    val line: List<GeoPoint>,
) {
    val lengthMeters: Double get() = toMeters - fromMeters
}

/** Splitting a route into days (Session 17A). */
object DayPlanning {
    /** Overnight stops worth suggesting: this close to the line. */
    const val STOP_METERS = 300.0

    /** Water sources counted for a day: this close to its line. */
    const val WATER_METERS = 150.0

    /** An even split moves to a stop this close, if there is one. */
    const val SNAP_TO_STOP_METERS = 1_500.0

    val OVERNIGHT = setOf(PoiCategory.BACKCOUNTRY_CAMPSITE, PoiCategory.SHELTER, PoiCategory.LODGING)
    val WATER = setOf(PoiCategory.DRINKING_WATER, PoiCategory.SPRING)

    /** Where [p] is relative to [line] (cumulative distances [along]); null for a line under two points. */
    fun locate(line: List<GeoPoint>, along: DoubleArray, p: GeoPoint): OnRoute? {
        if (line.size < 2) return null
        var best = Double.MAX_VALUE
        var bestAlong = 0.0
        for (i in 0 until line.size - 1) {
            val d = Sketches.distanceToLine(p, listOf(line[i], line[i + 1]))
            if (d < best) {
                best = d
                bestAlong = along[i] + (along[i + 1] - along[i]) * projection(p, line[i], line[i + 1])
            }
        }
        return OnRoute(best, bestAlong)
    }

    /** How far along the segment [a]-[b] the point nearest [p] is, 0 to 1, on a local flat projection. */
    private fun projection(p: GeoPoint, a: GeoPoint, b: GeoPoint): Double {
        val k = kotlin.math.cos(Math.toRadians(p.latitude))
        val ax = (a.longitude - p.longitude) * k
        val ay = a.latitude - p.latitude
        val dx = (b.longitude - a.longitude) * k
        val dy = b.latitude - a.latitude
        val len2 = dx * dx + dy * dy
        return if (len2 == 0.0) 0.0 else (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0)
    }

    /** Cumulative distances along [line]. */
    fun cumulative(line: List<GeoPoint>): DoubleArray {
        val out = DoubleArray(line.size)
        for (i in 1 until line.size) out[i] = out[i - 1] + distanceMeters(line[i - 1], line[i])
        return out
    }

    /**
     * The days of [draft] for day ends at waypoint indexes [ends] (the last waypoint always ends the last
     * day). A day keeps the name and overnight stop of the [previous] stage that ended at the same place.
     */
    fun stages(draft: RouteDraft, ends: Collection<Int>, previous: List<Stage> = emptyList(), endPoints: Map<Stage, GeoPoint> = emptyMap()): List<Stage> {
        if (draft.points.size < 2) return emptyList()
        val cuts = (ends.filter { it in 1 until draft.points.lastIndex } + draft.points.lastIndex).distinct().sorted()
        if (cuts.size < 2) return emptyList() // one day isn't a multi-day route
        var start = 0
        return cuts.mapIndexed { i, end ->
            val here = draft.points[end]
            val kept = previous.firstOrNull { (endPoints[it] ?: draft.points.getOrNull(it.endWaypoint)) == here }
            Stage(
                order = i,
                name = kept?.name?.takeIf { !it.matches(Regex("Day \\d+")) } ?: "Day ${i + 1}",
                startWaypoint = start,
                endWaypoint = end,
                overnightPoiId = if (end == draft.points.lastIndex) null else kept?.overnightPoiId,
            ).also { start = end }
        }
    }

    /** The days of [draft] for its [stages], with their distances and lines. */
    fun days(draft: RouteDraft, stages: List<Stage>): List<RouteDay> {
        val at = draft.waypointMeters
        return stages.sortedBy { it.order }.mapIndexedNotNull { i, s ->
            if (s.startWaypoint !in draft.points.indices || s.endWaypoint !in draft.points.indices || s.endWaypoint <= s.startWaypoint) return@mapIndexedNotNull null
            RouteDay(i + 1, s, at[s.startWaypoint], at[s.endWaypoint], draft.lineBetween(s.startWaypoint, s.endWaypoint))
        }
    }

    /**
     * Where to end each day to split the route into [days] of about the same moving time at [pace]
     * (by distance without a [profile]), each moved to the nearest of the [stops] (distances along the
     * route) within [SNAP_TO_STOP_METERS]. Returns distances along the route, one fewer than [days].
     */
    fun evenSplits(lengthMeters: Double, profile: ElevationProfile?, pace: HikingPace, days: Int, stops: List<Double>): List<Double> {
        if (days < 2 || lengthMeters <= 0) return emptyList()
        val targets: List<Double> = if (profile != null && profile.points.size >= 2) {
            // Time to reach each profile sample, then the distance where each day's share of time runs out.
            val grades = RouteStats.grades(profile)
            val time = DoubleArray(profile.points.size)
            for (i in 1 until profile.points.size) {
                val run = profile.points[i].distanceMeters - profile.points[i - 1].distanceMeters
                time[i] = time[i - 1] + run / 1000.0 / RouteStats.speedKmh(grades[i - 1], pace)
            }
            (1 until days).map { k ->
                val goal = time.last() * k / days
                val i = time.indexOfFirst { it >= goal }.coerceAtLeast(0)
                profile.points[i].distanceMeters
            }
        } else {
            (1 until days).map { k -> lengthMeters * k / days }
        }
        return targets.map { t -> stops.filter { abs(it - t) <= SNAP_TO_STOP_METERS }.minByOrNull { abs(it - t) } ?: t }
            .distinct().sorted()
    }
}
