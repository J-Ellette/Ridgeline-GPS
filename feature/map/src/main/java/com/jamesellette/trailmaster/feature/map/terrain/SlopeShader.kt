/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map.terrain

import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.sinh
import kotlin.math.sqrt

/**
 * Turns a Terrarium elevation tile into a slope-angle tile, coloured in the bands avalanche
 * courses use. Pure Kotlin so it can be tested on the JVM; [SlopeTiles] does the PNG work.
 */
internal object SlopeShader {
    const val TILE_SIZE = 256
    private const val EARTH_CIRCUMFERENCE_METERS = 40_075_016.686

    /** Slope bands, lowest first: from [minDegrees] up to the next band. */
    data class Band(val minDegrees: Double, val argb: Int)

    /** Below 27° stays clear. The colours follow the usual avalanche-terrain scale. */
    val BANDS = listOf(
        Band(27.0, 0xFFFFE600.toInt()), // yellow: 27–29°
        Band(30.0, 0xFFFF9800.toInt()), // orange: 30–34°, where most slab avalanches start
        Band(35.0, 0xFFE53935.toInt()), // red: 35–44°
        Band(45.0, 0xFF8E24AA.toInt()), // purple: 45–59°
        Band(60.0, 0xFF212121.toInt()), // near-black: 60° and steeper (cliffs)
    )

    /** Terrarium encoding: elevation = R × 256 + G + B / 256 − 32768 metres. */
    fun decodeTerrarium(rgb: IntArray): FloatArray = FloatArray(rgb.size) { i ->
        val p = rgb[i]
        val r = (p shr 16) and 0xFF
        val g = (p shr 8) and 0xFF
        val b = p and 0xFF
        (r * 256f + g + b / 256f) - 32768f
    }

    /** Ground size of one pixel at the centre of [row] in Web Mercator tile ([zoom], [tileY]). */
    fun metersPerPixel(zoom: Int, tileY: Int, row: Int, size: Int = TILE_SIZE): Double {
        val n = 1 shl zoom
        val y = tileY + (row + 0.5) / size
        val latitude = atan(sinh(PI * (1 - 2 * y / n)))
        return EARTH_CIRCUMFERENCE_METERS * cos(latitude) / (size.toDouble() * n)
    }

    /** Slope in degrees at ([row], [col]) by Horn's method; edges reuse the nearest pixel. */
    fun slopeDegrees(elevation: FloatArray, size: Int, row: Int, col: Int, metersPerPixel: Double): Double {
        fun e(r: Int, c: Int) = elevation[r.coerceIn(0, size - 1) * size + c.coerceIn(0, size - 1)].toDouble()
        val a = e(row - 1, col - 1); val b = e(row - 1, col); val c = e(row - 1, col + 1)
        val d = e(row, col - 1); val f = e(row, col + 1)
        val g = e(row + 1, col - 1); val h = e(row + 1, col); val i = e(row + 1, col + 1)
        val dzdx = ((c + 2 * f + i) - (a + 2 * d + g)) / (8 * metersPerPixel)
        val dzdy = ((g + 2 * h + i) - (a + 2 * b + c)) / (8 * metersPerPixel)
        return Math.toDegrees(atan(sqrt(dzdx * dzdx + dzdy * dzdy)))
    }

    /** The band colour for [degrees], or transparent below the first band. */
    fun colorFor(degrees: Double): Int = BANDS.lastOrNull { degrees >= it.minDegrees }?.argb ?: 0

    /** ARGB pixels for the slope tile drawn over elevation tile ([zoom], [tileY]). */
    fun shade(elevation: FloatArray, zoom: Int, tileY: Int, size: Int = TILE_SIZE): IntArray {
        require(elevation.size == size * size) { "expected ${size * size} elevations, got ${elevation.size}" }
        val out = IntArray(size * size)
        for (row in 0 until size) {
            val mpp = metersPerPixel(zoom, tileY, row, size)
            for (col in 0 until size) out[row * size + col] = colorFor(slopeDegrees(elevation, size, row, col, mpp))
        }
        return out
    }
}
