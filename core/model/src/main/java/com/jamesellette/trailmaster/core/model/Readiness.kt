/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Instant

/** What a route needs on the phone to work with no signal (Session 20B's readiness check). */
enum class ReadinessKind {
    /** Map tiles along the corridor (Session 8). */
    MAPS,

    /** Elevation tiles, for 3D, slope, the profile and the time estimates (Session 7). */
    ELEVATION,

    /** BRouter's routing tiles (Session 15): rerouting, and the junction cues. */
    ROUTING,

    /** The state trail files' POIs (Session 13): water, camps, shelters. */
    POIS,

    /** Cached forecasts and alerts (Session 21). */
    WEATHER,

    /** Closures and hazards (Session 23). */
    CLOSURES,
}

enum class ReadinessStatus {
    READY,

    /** Some of the line is covered, not all. */
    PARTIAL,
    MISSING,

    /** The app can't do this yet (weather before Session 21): never shown as ready. */
    NOT_APPLICABLE,
}

/** A stretch of the line without something, from [fromMeters] to [toMeters] along it. */
data class LineGap(val fromMeters: Double, val toMeters: Double, val points: List<GeoPoint>) {
    val lengthMeters: Double get() = toMeters - fromMeters
}

data class ReadinessItem(
    val kind: ReadinessKind,
    val status: ReadinessStatus,
    /** Share of the line covered, 0 to 1. */
    val coveredShare: Double = if (status == ReadinessStatus.READY) 1.0 else 0.0,
    val gaps: List<LineGap> = emptyList(),
    /** When cached data (forecasts, closures) was last fetched. */
    val fetchedAt: Instant? = null,
)

/** The readiness check for one line: each item, and the stretches missing anything. */
data class Readiness(
    val items: List<ReadinessItem>,
    /** Map downloads under way that touch the line: what's missing may be on its way. */
    val downloading: Int = 0,
) {
    /** Everything that can be on the phone is. A missing download is a warning, never a blocker. */
    val ready: Boolean get() = items.all { it.status == ReadinessStatus.READY || it.status == ReadinessStatus.NOT_APPLICABLE }

    operator fun get(kind: ReadinessKind): ReadinessItem? = items.firstOrNull { it.kind == kind }

    /** The stretches some download is missing on, merged, for the map and "download the missing parts". */
    val gaps: List<LineGap> get() = LineCoverage.merge(items.flatMap { it.gaps })
}

/** Which parts of a line something covers, sampled along it. */
object LineCoverage {
    /** Samples this far apart along the line. */
    const val STEP_METERS = 100.0

    /** Gaps closer together than this are one (and a download of one covers both). */
    const val JOIN_METERS = 500.0

    /**
     * How much of [line] [covered] covers, and the stretches it doesn't, each from half a step before its
     * first uncovered sample to half a step after its last.
     */
    fun check(line: List<GeoPoint>, covered: (GeoPoint) -> Boolean): Pair<Double, List<LineGap>> {
        if (line.size < 2) return 1.0 to emptyList()
        val along = DoubleArray(line.size)
        for (i in 1 until line.size) along[i] = along[i - 1] + distanceMeters(line[i - 1], line[i])
        val length = along.last()
        val count = (length / STEP_METERS).toInt().coerceAtLeast(1)
        val samples = (0..count).map { k -> (length * k / count) }
        val ok = samples.map { m -> covered(pointAt(line, along, m)) }
        val runs = mutableListOf<Pair<Double, Double>>()
        var start: Int? = null
        for (k in ok.indices) {
            if (!ok[k] && start == null) start = k
            if ((ok[k] || k == ok.lastIndex) && start != null) {
                val end = if (ok[k]) k - 1 else k
                val step = length / count
                runs += (samples[start] - step / 2).coerceAtLeast(0.0) to (samples[end] + step / 2).coerceAtMost(length)
                start = null
            }
        }
        val gaps = runs.map { (a, b) -> LineGap(a, b, slice(line, along, a, b)) }
        return ok.count { it }.toDouble() / ok.size to gaps
    }

    /** [gaps] in order, with overlapping or near ones joined. Points come from the first of each joined run. */
    fun merge(gaps: List<LineGap>): List<LineGap> {
        val out = mutableListOf<LineGap>()
        for (g in gaps.sortedBy { it.fromMeters }) {
            val last = out.lastOrNull()
            if (last != null && g.fromMeters <= last.toMeters + JOIN_METERS) {
                if (g.toMeters > last.toMeters) {
                    // The joined stretch's points: the first's, then the rest of the later one beyond it.
                    out[out.lastIndex] = LineGap(last.fromMeters, g.toMeters, last.points + g.points.drop(1))
                }
            } else {
                out += g
            }
        }
        return out
    }

    /** The point [m] along [line] ([along] is the distance to each vertex). */
    fun pointAt(line: List<GeoPoint>, along: DoubleArray, m: Double): GeoPoint {
        var i = along.binarySearch(m).let { if (it >= 0) it else -it - 2 }.coerceIn(0, line.size - 2)
        while (i < line.size - 2 && along[i + 1] < m) i++
        val span = along[i + 1] - along[i]
        val t = if (span > 0) ((m - along[i]) / span).coerceIn(0.0, 1.0) else 0.0
        val a = line[i]
        val b = line[i + 1]
        return GeoPoint(a.latitude + (b.latitude - a.latitude) * t, a.longitude + (b.longitude - a.longitude) * t)
    }

    /** The part of [line] from [from] to [to] metres along it. */
    fun slice(line: List<GeoPoint>, along: DoubleArray, from: Double, to: Double): List<GeoPoint> = buildList {
        add(pointAt(line, along, from))
        for (i in line.indices) if (along[i] > from && along[i] < to) add(line[i])
        add(pointAt(line, along, to))
    }
}

/** Whether a downloaded offline region covers a point. */
object RegionCoverage {
    /** A complete region's area: its rectangle, or within its buffer of its corridor. */
    fun covers(region: OfflineRegion, p: GeoPoint): Boolean {
        if (region.status != DownloadStatus.COMPLETE) return false
        val corridor = region.corridor?.takeIf { it.size >= 2 }
        if (corridor == null) return p in region.bounds
        // Quick refusal outside the corridor's box grown by the buffer.
        val pad = region.corridorBufferMeters / 111_000.0
        val b = region.bounds
        if (p.latitude < b.south - pad || p.latitude > b.north + pad) return false
        val lonPad = pad / kotlin.math.cos(Math.toRadians(p.latitude)).coerceAtLeast(0.01)
        if (p.longitude < b.west - lonPad || p.longitude > b.east + lonPad) return false
        return Sketches.distanceToLine(p, corridor) <= region.corridorBufferMeters
    }

    /** The region holds elevation: chosen, or brought in by slope or the Outdoors map (as [OfflinePlanner] does). */
    fun hasElevation(region: OfflineRegion): Boolean =
        region.includeElevation || MapLayers.SLOPE.id in region.layerIds || region.layerIds.any(MapLayers::usesOutdoorsTiles)

    /** The region holds map tiles (any layer but the ones drawn on the phone). */
    fun hasMaps(region: OfflineRegion): Boolean = region.layerIds.any { id -> id != MapLayers.SLOPE.id && id != MapLayers.GRID.id }
}
