/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map.terrain

import android.content.Context
import com.jamesellette.trailmaster.core.model.ElevationProfile
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.ProfilePoint
import com.jamesellette.trailmaster.core.model.ProfileSampling
import kotlin.math.floor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Elevation profiles sampled on the phone from the same elevation tiles as the map's 3D view,
 * slope and contours (AWS Terrain Tiles, from USGS 3DEP in the US). They come through the map's
 * HTTP client, so a downloaded area's elevation works offline.
 */
object TrailElevation {
    /** How many zoom levels coarser to try for a tile that can't be had (e.g. offline, downloaded to a lower zoom). */
    private const val FALLBACK_LEVELS = 3

    /** Above this share of points without elevation, there's no useful profile. */
    private const val MAX_MISSING = 0.1

    /** The profile of [line] from its first point, or null if the elevation isn't available (offline, not downloaded). */
    suspend fun profile(context: Context, line: List<GeoPoint>): ElevationProfile? = withContext(Dispatchers.IO) {
        if (line.size < 2) return@withContext null
        val network = MapHttp.client(context)
        val positions = ProfileSampling.positions(line)
        val zoom = ProfileSampling.zoomFor(positions.last().first)
        val tiles = HashMap<SlopeTiles.Tile, FloatArray?>()
        fun tile(t: SlopeTiles.Tile): FloatArray? = tiles.getOrPut(t) { SlopeTiles.elevations(network, t) }

        var missing = 0
        val points = positions.mapNotNull { (distance, point) ->
            ensureActive()
            val elevation = (zoom downTo (zoom - FALLBACK_LEVELS).coerceAtLeast(0)).firstNotNullOfOrNull { z -> sample(point, z, ::tile) }
            if (elevation == null) missing++
            elevation?.let { ProfilePoint(distance, point, it) }
        }
        if (points.size < 2 || missing > positions.size * MAX_MISSING) null else ElevationProfile(points)
    }

    /** Bilinear elevation at [point] from the zoom-[z] tile, or null if that tile is unavailable. */
    private fun sample(point: GeoPoint, z: Int, tile: (SlopeTiles.Tile) -> FloatArray?): Double? {
        val size = SlopeShader.TILE_SIZE
        val (px, py) = ProfileSampling.pixel(point, z)
        val tx = floor(px / size).toInt()
        val ty = floor(py / size).toInt()
        val grid = tile(SlopeTiles.Tile(z, tx, ty)) ?: return null
        // Pixel centres sit at +0.5; clamp at the tile's edge rather than fetch a neighbour.
        val fx = (px - tx * size - 0.5).coerceIn(0.0, size - 1.0)
        val fy = (py - ty * size - 0.5).coerceIn(0.0, size - 1.0)
        val x0 = fx.toInt().coerceAtMost(size - 2)
        val y0 = fy.toInt().coerceAtMost(size - 2)
        val dx = fx - x0
        val dy = fy - y0
        fun at(x: Int, y: Int) = grid[y * size + x].toDouble()
        val top = at(x0, y0) * (1 - dx) + at(x0 + 1, y0) * dx
        val bottom = at(x0, y0 + 1) * (1 - dx) + at(x0 + 1, y0 + 1) * dx
        return top * (1 - dy) + bottom * dy
    }
}
