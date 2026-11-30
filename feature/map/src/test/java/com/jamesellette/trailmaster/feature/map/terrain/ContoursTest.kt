/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map.terrain

import com.jamesellette.trailmaster.core.model.UnitSystem
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContoursTest {
    private val size = 16
    private val n = size + 1

    /** A cone: [peak] metres at the centre, falling [drop] metres per sample. */
    private fun cone(peak: Double, drop: Double) = FloatArray(n * n) { k ->
        val i = k % n
        val j = k / n
        (peak - drop * hypot(i - size / 2.0, j - size / 2.0)).toFloat()
    }

    @Test
    fun intervalsFollowZoomAndUnits() {
        assertNull(ContourIntervals.forZoom(10, UnitSystem.IMPERIAL))
        assertEquals(ContourInterval(40, 200), ContourIntervals.forZoom(14, UnitSystem.IMPERIAL))
        assertEquals(ContourInterval(20, 100), ContourIntervals.forZoom(15, UnitSystem.METRIC))
        assertEquals(ContourInterval(200, 1000), ContourIntervals.forZoom(11, UnitSystem.IMPERIAL))
    }

    @Test
    fun coneRingsCloseInsideTheTileAndBreakAtItsEdges() {
        // 1000 m peak dropping 10 m a sample; the corners (11.3 samples out) are at about 887 m.
        val lines = ContourGenerator.lines(cone(1000.0, 10.0), size, ContourInterval(20, 100), metersPerUnit = 1.0)
        assertEquals(setOf(900, 920, 940, 960, 980), lines.map { it.level }.toSet())
        // 940-980 fit inside the tile (radius 6, 4, 2): one closed ring each.
        listOf(940, 960, 980).forEach { level ->
            val ring = lines.filter { it.level == level }
            assertEquals(1, ring.size)
            assertEquals("ring at $level should close", ring.single().points.first(), ring.single().points.last())
        }
        // 900 (radius 10) only shows in the four corners, as open arcs ending on the tile edge.
        val arcs = lines.filter { it.level == 900 }
        assertEquals(4, arcs.size)
        arcs.forEach { arc ->
            val ends = listOf(arc.points.first(), arc.points.last())
            assertTrue(ends.all { (x, y) -> x == 0 || y == 0 || x == ContourGenerator.EXTENT || y == ContourGenerator.EXTENT })
        }
        lines.flatMap { it.points }.forEach { (x, y) -> assertTrue(x in 0..ContourGenerator.EXTENT && y in 0..ContourGenerator.EXTENT) }
        assertTrue(lines.filter { it.level == 900 }.all { it.index } && lines.filter { it.level == 920 }.none { it.index })
    }

    @Test
    fun feetLevelsComeFromMetres() {
        // 300 m (984 ft) peak: 40 ft lines from 800 ft up, index every 200 ft.
        val lines = ContourGenerator.lines(cone(300.0, 8.0), size, ContourInterval(40, 200), metersPerUnit = 0.3048)
        val levels = lines.map { it.level }.toSet()
        assertTrue(levels.toString(), 960 in levels && 800 in levels)
        assertTrue(lines.filter { it.level == 800 }.all { it.index })
        assertTrue(lines.filter { it.level == 960 }.none { it.index })
    }

    @Test
    fun flatGroundHasNoLines() {
        val flat = FloatArray(n * n) { 1500f }
        assertTrue(ContourGenerator.lines(flat, size, ContourInterval(20, 100), 1.0).isEmpty())
    }

    @Test
    fun simplifyDropsCollinearPoints() {
        val straight = (0..10).map { it * 100 to it * 100 }
        assertEquals(listOf(0 to 0, 1000 to 1000), ContourGenerator.simplify(straight))
    }

    @Test
    fun encodesAReadableVectorTile() {
        val lines = listOf(
            ContourLine(200, index = true, points = listOf(0 to 0, 100 to 50, 200 to 0)),
            ContourLine(240, index = false, points = listOf(10 to 10, 20 to 20)),
        )
        val tile = Proto(MvtEncoder.encode("contour", lines))
        val layer = Proto(tile.fields(3).single())
        assertEquals("contour", String(layer.fields(1).single()))
        assertEquals(listOf("ele", "idx"), layer.fields(3).map { String(it) })
        val features = layer.fields(2).map { Proto(it) }
        assertEquals(2, features.size)
        // First feature: MoveTo(1) to 0,0 then LineTo(2) twice: 100,50 and 200,0 as zigzag deltas.
        assertEquals(listOf(9L, 0L, 0L, 18L, 200L, 100L, 200L, 99L), Proto.varints(features[0].fields(4).single()))
        assertEquals(listOf(4096L), layer.varintFields(5))
    }

    /** Just enough protobuf reading to check the encoder. */
    private class Proto(private val bytes: ByteArray) {
        private data class Field(val number: Int, val wire: Int, val bytes: ByteArray?, val value: Long)

        private val parsed: List<Field> = buildList {
            var pos = 0
            fun varint(): Long {
                var result = 0L
                var shift = 0
                while (true) {
                    val b = bytes[pos++].toInt() and 0xFF
                    result = result or ((b and 0x7F).toLong() shl shift)
                    if (b and 0x80 == 0) return result
                    shift += 7
                }
            }
            while (pos < bytes.size) {
                val key = varint().toInt()
                val wire = key and 7
                when (wire) {
                    0 -> add(Field(key ushr 3, 0, null, varint()))
                    2 -> {
                        val length = varint().toInt()
                        add(Field(key ushr 3, 2, bytes.copyOfRange(pos, pos + length), 0))
                        pos += length
                    }
                    else -> error("unexpected wire type $wire")
                }
            }
        }

        fun fields(number: Int) = parsed.filter { it.number == number && it.wire == 2 }.map { it.bytes!! }
        fun varintFields(number: Int) = parsed.filter { it.number == number && it.wire == 0 }.map { it.value }

        companion object {
            fun varints(packed: ByteArray): List<Long> {
                val out = mutableListOf<Long>()
                var pos = 0
                while (pos < packed.size) {
                    var result = 0L
                    var shift = 0
                    while (true) {
                        val b = packed[pos++].toInt() and 0xFF
                        result = result or ((b and 0x7F).toLong() shl shift)
                        if (b and 0x80 == 0) break
                        shift += 7
                    }
                    out += result
                }
                return out
            }
        }
    }
}
