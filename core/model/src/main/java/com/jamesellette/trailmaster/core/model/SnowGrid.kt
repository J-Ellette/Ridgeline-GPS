/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.nio.ByteBuffer
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.zip.Inflater
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.floor
import kotlin.math.sinh

/**
 * A grid of one-byte values in compressed blocks, as tools/mapbuild/snow.py writes it (snow depth, and the night
 * sky bands of Session M3 with their own [magic]). Blocks are inflated only when asked for, and the last few are
 * kept, so the whole country costs a few hundred KB of memory at most.
 */
class BlockGrid private constructor(
    private val data: ByteArray,
    /** The file's day (the snow analysis day; the night sky composite's year, as 1 January). */
    val date: LocalDate,
    private val cols: Int,
    private val rows: Int,
    val west: Double,
    val north: Double,
    val cell: Double,
    private val block: Int,
    private val offsets: IntArray,
    private val lengths: IntArray,
) {
    private val blocksAcross = (cols + block - 1) / block
    private val cache = object : LinkedHashMap<Int, ByteArray>(CACHE_BLOCKS, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, ByteArray>?) = size > CACHE_BLOCKS
    }

    val south: Double get() = north - rows * cell

    /** The value at a place (0..254), or null outside the grid or where it has no data. */
    fun valueAt(latitude: Double, longitude: Double): Int? {
        val col = floor((longitude - west) / cell).toInt()
        val row = floor((north - latitude) / cell).toInt()
        if (col !in 0 until cols || row !in 0 until rows) return null
        val k = (row / block) * blocksAcross + col / block
        val v = when (lengths[k]) {
            0 -> return 0
            -1 -> return null
            else -> blockAt(k)[(row % block) * block + col % block].toInt() and 0xFF
        }
        return if (v == NO_DATA) null else v
    }

    private fun blockAt(k: Int): ByteArray = synchronized(cache) {
        cache[k] ?: Inflater().run {
            try {
                setInput(data, offsets[k], lengths[k])
                val out = ByteArray(block * block)
                var n = 0
                while (n < out.size) {
                    val r = inflate(out, n, out.size - n)
                    if (r == 0 && (finished() || needsInput() || needsDictionary())) break
                    n += r
                }
                check(n == out.size) { "Short grid block" }
                out
            } finally {
                end()
            }
        }.also { cache[k] = it }
    }

    /**
     * A web-map tile [z]/[x]/[y] (ARGB, 256 × 256, rows from the top) with [color] for each value (0: clear),
     * or null when nothing in it has a colour.
     */
    fun tile(z: Int, x: Int, y: Int, color: (Int) -> Int): IntArray? {
        val n = TILE * (1 shl z).toDouble()
        val out = IntArray(TILE * TILE)
        val lons = DoubleArray(TILE) { i -> (x * TILE + i + 0.5) / n * 360.0 - 180.0 }
        var any = false
        for (j in 0 until TILE) {
            val lat = atan(sinh(PI * (1 - 2 * (y * TILE + j + 0.5) / n))) * 180.0 / PI
            if (lat > north || lat < south) continue
            for (i in 0 until TILE) {
                val v = valueAt(lat, lons[i]) ?: continue
                val c = color(v)
                if (c != 0) {
                    out[j * TILE + i] = c
                    any = true
                }
            }
        }
        return if (any) out else null
    }

    companion object {
        const val NO_DATA = 255
        const val TILE = 256
        private const val CACHE_BLOCKS = 64

        /** Reads a file tagged [magic] (8 bytes); throws on anything that isn't one. */
        fun read(data: ByteArray, magic: String): BlockGrid {
            val tag = magic.toByteArray(Charsets.ISO_8859_1)
            require(data.size >= 48 && data.copyOfRange(0, 8).contentEquals(tag)) { "Not a grid file of this kind" }
            val b = ByteBuffer.wrap(data) // big-endian
            val day = b.getInt(8)
            val date = LocalDate.of(day / 10_000, day / 100 % 100, day % 100)
            val cols = b.getInt(12)
            val rows = b.getInt(16)
            val west = b.getDouble(20)
            val north = b.getDouble(28)
            val cell = b.getDouble(36)
            val block = b.getInt(44)
            require(cols in 1..100_000 && rows in 1..100_000 && block in 1..4096 && cell > 0) { "Bad grid header" }
            val count = ((cols + block - 1) / block) * ((rows + block - 1) / block)
            require(data.size >= 48 + count * 8) { "Short grid file" }
            val offsets = IntArray(count)
            val lengths = IntArray(count)
            for (k in 0 until count) {
                offsets[k] = b.getInt(48 + k * 8)
                lengths[k] = b.getInt(52 + k * 8)
                require(lengths[k] >= -1 && (lengths[k] <= 0 || (offsets[k] >= 0 && offsets[k].toLong() + lengths[k] <= data.size))) { "Bad grid block" }
            }
            return BlockGrid(data, date, cols, rows, west, north, cell, block, offsets, lengths)
        }
    }
}

/**
 * Today's snow depth across the lower 48 (Session M1): NOAA NOHRSC's SNODAS analysis, about 1 km, in whole
 * inches, as tools/mapbuild/snow.py writes it (format v1).
 */
class SnowGrid private constructor(private val grid: BlockGrid) {
    /** The day of the analysis (valid at 06 UTC). */
    val date: LocalDate get() = grid.date

    /** When the analysis is valid: 06 UTC on [date]. */
    val validAt: Instant get() = date.atTime(VALID_HOUR, 0).toInstant(ZoneOffset.UTC)

    /** Snow depth in whole inches at a place, or null outside the grid or where it has no data (sea, Canada). */
    fun depthInches(latitude: Double, longitude: Double): Int? = grid.valueAt(latitude, longitude)

    /**
     * A web-map tile [z]/[x]/[y] coloured by depth (ARGB, 256 × 256, rows from the top), or null when none
     * of it has an inch of snow (nothing to draw).
     */
    fun tile(z: Int, x: Int, y: Int): IntArray? = grid.tile(z, x, y, SnowRamp::color)

    companion object {
        const val NO_DATA = BlockGrid.NO_DATA
        const val TILE = BlockGrid.TILE
        const val VALID_HOUR = 6
        const val MAGIC = "RSNOW1\n\u0000"

        /** Reads a file from snow.py; throws on anything that isn't one. */
        fun read(data: ByteArray): SnowGrid = SnowGrid(BlockGrid.read(data, MAGIC))
    }
}

/** The Snow depth overlay's colours: none under an inch, then pale to deep blue, then violet for the deepest. */
object SnowRamp {
    /** Upper bounds in inches (exclusive) and their colours. */
    private val STOPS = listOf(
        3 to 0xFFD6ECFF.toInt(),
        6 to 0xFFA8D2FF.toInt(),
        12 to 0xFF6DAEF5.toInt(),
        24 to 0xFF3683E3.toInt(),
        48 to 0xFF2453B8.toInt(),
        96 to 0xFF5A3AB0.toInt(),
    )
    private val DEEPEST = 0xFF8C2BA6.toInt()

    /** ARGB for [inches] of snow; 0 (clear) under [SnowAlong.SNOW_INCHES]. */
    fun color(inches: Int): Int {
        if (inches < SnowAlong.SNOW_INCHES) return 0
        return STOPS.firstOrNull { inches < it.first }?.second ?: DEEPEST
    }
}

/**
 * Snow along a trail or route from the day's grid: how far of it has snow, the deepest point and where it
 * is ("snow on 3.2 of 8.5 mi, deepest 14 in at mile 4.1"), and the analysis [date].
 */
data class SnowOnLine(
    val date: LocalDate,
    val validAt: Instant,
    val lengthMeters: Double,
    val snowMeters: Double,
    val deepestInches: Int,
    /** How far along the line the deepest snow is (null with none). */
    val deepestAlongMeters: Double?,
) {
    val snowFree: Boolean get() = snowMeters <= 0.0
}

object SnowAlong {
    /** An inch or more counts as snow on the ground. */
    const val SNOW_INCHES = 1

    /** The line is looked at this often. The grid's cells are about 1 km, so finer adds nothing. */
    const val STEP_METERS = 100.0

    /** Less than this much of the line in the grid (most of it in Canada, say): no answer. */
    const val MIN_COVERED = 0.5

    /** This much snow along it is against the day; less is worth a note. */
    const val SNOW_BAD_METERS = 400.0

    fun of(line: List<GeoPoint>, grid: SnowGrid): SnowOnLine? {
        if (line.isEmpty()) return null
        var total = 0.0
        var known = 0.0
        var snow = 0.0
        var deepest = 0
        var deepestAt: Double? = null
        fun look(p: GeoPoint, along: Double, weight: Double) {
            val inches = grid.depthInches(p.latitude, p.longitude) ?: return
            known += weight
            if (inches >= SNOW_INCHES) {
                snow += weight
                if (inches > deepest) {
                    deepest = inches
                    deepestAt = along
                }
            }
        }
        val cumulative = DoubleArray(line.size)
        for (i in 1 until line.size) cumulative[i] = cumulative[i - 1] + distanceMeters(line[i - 1], line[i])
        total = cumulative.last()
        if (total <= 0.0) {
            look(line[0], 0.0, 1.0)
            if (known == 0.0) return null
            return SnowOnLine(grid.date, grid.validAt, 0.0, 0.0, deepest, deepestAt)
        }
        // A sample every STEP_METERS from the start, each standing for the stretch up to the next one.
        var i = 1
        var along = 0.0
        while (along < total) {
            while (cumulative[i] < along) i++
            val a = line[i - 1]
            val b = line[i]
            val d = cumulative[i] - cumulative[i - 1]
            val t = if (d > 0) (along - cumulative[i - 1]) / d else 0.0
            val p = GeoPoint(a.latitude + (b.latitude - a.latitude) * t, a.longitude + (b.longitude - a.longitude) * t)
            look(p, along, minOf(STEP_METERS, total - along))
            along += STEP_METERS
        }
        if (known / total < MIN_COVERED) return null
        return SnowOnLine(grid.date, grid.validAt, total, snow, deepest, deepestAt)
    }
}
