/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.Deflater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Session M3: the night sky bands as tools/mapbuild/nightsky.py writes them, and the moon tonight. */
class NightSkyTest {
    /** A one-block night sky file: [cells] bands, rows from the north (255: no data). */
    private fun file(cells: Array<IntArray>, west: Double, north: Double, cell: Double, magic: String = NightSkyGrid.MAGIC): ByteArray {
        val rows = cells.size
        val cols = cells[0].size
        val block = maxOf(rows, cols)
        val raw = ByteArray(block * block) { k ->
            val r = k / block
            val c = k % block
            (if (r < rows && c < cols) cells[r][c] else 255).toByte()
        }
        val z = Deflater(9).run {
            setInput(raw)
            finish()
            val out = ByteArray(raw.size + 64)
            val n = deflate(out)
            end()
            out.copyOf(n)
        }
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).apply {
            write(magic.toByteArray(Charsets.ISO_8859_1))
            writeInt(20250101)
            writeInt(cols); writeInt(rows)
            writeDouble(west); writeDouble(north); writeDouble(cell)
            writeInt(block)
            writeInt(56); writeInt(z.size)
            write(z)
        }
        return bytes.toByteArray()
    }

    @Test
    fun readsBandsWhereTheyAre() {
        val grid = NightSkyGrid.read(file(arrayOf(intArrayOf(0, 1, 2), intArrayOf(3, 4, 255)), west = -106.0, north = 40.0, cell = 0.5))
        assertEquals(2025, grid.year)
        assertEquals(SkyBand.VERY_DARK, grid.band(39.9, -105.9))
        assertEquals(SkyBand.RURAL, grid.band(39.9, -104.9))
        assertEquals(SkyBand.CITY, grid.band(39.4, -105.4))
        assertNull(grid.band(39.4, -104.9)) // no data
        assertNull(grid.band(41.0, -105.0)) // outside
        // A snow file isn't a night sky file, nor the other way round.
        assertThrows(IllegalArgumentException::class.java) { NightSkyGrid.read(file(arrayOf(intArrayOf(0)), -106.0, 40.0, 0.5, SnowGrid.MAGIC)) }
        assertThrows(IllegalArgumentException::class.java) { SnowGrid.read(file(arrayOf(intArrayOf(0)), -106.0, 40.0, 0.5)) }
    }

    @Test
    fun tilesColourEveryBand() {
        val grid = NightSkyGrid.read(file(arrayOf(intArrayOf(0, 4)), west = -180.0, north = 85.0, cell = 180.0))
        val tile = grid.tile(0, 0, 0)!!
        assertEquals(SkyBand.VERY_DARK.color, tile[128 * 256 + 10])
        assertEquals(SkyBand.CITY.color, tile[128 * 256 + 250])
    }

    private val boulder = GeoPoint(40.015, -105.27)
    private val denver: ZoneId = ZoneId.of("America/Denver")

    @Test
    fun fullMoonRisesAtSunsetAndIsUpAllNight() {
        // Full moon on 24 December 2026.
        val moon = MoonTonight.of(boulder, LocalDate.of(2026, 12, 23), denver)
        assertTrue(moon.illumination > 0.97)
        assertEquals(MoonPhase.FULL, moon.phase)
        val rise = moon.rises
        assertTrue(moon.upAtDusk || (rise != null && Duration.between(moon.duskAt, rise) < Duration.ofMinutes(90)))
        assertNull(moon.sets)
        assertTrue(moon.moonless < Duration.ofMinutes(90))
    }

    @Test
    fun newMoonLeavesTheNightDark() {
        // New moon on 9 December 2026.
        val moon = MoonTonight.of(boulder, LocalDate.of(2026, 12, 9), denver)
        assertTrue(moon.illumination < 0.03)
        assertEquals(MoonPhase.NEW, moon.phase)
        assertTrue(moon.moonless.toMinutes() > moon.night.toMinutes() * 0.85)
    }

    @Test
    fun quarterMoonSetsAroundMidnight() {
        // First quarter on 17 December 2026: up at dusk, down around midnight.
        val moon = MoonTonight.of(boulder, LocalDate.of(2026, 12, 17), denver)
        assertEquals(MoonPhase.FIRST_QUARTER, moon.phase)
        assertTrue(moon.upAtDusk)
        val sets = moon.sets
        assertNotNull(sets)
        val local = sets!!.atZone(denver).toLocalTime()
        assertTrue("sets at $local", local.hour in 22..23 || local.hour in 0..1)
        assertTrue(moon.illumination in 0.4..0.65)
    }
}
