/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Instant
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor

/** A walked piece; separate pieces keep their own lengths and never invent a connection across a gap. */
data class WaterRoutePart(val line: List<GeoPoint>, val lengthMeters: Double? = null) {
    val length: Double by lazy { lengthMeters?.takeIf { it > 0 } ?: line.zipWithNext { a, b -> distanceMeters(a, b) }.sum() }
}

data class WaterRoute(val parts: List<WaterRoutePart>) {
    val lengthMeters: Double by lazy { parts.sumOf { it.length } }
    val lines: List<List<GeoPoint>> get() = parts.map { it.line }
    val line: List<GeoPoint> get() = parts.flatMap { it.line }
    val hasGeometry: Boolean get() = parts.any { it.line.size >= 2 }

    fun reversed() = WaterRoute(parts.asReversed().map { it.copy(line = it.line.asReversed()) })

    companion object {
        fun of(line: List<GeoPoint>, lengthMeters: Double? = null) = WaterRoute(listOf(WaterRoutePart(line, lengthMeters)))
    }
}

data class WaterStage(val name: String, val fromMeters: Double, val toMeters: Double)

enum class WaterKind { TAP, SPRING, CROSSING, GAUGE }

data class WaterStop(
    val poi: Poi,
    val kind: WaterKind,
    val alongMeters: Double,
    val offMeters: Double,
    val reports: List<WaterReport> = emptyList(),
    val gauge: GaugeReading? = null,
)

data class WaterEndpoint(val name: String?, val point: GeoPoint?, val alongMeters: Double, val kind: WaterKind? = null)

data class WaterGap(
    val from: WaterEndpoint,
    val to: WaterEndpoint,
    val distanceMeters: Double,
    val ascentMeters: Double?,
)

data class WaterStageGaps(val stage: WaterStage, val gaps: List<WaterGap>) {
    val longest: WaterGap? get() = gaps.maxByOrNull { it.distanceMeters }
    val hasMappedSources: Boolean get() = gaps.any { it.from.kind != null || it.to.kind != null }
}

data class WaterAnalysis(
    val stops: List<WaterStop>,
    val crossings: List<WaterStop>,
    val gaps: List<WaterGap>,
    val stages: List<WaterStageGaps>,
    val lengthMeters: Double,
) {
    val longest: WaterGap? get() = gaps.maxByOrNull { it.distanceMeters }
    val hasMappedSources: Boolean get() = stops.isNotEmpty()
}

/** Mapped water and its evidence. A crossing/gauge is shown separately and never closes a mapped-source gap. */
object WaterIntelligence {
    const val CORRIDOR_METERS = 300.0
    private const val BOX_DEGREES = 3.0
    private const val JOIN_METERS = 25.0
    private const val EPSILON = 0.01
    private const val INDEX_DEGREES = 0.01
    private const val INDEX_PAD = 0.004
    private fun longitudePad(a: GeoPoint, b: GeoPoint): Double =
        (CORRIDOR_METERS + 100.0) / (111_195.0 * cos(Math.toRadians(maxOf(abs(a.latitude), abs(b.latitude)))).coerceAtLeast(0.01))

    fun analyze(
        route: WaterRoute,
        pois: List<Poi>,
        reports: List<WaterReport> = emptyList(),
        gauges: Map<String, GaugeReading> = emptyMap(),
        profile: ElevationProfile? = null,
        stages: List<WaterStage> = emptyList(),
        now: Instant = Instant.now(),
    ): WaterAnalysis {
        val sources = mutableListOf<WaterStop>()
        val crossings = mutableListOf<WaterStop>()
        val unique = pois.filter { it.category == PoiCategory.DRINKING_WATER || it.category == PoiCategory.SPRING || it.category == PoiCategory.STREAM_CROSSING }.distinctBy { it.id }
        val index = if (unique.isEmpty()) null else RouteIndex(route)
        for (poi in unique) {
            val kind = when (poi.category) {
                PoiCategory.DRINKING_WATER -> WaterKind.TAP
                PoiCategory.SPRING -> WaterKind.SPRING
                PoiCategory.STREAM_CROSSING -> if (gauges[poi.id] != null) WaterKind.GAUGE else WaterKind.CROSSING
                else -> continue
            }
            val visits = index?.occurrences(poi.point).orEmpty()
            for (visit in visits) {
                val stop = WaterStop(
                    poi, kind, visit.alongMeters, visit.offMeters,
                    if (kind == WaterKind.TAP || kind == WaterKind.SPRING) WaterReports.forSource(poi, reports, now) else emptyList(),
                    gauges[poi.id],
                )
                if (kind == WaterKind.TAP || kind == WaterKind.SPRING) sources += stop else crossings += stop
            }
        }
        val stops = sources.sortedWith(compareBy<WaterStop> { it.alongMeters }.thenBy { it.poi.id })
        val elevation = normalizeProfile(route, profile)
        val gapList = if (stops.isEmpty()) emptyList() else gaps(route, stops, 0.0, route.lengthMeters, elevation)
        val stageGaps = stages.filter { it.toMeters > it.fromMeters }.map { stage ->
            val from = stage.fromMeters.coerceIn(0.0, route.lengthMeters)
            val to = stage.toMeters.coerceIn(from, route.lengthMeters)
            val inStage = stops.filter { it.alongMeters in from..to }
            WaterStageGaps(stage, if (stops.isEmpty() || to <= from) emptyList() else gaps(route, inStage, from, to, elevation))
        }
        return WaterAnalysis(stops, crossings.sortedWith(compareBy<WaterStop> { it.alongMeters }.thenBy { it.poi.id }), gapList, stageGaps, route.lengthMeters)
    }

    /** Boxes that actually touch the route corridor, bounded for the community API and POI queries. */
    fun boxes(route: WaterRoute): List<BoundingBox> {
        val cells = linkedSetOf<Pair<Int, Int>>()
        for (part in route.parts) for ((a, b) in part.line.zipWithNext()) {
            val south = (minOf(a.latitude, b.latitude) - INDEX_PAD).coerceAtLeast(-90.0)
            val north = (maxOf(a.latitude, b.latitude) + INDEX_PAD).coerceAtMost(90.0)
            val padLon = longitudePad(a, b)
            val west = (minOf(a.longitude, b.longitude) - padLon).coerceAtLeast(-180.0)
            val east = (maxOf(a.longitude, b.longitude) + padLon).coerceAtMost(180.0)
            val firstY = floor(south / BOX_DEGREES).toInt()
            val lastY = floor(north / BOX_DEGREES).toInt()
            val firstX = floor(west / BOX_DEGREES).toInt()
            val lastX = floor(east / BOX_DEGREES).toInt()
            for (y in firstY..lastY) for (x in firstX..lastX) {
                val cell = BoundingBox(y * BOX_DEGREES, x * BOX_DEGREES, (y + 1) * BOX_DEGREES, (x + 1) * BOX_DEGREES)
                if (cell.south <= north && cell.north >= south && cell.west <= east && cell.east >= west) cells += y to x
            }
        }
        return cells.map { (y, x) ->
            val padLon = 400.0 / (111_195.0 * cos(Math.toRadians(maxOf(abs(y * BOX_DEGREES), abs((y + 1) * BOX_DEGREES)))).coerceAtLeast(0.01))
            BoundingBox(
                (y * BOX_DEGREES - INDEX_PAD).coerceAtLeast(-90.0), (x * BOX_DEGREES - padLon).coerceAtLeast(-180.0),
                ((y + 1) * BOX_DEGREES + INDEX_PAD).coerceAtMost(90.0), ((x + 1) * BOX_DEGREES + padLon).coerceAtMost(180.0),
            )
        }
    }

    fun nearCrossings(route: WaterRoute, pois: List<Poi>): List<Poi> {
        val crossings = pois.filter { it.category == PoiCategory.STREAM_CROSSING }.distinctBy { it.id }
        if (crossings.isEmpty()) return emptyList()
        val index = RouteIndex(route)
        return crossings.filter { index.occurrences(it.point).isNotEmpty() }
    }

    private fun normalizeProfile(route: WaterRoute, profile: ElevationProfile?): ElevationProfile? {
        if (profile == null || profile.points.size < 2 || profile.lengthMeters <= 0 || route.lengthMeters <= 0) return profile
        val ratio = route.lengthMeters / profile.lengthMeters
        if (profile.points.first().distanceMeters > EPSILON || abs(ratio - 1.0) <= 0.0001 || ratio !in 0.8..1.2) return profile
        val start = route.parts.firstOrNull { it.line.isNotEmpty() }?.line?.first() ?: return profile
        val finish = route.parts.lastOrNull { it.line.isNotEmpty() }?.line?.last() ?: return profile
        if (distanceMeters(start, profile.points.first().point) > 50.0 || distanceMeters(finish, profile.points.last().point) > 50.0) return profile
        return ElevationProfile(profile.points.map { it.copy(distanceMeters = it.distanceMeters * ratio) })
    }

    private fun gaps(route: WaterRoute, stops: List<WaterStop>, from: Double, to: Double, profile: ElevationProfile?): List<WaterGap> {
        if (to <= from) return emptyList()
        val ordered = stops.filter { it.alongMeters in from..to }.sortedBy { it.alongMeters }
        val ends = mutableListOf<WaterEndpoint>()
        fun add(at: Double, stop: WaterStop? = null) {
            if (ends.isNotEmpty() && abs(ends.last().alongMeters - at) <= EPSILON) return
            ends += if (stop == null) WaterEndpoint(null, route.at(at), at) else WaterEndpoint(stop.poi.name.takeIf { it.isNotBlank() }, stop.poi.point, at, stop.kind)
        }
        add(from, ordered.firstOrNull { abs(it.alongMeters - from) <= EPSILON })
        for (stop in ordered) add(stop.alongMeters, stop)
        add(to, ordered.lastOrNull { abs(it.alongMeters - to) <= EPSILON })
        return ends.zipWithNext { a, b -> WaterGap(a, b, b.alongMeters - a.alongMeters, ascent(profile, a.alongMeters, b.alongMeters)) }
    }

    private fun ascent(profile: ElevationProfile?, from: Double, to: Double): Double? {
        if (profile == null || profile.points.size < 2) return null
        val points = profile.points
        val first = points.first().distanceMeters
        val last = points.last().distanceMeters
        if (from < first - EPSILON || to > last + EPSILON) return null
        fun elevation(at: Double): Double {
            val i = points.binarySearchBy(at) { it.distanceMeters }
            if (i >= 0) return points[i].elevationMeters
            val after = (-i - 1).coerceAtMost(points.lastIndex)
            val before = (after - 1).coerceAtLeast(0)
            if (before == after) return points[before].elevationMeters
            val a = points[before]
            val b = points[after]
            val t = ((at - a.distanceMeters) / (b.distanceMeters - a.distanceMeters)).coerceIn(0.0, 1.0)
            return a.elevationMeters + (b.elevationMeters - a.elevationMeters) * t
        }
        val values = listOf(elevation(from)) + points.filter { it.distanceMeters > from && it.distanceMeters < to }.map { it.elevationMeters } + elevation(to)
        return ElevationProfile.climb(values).first
    }

    private data class Segment(val part: Int, val index: Int, val a: GeoPoint, val b: GeoPoint, val start: Double, val scale: Double, val length: Double)

    private class RouteIndex(route: WaterRoute) {
        private val cells = mutableMapOf<Pair<Int, Int>, MutableList<Segment>>()

        init {
            var start = 0.0
            route.parts.forEachIndexed { p, part ->
                val line = part.line
                val length = line.zipWithNext { a, b -> distanceMeters(a, b) }.sum()
                val scale = if (length > 0) part.length / length else 1.0
                var walked = 0.0
                for (i in 0 until line.lastIndex) {
                    val a = line[i]
                    val b = line[i + 1]
                    val segmentLength = distanceMeters(a, b)
                    val segment = Segment(p, i, a, b, start + walked * scale, scale, segmentLength)
                    val south = minOf(a.latitude, b.latitude) - INDEX_PAD
                    val north = maxOf(a.latitude, b.latitude) + INDEX_PAD
                    val padLon = longitudePad(a, b)
                    val west = minOf(a.longitude, b.longitude) - padLon
                    val east = maxOf(a.longitude, b.longitude) + padLon
                    for (y in floor(south / INDEX_DEGREES).toInt()..floor(north / INDEX_DEGREES).toInt()) {
                        for (x in floor(west / INDEX_DEGREES).toInt()..floor(east / INDEX_DEGREES).toInt()) {
                            cells.getOrPut(y to x) { mutableListOf() }.add(segment)
                        }
                    }
                    walked += segmentLength
                }
                start += part.length
            }
        }

        fun occurrences(point: GeoPoint): List<AlongLine> {
            val key = floor(point.latitude / INDEX_DEGREES).toInt() to floor(point.longitude / INDEX_DEGREES).toInt()
            val candidates = cells[key].orEmpty().sortedWith(compareBy<Segment> { it.part }.thenBy { it.index })
            val found = mutableListOf<AlongLine>()
            var best: AlongLine? = null
            var previous: Segment? = null
            for (segment in candidates) {
                val p = alongLine(listOf(segment.a, segment.b), point)
                val flatLength = alongLine(listOf(segment.a, segment.b), segment.b)?.alongMeters ?: 0.0
                val visit = p?.takeIf { it.offMeters <= CORRIDOR_METERS }?.let {
                    val fraction = if (flatLength > 0) it.alongMeters / flatLength else 0.0
                    AlongLine(segment.start + fraction * segment.length * segment.scale, it.offMeters)
                }
                val turnsAway = best != null && visit != null && previous != null && previous.part == segment.part && segment.index == previous.index + 1 &&
                    abs(visit.alongMeters - best.alongMeters) > 100.0 && distanceMeters(previous.b, point) > CORRIDOR_METERS
                if (best != null && (previous == null || previous.part != segment.part || segment.index != previous.index + 1 || visit == null || turnsAway)) {
                    found += best
                    best = null
                }
                if (visit != null && (best == null || visit.offMeters < best.offMeters)) best = visit
                previous = segment
            }
            best?.let(found::add)
            val merged = mutableListOf<AlongLine>()
            for (visit in found.sortedBy { it.alongMeters }) {
                val last = merged.lastOrNull()
                if (last != null && visit.alongMeters - last.alongMeters <= JOIN_METERS) {
                    if (visit.offMeters < last.offMeters) merged[merged.lastIndex] = visit
                } else merged += visit
            }
            return merged
        }
    }

    /** The route position at a walked distance, not across a break between pieces. */
    private fun WaterRoute.at(at: Double): GeoPoint? {
        var start = 0.0
        for (part in parts) {
            if (at <= start + part.length + EPSILON) {
                val local = (at - start).coerceIn(0.0, part.length)
                val line = part.line
                if (line.size < 2) return line.firstOrNull()
                val distances = line.zipWithNext { a, b -> distanceMeters(a, b) }.runningFold(0.0) { acc, d -> acc + d }
                val total = distances.last()
                if (total <= 0) return line.first()
                val d = local / part.length * total
                val i = distances.binarySearch(d).let { if (it >= 0) it else -it - 2 }.coerceIn(0, line.size - 2)
                val span = distances[i + 1] - distances[i]
                val t = if (span > 0) (d - distances[i]) / span else 0.0
                return GeoPoint(line[i].latitude + (line[i + 1].latitude - line[i].latitude) * t, line[i].longitude + (line[i + 1].longitude - line[i].longitude) * t)
            }
            start += part.length
        }
        return parts.lastOrNull()?.line?.lastOrNull()
    }
}
