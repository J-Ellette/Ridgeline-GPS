/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data

import com.jamesellette.trailmaster.core.data.hazards.BurnLookup
import com.jamesellette.trailmaster.core.data.vectormap.MvtPolygons
import com.jamesellette.trailmaster.core.model.Burn
import com.jamesellette.trailmaster.core.model.GeoPoint
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Session M2: reading burns from the fire history overlay's vector tiles. */
class BurnTilesTest {
    /** A minimal Mapbox Vector Tile writer: one layer of polygons with string and integer properties. */
    private class Pb {
        val out = ByteArrayOutputStream()
        fun varint(v: Long) {
            var x = v
            while (x and 0x7FL.inv() != 0L) {
                out.write(((x and 0x7F) or 0x80).toInt())
                x = x ushr 7
            }
            out.write(x.toInt())
        }
        fun key(field: Int, wire: Int) = varint((field shl 3 or wire).toLong())
        fun bytes(field: Int, b: ByteArray) {
            key(field, 2)
            varint(b.size.toLong())
            out.write(b)
        }
        fun string(field: Int, s: String) = bytes(field, s.toByteArray())
        fun packed(field: Int, values: List<Int>) = bytes(field, Pb().apply { values.forEach { varint(it.toLong() and 0xFFFFFFFFL) } }.out.toByteArray())
    }

    private fun zig(n: Int) = (n shl 1) xor (n shr 31)

    /** Rings of x, y tile units to MoveTo / LineTo / ClosePath commands. */
    private fun geometry(rings: List<List<Pair<Int, Int>>>): List<Int> {
        val g = mutableListOf<Int>()
        var cx = 0
        var cy = 0
        for (ring in rings) {
            g += 1 or (1 shl 3)
            g += zig(ring[0].first - cx); g += zig(ring[0].second - cy)
            cx = ring[0].first; cy = ring[0].second
            g += 2 or ((ring.size - 1) shl 3)
            for ((x, y) in ring.drop(1)) {
                g += zig(x - cx); g += zig(y - cy)
                cx = x; cy = y
            }
            g += 7 or (1 shl 3)
        }
        return g
    }

    private fun tile(layer: String, features: List<Pair<Map<String, Any>, List<List<Pair<Int, Int>>>>>, extent: Int = 4096): ByteArray {
        val keys = features.flatMap { it.first.keys }.distinct()
        val values = features.flatMap { it.first.values }.distinct()
        val l = Pb()
        l.key(15, 0); l.varint(2) // version
        l.string(1, layer)
        for ((props, rings) in features) {
            val f = Pb()
            f.packed(2, props.flatMap { (k, v) -> listOf(keys.indexOf(k), values.indexOf(v)) })
            f.key(3, 0); f.varint(3)
            f.packed(4, geometry(rings))
            l.bytes(2, f.out.toByteArray())
        }
        keys.forEach { l.string(3, it) }
        values.forEach { v ->
            val value = Pb()
            when (v) {
                is String -> value.string(1, v)
                is Int -> { value.key(4, 0); value.varint(v.toLong()) }
                is Double -> { value.key(3, 1); java.nio.ByteBuffer.allocate(8).order(java.nio.ByteOrder.LITTLE_ENDIAN).putDouble(v).array().forEach { value.out.write(it.toInt()) } }
            }
            l.bytes(4, value.out.toByteArray())
        }
        l.key(5, 0); l.varint(extent.toLong())
        return Pb().apply { bytes(3, l.out.toByteArray()) }.out.toByteArray()
    }

    private fun square(x0: Int, y0: Int, x1: Int, y1: Int) = listOf(x0 to y0, x1 to y0, x1 to y1, x0 to y1)

    @Test
    fun decodesPolygonsWithHolesAndProperties() {
        val bytes = tile(
            "burns",
            listOf(
                mapOf("name" to "Cameron Peak", "year" to 2020, "acres" to 208743, "src" to "MTBS") to
                    listOf(square(0, 0, 2000, 2000), square(500, 500, 1000, 1000).reversed()),
                mapOf("name" to "", "year" to 2025, "acres" to 900, "src" to "NIFC") to listOf(square(1500, 1500, 3000, 3000)),
            ),
        )
        val tile = MvtPolygons.decode(bytes, "burns")
        assertEquals(4096, tile.extent)
        assertEquals(2, tile.features.size)
        assertEquals("Cameron Peak", tile.at(100.0, 100.0).single().properties["name"])
        assertTrue(tile.at(700.0, 700.0).isEmpty()) // in the hole
        assertEquals(2, tile.at(1800.0, 1800.0).size) // where they overlap
        assertTrue(tile.at(3500.0, 3500.0).isEmpty())
        assertTrue(MvtPolygons.decode(bytes, "other").features.isEmpty())
        assertEquals(Burn("Cameron Peak", 2020, 208743, "MTBS"), BurnLookup.burn(tile.at(100.0, 100.0).single().properties))
    }

    @Test
    fun lookupFindsTheTileAndPlaceOfAPoint() {
        val p = GeoPoint(40.6, -105.6)
        val n = 1 shl 12
        val fx = (p.longitude + 180) / 360 * n
        val lat = p.latitude * PI / 180
        val fy = (1 - ln(tan(lat) + 1 / cos(lat)) / PI) / 2 * n
        val tx = floor(fx).toInt()
        val ty = floor(fy).toInt()
        val px = ((fx - tx) * 4096).toInt()
        val py = ((fy - ty) * 4096).toInt()
        val bytes = tile("burns", listOf(mapOf("name" to "Cameron Peak", "year" to 2020) to listOf(square(px - 20, py - 20, px + 20, py + 20))))
        val asked = mutableListOf<Pair<Int, Int>>()
        val lookup = BurnLookup { x, y ->
            asked += x to y
            if (x == tx && y == ty) bytes else ByteArray(0)
        }
        assertEquals(listOf(Burn("Cameron Peak", 2020, 0, "")), lookup.burnsAt(p))
        assertEquals(emptyList<Burn>(), lookup.burnsAt(GeoPoint(40.0, -100.0)))
        lookup.burnsAt(p)
        assertEquals(2, asked.size) // the first tile was kept
        // A tile that can't be had is unknown, and asked for again next time.
        var offline = true
        val flaky = BurnLookup { _, _ -> if (offline) null else ByteArray(0) }
        assertNull(flaky.burnsAt(p))
        offline = false
        assertEquals(emptyList<Burn>(), flaky.burnsAt(p))
    }

    /**
     * Real data (Dec 13 build): the Big South Trail (Colorado, OSM w103284381) through the 2020 Cameron Peak burn,
     * read from the overlay's own two tiles. Shapely on the full MTBS boundary says 4.57 of its 6.92 mi.
     */
    @Test
    fun bigSouthTrailThroughCameronPeak() {
        fun resource(name: String) = javaClass.classLoader!!.getResourceAsStream("burns/$name")?.readBytes()
        val coords = kotlinx.serialization.json.Json.parseToJsonElement(String(resource("big-south-trail.json")!!)) as kotlinx.serialization.json.JsonArray
        val line = coords.map { p ->
            val (lat, lon) = (p as kotlinx.serialization.json.JsonArray).map { (it as kotlinx.serialization.json.JsonPrimitive).content.toDouble() }
            GeoPoint(lat, lon)
        }
        val on = BurnLookup { x, y -> resource("12-$x-$y.mvt") ?: ByteArray(0) }.along(line)!!
        val crossing = on.crossings.single()
        assertEquals("Cameron Peak", crossing.burn.name)
        assertEquals(2020, crossing.burn.year)
        assertEquals("MTBS", crossing.burn.source)
        assertEquals(6.92 * 1609.34, on.lengthMeters, 0.02 * 6.92 * 1609.34)
        assertEquals(4.57 * 1609.34, crossing.meters, 0.05 * 4.57 * 1609.34)
    }

    @Test
    fun aDamagedTileShowsNoBurns() {
        val lookup = BurnLookup { _, _ -> byteArrayOf(0x1A, 0x7F, 0x01) }
        assertEquals(emptyList<Burn>(), lookup.burnsAt(GeoPoint(40.6, -105.6)))
    }
}
