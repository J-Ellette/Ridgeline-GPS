/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map.terrain

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.MapLayers
import com.jamesellette.trailmaster.core.model.UtmGrid
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asinh
import kotlin.math.atan
import kotlin.math.sinh
import kotlin.math.tan
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

/**
 * Answers `https://grid.ridgeline.invalid/{z}/{x}/{y}.png` (Session 20B) with the UTM grid drawn on the
 * phone: 100 km lines and the MGRS square names zoomed out, 10 km lines from zoom 9, 1 km from 12, each
 * labelled in kilometres where it crosses the tile's bottom or left edge, and the zone edges heavier.
 */
internal class GridTileInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.url.host != MapLayers.GRID_HOST) return chain.proceed(request)
        val png = GridTiles.parse(request.url.pathSegments)?.let { (z, x, y) -> runCatching { GridTiles.render(z, x, y) }.getOrNull() } ?: GridTiles.empty
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .header("Cache-Control", "public, max-age=2592000")
            .body(png.toResponseBody(PNG))
            .build()
    }

    private companion object {
        val PNG = "image/png".toMediaType()
    }
}

internal object GridTiles {
    /** Drawn at twice the 256 px tile, so lines and labels are sharp on today's screens. */
    private const val SIZE = 512

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(200, 25, 55, 140)
        strokeWidth = 2f
    }
    private val major = Paint(line).apply { strokeWidth = 3.5f }
    private val zone = Paint(line).apply {
        color = Color.argb(220, 170, 30, 60)
        strokeWidth = 5f
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(25, 55, 140)
        textSize = 24f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val halo = Paint(text).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 6f
    }
    private val squareText = Paint(text).apply { textSize = 34f }
    private val squareHalo = Paint(halo).apply { textSize = 34f }

    /** z, x and y of a `{z}/{x}/{y}.png` path, or null. */
    fun parse(segments: List<String>): Triple<Int, Int, Int>? {
        if (segments.size != 3) return null
        val z = segments[0].toIntOrNull()?.takeIf { it in 0..22 } ?: return null
        val x = segments[1].toIntOrNull() ?: return null
        val y = segments[2].removeSuffix(".png").toIntOrNull() ?: return null
        val n = 1 shl z
        return if (x in 0 until n && y in 0 until n) Triple(z, x, y) else null
    }

    val empty: ByteArray by lazy { encode(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)) }

    fun render(z: Int, x: Int, y: Int): ByteArray {
        val spacing = UtmGrid.spacingFor(z) ?: return empty
        val box = tileBox(z, x, y)
        val bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        fun px(p: GeoPoint): Pair<Float, Float> {
            val n = 1 shl z
            val fx = ((p.longitude + 180.0) / 360.0 * n - x) * SIZE
            val lat = Math.toRadians(p.latitude.coerceIn(-85.0511, 85.0511))
            val fy = ((1 - asinh(tan(lat)) / PI) / 2 * n - y) * SIZE
            return fx.toFloat() to fy.toFloat()
        }
        // Lines a little past the tile, so they meet their neighbours' cleanly.
        val lines = UtmGrid.lines(grow(box), spacing)
        val labels = mutableListOf<Pair<Boolean, Triple<String, Float, Float>>>()
        for (l in lines) {
            val path = Path()
            val pts = l.points.map(::px)
            pts.forEachIndexed { i, (fx, fy) -> if (i == 0) path.moveTo(fx, fy) else path.lineTo(fx, fy) }
            canvas.drawPath(path, if (l.value % (spacing * 10L) == 0L && spacing < 100_000) major else line)
            labelPoint(pts, easting = l.easting)?.let { (lx, ly) -> labels += l.easting to Triple(UtmGrid.label(l.value, spacing), lx, ly) }
        }
        for (edge in UtmGrid.zoneEdges(grow(box))) {
            val (ex, _) = px(GeoPoint(box.south, edge))
            canvas.drawLine(ex, 0f, ex, SIZE.toFloat(), zone)
        }
        // Easting labels first; a northing label that would overlap one (both near the same corner) slides
        // along its line, and is left out if it still can't fit.
        val placed = mutableListOf<RectF>()
        for ((_, l) in labels.sortedByDescending { it.first }) {
            val (label, lx, ly) = l
            val w = text.measureText(label) / 2 + 6f
            val x = listOf(lx, lx + 2 * w + 8f, lx + 4 * w + 16f).firstOrNull { x ->
                x + w <= SIZE && placed.none { RectF.intersects(it, RectF(x - w, ly - text.textSize, x + w, ly + 6f)) }
            } ?: continue
            placed += RectF(x - w, ly - text.textSize, x + w, ly + 6f)
            canvas.drawText(label, x, ly, halo)
            canvas.drawText(label, x, ly, text)
        }
        if (spacing >= 100_000) {
            for (sq in UtmGrid.squares(box)) {
                val (sx, sy) = px(sq.at)
                canvas.drawText(sq.name, sx, sy, squareHalo)
                canvas.drawText(sq.name, sx, sy, squareText)
            }
        }
        return encode(bitmap).also { bitmap.recycle() }
    }

    /**
     * Where to label a line: an easting line just above the tile's bottom edge, a northing line just in from
     * its left edge; null if it doesn't cross there.
     */
    private fun labelPoint(pts: List<Pair<Float, Float>>, easting: Boolean): Pair<Float, Float>? {
        val target = if (easting) SIZE - 14f else 34f
        for (i in 0 until pts.lastIndex) {
            val (ax, ay) = pts[i]
            val (bx, by) = pts[i + 1]
            val a = if (easting) ay else ax
            val b = if (easting) by else bx
            if ((a - target) * (b - target) <= 0 && abs(b - a) > 1e-3) {
                val t = (target - a) / (b - a)
                val lx = ax + (bx - ax) * t
                val ly = ay + (by - ay) * t
                // Northing labels sit just above their line.
                val placed = if (easting) lx to ly else lx to ly - 8f
                return placed.takeIf { (fx, fy) -> fx in 20f..(SIZE - 20f) && fy in 20f..(SIZE - 4f) }
            }
        }
        return null
    }

    private fun tileBox(z: Int, x: Int, y: Int): BoundingBox {
        val n = 1 shl z
        fun lon(tx: Int) = tx.toDouble() / n * 360.0 - 180.0
        fun lat(ty: Int) = Math.toDegrees(atan(sinh(PI * (1 - 2.0 * ty / n))))
        return BoundingBox(south = lat(y + 1), west = lon(x), north = lat(y), east = lon(x + 1))
    }

    /** [box] grown by an eighth on every side, within the world. */
    private fun grow(box: BoundingBox): BoundingBox {
        val dLat = (box.north - box.south) / 8
        val dLon = (box.east - box.west) / 8
        return BoundingBox((box.south - dLat).coerceAtLeast(-85.0), (box.west - dLon).coerceAtLeast(-180.0), (box.north + dLat).coerceAtMost(85.0), (box.east + dLon).coerceAtMost(180.0))
    }

    private fun encode(bitmap: Bitmap): ByteArray = ByteArrayOutputStream().use { out ->
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        out.toByteArray()
    }
}
