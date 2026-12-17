/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.usermaps.geopdf

import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.sinh
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.sqrt
import kotlin.math.tan
import kotlinx.coroutines.ensureActive

/** What an import will make: zooms, how many tiles, and about how big. */
data class TilePlan(val minZoom: Int, val maxZoom: Int, val tiles: Int) {
    /** A guess at the finished file's size; WebP topo tiles come out at about 20 KB. */
    val estimatedBytes: Long get() = tiles * 20_000L
}

/**
 * Draws a GeoPDF's map page into Web Mercator tiles in an MBTiles file (Session X2), so it joins the
 * user's maps (Session 14B). The most detailed zoom is drawn with Android's PDF renderer in blocks of
 * tiles; each tile is then warped from the block into place and clipped to the map's frame, so the
 * collar and legend are left out. Lower zooms are made by halving those tiles, as a printed map looks
 * when you step back (drawing the page small makes every contour a solid pixel and the map goes dark).
 * Tiles are WebP with transparency outside the frame.
 */
class GeoPdfTiler(pdf: File, private val map: GeoPdfMap) : Closeable {
    private val fd = ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = try {
        PdfRenderer(fd)
    } catch (e: SecurityException) {
        fd.close()
        throw GeoPdfException(GeoPdfException.Reason.ENCRYPTED)
    } catch (e: Exception) {
        fd.close()
        throw GeoPdfException(GeoPdfException.Reason.UNREADABLE, e.message)
    }
    private val page = renderer.openPage(map.pageIndex)

    override fun close() {
        runCatching { page.close() }
        runCatching { renderer.close() }
        runCatching { fd.close() }
    }

    /** The zooms to make: the highest shows the page at about [PIXELS_PER_POINT] pixels a point. */
    fun plan(): TilePlan {
        val b = map.bounds
        val lat = (b.south + b.north) / 2
        val target = map.metersPerPoint / PIXELS_PER_POINT
        val exact = log2(EQUATOR_M_PER_PX * cos(Math.toRadians(lat)) / target)
        var max = ceil(exact - 0.3).toInt().coerceIn(1, MAX_ZOOM)
        while (max > 1 && count(max - ZOOM_SPAN, max) > MAX_TILES) max--
        val min = (max - ZOOM_SPAN).coerceAtLeast(0)
        return TilePlan(min, max, count(min, max))
    }

    private fun count(min: Int, max: Int) = (min.coerceAtLeast(0)..max).sumOf { z -> range(z).let { (x0, y0, x1, y1) -> (x1 - x0 + 1) * (y1 - y0 + 1) } }

    private fun range(z: Int): IntArray {
        val b = map.bounds
        return intArrayOf(tileX(b.west, z), tileY(b.north, z), tileX(b.east, z), tileY(b.south, z))
    }

    /** The whole page, at most [maxSize] pixels on its long side, with the map's frame outlined. */
    fun thumbnail(maxSize: Int, frameColor: Int): Bitmap {
        val s = maxSize / maxOf(map.pageWidth, map.pageHeight)
        val bmp = Bitmap.createBitmap((map.pageWidth * s).toInt().coerceAtLeast(1), (map.pageHeight * s).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.WHITE)
        page.render(bmp, null, Matrix().apply { setScale(s.toFloat(), s.toFloat()) }, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        val path = Path()
        map.frame.forEachIndexed { i, p -> if (i == 0) path.moveTo((p.x * s).toFloat(), (p.y * s).toFloat()) else path.lineTo((p.x * s).toFloat(), (p.y * s).toFloat()) }
        path.close()
        Canvas(bmp).drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (maxSize / 200f).coerceAtLeast(3f)
            color = frameColor
        })
        return bmp
    }

    /**
     * Writes the tiles to a new MBTiles file at [out]. [onProgress] gets 0 to 1. Cancelling the coroutine
     * stops between blocks; the caller deletes the part-made file.
     */
    suspend fun write(out: File, plan: TilePlan, name: String, attribution: String?, onProgress: (Float) -> Unit) {
        out.delete()
        val db = SQLiteDatabase.openOrCreateDatabase(out, null)
        try {
            db.execSQL("CREATE TABLE metadata (name TEXT, value TEXT)")
            db.execSQL("CREATE TABLE tiles (zoom_level INTEGER, tile_column INTEGER, tile_row INTEGER, tile_data BLOB)")
            db.execSQL("CREATE UNIQUE INDEX tile_index ON tiles (zoom_level, tile_column, tile_row)")
            val b = map.bounds
            listOf(
                "name" to name,
                "format" to "webp",
                "type" to "overlay",
                "minzoom" to plan.minZoom.toString(),
                "maxzoom" to plan.maxZoom.toString(),
                "bounds" to "%.6f,%.6f,%.6f,%.6f".format(java.util.Locale.ROOT, b.west, b.south, b.east, b.north),
                "description" to "Imported from a GeoPDF",
            ).plus(listOfNotNull(attribution?.let { "attribution" to it })).forEach { (k, v) ->
                db.execSQL("INSERT INTO metadata (name, value) VALUES (?, ?)", arrayOf(k, v))
            }
            val insert = db.compileStatement("INSERT OR REPLACE INTO tiles (zoom_level, tile_column, tile_row, tile_data) VALUES (?, ?, ?, ?)")
            val blocks = plan.maxZoom.let { z ->
                val (x0, y0, x1, y1) = range(z)
                (x0..x1 step BLOCK).flatMap { bx -> (y0..y1 step BLOCK).map { by -> Block(z, bx, by, minOf(bx + BLOCK - 1, x1), minOf(by + BLOCK - 1, y1)) } }
            }
            // Drawing the page is most of the work; halving tiles for the lower zooms is the rest.
            val lower = count(plan.minZoom, plan.maxZoom - 1)
            val total = (blocks.sumOf { it.count } + lower / 4f).coerceAtLeast(1f)
            var done = 0f
            val frameBox = box(map.frame)
            val tile = Bitmap.createBitmap(TILE, TILE, Bitmap.Config.ARGB_8888)
            val pixels = IntArray(TILE * TILE)
            val webp = ByteArrayOutputStream()
            for (block in blocks) {
                coroutineContext.ensureActive()
                val rendered = render(block, frameBox)
                if (rendered != null) {
                    db.beginTransaction()
                    try {
                        for (tx in block.x0..block.x1) for (ty in block.y0..block.y1) {
                            if (!drawTile(rendered, block.z, tx, ty, frameBox, tile, pixels)) continue
                            webp.reset()
                            @Suppress("DEPRECATION")
                            tile.compress(if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP, QUALITY, webp)
                            put(insert, block.z, tx, ty, webp.toByteArray())
                        }
                        db.setTransactionSuccessful()
                    } finally {
                        db.endTransaction()
                        rendered.bitmap.recycle()
                    }
                }
                done += block.count
                onProgress(done / total)
            }
            // Each lower tile from its four children.
            val canvas = Canvas(tile)
            for (z in plan.maxZoom - 1 downTo plan.minZoom) {
                val (x0, y0, x1, y1) = range(z)
                db.beginTransaction()
                try {
                    for (tx in x0..x1) for (ty in y0..y1) {
                        coroutineContext.ensureActive()
                        tile.eraseColor(Color.TRANSPARENT)
                        var any = false
                        for (dx in 0..1) for (dy in 0..1) {
                            val blob = get(db, z + 1, 2 * tx + dx, 2 * ty + dy) ?: continue
                            val child = BitmapFactory.decodeByteArray(blob, 0, blob.size) ?: continue
                            val half = TILE / 2f
                            canvas.drawBitmap(child, null, RectF(dx * half, dy * half, (dx + 1) * half, (dy + 1) * half), BITMAP_PAINT)
                            child.recycle()
                            any = true
                        }
                        if (any) {
                            webp.reset()
                            @Suppress("DEPRECATION")
                            tile.compress(if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP, QUALITY, webp)
                            put(insert, z, tx, ty, webp.toByteArray())
                        }
                        done += 0.25f
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
                onProgress((done / total).coerceAtMost(1f))
            }
            tile.recycle()
        } finally {
            db.close()
        }
    }

    private fun put(insert: android.database.sqlite.SQLiteStatement, z: Int, x: Int, y: Int, data: ByteArray) {
        insert.clearBindings()
        insert.bindLong(1, z.toLong())
        insert.bindLong(2, x.toLong())
        insert.bindLong(3, ((1 shl z) - 1 - y).toLong())
        insert.bindBlob(4, data)
        insert.executeInsert()
    }

    private fun get(db: SQLiteDatabase, z: Int, x: Int, y: Int): ByteArray? =
        db.rawQuery(
            "SELECT tile_data FROM tiles WHERE zoom_level = ? AND tile_column = ? AND tile_row = ?",
            arrayOf(z.toString(), x.toString(), ((1 shl z) - 1 - y).toString()),
        ).use { c -> if (c.moveToFirst()) c.getBlob(0) else null }

    private data class Block(val z: Int, val x0: Int, val y0: Int, val x1: Int, val y1: Int) {
        val count get() = (x1 - x0 + 1) * (y1 - y0 + 1)
    }

    /** A block's part of the page, drawn: page point (px, py) is pixel ((px - left) * scale, (py - top) * scale). */
    private class Rendered(val bitmap: Bitmap, val left: Double, val top: Double, val scale: Double)

    private fun render(block: Block, frameBox: DoubleArray): Rendered? {
        // The block's outline on the page, from points along its edges (the warp bends it slightly).
        val pts = ArrayList<Pt>()
        for (i in 0..4) {
            val t = i / 4.0
            listOf(
                block.x0 + t * (block.x1 + 1 - block.x0) to block.y0.toDouble(),
                block.x0 + t * (block.x1 + 1 - block.x0) to (block.y1 + 1).toDouble(),
                block.x0.toDouble() to block.y0 + t * (block.y1 + 1 - block.y0),
                (block.x1 + 1).toDouble() to block.y0 + t * (block.y1 + 1 - block.y0),
            ).forEach { (x, y) -> pts.add(pagePoint(block.z, x, y)) }
        }
        val box = box(pts)
        if (box[2] < frameBox[0] || box[0] > frameBox[2] || box[3] < frameBox[1] || box[1] > frameBox[3]) return null
        // Pixels per page point so the block's tiles come out at full detail.
        val wide = (block.x1 - block.x0 + 1) * TILE
        val high = (block.y1 - block.y0 + 1) * TILE
        val area = GeoPdf.polygonArea(
            listOf(
                pagePoint(block.z, block.x0.toDouble(), block.y0.toDouble()),
                pagePoint(block.z, block.x1 + 1.0, block.y0.toDouble()),
                pagePoint(block.z, block.x1 + 1.0, block.y1 + 1.0),
                pagePoint(block.z, block.x0.toDouble(), block.y1 + 1.0),
            ),
        )
        var scale = sqrt(wide.toDouble() * high / area.coerceAtLeast(1e-6))
        // Only the part of the block on the page, plus a margin for smoothing at the edges.
        val left = maxOf(box[0], 0.0) - MARGIN / scale
        val top = maxOf(box[1], 0.0) - MARGIN / scale
        val right = minOf(box[2], map.pageWidth) + MARGIN / scale
        val bottom = minOf(box[3], map.pageHeight) + MARGIN / scale
        if (right <= left || bottom <= top) return null
        val longest = maxOf(right - left, bottom - top) * scale
        if (longest > MAX_BITMAP) scale *= MAX_BITMAP / longest
        val w = ceil((right - left) * scale).toInt().coerceIn(1, MAX_BITMAP)
        val h = ceil((bottom - top) * scale).toInt().coerceIn(1, MAX_BITMAP)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.WHITE)
        val m = Matrix()
        m.setScale(scale.toFloat(), scale.toFloat())
        m.postTranslate((-left * scale).toFloat(), (-top * scale).toFloat())
        page.render(bmp, null, m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        return Rendered(bmp, left, top, scale)
    }

    /** Draws tile [tx], [ty] from [r] into [tile]; false if none of the map falls in it. */
    private fun drawTile(r: Rendered, z: Int, tx: Int, ty: Int, frameBox: DoubleArray, tile: Bitmap, pixels: IntArray): Boolean {
        val corners = listOf(pagePoint(z, tx.toDouble(), ty.toDouble()), pagePoint(z, tx + 1.0, ty.toDouble()), pagePoint(z, tx.toDouble(), ty + 1.0), pagePoint(z, tx + 1.0, ty + 1.0))
        val box = box(corners)
        if (box[2] < frameBox[0] || box[0] > frameBox[2] || box[3] < frameBox[1] || box[1] > frameBox[3]) return false
        fun px(p: Pt) = floatArrayOf(((p.x - r.left) * r.scale).toFloat(), ((p.y - r.top) * r.scale).toFloat())
        val src = px(corners[0]) + px(corners[1]) + px(corners[2])
        val dst = floatArrayOf(0f, 0f, TILE.toFloat(), 0f, 0f, TILE.toFloat())
        val m = Matrix()
        if (!m.setPolyToPoly(src, 0, dst, 0, 3)) return false
        tile.eraseColor(Color.TRANSPARENT)
        val canvas = Canvas(tile)
        canvas.concat(m)
        val clip = Path()
        map.frame.forEachIndexed { i, p ->
            val q = px(p)
            if (i == 0) clip.moveTo(q[0], q[1]) else clip.lineTo(q[0], q[1])
        }
        clip.close()
        canvas.clipPath(clip)
        canvas.drawBitmap(r.bitmap, 0f, 0f, BITMAP_PAINT)
        tile.getPixels(pixels, 0, TILE, 0, 0, TILE, TILE)
        return pixels.any { it ushr 24 != 0 }
    }

    /** The page position of world tile coordinate ([x], [y]) at zoom [z] (fractions within a tile allowed). */
    private fun pagePoint(z: Int, x: Double, y: Double): Pt {
        val n = (1 shl z).toDouble()
        val lon = x / n * 360.0 - 180.0
        val lat = Math.toDegrees(atan(sinh(PI * (1 - 2 * y / n))))
        return map.toPage(lat, lon)
    }

    private fun box(pts: List<Pt>) = doubleArrayOf(pts.minOf { it.x }, pts.minOf { it.y }, pts.maxOf { it.x }, pts.maxOf { it.y })

    companion object {
        const val TILE = 256
        private const val BLOCK = 8
        private const val MARGIN = 4.0
        private const val MAX_BITMAP = 2600
        private const val QUALITY = 82
        private const val MAX_ZOOM = 18
        /** Six zooms below the most detailed, so the map still shows when zoomed out a long way. */
        private const val ZOOM_SPAN = 6
        private const val MAX_TILES = 40_000
        /** About 180 dpi: small print on a 1:24,000 map stays readable. */
        private const val PIXELS_PER_POINT = 2.5
        private const val EQUATOR_M_PER_PX = 156_543.033_928

        private val BITMAP_PAINT = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

        fun tileX(lon: Double, z: Int) = floor((lon + 180.0) / 360.0 * (1 shl z)).toInt().coerceIn(0, (1 shl z) - 1)

        fun tileY(lat: Double, z: Int): Int {
            val r = Math.toRadians(lat.coerceIn(-85.05, 85.05))
            return floor((1 - ln(tan(r) + 1 / cos(r)) / PI) / 2 * (1 shl z)).toInt().coerceIn(0, (1 shl z) - 1)
        }
    }
}
