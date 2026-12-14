/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.hazards

import android.content.Context
import com.jamesellette.trailmaster.core.data.offline.TileNetwork
import com.jamesellette.trailmaster.core.data.vectormap.MvtPolygons
import com.jamesellette.trailmaster.core.model.Burn
import com.jamesellette.trailmaster.core.model.BurnsAlong
import com.jamesellette.trailmaster.core.model.BurnsOnLine
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.MapLayers
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan

/**
 * Which burns cover a point (Session M2), read from the fire history overlay's own tiles at zoom
 * [MapLayers.BURNS_MAX_ZOOM]. [tile] gives a tile's bytes (empty: no burns there; null: can't be known now).
 * Decoded tiles are kept; unknown ones are asked for again next time.
 */
internal class BurnLookup(private val tile: (x: Int, y: Int) -> ByteArray?) {
    private val zoom = MapLayers.BURNS_MAX_ZOOM
    private val tiles = object : LinkedHashMap<Long, MvtPolygons>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, MvtPolygons>) = size > MAX_TILES
    }

    fun burnsAt(p: GeoPoint): List<Burn>? {
        val n = 1 shl zoom
        val fx = (p.longitude + 180.0) / 360.0 * n
        val lat = p.latitude.coerceIn(-85.05, 85.05) * PI / 180.0
        val fy = (1.0 - ln(tan(lat) + 1.0 / kotlin.math.cos(lat)) / PI) / 2.0 * n
        val x = floor(fx).toInt().coerceIn(0, n - 1)
        val y = floor(fy).toInt().coerceIn(0, n - 1)
        val polygons = polygons(x, y) ?: return null
        val e = polygons.extent
        return polygons.at((fx - x) * e, (fy - y) * e).mapNotNull { burn(it.properties) }
    }

    fun along(line: List<GeoPoint>): BurnsOnLine? = BurnsAlong.of(line, ::burnsAt)

    private fun polygons(x: Int, y: Int): MvtPolygons? {
        val key = x.toLong() shl 32 or y.toLong()
        synchronized(tiles) { tiles[key] }?.let { return it }
        val bytes = tile(x, y) ?: return null
        val decoded = if (bytes.isEmpty()) EMPTY else try {
            MvtPolygons.decode(bytes, MapLayers.BURNS_SOURCE_LAYER)
        } catch (e: IOException) {
            EMPTY // a damaged tile shows nothing rather than failing the page
        }
        synchronized(tiles) { tiles[key] = decoded }
        return decoded
    }

    companion object {
        private const val MAX_TILES = 64
        private val EMPTY = MvtPolygons(4096, emptyList())

        fun burn(properties: Map<String, Any>): Burn? {
            val year = (properties["year"] as? Number)?.toInt() ?: return null
            return Burn(
                name = properties["name"] as? String ?: "",
                year = year,
                acres = (properties["acres"] as? Number)?.toLong() ?: 0L,
                source = properties["src"] as? String ?: "",
            )
        }
    }
}

/**
 * The burns along trails and routes, from the fire history tiles the map uses: from a downloaded area or our host,
 * and a copy of each tile read is kept, so a trail looked at once with signal still knows its burns offline.
 */
@Singleton
class BurnRepository @Inject constructor(@ApplicationContext context: Context, network: TileNetwork) {
    private val saved = File(context.cacheDir, "burn-tiles")
    private val lookup = BurnLookup { x, y -> savedTile(x, y, network.burnsTile(x, y)) }

    private fun savedTile(x: Int, y: Int, fetched: ByteArray?): ByteArray? {
        val file = File(saved, "${MapLayers.BURNS_MAX_ZOOM}-$x-$y.mvt")
        if (fetched == null) return runCatching { file.takeIf { it.exists() }?.readBytes() }.getOrNull()
        runCatching {
            saved.mkdirs()
            val part = File(saved, "${file.name}.part")
            part.writeBytes(fetched)
            Files.move(part.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }
        return fetched
    }

    /** Blocking (may fetch tiles): call off the main thread. Null when it can't be known now. */
    fun along(line: List<GeoPoint>): BurnsOnLine? = lookup.along(line)
}
