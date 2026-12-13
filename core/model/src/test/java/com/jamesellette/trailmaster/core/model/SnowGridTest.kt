/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.zip.Deflater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Session M1: the day's snow grid as tools/mapbuild/snow.py writes it, and snow along a line from it. */
class SnowGridTest {
    private val day = LocalDate.of(2026, 12, 13)

    /**
     * A grid file like snow.py's: [cells] inches per cell (255 no data), rows from the north, cut into
     * [block]-cell blocks; all-no-data blocks get length -1 and snowless full blocks length 0.
     */
    private fun file(cells: Array<IntArray>, west: Double, north: Double, cell: Double, block: Int): ByteArray {
        val rows = cells.size
        val cols = cells[0].size
        val bx = (cols + block - 1) / block
        val by = (rows + block - 1) / block
        val blobs = mutableListOf<ByteArray>()
        val index = mutableListOf<Pair<Int, Int>>()
        var offset = 48 + bx * by * 8
        for (j in 0 until by) for (i in 0 until bx) {
            val bytes = ByteArray(block * block) { k ->
                val r = j * block + k / block
                val c = i * block + k % block
                (if (r < rows && c < cols) cells[r][c] else 255).toByte()
            }
            val values = bytes.map { it.toInt() and 0xFF }
            when {
                values.all { it == 255 } -> index += 0 to -1
                values.all { it == 0 } -> index += 0 to 0
                else -> {
                    val d = Deflater(9).apply { setInput(bytes); finish() }
                    val buf = ByteArray(bytes.size + 64)
                    val n = d.deflate(buf)
                    d.end()
                    blobs += buf.copyOf(n)
                    index += offset to n
                    offset += n
                }
            }
        }
        val out = ByteArrayOutputStream()
        DataOutputStream(out).apply {
            write("RSNOW1\n\u0000".toByteArray(Charsets.ISO_8859_1))
            writeInt(20261213)
            writeInt(cols)
            writeInt(rows)
            writeDouble(west)
            writeDouble(north)
            writeDouble(cell)
            writeInt(block)
            index.forEach { (o, l) -> writeInt(o); writeInt(l) }
            blobs.forEach { write(it) }
        }
        return out.toByteArray()
    }

    /** 4 × 6 cells of 0.01° from 40.04 N, 106.00 W, in blocks of 2: west column snowy, east no data. */
    private val grid = SnowGrid.read(
        file(
            arrayOf(
                intArrayOf(10, 10, 0, 0, 255, 255),
                intArrayOf(10, 20, 0, 0, 255, 255),
                intArrayOf(3, 0, 0, 0, 255, 255),
                intArrayOf(0, 0, 0, 0, 255, 255),
            ),
            west = -106.0, north = 40.04, cell = 0.01, block = 2,
        ),
    )

    @Test
    fun readsDepthsWhereTheyAre() {
        assertEquals(day, grid.date)
        assertEquals(Instant.parse("2026-12-13T06:00:00Z"), grid.validAt)
        assertEquals(10, grid.depthInches(40.035, -105.995))
        assertEquals(20, grid.depthInches(40.025, -105.985))
        assertEquals(3, grid.depthInches(40.015, -105.995))
        assertEquals(0, grid.depthInches(40.035, -105.975)) // a snowless block
        assertNull(grid.depthInches(40.035, -105.955)) // no data
        assertNull(grid.depthInches(40.05, -105.995)) // north of the grid
        assertNull(grid.depthInches(40.035, -106.01)) // west of it
    }

    @Test
    fun refusesWhatIsNotASnowFile() {
        assertTrue(runCatching { SnowGrid.read(ByteArray(100)) }.isFailure)
        val good = file(arrayOf(intArrayOf(1, 2)), -106.0, 40.0, 0.01, 2)
        assertTrue(runCatching { SnowGrid.read(good.copyOf(50)) }.isFailure)
    }

    @Test
    fun snowAlongALine() {
        // West to east along the top row: snowy for the first two cells (about 1.6 km of 3.2), then none.
        val line = listOf(GeoPoint(40.035, -105.999), GeoPoint(40.035, -105.961))
        val on = SnowAlong.of(line, grid)!!
        assertEquals(3_235.0, on.lengthMeters, 20.0)
        assertTrue("snow ${on.snowMeters}", on.snowMeters in 1_500.0..1_750.0)
        assertEquals(10, on.deepestInches)
        assertEquals(0.0, on.deepestAlongMeters!!, 0.1)
        assertFalse(on.snowFree)
    }

    @Test
    fun aLineMostlyOutsideTheGridHasNoAnswer() {
        val line = listOf(GeoPoint(40.035, -105.97), GeoPoint(40.035, -105.90))
        assertNull(SnowAlong.of(line, grid))
    }

    @Test
    fun aSnowFreeLine() {
        val on = SnowAlong.of(listOf(GeoPoint(40.005, -105.995), GeoPoint(40.005, -105.965)), grid)!!
        assertTrue(on.snowFree)
        assertNull(on.deepestAlongMeters)
    }

    @Test
    fun tilesColourOnlySnow() {
        // The z14 tile over the grid's north-west corner.
        val n = 1 shl 14
        val x = ((-106.0 + 180) / 360 * n).toInt()
        val latRad = Math.toRadians(40.035)
        val y = ((1 - Math.log(Math.tan(latRad) + 1 / Math.cos(latRad)) / Math.PI) / 2 * n).toInt()
        val px = grid.tile(14, x, y)
        assertNotNull(px)
        assertTrue(px!!.any { it == SnowRamp.color(10) })
        assertTrue(px.any { it == 0 })
        // A tile far from the grid: nothing to draw.
        assertNull(grid.tile(14, 0, 0))
    }

    @Test
    fun rampIsClearUnderAnInch() {
        assertEquals(0, SnowRamp.color(0))
        assertTrue(SnowRamp.color(1) != 0)
        assertTrue(SnowRamp.color(30) != SnowRamp.color(2))
        assertEquals(SnowRamp.color(200), SnowRamp.color(254))
    }

    private val now = Instant.parse("2026-12-13T18:00:00Z")
    private val snowy = SnowOnLine(day, Instant.parse("2026-12-13T06:00:00Z"), 13_700.0, 5_150.0, 14, 6_600.0)

    @Test
    fun summaryPrefersSnowAlongTheLineToStations() {
        val stations = listOf(SnotelReading("1:CO:SNTL", "Station", GeoPoint(40.0, -106.0), 9_000.0, 5_000.0, day, 0.0, 0.0, null, now))
        val conditions = RouteConditions(snotelFetchedAt = now, snotel = stations, snowOnLine = snowy)
        val lines = ConditionsSummary.of(now, emptyList(), emptyList(), conditions, null, null, null)
        assertTrue(lines.any { it is SummaryLine.SnowAlong })
        assertFalse(lines.any { it is SummaryLine.NoSnow || it is SummaryLine.Snow })
        assertTrue(RouteComparison.warns(lines.first { it is SummaryLine.SnowAlong }))
    }

    @Test
    fun goodTodayCountsSnowAlongTheLine() {
        val zone = ZoneOffset.UTC
        val check = GoodToday.of(now, zone, listOf(SummaryLine.SnowAlong(snowy)), RouteConditions(snowOnLine = snowy), null)
        val reason = check.reasons.first { it is TodayReason.SnowOnTrail } as TodayReason.SnowOnTrail
        assertEquals(ReasonTone.BAD, reason.tone)
        assertEquals(TodayVerdict.CHECK_FIRST, check.verdict)
        assertEquals(snowy.validAt, check.asOf)

        val light = snowy.copy(snowMeters = 200.0)
        assertEquals(ReasonTone.NOTE, GoodToday.of(now, zone, listOf(SummaryLine.SnowAlong(light)), null, null).reasons.first().tone)

        val clear = snowy.copy(snowMeters = 0.0, deepestInches = 0, deepestAlongMeters = null)
        assertTrue(GoodToday.of(now, zone, listOf(SummaryLine.SnowAlong(clear)), null, null).reasons.contains(TodayReason.SnowFreeAlong))
    }
}
