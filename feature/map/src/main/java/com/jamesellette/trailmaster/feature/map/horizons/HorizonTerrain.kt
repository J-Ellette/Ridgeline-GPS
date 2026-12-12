/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map.horizons

import com.jamesellette.trailmaster.core.model.ElevationLookup
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.LoopPlanning
import com.jamesellette.trailmaster.feature.map.terrain.SlopeShader
import com.jamesellette.trailmaster.feature.map.terrain.SlopeTiles
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient

/**
 * The ground's height around the hiker for Horizons (Session 24B), from the same elevation tiles as the
 * slope shading: zoom 12 (about 30 m) close by and zoom 10 (about 120 m) out to the peaks. Tiles come
 * through the map's client, so downloaded areas answer offline; a tile that can't be had answers null.
 */
internal class HorizonTerrain private constructor(private val tiles: Map<Long, FloatArray>) : ElevationLookup {

    override fun at(latitude: Double, longitude: Double, distanceMeters: Double): Double? {
        val preferred = if (distanceMeters <= NEAR_METERS) NEAR_ZOOM else FAR_ZOOM
        return sample(preferred, latitude, longitude) ?: sample(if (preferred == NEAR_ZOOM) FAR_ZOOM else NEAR_ZOOM, latitude, longitude)
    }

    /** How much of the area the tiles cover, 0 to 1: under 1 means some was missing (offline, not downloaded). */
    val coverage: Double get() = if (wanted == 0) 0.0 else tiles.size.toDouble() / wanted

    private var wanted = 0

    private fun sample(zoom: Int, latitude: Double, longitude: Double): Double? {
        val (px, py) = pixel(zoom, latitude, longitude)
        val size = SlopeShader.TILE_SIZE
        val tx = floor(px / size).toInt()
        val ty = floor(py / size).toInt()
        val grid = tiles[key(zoom, tx, ty)] ?: return null
        // Bilinear between the four pixels round the point, staying inside this tile.
        val fx = (px - tx * size - 0.5).coerceIn(0.0, size - 1.0)
        val fy = (py - ty * size - 0.5).coerceIn(0.0, size - 1.0)
        val x0 = fx.toInt().coerceAtMost(size - 2)
        val y0 = fy.toInt().coerceAtMost(size - 2)
        val dx = fx - x0
        val dy = fy - y0
        val a = grid[y0 * size + x0]
        val b = grid[y0 * size + x0 + 1]
        val c = grid[(y0 + 1) * size + x0]
        val d = grid[(y0 + 1) * size + x0 + 1]
        return (a * (1 - dx) * (1 - dy) + b * dx * (1 - dy) + c * (1 - dx) * dy + d * dx * dy)
    }

    companion object {
        const val NEAR_ZOOM = 12
        const val FAR_ZOOM = 10
        const val NEAR_METERS = 5_000.0

        /** Fetches the tiles round [centre] out to [range] metres. */
        suspend fun load(network: OkHttpClient, centre: GeoPoint, range: Double): HorizonTerrain = coroutineScope {
            val wanted = tilesAround(FAR_ZOOM, centre, range) + tilesAround(NEAR_ZOOM, centre, NEAR_METERS)
            val gate = Semaphore(6)
            val found = ConcurrentHashMap<Long, FloatArray>()
            wanted.map { (z, x, y) ->
                async(Dispatchers.IO) {
                    gate.withPermit {
                        SlopeTiles.elevations(network, SlopeTiles.Tile(z, x, y))?.let { found[key(z, x, y)] = it }
                    }
                }
            }.awaitAll()
            HorizonTerrain(found).also { it.wanted = wanted.size }
        }

        /** The (zoom, x, y) tiles covering a square [range] metres each way from [centre]. */
        fun tilesAround(zoom: Int, centre: GeoPoint, range: Double): List<Triple<Int, Int, Int>> {
            val north = LoopPlanning.destination(centre, range, 0.0)
            val south = LoopPlanning.destination(centre, range, 180.0)
            val east = LoopPlanning.destination(centre, range, 90.0)
            val west = LoopPlanning.destination(centre, range, 270.0)
            val size = SlopeShader.TILE_SIZE
            val (x0, y0) = pixel(zoom, north.latitude, west.longitude)
            val (x1, y1) = pixel(zoom, south.latitude, east.longitude)
            val n = 1 shl zoom
            val out = ArrayList<Triple<Int, Int, Int>>()
            for (ty in floor(y0 / size).toInt()..floor(y1 / size).toInt()) {
                if (ty !in 0 until n) continue
                for (tx in floor(x0 / size).toInt()..floor(x1 / size).toInt()) out += Triple(zoom, Math.floorMod(tx, n), ty)
            }
            return out.distinct()
        }

        /** Web Mercator pixel coordinates at [zoom] for 256-pixel tiles. */
        fun pixel(zoom: Int, latitude: Double, longitude: Double): Pair<Double, Double> {
            val world = (1 shl zoom) * SlopeShader.TILE_SIZE.toDouble()
            val x = (longitude + 180.0) / 360.0 * world
            val lat = Math.toRadians(latitude.coerceIn(-85.05, 85.05))
            val y = (1 - ln(tan(lat) + 1 / kotlin.math.cos(lat)) / PI) / 2 * world
            return x to y
        }

        private fun key(z: Int, x: Int, y: Int): Long = (z.toLong() shl 48) or (x.toLong() shl 24) or y.toLong()

        /** For tests: a lookup over tiles already in hand. */
        internal fun of(tiles: Map<Triple<Int, Int, Int>, FloatArray>) = HorizonTerrain(tiles.mapKeys { (k, _) -> key(k.first, k.second, k.third) }).also { it.wanted = tiles.size }
    }
}
