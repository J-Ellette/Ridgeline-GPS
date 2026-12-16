/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import kotlin.math.abs

/** Something on a route that may be beyond a hiker, worth knowing before setting off (Session 16B). */
enum class RouteHazard {
    /** OSM `sac_scale` T3 and up: demanding mountain paths, scrambles and alpine routes. */
    SCRAMBLE,
    VIA_FERRATA,

    /** OSM `trail_visibility` bad, horrible or no: a path that's hard to follow. */
    FAINT_PATH,

    /** A ford on the way itself (OSM `ford`). */
    FORD,

    /** Over 30% for at least [RouteWarnings.STEEP_MIN_METERS], from the elevation profile. */
    STEEP,

    /** A stream crossing (from the downloaded POIs) on the line. */
    STREAM_CROSSING,

    /**
     * Avalanche terrain (Session 21C): ground of [RouteWarnings.AVALANCHE_SLOPE_DEGREES] or steeper on or right
     * beside the line for at least [RouteWarnings.AVALANCHE_MIN_METERS], from elevation. Listed in the snow season.
     */
    AVALANCHE_TERRAIN,

    /** A stretch of coast passable only below a tide height (Session D01), from the hand-picked sections. */
    TIDE_LIMITED,
}

/**
 * A stretch of a routed leg with a hazard: leg points [from] to [to] (indexes into the leg's points).
 * [grade] is the SAC T-number for a scramble.
 */
data class LegFlag(val hazard: RouteHazard, val from: Int, val to: Int, val grade: Int? = null)

/** Reading hazards from the way tags BRouter records on a track, and storing them with a leg. */
object WayFlags {
    private val SAC = mapOf(
        "hiking" to 1, "mountain_hiking" to 2, "demanding_mountain_hiking" to 3,
        "alpine_hiking" to 4, "demanding_alpine_hiking" to 5, "difficult_alpine_hiking" to 6,
    )
    private val FAINT = setOf("bad", "horrible", "no")

    /** The hazards of a way from its tags ("highway=path sac_scale=alpine_hiking ..."), with a grade for scrambles. */
    fun hazardsOf(tags: String?): List<Pair<RouteHazard, Int?>> {
        if (tags.isNullOrBlank()) return emptyList()
        val kv = tags.split(' ').mapNotNull { part -> part.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
        return buildList {
            SAC[kv["sac_scale"]]?.takeIf { it >= 3 }?.let { add(RouteHazard.SCRAMBLE to it) }
            if (kv["highway"] == "via_ferrata") add(RouteHazard.VIA_FERRATA to null)
            if (kv["trail_visibility"] in FAINT) add(RouteHazard.FAINT_PATH to null)
            kv["ford"]?.takeIf { it != "no" }?.let { add(RouteHazard.FORD to null) }
        }
    }

    /**
     * Runs of hazards along a track from its per-node tags (`tags[i]` is the way reaching node i), merged
     * where the same hazard carries on: each run covers the nodes it starts before and ends at.
     */
    fun runs(tags: List<String?>): List<LegFlag> {
        val out = mutableListOf<LegFlag>()
        val open = HashMap<Pair<RouteHazard, Int?>, Int>()
        for (i in 1 until tags.size) {
            val here = hazardsOf(tags[i]).toSet()
            // Close what stopped at node i - 1.
            open.keys.filter { it !in here }.forEach { key -> out += LegFlag(key.first, open.remove(key)!!, i - 1, key.second) }
            here.filter { it !in open }.forEach { key -> open[key] = i - 1 }
        }
        open.forEach { (key, start) -> out += LegFlag(key.first, start, tags.lastIndex, key.second) }
        return out.sortedBy { it.from }
    }

    /** "SCRAMBLE:12:40:4;FORD:50:51:" for the database; null when there are none. */
    fun encode(flags: List<LegFlag>): String? =
        flags.takeIf { it.isNotEmpty() }?.joinToString(";") { "${it.hazard.name}:${it.from}:${it.to}:${it.grade ?: ""}" }

    /** The flags [encode] wrote; unknown or broken entries (from a later version) are skipped. */
    fun decode(text: String?): List<LegFlag> = text.orEmpty().split(';').mapNotNull { part ->
        val f = part.split(':')
        if (f.size != 4) return@mapNotNull null
        val hazard = RouteHazard.entries.firstOrNull { it.name == f[0] } ?: return@mapNotNull null
        val from = f[1].toIntOrNull() ?: return@mapNotNull null
        val to = f[2].toIntOrNull() ?: return@mapNotNull null
        LegFlag(hazard, from, to, f[3].toIntOrNull())
    }

    /** [flags] for the leg walked the other way ([size] points). */
    fun reversed(flags: List<LegFlag>, size: Int): List<LegFlag> =
        flags.map { it.copy(from = size - 1 - it.to, to = size - 1 - it.from) }.sortedBy { it.from }
}

/** A hazard on a route, where it starts and ends along it, and the point to show it at. */
data class RouteWarning(
    val hazard: RouteHazard,
    val fromMeters: Double,
    val toMeters: Double,
    val at: GeoPoint,
    /** SAC T-number for a scramble. */
    val grade: Int? = null,
    /** The steepest grade, percent, for a steep stretch. */
    val steepestPercent: Double? = null,
    /** The steepest slope, degrees, for avalanche terrain. */
    val steepestDegrees: Double? = null,
    /** For a tide-limited section: the section and, when the tide file is on the phone, today's tide there. */
    val tide: SectionOnLine? = null,
    val tideToday: SectionTide? = null,
)

/** What the tide warnings need: the hand-picked sections, the stations (null before the file comes) and the day. */
data class TideContext(val sections: List<TideSection>, val stations: TideStations?, val date: java.time.LocalDate)

/** The difficult sections of a route, in order along it (Session 16B). */
object RouteWarnings {
    const val STEEP_MIN_METERS = 50.0
    const val CROSSING_METERS = 25.0

    /** Most slab avalanches start on slopes of 30° to 45°; 30° is where avalanche courses draw the line. */
    const val AVALANCHE_SLOPE_DEGREES = 30.0
    const val AVALANCHE_MIN_METERS = 50.0

    /** November to May: when avalanche terrain is worth listing in the US (snow lingers into June up high, but then it's in the forecast). */
    fun avalancheSeason(month: Int): Boolean = month >= 11 || month <= 5

    /** Whether it's the snow season now, on the phone's calendar. */
    fun avalancheSeasonNow(): Boolean = avalancheSeason(java.time.LocalDate.now().monthValue)

    /** Pieces of one hazard this close together count as one section. */
    private const val JOIN_METERS = 30.0

    /**
     * From the legs' way tags, the elevation [profile] (very steep stretches; null if not measured) and
     * stream [crossings] near the line; with [avalancheTerrain] (in the snow season), slopes avalanches start on.
     */
    fun find(
        draft: RouteDraft,
        profile: ElevationProfile?,
        crossings: List<GeoPoint>,
        avalancheTerrain: Boolean = false,
        tides: TideContext? = null,
    ): List<RouteWarning> {
        val line = draft.line
        if (line.size < 2) return emptyList()
        val along = DoubleArray(line.size)
        for (i in 1 until line.size) along[i] = along[i - 1] + distanceMeters(line[i - 1], line[i])

        val found = mutableListOf<RouteWarning>()
        var offset = 0
        draft.legs.forEach { leg ->
            leg.flags.forEach { f ->
                val a = (offset + f.from).coerceIn(0, line.lastIndex)
                val b = (offset + f.to).coerceIn(0, line.lastIndex)
                found += RouteWarning(f.hazard, along[a], along[b], line[a], grade = f.grade)
            }
            offset += (leg.points.size - 1).coerceAtLeast(0)
        }
        if (profile != null) found += steep(profile)
        if (profile != null && avalancheTerrain) found += avalancheTerrain(profile)
        found += crossingsOn(line, along, crossings)
        // A ford the way already flags needn't be listed again as a crossing.
        val fords = found.filter { it.hazard == RouteHazard.FORD }
        val kept = found.filterNot { w -> w.hazard == RouteHazard.STREAM_CROSSING && fords.any { abs(it.fromMeters - w.fromMeters) < 50 } }
        return (join(kept.sortedBy { it.fromMeters }) + tides?.let { tideWarnings(line, it) }.orEmpty()).sortedBy { it.fromMeters }
    }

    /** Tide-limited sections on [line], each with today's tide when the station's constants are on the phone. */
    fun tideWarnings(line: List<GeoPoint>, tides: TideContext): List<RouteWarning> =
        TideSections.on(tides.sections, line).map { on ->
            val today = tides.stations?.let { TideSections.day(it, on.section, tides.date) }
            RouteWarning(RouteHazard.TIDE_LIMITED, on.fromMeters, on.toMeters, on.at, tide = on, tideToday = today)
        }

    private fun steep(profile: ElevationProfile): List<RouteWarning> {
        val grades = RouteStats.grades(profile)
        return RouteStats.steepness(profile)
            .filter { it.steepness == Steepness.VERY_STEEP && it.toMeters - it.fromMeters >= STEEP_MIN_METERS }
            .map { run ->
                val steepest = profile.points.indices.filter { i -> i < grades.size && profile.points[i].distanceMeters in run.fromMeters..run.toMeters }
                    .maxOfOrNull { abs(grades[it]) * 100 }
                RouteWarning(RouteHazard.STEEP, run.fromMeters, run.toMeters, run.points.first(), steepestPercent = steepest)
            }
    }

    /** Runs of samples on ground of 30° or more, at least [AVALANCHE_MIN_METERS] long. */
    internal fun avalancheTerrain(profile: ElevationProfile): List<RouteWarning> {
        val out = mutableListOf<RouteWarning>()
        var start = -1
        val pts = profile.points
        fun close(end: Int) {
            val run = pts.subList(start, end + 1)
            if (run.last().distanceMeters - run.first().distanceMeters >= AVALANCHE_MIN_METERS) {
                out += RouteWarning(
                    RouteHazard.AVALANCHE_TERRAIN, run.first().distanceMeters, run.last().distanceMeters, run.first().point,
                    steepestDegrees = run.mapNotNull { it.slopeDegrees }.maxOrNull(),
                )
            }
            start = -1
        }
        pts.forEachIndexed { i, p ->
            val steep = (p.slopeDegrees ?: 0.0) >= AVALANCHE_SLOPE_DEGREES
            if (steep && start < 0) start = i
            if (!steep && start >= 0) close(i - 1)
        }
        if (start >= 0) close(pts.lastIndex)
        return out
    }

    private fun crossingsOn(line: List<GeoPoint>, along: DoubleArray, crossings: List<GeoPoint>): List<RouteWarning> = crossings.mapNotNull { c ->
        var best = Double.MAX_VALUE
        var bestAlong = 0.0
        for (i in 0 until line.size - 1) {
            val d = Sketches.distanceToLine(c, listOf(line[i], line[i + 1]))
            if (d < best) {
                best = d
                // Roughly where along the segment: by distance from its start.
                val seg = along[i + 1] - along[i]
                bestAlong = along[i] + distanceMeters(line[i], c).coerceAtMost(seg)
            }
        }
        if (best <= CROSSING_METERS) RouteWarning(RouteHazard.STREAM_CROSSING, bestAlong, bestAlong, c) else null
    }

    /** Joins pieces of the same hazard (and grade) that nearly touch. */
    private fun join(sorted: List<RouteWarning>): List<RouteWarning> {
        val out = mutableListOf<RouteWarning>()
        for (w in sorted) {
            val i = out.indexOfLast { it.hazard == w.hazard && it.grade == w.grade }
            val prev = out.getOrNull(i)
            if (prev != null && w.fromMeters - prev.toMeters <= JOIN_METERS) {
                out[i] = prev.copy(
                    toMeters = maxOf(prev.toMeters, w.toMeters),
                    steepestPercent = listOfNotNull(prev.steepestPercent, w.steepestPercent).maxOrNull(),
                    steepestDegrees = listOfNotNull(prev.steepestDegrees, w.steepestDegrees).maxOrNull(),
                )
            } else {
                out += w
            }
        }
        return out.sortedBy { it.fromMeters }
    }
}
