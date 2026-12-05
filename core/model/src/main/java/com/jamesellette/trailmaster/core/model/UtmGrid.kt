/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * UTM grid lines for the map (Session 20B), as search-and-rescue teams use them: the same lines serve
 * UTM and USNG/MGRS, which number them differently. Lines of equal easting and of equal northing are
 * worked out zone by zone and cut at the zone's edges (the standard 6° zones; Norway's and Svalbard's
 * exceptions aren't drawn).
 */
object UtmGrid {
    /** A grid line: [value] is its easting or northing in metres. */
    data class Line(val easting: Boolean, val value: Long, val zone: Int, val points: List<GeoPoint>)

    /** A 100 km square's MGRS name ("13T DE"), placed at its middle. */
    data class Square(val name: String, val at: GeoPoint)

    /** Grid spacing in metres for a map zoom: 1 km close in, 10 km, 100 km, or none zoomed far out. */
    fun spacingFor(zoom: Int): Int? = when {
        zoom >= 12 -> 1_000
        zoom >= 9 -> 10_000
        zoom >= 6 -> 100_000
        else -> null
    }

    /** Zone boundaries (meridians every 6°) crossing [box]. */
    fun zoneEdges(box: BoundingBox): List<Double> {
        val first = ceil((box.west + 180.0) / 6.0).toInt()
        val last = floor((box.east + 180.0) / 6.0).toInt()
        return (first..last).map { it * 6.0 - 180.0 }.filter { it > -180.0 && it < 180.0 }
    }

    /** The grid lines [spacing] metres apart over [box], each sampled finely enough to draw its curve. */
    fun lines(box: BoundingBox, spacing: Int): List<Line> {
        val out = mutableListOf<Line>()
        for ((zone, west, east) in zonesIn(box)) {
            // The equator splits the hemispheres' northings: each half is gridded on its own.
            val halves = buildList {
                if (box.north > 0) add(max(box.south, 0.0) to box.north)
                if (box.south < 0) add(box.south to min(box.north, 0.0))
            }
            for ((south, north) in halves) {
                if (north - south <= 0) continue
                val part = BoundingBox(max(south, -80.0), west, min(north, 84.0), east)
                if (part.north <= part.south) continue
                val northern = part.south >= 0.0
                val extent = extent(part, zone) ?: continue
                val (minE, maxE, minN, maxN) = extent
                val steps = SAMPLES
                var e = ceil(minE / spacing) * spacing
                while (e <= maxE) {
                    val pts = (0..steps).map { i -> Coordinates.fromUtm(zone, northern, e, minN + (maxN - minN) * i / steps) }
                    clip(pts, part)?.let { out += Line(true, e.toLong(), zone, it) }
                    e += spacing
                }
                var n = ceil(minN / spacing) * spacing
                while (n <= maxN) {
                    val pts = (0..steps).map { i -> Coordinates.fromUtm(zone, northern, minE + (maxE - minE) * i / steps, n) }
                    clip(pts, part)?.let { out += Line(false, n.toLong(), zone, it) }
                    n += spacing
                }
            }
        }
        return out
    }

    /** The 100 km squares whose middles fall in [box], named as MGRS names them. */
    fun squares(box: BoundingBox): List<Square> {
        val out = mutableListOf<Square>()
        for ((zone, west, east) in zonesIn(box)) {
            val part = BoundingBox(max(box.south, -80.0), west, min(box.north, 84.0), east)
            if (part.north <= part.south) continue
            val northern = part.south >= 0.0
            val (minE, maxE, minN, maxN) = extent(part, zone) ?: continue
            var e = floor(minE / SQUARE) * SQUARE
            while (e <= maxE) {
                var n = floor(minN / SQUARE) * SQUARE
                while (n <= maxN) {
                    val middle = Coordinates.fromUtm(zone, northern, e + SQUARE / 2, n + SQUARE / 2)
                    if (middle in part && middle.longitude >= west && middle.longitude <= east) {
                        Coordinates.mgrs(middle)?.let { ref -> out += Square(ref.substringBeforeLast(' ').substringBeforeLast(' '), middle) }
                    }
                    n += SQUARE
                }
                e += SQUARE
            }
        }
        return out
    }

    /**
     * How a grid line is labelled: kilometres ("476") on a 1 km or 10 km grid, as they're read off a map;
     * on the 100 km grid, hundreds of kilometres ("4").
     */
    fun label(value: Long, spacing: Int): String = when {
        spacing >= 100_000 -> (value / 100_000).toString()
        else -> (value / 1_000).toString()
    }

    private data class Extent(val minE: Double, val maxE: Double, val minN: Double, val maxN: Double)

    /** The zones under [box] with the longitudes of each zone that it covers. */
    private fun zonesIn(box: BoundingBox): List<Triple<Int, Double, Double>> {
        val first = (floor((box.west + 180.0) / 6.0).toInt() + 1).coerceIn(1, 60)
        val last = (floor((box.east + 180.0) / 6.0).toInt() + 1).coerceIn(1, 60)
        return (first..last).mapNotNull { zone ->
            val west = max(box.west, (zone - 1) * 6.0 - 180.0)
            val east = min(box.east, zone * 6.0 - 180.0)
            if (east > west) Triple(zone, west, east) else null
        }
    }

    /** The eastings and northings [box] spans in [zone], from points around and across it. */
    private fun extent(box: BoundingBox, zone: Int): Extent? {
        val utms = (0..4).flatMap { i ->
            (0..4).map { j ->
                GeoPoint(box.south + (box.north - box.south) * i / 4, box.west + (box.east - box.west) * j / 4)
            }
        }.mapNotNull { Coordinates.utmInZone(it, zone) }
        if (utms.isEmpty()) return null
        return Extent(utms.minOf { it.easting }, utms.maxOf { it.easting }, utms.minOf { it.northing }, utms.maxOf { it.northing })
    }

    /** The run of [points] inside [box] (the line cut where it leaves, interpolated to the edge), or null. */
    private fun clip(points: List<GeoPoint>, box: BoundingBox): List<GeoPoint>? {
        val out = mutableListOf<GeoPoint>()
        for (i in points.indices) {
            val p = points[i]
            if (p in box) {
                if (out.isEmpty() && i > 0) out += edge(points[i - 1], p, box)
                out += p
            } else if (out.isNotEmpty()) {
                out += edge(p, points[i - 1], box)
                break
            }
        }
        return out.takeIf { it.size >= 2 }
    }

    /** Where the segment from [outside] to [inside] crosses [box]'s edge (by halving). */
    private fun edge(outside: GeoPoint, inside: GeoPoint, box: BoundingBox): GeoPoint {
        var a = outside
        var b = inside
        repeat(20) {
            val mid = GeoPoint((a.latitude + b.latitude) / 2, (a.longitude + b.longitude) / 2)
            if (mid in box) b = mid else a = mid
        }
        return b
    }

    private const val SAMPLES = 16
    private const val SQUARE = 100_000.0
}
