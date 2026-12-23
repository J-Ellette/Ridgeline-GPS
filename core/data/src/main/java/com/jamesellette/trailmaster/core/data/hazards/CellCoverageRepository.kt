package com.jamesellette.trailmaster.core.data.hazards

import android.content.Context
import com.jamesellette.trailmaster.core.data.offline.TileNetwork
import com.jamesellette.trailmaster.core.data.vectormap.MvtPolygons
import com.jamesellette.trailmaster.core.model.CellCarriers
import com.jamesellette.trailmaster.core.model.CellCoverageAlong
import com.jamesellette.trailmaster.core.model.CellCoverageOnLine
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.MapLayers
import com.jamesellette.trailmaster.core.model.OfflinePlanner
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan

/** An empty tile means the carrier has no claim there, but only where a published coverage tile exists. */
internal class CellCoverageLookup(private val tile: (Int, Int) -> ByteArray?) {
    private val cache = object : LinkedHashMap<Long, MvtPolygons?>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, MvtPolygons?>) = size > 64
    }

    fun covered(p: GeoPoint, carrier: String): Boolean? {
        if (carrier !in CellCarriers.ids) return null
        val z = MapLayers.COVERAGE_MAX_ZOOM
        val x = OfflinePlanner.tileX(p.longitude, z)
        val y = OfflinePlanner.tileY(p.latitude, z)
        val n = 1 shl z
        val fx = (p.longitude + 180.0) / 360.0 * n
        val lat = p.latitude.coerceIn(-85.05, 85.05) * PI / 180.0
        val fy = (1.0 - ln(tan(lat) + 1.0 / cos(lat)) / PI) / 2.0 * n
        val key = x.toLong() shl 32 or y.toLong()
        val polygons = synchronized(cache) { cache[key] } ?: run {
            val bytes = tile(x, y) ?: return null
            val value = try {
                if (bytes.isEmpty()) MvtPolygons(4096, emptyList()) else MvtPolygons.decode(bytes, MapLayers.COVERAGE_SOURCE_LAYER)
            } catch (_: IOException) {
                return null
            }
            synchronized(cache) { cache[key] = value }
            value
        }
        val extent = polygons.extent
        val here = polygons.at((fx - floor(fx)) * extent, (fy - floor(fy)) * extent)
            .filter { it.properties["carrier"] == carrier }
        return when {
            here.any { it.properties["display"] == true } -> true
            here.any { it.properties["extent"] == true } -> false
            else -> null
        }
    }
}

@Singleton
class CellCoverageRepository @Inject constructor(@ApplicationContext context: Context, private val network: TileNetwork) {
    private val saved = File(context.cacheDir, "cell-coverage-tiles")
    private val lookup = CellCoverageLookup { x, y -> savedTile(x, y, network.coverageTile(x, y)) }

    private fun savedTile(x: Int, y: Int, fetched: ByteArray?): ByteArray? {
        val file = File(saved, "$x-$y.mvt")
        if (fetched == null) return runCatching { file.takeIf { it.exists() }?.readBytes() }.getOrNull()
        runCatching {
            saved.mkdirs()
            val part = File(saved, "${file.name}.part")
            part.writeBytes(fetched)
            if (!part.renameTo(file)) { file.writeBytes(fetched); part.delete() }
        }
        return fetched
    }

    /** Blocking: call off the main thread. Null when the route or carrier is not known. */
    fun along(line: List<GeoPoint>, carrier: String?): CellCoverageOnLine? =
        carrier?.let { CellCoverageAlong.of(line, it) { p -> lookup.covered(p, it) } }
}
