/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.usermaps

import com.jamesellette.trailmaster.core.model.BoundingBox

/** An MBTiles file we can't use. Nothing is added from it. */
class UserMapException(message: String) : Exception(message)

/** Raster tile formats we draw. Vector MBTiles need a style to draw them with, which a file doesn't carry. */
enum class TileFormat(val mimeType: String) {
    PNG("image/png"),
    JPEG("image/jpeg"),
    WEBP("image/webp"),
}

/** What an MBTiles file holds, from its metadata table and a sample tile. */
data class MbtilesInfo(
    val name: String,
    val format: TileFormat,
    val minZoom: Int,
    val maxZoom: Int,
    val bounds: BoundingBox?,
    val attribution: String?,
    /** The file says it's an overlay (drawn over a base map); otherwise it's a base map. */
    val overlay: Boolean,
)

/**
 * MBTiles 1.3 (https://github.com/mapbox/mbtiles-spec): a SQLite file with a `metadata` table of
 * name/value pairs and a `tiles` table of (zoom_level, tile_column, tile_row, tile_data), rows
 * counted from the south (TMS), so row = 2^z - 1 - y.
 */
object Mbtiles {
    /** Every SQLite file starts with this. */
    private val SQLITE_MAGIC = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

    fun isSqlite(header: ByteArray): Boolean =
        header.size >= SQLITE_MAGIC.size && SQLITE_MAGIC.indices.all { header[it] == SQLITE_MAGIC[it] }

    /** The TMS row the file stores for XYZ tile row [y] at zoom [z]. */
    fun tmsRow(z: Int, y: Int): Int = (1 shl z) - 1 - y

    /**
     * Checks the file's metadata and [sample] tile. [zooms] is the lowest and highest zoom in the
     * tiles table (null when it has no tiles).
     */
    fun info(metadata: Map<String, String>, zooms: IntRange?, sample: ByteArray?, fallbackName: String): MbtilesInfo {
        if (zooms == null || sample == null) throw UserMapException("This map file has no tiles")
        val format = formatOf(metadata["format"], sample)
        val minZoom = metadata["minzoom"]?.trim()?.toIntOrNull()?.coerceAtLeast(zooms.first) ?: zooms.first
        val maxZoom = metadata["maxzoom"]?.trim()?.toIntOrNull()?.coerceAtMost(zooms.last) ?: zooms.last
        if (minZoom !in 0..MAX_ZOOM || maxZoom !in minZoom..MAX_ZOOM) throw UserMapException("This map file's zoom levels don't make sense")
        return MbtilesInfo(
            name = metadata["name"]?.trim()?.takeIf { it.isNotEmpty() } ?: fallbackName,
            format = format,
            minZoom = minZoom,
            maxZoom = maxZoom,
            bounds = metadata["bounds"]?.let(::bounds),
            // Credits are plain text on the map: drop any HTML the file carries.
            attribution = metadata["attribution"]?.replace(Regex("<[^>]*>"), "")?.trim()?.takeIf { it.isNotEmpty() },
            overlay = metadata["type"]?.trim()?.equals("overlay", ignoreCase = true) == true,
        )
    }

    /** The tile format, from the tiles themselves (metadata is often missing or wrong), else the metadata. */
    fun formatOf(declared: String?, sample: ByteArray): TileFormat {
        sniff(sample)?.let { return it }
        val d = declared?.trim()?.lowercase()
        if (d == "pbf" || d == "mvt" || isGzip(sample)) {
            throw UserMapException("This is a vector map file. Ridgeline GPS can show raster MBTiles (PNG, JPEG or WebP) for now")
        }
        return when (d) {
            "png" -> TileFormat.PNG
            "jpg", "jpeg" -> TileFormat.JPEG
            "webp" -> TileFormat.WEBP
            else -> throw UserMapException("Unknown tile format${d?.let { " ($it)" } ?: ""}")
        }
    }

    private fun sniff(b: ByteArray): TileFormat? = when {
        b.size >= 8 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte() && b[3] == 'G'.code.toByte() -> TileFormat.PNG
        b.size >= 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() && b[2] == 0xFF.toByte() -> TileFormat.JPEG
        b.size >= 12 && String(b, 0, 4, Charsets.US_ASCII) == "RIFF" && String(b, 8, 4, Charsets.US_ASCII) == "WEBP" -> TileFormat.WEBP
        else -> null
    }

    private fun isGzip(b: ByteArray) = b.size >= 2 && b[0] == 0x1F.toByte() && b[1] == 0x8B.toByte()

    /** "west,south,east,north" in degrees, or null if it isn't a sensible box. */
    internal fun bounds(text: String): BoundingBox? {
        val v = text.split(',').mapNotNull { it.trim().toDoubleOrNull() }
        if (v.size != 4) return null
        val (w, s, e, n) = v
        if (s !in -90.0..90.0 || n !in -90.0..90.0 || w !in -180.0..180.0 || e !in -180.0..180.0 || s >= n || w >= e) return null
        return BoundingBox(s, w, n, e)
    }

    /** The zoom a preview tile is taken from: a little zoomed in from the lowest, so it shows detail. */
    fun previewZoom(info: MbtilesInfo): Int = (info.minZoom + 2).coerceAtMost(info.maxZoom)

    private const val MAX_ZOOM = 24
}
