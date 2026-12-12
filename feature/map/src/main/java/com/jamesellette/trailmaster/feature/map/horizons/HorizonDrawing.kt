/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map.horizons

import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.graphics.withClip
import com.jamesellette.trailmaster.core.model.CameraPose
import com.jamesellette.trailmaster.core.model.Compass
import com.jamesellette.trailmaster.core.model.HorizonPeak
import com.jamesellette.trailmaster.core.model.Horizons
import com.jamesellette.trailmaster.core.model.Sight
import com.jamesellette.trailmaster.core.model.UnitFormatter
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/** Everything drawn over the camera picture or the photo. */
internal class HorizonScene(
    /** The pose with the hiker's corrections applied. */
    val pose: CameraPose,
    /** Focal length in the canvas's pixels, the correction's zoom applied. */
    val focal: Double,
    val peaks: List<HorizonPeak>,
    val skyline: DoubleArray?,
    val showDistance: Boolean,
    val units: UnitFormatter,
    /** Canvas pixels per dp. */
    val unit: Float,
    /** Room left at the top (the app bar) and the bottom (buttons) in canvas pixels. */
    val topInset: Float,
    val bottomInset: Float,
    /** The map data's credit, written on saved photos. */
    val credit: String? = null,
    val uncheckedMark: String = "?",
)

/**
 * Draws Horizons on an Android canvas (Session 24B): the skyline worked out from elevation, peak names on
 * rows near the top with lines down to the peaks, and a compass strip along the bottom. Returns where the
 * labels are, so a tap on one can switch them all between height and distance.
 */
internal object HorizonDrawing {
    const val ROWS = 5

    /** Names for peaks that couldn't be checked, at most, in view at once. */
    const val MAX_UNCHECKED = 6

    fun draw(canvas: Canvas, width: Int, height: Int, s: HorizonScene): List<RectF> {
        val u = s.unit
        val cx = width / 2.0
        val cy = height / 2.0
        var boxes: List<RectF> = emptyList()
        canvas.withClip(0f, 0f, width.toFloat(), height.toFloat()) { boxes = drawClipped(canvas, width, height, s, u, cx, cy) }
        return boxes
    }

    private fun drawClipped(canvas: Canvas, width: Int, height: Int, s: HorizonScene, u: Float, cx: Double, cy: Double): List<RectF> {
        drawSkyline(canvas, width, s, cx, cy)

        val name = textPaint(15 * u, bold = true)
        val value = textPaint(12 * u, bold = false)
        val back = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xA6000000.toInt() }
        val leader = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xE6FFFFFF.toInt()
            strokeWidth = 1.5f * u
            style = Paint.Style.STROKE
            setShadowLayer(2 * u, 0f, 0f, 0xCC000000.toInt())
        }
        val dashed = Paint(leader).apply { pathEffect = DashPathEffect(floatArrayOf(4 * u, 4 * u), 0f) }
        val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF000000.toInt(); style = Paint.Style.STROKE; strokeWidth = 1.5f * u }

        val stripHeight = 40 * u
        val floor = height - s.bottomInset - stripHeight
        val placed = ArrayList<Label>()
        var unchecked = 0
        for (peak in s.peaks) {
            val (x, y) = Horizons.project(peak.bearingDegrees, peak.angleDegrees, s.pose, s.focal, cx, cy) ?: continue
            if (x < 0 || x > width || y < s.topInset || y > floor) continue
            // Peaks that couldn't be checked may well be hidden: only the few most likely to show get names.
            if (peak.sight == Sight.UNCHECKED && ++unchecked > MAX_UNCHECKED) continue
            val title = peak.name + if (peak.sight == Sight.UNCHECKED) " ${s.uncheckedMark}" else ""
            val detail = if (s.showDistance) s.units.distance(peak.distanceMeters).toString() else s.units.elevation(peak.elevationMeters).toString()
            val w = maxOf(name.measureText(title), value.measureText(detail)) + 16 * u
            // A name near the edge is pushed in; overlaps are judged where it will actually be.
            val left = (x.toFloat() - w / 2).coerceIn(2 * u, width - w - 2 * u)
            placed += Label(peak, x.toFloat(), y.toFloat(), title, detail, w, left)
        }
        val rowHeight = 44 * u
        val top = s.topInset + 8 * u
        // A name goes on a row above its peak and above the compass strip; short screens (landscape) get fewer rows.
        val boxHeight = 38 * u
        val rows = Horizons.rows(placed, { (it.left + it.width / 2).toDouble() }, { it.width / 2.0 }, ROWS, 4.0 * u) { label, row ->
            val bottom = top + row * rowHeight + boxHeight
            bottom <= label.y - 6 * u && bottom <= floor
        }
        val boxes = ArrayList<RectF>()
        val laid = rows.map { (label, row) ->
            val boxTop = top + row * rowHeight
            label to RectF(label.left, boxTop, label.left + label.width, boxTop + boxHeight)
        }
        // Lines and dots first, then the names over them, so a line from a top row passes behind lower names.
        for ((label, box) in laid) {
            if (label.y > box.bottom) {
                canvas.drawLine(label.x, box.bottom, label.x, label.y, if (label.peak.sight == Sight.VISIBLE) leader else dashed)
            }
            canvas.drawCircle(label.x, label.y, 4 * u, dot)
            canvas.drawCircle(label.x, label.y, 4 * u, ring)
        }
        for ((label, box) in laid) {
            canvas.drawRoundRect(box, 8 * u, 8 * u, back)
            canvas.drawText(label.title, box.left + 8 * u, box.top + 17 * u, name)
            canvas.drawText(label.detail, box.left + 8 * u, box.top + 32 * u, value)
            boxes += box
        }

        drawStrip(canvas, width, height, s, cx, stripHeight)
        s.credit?.let {
            val small = textPaint(10 * u, bold = false).apply { textAlign = Paint.Align.RIGHT }
            canvas.drawText(it, width - 6 * u, floor - 6 * u, small)
        }
        return boxes
    }

    private class Label(val peak: HorizonPeak, val x: Float, val y: Float, val title: String, val detail: String, val width: Float, val left: Float)

    private fun drawSkyline(canvas: Canvas, width: Int, s: HorizonScene, cx: Double, cy: Double) {
        val sky = s.skyline ?: return
        val half = Horizons.fieldOfView(s.focal, width.toDouble()) / 2 + 10
        val path = Path()
        var open = false
        var b = floor((s.pose.headingDegrees - half) / Horizons.SKYLINE_STEP_DEGREES) * Horizons.SKYLINE_STEP_DEGREES
        val end = s.pose.headingDegrees + half
        while (b <= end) {
            val a = Horizons.skylineAt(sky, b)
            val p = if (a.isNaN()) null else Horizons.project(Compass.normalise(b), a, s.pose, s.focal, cx, cy)
            if (p == null) {
                open = false
            } else if (!open) {
                path.moveTo(p.first.toFloat(), p.second.toFloat())
                open = true
            } else {
                path.lineTo(p.first.toFloat(), p.second.toFloat())
            }
            b += Horizons.SKYLINE_STEP_DEGREES / 2
        }
        val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x66000000
            style = Paint.Style.STROKE
            strokeWidth = 4 * s.unit
            strokeJoin = Paint.Join.ROUND
        }
        val line = Paint(shadow).apply { color = 0xD9FFFFFF.toInt(); strokeWidth = 2 * s.unit }
        canvas.drawPath(path, shadow)
        canvas.drawPath(path, line)
    }

    /** N, NE, E... and degrees along the bottom, with a mark where the camera points. */
    private fun drawStrip(canvas: Canvas, width: Int, height: Int, s: HorizonScene, cx: Double, stripHeight: Float) {
        val u = s.unit
        val bottom = height - s.bottomInset
        val top = bottom - stripHeight
        canvas.drawRect(0f, top, width.toFloat(), bottom, Paint().apply { color = 0x80000000.toInt() })
        val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); strokeWidth = 1.5f * u }
        val point = textPaint(14 * u, bold = true).apply { textAlign = Paint.Align.CENTER }
        val degrees = textPaint(11 * u, bold = false).apply { textAlign = Paint.Align.CENTER }
        val heading = s.pose.headingDegrees
        val half = Horizons.fieldOfView(s.focal, width.toDouble()) / 2 + 5
        var d = ceil((heading - half) / 5) * 5
        while (d <= heading + half) {
            val turn = Horizons.turn(heading, d)
            // Where that bearing crosses the middle of the picture, so a tilted phone's strip matches the names.
            val across = if (abs(turn) < 85) Horizons.project(Compass.normalise(d), s.pose.pitchDegrees, s.pose, s.focal, cx, height / 2.0) else null
            if (across != null) {
                val x = across.first.toFloat()
                val n = Compass.normalise(d).let { Math.round(it).toInt() % 360 }
                val major = n % 45 == 0
                canvas.drawLine(x, top, x, top + (if (major) 10 else if (n % 15 == 0) 7 else 4) * u, tick)
                when {
                    major -> canvas.drawText(Compass.point(n.toDouble()), x, bottom - 9 * u, point)
                    n % 15 == 0 -> canvas.drawText("$n°", x, bottom - 10 * u, degrees)
                }
            }
            d += 5
        }
        val mark = Path().apply {
            moveTo(cx.toFloat(), top + 9 * u)
            lineTo(cx.toFloat() - 7 * u, top - 3 * u)
            lineTo(cx.toFloat() + 7 * u, top - 3 * u)
            close()
        }
        canvas.drawPath(mark, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFB300.toInt() })
    }

    private fun textPaint(size: Float, bold: Boolean) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textSize = size
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        setShadowLayer(size / 6, 0f, 0f, 0xCC000000.toInt())
    }
}
