/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.jamesellette.trailmaster.core.model.PoiCategory
import com.jamesellette.trailmaster.core.model.PoiGroup

/**
 * POI symbols, drawn in code: a white glyph on a circle in the group's colour, with a white ring so it
 * stands out on every base map. The same bitmaps go on the map (as style images) and in the UI.
 */
object PoiIcons {
    /** The map style's image name for a category. */
    fun imageName(category: PoiCategory) = "poi-${category.name.lowercase()}"

    fun color(group: PoiGroup): Int = when (group) {
        PoiGroup.WATER -> 0xFF1E88E5.toInt()
        PoiGroup.CAMPING -> 0xFF2E7D32.toInt()
        PoiGroup.SHELTERS -> 0xFF6D4C41.toInt()
        PoiGroup.CROSSINGS -> 0xFF00838F.toInt()
        PoiGroup.TRAILHEADS -> 0xFF455A64.toInt()
        PoiGroup.VIEWS -> 0xFF6A1B9A.toInt()
        PoiGroup.SERVICES -> 0xFFE65100.toInt()
        PoiGroup.TOWNS -> 0xFFAD1457.toInt()
        PoiGroup.AROUND_TOWN -> 0xFF5D4037.toInt()
        PoiGroup.WINTER -> 0xFF1565C0.toInt()
        PoiGroup.RECREATION -> 0xFF00695C.toInt()
        PoiGroup.EMERGENCY -> 0xFFC62828.toInt()
    }

    fun group(category: PoiCategory): PoiGroup = PoiGroup.entries.first { category in it.categories }

    /** A [sizePx]-square symbol for [category]. */
    fun bitmap(category: PoiCategory, sizePx: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val s = sizePx / 24f
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = color(group(category)) }
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); style = Paint.Style.STROKE; strokeWidth = 1.6f * s }
        canvas.drawCircle(12 * s, 12 * s, 11 * s, fill)
        canvas.drawCircle(12 * s, 12 * s, 11 * s - ring.strokeWidth / 2, ring)
        canvas.save()
        canvas.scale(s, s)
        glyph(canvas, category)
        canvas.restore()
        return bitmap
    }

    /** The white glyph, in a 24 × 24 box centred on (12, 12), kept inside the circle. */
    private fun glyph(c: Canvas, category: PoiCategory) {
        val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
        val line = Paint(white).apply { style = Paint.Style.STROKE; strokeWidth = 1.6f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        when (category) {
            PoiCategory.DRINKING_WATER -> c.drawPath(drop(12f, 5.5f, 13f), white)
            PoiCategory.SPRING -> {
                c.drawPath(drop(12f, 5f, 10f), white)
                c.drawPath(wave(7f, 16.5f, 10f), line)
            }
            PoiCategory.RIDB_ENTRANCE -> letters(c, "Pmt", 7f)
            PoiCategory.RIDB_SITE -> letters(c, "S", 11f)
            PoiCategory.RIDB_CAMPGROUND, PoiCategory.BACKCOUNTRY_CAMPSITE, PoiCategory.NPS_CAMPGROUND -> {
                c.drawPath(Path().apply { moveTo(12f, 6f); lineTo(18.5f, 17f); lineTo(5.5f, 17f); close() }, white)
                c.drawPath(Path().apply { moveTo(12f, 11f); lineTo(14.5f, 17f); lineTo(9.5f, 17f); close() },
                    Paint(Paint.ANTI_ALIAS_FLAG).apply { color = color(PoiGroup.CAMPING) })
            }
            PoiCategory.SHELTER -> {
                c.drawPath(Path().apply { moveTo(12f, 5.5f); lineTo(18.5f, 11f); lineTo(5.5f, 11f); close() }, white)
                c.drawRect(7.5f, 11f, 16.5f, 17.5f, white)
            }
            PoiCategory.FIRE_LOOKOUT -> {
                c.drawRect(8.5f, 5.5f, 15.5f, 10f, white)
                c.drawLine(9.5f, 10f, 7.5f, 18f, line)
                c.drawLine(14.5f, 10f, 16.5f, 18f, line)
                c.drawLine(8.5f, 14f, 15.5f, 14f, line)
            }
            PoiCategory.RANGER_STATION -> c.drawPath(Path().apply {
                moveTo(12f, 5.5f); lineTo(17.5f, 7.5f); lineTo(17f, 12.5f); quadTo(16f, 16.5f, 12f, 18.5f); quadTo(8f, 16.5f, 7f, 12.5f); lineTo(6.5f, 7.5f); close()
            }, white)
            PoiCategory.TRAILHEAD_PARKING -> letters(c, "P", 12f)
            PoiCategory.VIEWPOINT -> {
                c.drawPath(Path().apply { moveTo(5.5f, 12f); quadTo(12f, 5f, 18.5f, 12f); quadTo(12f, 19f, 5.5f, 12f); close() }, line)
                c.drawCircle(12f, 12f, 2.4f, white)
            }
            PoiCategory.PEAK -> c.drawPath(Path().apply { moveTo(12f, 6f); lineTo(18.5f, 17f); lineTo(5.5f, 17f); close() }, white)
            PoiCategory.RESUPPLY_TOWN -> {
                c.drawRoundRect(RectF(7f, 9.5f, 17f, 17.5f), 1.2f, 1.2f, white)
                c.drawArc(RectF(9.3f, 6f, 14.7f, 12f), 180f, 180f, false, line)
            }
            PoiCategory.LODGING -> {
                c.drawRect(6f, 12f, 18f, 15f, white)
                c.drawRect(6f, 8f, 7.6f, 17f, white)
                c.drawRect(16.4f, 14f, 18f, 17f, white)
                c.drawCircle(10f, 10.4f, 1.5f, white)
            }
            PoiCategory.TOILET -> letters(c, "WC", 8.5f)
            PoiCategory.STREAM_CROSSING -> {
                c.drawPath(wave(6f, 9f, 12f), line)
                c.drawPath(wave(6f, 12.5f, 12f), line)
                c.drawPath(wave(6f, 16f, 12f), line)
            }
            // Town services and everyday places (Sessions 17C and 17D): letters for now, like WC.
            PoiCategory.POST_OFFICE -> letters(c, "PO", 8.5f)
            PoiCategory.GROCERY -> letters(c, "G", 11f)
            PoiCategory.CONVENIENCE_STORE -> letters(c, "S", 11f)
            PoiCategory.RESTAURANT -> letters(c, "R", 11f)
            PoiCategory.BUS_STOP -> letters(c, "B", 11f)
            PoiCategory.PARK -> letters(c, "P", 11f)
            // Shops (Session D04): an outfitter's tent, and "F" for fuel.
            PoiCategory.OUTFITTER -> {
                c.drawPath(Path().apply { moveTo(12f, 6f); lineTo(18.5f, 17.5f); lineTo(5.5f, 17.5f); close() }, white)
                c.drawPath(
                    Path().apply { moveTo(12f, 11.5f); lineTo(14.6f, 17.5f); lineTo(9.4f, 17.5f); close() },
                    Paint(Paint.ANTI_ALIAS_FLAG).apply { color = color(PoiGroup.AROUND_TOWN) },
                )
            }
            PoiCategory.GAS_STATION -> letters(c, "F", 11f)
            // Session SP2: a park visitor center, the information "i".
            PoiCategory.NPS_VISITOR_CENTER -> letters(c, "i", 13f)
            // Winter places (Session 21C): a hut with a stove pipe, a domed yurt, and parking with a snowflake bar.
            PoiCategory.WARMING_HUT -> {
                c.drawPath(Path().apply { moveTo(12f, 5.5f); lineTo(18.5f, 11f); lineTo(5.5f, 11f); close() }, white)
                c.drawRect(7.5f, 11f, 16.5f, 17.5f, white)
                c.drawRect(14.6f, 5.2f, 16.2f, 9f, white)
            }
            PoiCategory.YURT -> {
                c.drawPath(Path().apply { moveTo(5.5f, 17.5f); lineTo(5.5f, 12.5f); quadTo(12f, 4.5f, 18.5f, 12.5f); lineTo(18.5f, 17.5f); close() }, white)
                c.drawRect(10.6f, 13.5f, 13.4f, 17.5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = color(PoiGroup.WINTER) })
            }
            PoiCategory.SNO_PARK -> {
                letters(c, "P", 11f)
                c.drawLine(7f, 18.2f, 17f, 18.2f, line)
            }
            // Help in an emergency (Session 23B), on red: a cross, "UC" and "SAR".
            PoiCategory.HOSPITAL -> {
                c.drawRect(10.2f, 6f, 13.8f, 18f, white)
                c.drawRect(6f, 10.2f, 18f, 13.8f, white)
            }
            PoiCategory.URGENT_CARE -> letters(c, "UC", 8.5f)
            PoiCategory.RESCUE_BASE -> letters(c, "SAR", 6.5f)
            PoiCategory.WATERFALL -> {
                // A ledge with water falling from it into a pool.
                c.drawPath(Path().apply { moveTo(5.5f, 7f); lineTo(11f, 7f); lineTo(11f, 9f) }, line)
                listOf(11.5f, 13.5f, 15.5f).forEach { x -> c.drawLine(x, 8.5f, x, 15f, line) }
                c.drawPath(wave(6.5f, 17.5f, 11f), line)
            }
            PoiCategory.MOUNTAIN_PASS -> {
                // Two summits with the low point between them marked.
                c.drawPath(Path().apply { moveTo(4.5f, 17f); lineTo(8.5f, 8f); lineTo(12f, 13f); lineTo(15.5f, 8f); lineTo(19.5f, 17f) }, line)
                c.drawCircle(12f, 13f, 1.8f, white)
            }
        }
    }

    private fun drop(cx: Float, top: Float, height: Float) = Path().apply {
        val r = height * 0.36f
        val cy = top + height - r
        moveTo(cx, top)
        cubicTo(cx + r * 0.4f, top + height * 0.3f, cx + r, cy - r * 0.6f, cx + r, cy)
        arcTo(RectF(cx - r, cy - r, cx + r, cy + r), 0f, 180f)
        cubicTo(cx - r, cy - r * 0.6f, cx - r * 0.4f, top + height * 0.3f, cx, top)
        close()
    }

    private fun wave(x: Float, y: Float, width: Float) = Path().apply {
        moveTo(x, y)
        val q = width / 4
        quadTo(x + q * 0.5f, y - 1.4f, x + q, y)
        quadTo(x + q * 1.5f, y + 1.4f, x + q * 2, y)
        quadTo(x + q * 2.5f, y - 1.4f, x + q * 3, y)
        quadTo(x + q * 3.5f, y + 1.4f, x + width, y)
    }

    private fun letters(c: Canvas, text: String, size: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt(); textSize = size * 1.35f; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER
        }
        val y = 12f - (p.descent() + p.ascent()) / 2
        c.drawText(text, 12f, y, p)
    }
}

/** A POI symbol in the UI (chips, the detail sheet). */
@Composable
fun PoiIcon(category: PoiCategory, size: Dp = 24.dp, modifier: Modifier = Modifier) {
    val px = with(LocalDensity.current) { size.roundToPx() }
    val image = remember(category, px) { PoiIcons.bitmap(category, px).asImageBitmap() }
    Image(image, contentDescription = null, modifier = modifier)
}
