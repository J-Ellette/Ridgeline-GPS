/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.vectormap

import java.io.IOException

/**
 * The polygons of one layer of a Mapbox Vector Tile (Session M2), enough to ask which features cover a point.
 * Coordinates are in tile units (0..[extent], y down); a feature's rings, outer and holes alike, are kept
 * together and tested even-odd, which is right for valid polygons.
 */
internal class MvtPolygons(val extent: Int, val features: List<Feature>) {
    class Feature(val properties: Map<String, Any>, val rings: List<IntArray>) {
        private val minX = rings.minOf { r -> (r.indices step 2).minOfOrNull { r[it] } ?: Int.MAX_VALUE }
        private val maxX = rings.maxOf { r -> (r.indices step 2).maxOfOrNull { r[it] } ?: Int.MIN_VALUE }
        private val minY = rings.minOf { r -> (1 until r.size step 2).minOfOrNull { r[it] } ?: Int.MAX_VALUE }
        private val maxY = rings.maxOf { r -> (1 until r.size step 2).maxOfOrNull { r[it] } ?: Int.MIN_VALUE }

        fun contains(x: Double, y: Double): Boolean {
            if (x < minX || x > maxX || y < minY || y > maxY) return false
            var inside = false
            for (r in rings) {
                val n = r.size / 2
                var j = n - 1
                for (i in 0 until n) {
                    val xi = r[2 * i].toDouble()
                    val yi = r[2 * i + 1].toDouble()
                    val xj = r[2 * j].toDouble()
                    val yj = r[2 * j + 1].toDouble()
                    if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside
                    j = i
                }
            }
            return inside
        }
    }

    /** The features covering the point at tile units ([x], [y]). */
    fun at(x: Double, y: Double): List<Feature> = features.filter { it.contains(x, y) }

    companion object {
        private const val POLYGON = 3

        /** The polygons of layer [name] in [tile] (uncompressed MVT bytes); empty if the tile hasn't that layer. */
        fun decode(tile: ByteArray, name: String): MvtPolygons {
            val r = Proto(tile, 0, tile.size)
            while (r.more()) {
                val (field, wire) = r.key()
                if (field == 3 && wire == 2) {
                    val layer = r.message()
                    layerIf(layer, name)?.let { return it }
                } else {
                    r.skip(wire)
                }
            }
            return MvtPolygons(4096, emptyList())
        }

        private fun layerIf(r: Proto, wanted: String): MvtPolygons? {
            var name: String? = null
            var extent = 4096
            val keys = mutableListOf<String>()
            val values = mutableListOf<Any>()
            val raw = mutableListOf<Proto>()
            while (r.more()) {
                val (field, wire) = r.key()
                when {
                    field == 1 && wire == 2 -> name = r.string()
                    field == 2 && wire == 2 -> raw += r.message()
                    field == 3 && wire == 2 -> keys += r.string()
                    field == 4 && wire == 2 -> values += value(r.message())
                    field == 5 && wire == 0 -> extent = r.varint().toInt()
                    else -> r.skip(wire)
                }
            }
            if (name != wanted) return null
            return MvtPolygons(extent, raw.mapNotNull { feature(it, keys, values) })
        }

        private fun value(r: Proto): Any {
            var v: Any = ""
            while (r.more()) {
                val (field, wire) = r.key()
                v = when (field) {
                    1 -> r.string()
                    2 -> Float.fromBits(r.fixed32())
                    3 -> Double.fromBits(r.fixed64())
                    4 -> r.varint()
                    5 -> r.varint()
                    6 -> r.varint().let { (it ushr 1) xor -(it and 1) }
                    7 -> r.varint() != 0L
                    else -> {
                        r.skip(wire)
                        v
                    }
                }
            }
            return v
        }

        private fun feature(r: Proto, keys: List<String>, values: List<Any>): Feature? {
            var type = 0
            var tags = IntArray(0)
            var geometry = IntArray(0)
            while (r.more()) {
                val (field, wire) = r.key()
                when {
                    field == 2 && wire == 2 -> tags = r.packed()
                    field == 3 && wire == 0 -> type = r.varint().toInt()
                    field == 4 && wire == 2 -> geometry = r.packed()
                    else -> r.skip(wire)
                }
            }
            if (type != POLYGON) return null
            val properties = HashMap<String, Any>()
            for (i in 0 until tags.size - 1 step 2) {
                val k = keys.getOrNull(tags[i]) ?: throw IOException("Bad tile: tag key")
                properties[k] = values.getOrNull(tags[i + 1]) ?: throw IOException("Bad tile: tag value")
            }
            val rings = rings(geometry)
            return if (rings.isEmpty()) null else Feature(properties, rings)
        }

        /** MoveTo, LineTo and ClosePath commands into closed rings of x, y pairs. */
        private fun rings(g: IntArray): List<IntArray> {
            val rings = mutableListOf<IntArray>()
            var ring = ArrayList<Int>()
            var x = 0
            var y = 0
            var i = 0
            while (i < g.size) {
                val command = g[i] and 0x7
                val count = g[i] ushr 3
                i++
                when (command) {
                    1, 2 -> repeat(count) {
                        if (i + 1 >= g.size) throw IOException("Bad tile: geometry")
                        if (command == 1 && ring.isNotEmpty()) ring = ArrayList()
                        x += zigzag(g[i])
                        y += zigzag(g[i + 1])
                        i += 2
                        ring += x
                        ring += y
                    }
                    7 -> {
                        if (ring.size >= 6) rings += ring.toIntArray()
                        ring = ArrayList()
                    }
                    else -> throw IOException("Bad tile: command $command")
                }
            }
            return rings
        }

        private fun zigzag(n: Int): Int = (n ushr 1) xor -(n and 1)
    }
}

/** Just enough protobuf to read vector tiles. */
private class Proto(private val b: ByteArray, private var pos: Int, private val end: Int) {
    fun more() = pos < end

    fun key(): Pair<Int, Int> {
        val k = varint()
        return (k ushr 3).toInt() to (k and 7).toInt()
    }

    fun varint(): Long {
        var result = 0L
        var shift = 0
        while (true) {
            if (pos >= end) throw IOException("Bad tile: varint")
            val byte = b[pos++].toInt()
            result = result or ((byte and 0x7F).toLong() shl shift)
            if (byte and 0x80 == 0) return result
            shift += 7
            if (shift > 63) throw IOException("Bad tile: varint")
        }
    }

    private fun length(): Int {
        val n = varint()
        if (n < 0 || pos + n > end) throw IOException("Bad tile: length")
        return n.toInt()
    }

    fun message(): Proto {
        val n = length()
        return Proto(b, pos, pos + n).also { pos += n }
    }

    fun string(): String {
        val n = length()
        return String(b, pos, n, Charsets.UTF_8).also { pos += n }
    }

    fun packed(): IntArray {
        val m = message()
        val out = ArrayList<Int>()
        while (m.more()) out += m.varint().toInt()
        return out.toIntArray()
    }

    fun fixed32(): Int {
        if (pos + 4 > end) throw IOException("Bad tile: fixed32")
        var v = 0
        for (i in 0 until 4) v = v or ((b[pos + i].toInt() and 0xFF) shl (8 * i))
        pos += 4
        return v
    }

    fun fixed64(): Long {
        if (pos + 8 > end) throw IOException("Bad tile: fixed64")
        var v = 0L
        for (i in 0 until 8) v = v or ((b[pos + i].toLong() and 0xFF) shl (8 * i))
        pos += 8
        return v
    }

    fun skip(wire: Int) {
        when (wire) {
            0 -> varint()
            1 -> pos += 8
            2 -> pos += length()
            5 -> pos += 4
            else -> throw IOException("Bad tile: wire type $wire")
        }
        if (pos > end) throw IOException("Bad tile: past the end")
    }
}
