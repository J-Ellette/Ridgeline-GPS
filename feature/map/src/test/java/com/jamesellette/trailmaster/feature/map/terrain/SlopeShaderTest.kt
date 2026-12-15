/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map.terrain

import kotlin.math.tan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SlopeShaderTest {
    private val size = 16

    /** A plane rising [degrees] to the east, sampled every [mpp] metres. */
    private fun ramp(degrees: Double, mpp: Double) = FloatArray(size * size) { i ->
        val col = i % size
        (1000 + col * mpp * tan(Math.toRadians(degrees))).toFloat()
    }

    @Test
    fun decodesTerrarium() {
        // 32768 m offset: R=128,G=0,B=0 is sea level; R=134,G=134,B=128 is 1670.5 m.
        val rgb = intArrayOf(0xFF800000.toInt(), 0xFF868680.toInt())
        val elevations = SlopeShader.decodeTerrarium(rgb)
        assertEquals(0f, elevations[0], 0f)
        assertEquals(1670.5f, elevations[1], 0.001f)
    }

    @Test
    fun halvesA512TileBy2x2Averaging() {
        // 4 × 4 stands in for a 512 px tile: each 2 × 2 block averages to one cell.
        val full = FloatArray(16) { it.toFloat() }
        val half = SlopeTiles.halve(full, 4)
        assertEquals(listOf(2.5f, 4.5f, 10.5f, 12.5f), half.toList())
    }

    @Test
    fun measuresAKnownSlopeIncludingAtTheEdges() {
        val mpp = 4.0
        for (degrees in listOf(10.0, 32.0, 50.0)) {
            val elevation = ramp(degrees, mpp)
            assertEquals(degrees, SlopeShader.slopeDegrees(elevation, size, 5, 5, mpp), 0.01)
            // The top row reuses itself for the missing row above; an east-facing ramp still measures true.
            assertEquals(degrees, SlopeShader.slopeDegrees(elevation, size, 0, 7, mpp), 0.01)
        }
    }

    @Test
    fun flatGroundIsClear() {
        val flat = FloatArray(size * size) { 1500f }
        assertTrue(SlopeShader.shade(flat, zoom = 12, tileY = 1550, size = size).all { it == 0 })
    }

    @Test
    fun bandsFollowTheAvalancheScale() {
        assertEquals(0, SlopeShader.colorFor(26.9))
        assertEquals(0xFFFFE600.toInt(), SlopeShader.colorFor(27.0))
        assertEquals(0xFFFF9800.toInt(), SlopeShader.colorFor(33.0))
        assertEquals(0xFFE53935.toInt(), SlopeShader.colorFor(38.0))
        assertEquals(0xFF8E24AA.toInt(), SlopeShader.colorFor(50.0))
        assertEquals(0xFF212121.toInt(), SlopeShader.colorFor(75.0))
    }

    @Test
    fun pixelSizeShrinksWithLatitude() {
        // Zoom 0 has one 256 px tile: about 156.5 km a pixel at the equator (middle rows).
        assertEquals(156_543.0, SlopeShader.metersPerPixel(0, 0, 127), 400.0)
        // Zoom 15 near Boulder (tile row 12405, about 40° N): about 3.66 m a pixel.
        assertEquals(3.66, SlopeShader.metersPerPixel(15, 12405, 128), 0.02)
    }
}
