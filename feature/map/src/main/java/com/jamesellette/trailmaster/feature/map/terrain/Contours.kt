/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map.terrain

import com.jamesellette.trailmaster.core.model.UnitSystem
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Contour spacing for a zoom: every [interval], with every [index]-th line bold and labelled. Values in the display unit. */
internal data class ContourInterval(val interval: Int, val index: Int)

internal object ContourIntervals {
    /** Zooms where contours are drawn; below 11 they'd be a smear. */
    const val MIN_ZOOM = 11

    fun forZoom(z: Int, units: UnitSystem): ContourInterval? = when {
        z < MIN_ZOOM -> null
        units == UnitSystem.IMPERIAL -> when (z) {
            11 -> ContourInterval(200, 1000)
            12 -> ContourInterval(100, 500)
            else -> ContourInterval(40, 200)
        }
        else -> when (z) {
            11 -> ContourInterval(100, 500)
            12 -> ContourInterval(50, 250)
            else -> ContourInterval(20, 100)
        }
    }

    fun metersPerUnit(units: UnitSystem) = if (units == UnitSystem.IMPERIAL) 0.3048 else 1.0
}

/** A contour line in tile coordinates (0..[ContourGenerator.EXTENT]). */
internal data class ContourLine(val level: Int, val index: Boolean, val points: List<Pair<Int, Int>>)

/**
 * Marching squares over an elevation grid. The grid is (size + 1)² samples so a tile's lines
 * meet its neighbours' exactly: sample (i, j) sits on the corner between pixels, which is what
 * the extra row and column from the east and south tiles provide.
 */
internal object ContourGenerator {
    const val EXTENT = 4096

    /**
     * Lines for every multiple of [interval.interval] (in display units; [metersPerUnit] converts
     * elevations in metres). [grid] is row-major, (size + 1) × (size + 1).
     */
    fun lines(grid: FloatArray, size: Int, interval: ContourInterval, metersPerUnit: Double): List<ContourLine> {
        val n = size + 1
        require(grid.size == n * n) { "expected ${n * n} samples" }
        val values = DoubleArray(grid.size) { grid[it] / metersPerUnit }
        val min = values.min()
        val max = values.max()
        val first = ceil(min / interval.interval).toInt() * interval.interval
        val scale = EXTENT.toDouble() / size
        val result = mutableListOf<ContourLine>()
        var level = first
        while (level <= max) {
            val segments = segments(values, n, level.toDouble())
            join(segments).forEach { polyline ->
                val points = simplify(polyline.map { (x, y) -> (x * scale).roundToInt() to (y * scale).roundToInt() })
                if (points.size >= 2) result += ContourLine(level, level % interval.index == 0, points)
            }
            level += interval.interval
        }
        return result
    }

    /** Segments where the level crosses each grid cell, in grid coordinates. */
    private fun segments(v: DoubleArray, n: Int, level: Double): List<Pair<Pair<Double, Double>, Pair<Double, Double>>> {
        val out = ArrayList<Pair<Pair<Double, Double>, Pair<Double, Double>>>()
        // Nudge exact hits so no corner sits precisely on the level (avoids degenerate cases).
        fun at(i: Int, j: Int) = v[j * n + i].let { if (it == level) it + 1e-6 else it }
        for (j in 0 until n - 1) for (i in 0 until n - 1) {
            val tl = at(i, j); val tr = at(i + 1, j); val br = at(i + 1, j + 1); val bl = at(i, j + 1)
            val code = (if (tl > level) 8 else 0) or (if (tr > level) 4 else 0) or (if (br > level) 2 else 0) or (if (bl > level) 1 else 0)
            if (code == 0 || code == 15) continue
            fun lerp(a: Double, b: Double) = (level - a) / (b - a)
            val top = (i + lerp(tl, tr)) to j.toDouble()
            val right = (i + 1.0) to (j + lerp(tr, br))
            val bottom = (i + lerp(bl, br)) to (j + 1.0)
            val left = i.toDouble() to (j + lerp(tl, bl))
            when (code) {
                1, 14 -> out += left to bottom
                2, 13 -> out += bottom to right
                3, 12 -> out += left to right
                4, 11 -> out += top to right
                6, 9 -> out += top to bottom
                7, 8 -> out += left to top
                5 -> { out += left to top; out += bottom to right }
                10 -> { out += top to right; out += left to bottom }
            }
        }
        return out
    }

    /** Chains segments that share endpoints into polylines. */
    private fun join(segments: List<Pair<Pair<Double, Double>, Pair<Double, Double>>>): List<List<Pair<Double, Double>>> {
        fun key(p: Pair<Double, Double>) = (p.first * 1024).roundToInt().toLong() shl 32 or ((p.second * 1024).roundToInt().toLong() and 0xFFFFFFFFL)
        val byEnd = HashMap<Long, MutableList<Int>>()
        segments.forEachIndexed { idx, (a, b) ->
            byEnd.getOrPut(key(a)) { mutableListOf() } += idx
            byEnd.getOrPut(key(b)) { mutableListOf() } += idx
        }
        val used = BooleanArray(segments.size)
        val lines = mutableListOf<List<Pair<Double, Double>>>()
        for (start in segments.indices) {
            if (used[start]) continue
            used[start] = true
            val line = ArrayDeque(listOf(segments[start].first, segments[start].second))
            fun extend(atEnd: Boolean) {
                while (true) {
                    val tip = if (atEnd) line.last() else line.first()
                    val next = byEnd[key(tip)]?.firstOrNull { !used[it] } ?: return
                    used[next] = true
                    val (a, b) = segments[next]
                    val other = if (key(a) == key(tip)) b else a
                    if (atEnd) line.addLast(other) else line.addFirst(other)
                }
            }
            extend(atEnd = true)
            extend(atEnd = false)
            lines += line.toList()
        }
        return lines
    }

    /** Drops points that add nothing visible (Douglas–Peucker, tolerance in tile units). */
    internal fun simplify(points: List<Pair<Int, Int>>, tolerance: Double = 6.0): List<Pair<Int, Int>> {
        val deduped = points.filterIndexed { i, p -> i == 0 || p != points[i - 1] }
        if (deduped.size < 3) return deduped
        val keep = BooleanArray(deduped.size).also { it[0] = true; it[it.lastIndex] = true }
        fun recurse(first: Int, last: Int) {
            if (last <= first + 1) return
            val (x1, y1) = deduped[first]
            val (x2, y2) = deduped[last]
            val dx = (x2 - x1).toDouble()
            val dy = (y2 - y1).toDouble()
            val length = kotlin.math.sqrt(dx * dx + dy * dy)
            var worst = -1.0
            var worstIndex = -1
            for (k in first + 1 until last) {
                val (x, y) = deduped[k]
                val d = if (length == 0.0) kotlin.math.hypot((x - x1).toDouble(), (y - y1).toDouble())
                else abs(dy * x - dx * y + x2 * y1 - y2 * x1) / length
                if (d > worst) { worst = d; worstIndex = k }
            }
            if (worst > tolerance) {
                keep[worstIndex] = true
                recurse(first, worstIndex)
                recurse(worstIndex, last)
            }
        }
        recurse(0, deduped.lastIndex)
        return deduped.filterIndexed { i, _ -> keep[i] }
    }
}

/** Writes a Mapbox Vector Tile (v2) with one line layer. Just enough protobuf for that. */
internal object MvtEncoder {
    fun encode(layerName: String, lines: List<ContourLine>): ByteArray {
        val layer = Proto()
        layer.uint(15, 2) // version
        layer.string(1, layerName)
        // Attribute values: ele (each distinct level) and idx (true/false).
        val keys = listOf("ele", "idx")
        val levels = lines.map { it.level }.distinct()
        lines.forEach { line ->
            val feature = Proto()
            val tags = listOf(0, levels.indexOf(line.level), 1, levels.size + if (line.index) 1 else 0)
            feature.packed(2, tags.map { it.toLong() })
            feature.uint(3, 2) // LINESTRING
            feature.packed(4, geometry(line.points))
            layer.message(2, feature)
        }
        keys.forEach { layer.string(3, it) }
        levels.forEach { level -> layer.message(4, Proto().also { it.sint(6, level.toLong()) }) }
        layer.message(4, Proto().also { it.uint(7, 0) }) // false
        layer.message(4, Proto().also { it.uint(7, 1) }) // true
        layer.uint(5, ContourGenerator.EXTENT.toLong())
        return Proto().also { it.message(3, layer) }.bytes()
    }

    private fun geometry(points: List<Pair<Int, Int>>): List<Long> {
        val out = ArrayList<Long>(points.size * 2 + 2)
        var x = 0
        var y = 0
        points.forEachIndexed { i, (px, py) ->
            if (i == 0) out += command(1, 1) else if (i == 1) out += command(2, points.size - 1)
            out += zigzag(px - x)
            out += zigzag(py - y)
            x = px
            y = py
        }
        return out
    }

    private fun command(id: Int, count: Int) = ((count shl 3) or id).toLong()
    private fun zigzag(v: Int) = ((v shl 1) xor (v shr 31)).toLong() and 0xFFFFFFFFL

    private class Proto {
        private val out = ByteArrayOutputStream()
        fun bytes(): ByteArray = out.toByteArray()
        private fun varint(value: Long) {
            var v = value
            while (v and 0x7FL.inv() != 0L) {
                out.write(((v and 0x7F) or 0x80).toInt())
                v = v ushr 7
            }
            out.write(v.toInt())
        }
        private fun tag(field: Int, wire: Int) = varint(((field shl 3) or wire).toLong())
        fun uint(field: Int, value: Long) { tag(field, 0); varint(value) }
        fun sint(field: Int, value: Long) { tag(field, 0); varint((value shl 1) xor (value shr 63)) }
        fun string(field: Int, value: String) = bytes(field, value.toByteArray(Charsets.UTF_8))
        fun message(field: Int, message: Proto) = bytes(field, message.bytes())
        fun packed(field: Int, values: List<Long>) {
            val inner = Proto()
            values.forEach { inner.varint(it) }
            bytes(field, inner.bytes())
        }
        private fun bytes(field: Int, data: ByteArray) {
            tag(field, 2)
            varint(data.size.toLong())
            out.write(data)
        }
    }
}

