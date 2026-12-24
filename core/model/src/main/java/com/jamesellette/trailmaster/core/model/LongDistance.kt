/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import kotlin.math.abs

/**
 * One section of a long-distance route (e.g. "California Section A" of the PCT), running in the
 * route's direction from its southern terminus. [trailId] is the same route relation's trail in the
 * state files, so the section's own trail page can be opened when its state is on the phone.
 */
data class RouteSection(
    val index: Int,
    val trailId: String,
    val name: String,
    val lengthMeters: Double,
    val ascentMeters: Double,
    val descentMeters: Double,
    /** How far this section starts from where the previous one ends (OSM's pieces don't always meet). */
    val gapBeforeMeters: Double,
    val geometry: List<GeoPoint>,
    /** Elevations (m) every [LongDistanceRoute.profileSpacingMeters] from the section's start; the last at its end. */
    val profile: List<Double>,
)

/** A long-distance route (AT, PCT, CDT, John Muir Trail, Long Trail), its sections in order. */
data class LongDistanceRoute(
    val id: String,
    val name: String,
    val officialName: String?,
    val lengthMeters: Double,
    val ascentMeters: Double,
    val descentMeters: Double,
    val bounds: BoundingBox,
    val profileSpacingMeters: Double,
    /** Share of the route on agency-mapped segments of the National Scenic Trail, if it is one. */
    val agencyMatch: Double?,
    val sections: List<RouteSection>,
    /** The route's own trail miles (Session 17C); null for a routes file from before them. */
    val miles: TrailMiles? = null,
    /** Variant lines (bad-weather or scenic alternates), in order along the route. */
    val alternates: List<RouteAlternate> = emptyList(),
    /** Towns within reach for resupply, in order along the route. */
    val towns: List<ResupplyTown> = emptyList(),
    /** The opening of the route's Wikipedia article (Session D06); null without one. */
    val wikipedia: WikiSummary? = null,
) {
    /** Where each section starts along the route (its walking distance, gaps not counted). */
    val sectionStarts: List<Double> by lazy {
        sections.runningFold(0.0) { acc, s -> acc + s.lengthMeters }.dropLast(1)
    }

    /** The whole route's elevation profile, south (or start) to end. */
    val profile: ElevationProfile by lazy {
        val points = ArrayList<ProfilePoint>()
        sections.forEachIndexed { i, s ->
            val offset = sectionStarts[i]
            val along = Along(s.geometry, s.lengthMeters)
            s.profile.forEachIndexed { k, e ->
                val d = if (k == s.profile.lastIndex) s.lengthMeters else minOf(k * profileSpacingMeters, s.lengthMeters)
                points += ProfilePoint(offset + d, along.at(d), e)
            }
        }
        ElevationProfile(points)
    }

    /** The route's line between two distances along it (in the route's own direction). */
    fun lineBetween(fromMeters: Double, toMeters: Double): List<GeoPoint> {
        val from = minOf(fromMeters, toMeters)
        val to = maxOf(fromMeters, toMeters)
        val out = ArrayList<GeoPoint>()
        sections.forEachIndexed { i, s ->
            val start = sectionStarts[i]
            val end = start + s.lengthMeters
            if (end < from || start > to) return@forEachIndexed
            out += Along(s.geometry, s.lengthMeters).slice((from - start).coerceAtLeast(0.0), (to - start).coerceAtMost(s.lengthMeters))
        }
        return out
    }
}

/**
 * A route's trail miles, the numbers guidebooks and water reports use (Session 17C), from anchors of
 * (metres along our line, mile). Between anchors they're interpolated; with only the two ends, they're
 * our line stretched to the published length, so [approximate] is true and the app shows "≈ mile".
 * [credit] is the landmark miles' source, shown wherever the miles are (the PCT's are the PCTA's, CC BY 4.0).
 */
data class TrailMiles(val anchors: List<Pair<Double, Double>>, val approximate: Boolean, val credit: String? = null) {
    /** The trail mile [meters] along the route (in its own direction, gaps not counted). */
    fun mileAt(meters: Double): Double = interpolate(anchors, meters)

    /** Metres along the route at trail mile [mile]. */
    fun metersAt(mile: Double): Double = interpolate(anchors.map { it.second to it.first }, mile)

    private fun interpolate(points: List<Pair<Double, Double>>, x: Double): Double {
        if (points.isEmpty()) return x / 1609.344
        if (points.size == 1) return points[0].second
        val i = points.indexOfFirst { it.first >= x }.let { if (it <= 0) 1 else it }.coerceAtMost(points.lastIndex)
        val (x0, y0) = points[i - 1]
        val (x1, y1) = points[i]
        return if (x1 == x0) y0 else y0 + (y1 - y0) * (x - x0) / (x1 - x0)
    }
}

/** An alternate line of a long-distance route, leaving it [fromMeters] along and rejoining at [toMeters]. */
data class RouteAlternate(
    val trailId: String,
    val name: String,
    val lengthMeters: Double,
    val fromMeters: Double,
    val toMeters: Double,
    val geometry: List<GeoPoint>,
)

/** A service in a resupply town: the nearest of its kind to the town centre. */
data class TownService(
    val category: PoiCategory,
    val name: String,
    val point: GeoPoint,
    val metersFromTown: Double,
    val details: Map<String, String> = emptyMap(),
) {
    companion object {
        /** How a town's services are listed: a bed, then what a resupply needs, then the rest (Session D04). */
        val ORDER: List<PoiCategory> = listOf(
            PoiCategory.LODGING, PoiCategory.POST_OFFICE, PoiCategory.GROCERY, PoiCategory.OUTFITTER,
            PoiCategory.CONVENIENCE_STORE, PoiCategory.GAS_STATION, PoiCategory.RESTAURANT, PoiCategory.BUS_STOP,
        )

        /** [category]'s place in [ORDER]; anything else after. */
        fun rank(category: PoiCategory): Int = ORDER.indexOf(category).let { if (it < 0) ORDER.size + category.ordinal else it }
    }
}

/** A town near a long-distance route, at its nearest point along the route, [offMeters] off trail (straight line). */
data class ResupplyTown(
    val id: String,
    val name: String,
    val point: GeoPoint,
    val alongMeters: Double,
    val offMeters: Double,
    val services: List<TownService>,
    val extraServices: List<TownService> = emptyList(),
)

/** Positions along a simplified line, by the walking distance its section's length gives. */
private class Along(private val line: List<GeoPoint>, lengthMeters: Double) {
    private val cumulative = line.zipWithNext { a, b -> distanceMeters(a, b) }.runningFold(0.0) { acc, d -> acc + d }
    // The stored line is simplified, so it's a little shorter than the walked length: scale to match.
    private val scale = if (lengthMeters > 0 && cumulative.last() > 0) cumulative.last() / lengthMeters else 1.0

    fun at(walked: Double): GeoPoint {
        if (line.size < 2) return line.first()
        val d = (walked * scale).coerceIn(0.0, cumulative.last())
        var i = cumulative.binarySearch(d).let { if (it >= 0) it else -it - 2 }.coerceIn(0, line.size - 2)
        while (i < line.size - 2 && cumulative[i + 1] < d) i++
        val span = cumulative[i + 1] - cumulative[i]
        val t = if (span > 0) (d - cumulative[i]) / span else 0.0
        val a = line[i]
        val b = line[i + 1]
        return GeoPoint(a.latitude + (b.latitude - a.latitude) * t, a.longitude + (b.longitude - a.longitude) * t)
    }

    fun slice(from: Double, to: Double): List<GeoPoint> {
        val a = from * scale
        val b = to * scale
        return buildList {
            add(at(from))
            line.indices.filter { cumulative[it] > a && cumulative[it] < b }.forEach { add(line[it]) }
            add(at(to))
        }
    }
}

/**
 * How the user splits a route into stages (days, resupply legs), and which way they walk it.
 * [cuts] are distances along the route in its own direction (from the southern terminus), so
 * reversing keeps the same stages and walks them the other way.
 */
data class StagePlan(val reversed: Boolean = false, val cuts: List<Double>? = null) {
    /** With no cuts of its own, the plan's stages are the route's sections. */
    fun cutsFor(route: LongDistanceRoute): List<Double> =
        (cuts ?: route.sectionStarts.drop(1)).filter { it > MIN_STAGE_METERS && it < route.lengthMeters - MIN_STAGE_METERS }.distinct().sorted()

    companion object {
        /** A stage is never shorter than this. */
        const val MIN_STAGE_METERS = 100.0
    }
}

/** One stage, as walked: [fromMeters] to [toMeters] along the walk (from where the hiker starts). */
data class RouteStage(
    val number: Int,
    /** The section's name when the stage is exactly one section; otherwise null ("Stage 3"). */
    val sectionName: String?,
    val fromMeters: Double,
    val toMeters: Double,
    val profile: ElevationProfile,
    /** A whole section's climb as the routes file measured it (every 25 m, in the walking direction); null otherwise. */
    private val sectionClimb: Pair<Double, Double>? = null,
) {
    val lengthMeters: Double get() = toMeters - fromMeters
    /** Climb: the section's own figures for a whole section, else from the 100 m profile (a little less). */
    val ascentMeters: Double get() = sectionClimb?.first ?: profile.ascentMeters
    val descentMeters: Double get() = sectionClimb?.second ?: profile.descentMeters
}

/** Stages from a plan, and the plan edits: split, merge and reverse. */
object Stages {
    /** The route's stages in walking order, with distances and profiles as walked. */
    fun of(route: LongDistanceRoute, plan: StagePlan): List<RouteStage> {
        val total = route.lengthMeters
        val bounds = listOf(0.0) + plan.cutsFor(route) + total
        val walk = if (plan.reversed) route.profile.reversed() else route.profile
        val walkBounds = if (plan.reversed) bounds.map { total - it }.reversed() else bounds
        val sections = route.sectionStarts.mapIndexed { i, start -> Triple(start, start + route.sections[i].lengthMeters, route.sections[i]) }
        return walkBounds.zipWithNext().mapIndexed { i, (from, to) ->
            val forwardFrom = if (plan.reversed) total - to else from
            val forwardTo = if (plan.reversed) total - from else to
            val section = sections.firstOrNull { (s, e, _) -> abs(s - forwardFrom) < 1.0 && abs(e - forwardTo) < 1.0 }?.third
            // Walked backwards, a section climbs what it dropped going forwards.
            val climb = section?.let { if (plan.reversed) it.descentMeters to it.ascentMeters else it.ascentMeters to it.descentMeters }
            RouteStage(i + 1, section?.name, from, to, walk.slice(from, to), climb)
        }
    }

    /** Splits stage [number] (1-based, walking order) at [atWalkedMeters] along the walk. */
    fun split(route: LongDistanceRoute, plan: StagePlan, atWalkedMeters: Double): StagePlan {
        val forward = if (plan.reversed) route.lengthMeters - atWalkedMeters else atWalkedMeters
        val cuts = plan.cutsFor(route)
        if (forward <= StagePlan.MIN_STAGE_METERS || forward >= route.lengthMeters - StagePlan.MIN_STAGE_METERS) return plan
        if (cuts.any { abs(it - forward) < StagePlan.MIN_STAGE_METERS }) return plan
        return plan.copy(cuts = (cuts + forward).sorted())
    }

    /** Splits stage [number] into two halves. */
    fun splitInHalf(route: LongDistanceRoute, plan: StagePlan, number: Int): StagePlan {
        val stage = of(route, plan).getOrNull(number - 1) ?: return plan
        return split(route, plan, (stage.fromMeters + stage.toMeters) / 2)
    }

    /** Joins stage [number] with the one after it (walking order). */
    fun mergeWithNext(route: LongDistanceRoute, plan: StagePlan, number: Int): StagePlan {
        val stages = of(route, plan)
        if (number < 1 || number >= stages.size) return plan
        val walkedCut = stages[number - 1].toMeters
        val forward = if (plan.reversed) route.lengthMeters - walkedCut else walkedCut
        return plan.copy(cuts = plan.cutsFor(route).filterNot { abs(it - forward) < 1.0 })
    }

    fun reverse(plan: StagePlan): StagePlan = plan.copy(reversed = !plan.reversed)
}

/** The part of the profile between two distances, with distances restarting at its start. */
fun ElevationProfile.slice(fromMeters: Double, toMeters: Double): ElevationProfile {
    val inside = points.filter { it.distanceMeters in fromMeters..toMeters }
    val edges = listOfNotNull(at(fromMeters)?.copy(distanceMeters = fromMeters), at(toMeters)?.copy(distanceMeters = toMeters))
    val all = (inside + edges).sortedBy { it.distanceMeters }.distinctBy { it.distanceMeters }
    return ElevationProfile(all.map { it.copy(distanceMeters = it.distanceMeters - fromMeters) })
}

/** A long-distance route in a list or search result. */
data class LongDistanceSummary(
    val id: String,
    val name: String,
    val officialName: String?,
    val lengthMeters: Double,
    val bounds: BoundingBox,
    /** A search for "pct mile 702" (Session 17C): open the route at this trail mile. */
    val atMile: Double? = null,
    /** The route has calibrated trail miles (not just stretched to its length), so mile searches can find it. */
    val hasTrailMiles: Boolean = false,
)
