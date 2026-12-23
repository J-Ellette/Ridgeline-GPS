/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.tan

/** A Web Mercator tile. */
data class TileId(val z: Int, val x: Int, val y: Int) {
    /** Fills a `{z}/{x}/{y}` URL template. */
    fun fill(template: String): String =
        template.replace("{z}", z.toString()).replace("{x}", x.toString()).replace("{y}", y.toString())
}

/** What an offline region covers. */
sealed interface OfflineArea {
    /** A rectangle picked on the map. */
    data class Rectangle(val bounds: BoundingBox) : OfflineArea

    /** A route and everything within [bufferMeters] of it. */
    data class Corridor(val points: List<GeoPoint>, val bufferMeters: Double = DEFAULT_CORRIDOR_METERS) : OfflineArea {
        init {
            require(points.size >= 2) { "a corridor needs at least two points" }
        }
    }

    companion object {
        const val DEFAULT_CORRIDOR_METERS = 1000.0
    }
}

/** What to download: an area, which layers, which zooms. */
data class OfflineRegionSpec(
    val name: String,
    val area: OfflineArea,
    /** Registry layers with tiles (see [MapLayers]); layers not allowed offline are ignored. */
    val layerIds: Set<String>,
    /** Elevation tiles, for the 3D view and the slope-angle layer. */
    val includeElevation: Boolean,
    val minZoom: Int,
    val maxZoom: Int,
    /** The trail this download is for, if any. */
    val trailId: String? = null,
) {
    init {
        require(minZoom in 0..MAX_OFFLINE_ZOOM && maxZoom in minZoom..MAX_OFFLINE_ZOOM) { "zoom range $minZoom..$maxZoom" }
    }

    companion object {
        /** Every layer we ship has tiles up to 16; MapLibre enlarges them beyond. */
        const val MAX_OFFLINE_ZOOM = 16
    }
}

/** One source's share of a download; [area] when it covers more than the region (Horizons' elevation round it). */
data class PlannedSource(
    val layerId: String,
    val urlTemplate: String,
    val zooms: IntRange?,
    val tileCount: Long,
    val estimatedBytes: Long,
    val area: OfflineArea? = null,
)

/** Everything a region will download, and roughly how big it is. */
data class OfflinePlan(val sources: List<PlannedSource>) {
    val tileCount: Long get() = sources.sumOf { it.tileCount }
    val estimatedBytes: Long get() = sources.sumOf { it.estimatedBytes }

    /** Over this, the download is refused: it's more than a hike needs and unkind to the tile servers. */
    val isTooLarge: Boolean get() = tileCount > MAX_TILES

    companion object {
        const val MAX_TILES = 40_000L
    }
}

/** Id used for the elevation source in plans and the tile store. */
const val ELEVATION_SOURCE_ID = "terrain-dem"

/** Coarse elevation round a downloaded area, for Horizons' line of sight to distant peaks (Session 24B). */
const val HORIZON_ELEVATION_SOURCE_ID = "terrain-dem-horizon"

/**
 * Turns an [OfflineRegionSpec] into tiles. Raster sources are requested at the map zoom rounded
 * to the nearest whole number, clamped to the zooms the server has, so a region downloads each
 * source at every zoom in its range that the source serves (and its last zoom, which MapLibre
 * enlarges beyond).
 */
object OfflinePlanner {
    private const val METERS_PER_DEGREE_LAT = 111_320.0

    /** Splits long segments so corridor rectangles hug the line. */
    private const val CORRIDOR_STEP_METERS = 250.0

    fun plan(spec: OfflineRegionSpec): OfflinePlan {
        val sources = buildList<PlannedSource> {
            spec.layerIds.mapNotNull { MapLayers.byId(it) }
                .filter { it.offlineAllowed && it.bands.isNotEmpty() && !MapLayers.drawnOnPhone(it) }
                .sortedBy { MapLayers.all.indexOf(it) }
                .forEach { layer ->
                    // The Winter map shares the Outdoors tiles: with both chosen, they're downloaded once.
                    layer.bands.filter { band -> none { s: PlannedSource -> s.urlTemplate == band.url } }.forEach { band ->
                        val zooms = zoomsFor(band, spec)
                        val count = zooms?.sumOf { tileCount(spec.area, it) } ?: 0L
                        add(PlannedSource(layer.id, band.url, zooms, count, count * band.typicalTileBytes))
                    }
                }
            // Slope, and the Outdoors map's hillshade and contours, come from elevation on the phone,
            // so choosing them means downloading elevation.
            if (spec.includeElevation || MapLayers.SLOPE.id in spec.layerIds || spec.layerIds.any(MapLayers::usesOutdoorsTiles)) {
                val top = min(spec.maxZoom, MapLayers.DEM_MAX_ZOOM)
                val zooms = if (spec.minZoom <= top) spec.minZoom..top else null
                val count = zooms?.sumOf { tileCount(spec.area, it) } ?: 0L
                add(PlannedSource(ELEVATION_SOURCE_ID, MapLayers.TERRAIN_DEM_TILES, zooms, count, count * MapLayers.DEM_TYPICAL_TILE_BYTES))
                // Session 24B: zoom 10 elevation out to Horizons' range round the area (about 25 tiles, 2–3 MB, for
                // a hike-sized area), so peaks on the skyline can be checked with no signal. Tiles the region
                // already has at that zoom aren't counted twice; very long corridors go without.
                val ring = horizonArea(spec.area)
                val extra = tileCount(ring, HORIZON_ZOOM) - (if (zooms != null && HORIZON_ZOOM in zooms) tileCount(spec.area, HORIZON_ZOOM) else 0L)
                if (extra in 1..MAX_HORIZON_TILES) {
                    add(PlannedSource(HORIZON_ELEVATION_SOURCE_ID, MapLayers.TERRAIN_DEM_TILES, HORIZON_ZOOM..HORIZON_ZOOM, extra, extra * MapLayers.DEM_TYPICAL_TILE_BYTES, ring))
                }
            }
        }
        return OfflinePlan(sources)
    }

    /** Every tile URL the plan downloads, source by source and zoom by zoom, each once. */
    fun urls(spec: OfflineRegionSpec): Sequence<String> = plan(spec).sources.asSequence().flatMap { source ->
        val zooms = source.zooms ?: IntRange.EMPTY
        zooms.asSequence().flatMap { z -> tiles(source.area ?: spec.area, z).map { it.fill(source.urlTemplate) } }
    }.distinct()

    /** Horizons' elevation zoom for distant ground (about 120 m a pixel). */
    const val HORIZON_ZOOM = 10

    /** More than this (a corridor hundreds of miles long) and the ring is left out. */
    const val MAX_HORIZON_TILES = 150L

    /** The area out to Horizons' range round [area]. */
    fun horizonArea(area: OfflineArea, range: Double = Horizons.RANGE_METERS): OfflineArea = when (area) {
        is OfflineArea.Rectangle -> {
            val b = area.bounds
            val dLat = range / METERS_PER_DEGREE_LAT
            val midLat = Math.toRadians((b.south + b.north) / 2)
            val dLon = range / (METERS_PER_DEGREE_LAT * cos(midLat).coerceAtLeast(0.01))
            OfflineArea.Rectangle(
                BoundingBox(
                    (b.south - dLat).coerceAtLeast(-MAX_LATITUDE), (b.west - dLon).coerceAtLeast(-180.0),
                    (b.north + dLat).coerceAtMost(MAX_LATITUDE), (b.east + dLon).coerceAtMost(180.0),
                ),
            )
        }
        is OfflineArea.Corridor -> OfflineArea.Corridor(area.points, range)
    }

    /** The source zooms of [band] that a map shown between the spec's zooms would request. */
    internal fun zoomsFor(band: TileBand, spec: OfflineRegionSpec): IntRange? {
        val shownFrom = max(spec.minZoom.toDouble(), band.showFromZoom)
        val coverage = band.url.contains(MapLayers.COVERAGE_HOST)
        val shownUntil = min((if (coverage) max(spec.maxZoom, MapLayers.COVERAGE_MAX_ZOOM) else spec.maxZoom) + 0.5, band.showUntilZoom ?: Double.MAX_VALUE)
        if (shownFrom >= shownUntil) return null
        val low = if (coverage) min(max(floor(shownFrom).toInt(), band.minZoom), MapLayers.COVERAGE_MAX_ZOOM) else max(floor(shownFrom).toInt(), band.minZoom).coerceAtMost(band.maxZoom)
        val high = min(ceil(shownUntil).toInt() - 1, band.maxZoom)
        return if (low <= high) low..high else null
    }

    fun tileCount(area: OfflineArea, z: Int): Long = when (area) {
        is OfflineArea.Rectangle -> rectangleTiles(area.bounds, z).let { (xs, ys) -> xs.count().toLong() * ys.count() }
        is OfflineArea.Corridor -> corridorTiles(area, z).size.toLong()
    }

    fun tiles(area: OfflineArea, z: Int): Sequence<TileId> = when (area) {
        is OfflineArea.Rectangle -> rectangleTiles(area.bounds, z).let { (xs, ys) ->
            xs.asSequence().flatMap { x -> ys.asSequence().map { y -> TileId(z, x, y) } }
        }
        is OfflineArea.Corridor -> corridorTiles(area, z).asSequence().sortedWith(compareBy({ it.x }, { it.y }))
    }

    /** Column and row ranges of the tiles covering [bounds] at zoom [z]. */
    fun rectangleTiles(bounds: BoundingBox, z: Int): Pair<IntRange, IntRange> {
        val west = tileX(bounds.west, z)
        val east = tileX(bounds.east, z)
        val north = tileY(bounds.north, z)
        val south = tileY(bounds.south, z)
        return west..east to north..south
    }

    private fun corridorTiles(area: OfflineArea.Corridor, z: Int): Set<TileId> {
        val tiles = HashSet<TileId>()
        densify(area.points).zipWithNext().forEach { (a, b) ->
            val (xs, ys) = rectangleTiles(segmentBox(a, b, area.bufferMeters), z)
            for (x in xs) for (y in ys) tiles += TileId(z, x, y)
        }
        return tiles
    }

    /** A box around segment [a]–[b] padded by [buffer] metres on every side. */
    internal fun segmentBox(a: GeoPoint, b: GeoPoint, buffer: Double): BoundingBox {
        val dLat = buffer / METERS_PER_DEGREE_LAT
        val midLat = Math.toRadians((a.latitude + b.latitude) / 2)
        val dLon = buffer / (METERS_PER_DEGREE_LAT * cos(midLat).coerceAtLeast(0.01))
        return BoundingBox(
            south = (min(a.latitude, b.latitude) - dLat).coerceAtLeast(-MAX_LATITUDE),
            west = (min(a.longitude, b.longitude) - dLon).coerceAtLeast(-180.0),
            north = (max(a.latitude, b.latitude) + dLat).coerceAtMost(MAX_LATITUDE),
            east = (max(a.longitude, b.longitude) + dLon).coerceAtMost(180.0),
        )
    }

    private fun densify(points: List<GeoPoint>): List<GeoPoint> = buildList {
        add(points.first())
        points.zipWithNext().forEach { (a, b) ->
            val steps = ceil(distanceMeters(a, b) / CORRIDOR_STEP_METERS).toInt().coerceAtLeast(1)
            for (i in 1..steps) {
                val t = i.toDouble() / steps
                add(GeoPoint(a.latitude + (b.latitude - a.latitude) * t, a.longitude + (b.longitude - a.longitude) * t))
            }
        }
    }

    private const val MAX_LATITUDE = 85.0511

    fun tileX(longitude: Double, z: Int): Int {
        val n = 1 shl z
        return floor((longitude + 180.0) / 360.0 * n).toInt().coerceIn(0, n - 1)
    }

    fun tileY(latitude: Double, z: Int): Int {
        val n = 1 shl z
        val lat = Math.toRadians(latitude.coerceIn(-MAX_LATITUDE, MAX_LATITUDE))
        return floor((1 - asinh(tan(lat)) / PI) / 2 * n).toInt().coerceIn(0, n - 1)
    }
}

/** Width and height of a rectangle in metres, for "4.2 × 3.1 mi" labels. */
fun BoundingBox.sizeMeters(): Pair<Double, Double> {
    val midLat = (south + north) / 2
    val width = distanceMeters(GeoPoint(midLat, west), GeoPoint(midLat, east))
    val height = distanceMeters(GeoPoint(south, west), GeoPoint(north, west))
    return width to height
}

/** Rounded megabytes, at least 1 for anything non-empty. */
fun Long.toMegabytes(): Long = if (this <= 0) 0 else max(1, (this / 1_000_000.0).roundToLong())
