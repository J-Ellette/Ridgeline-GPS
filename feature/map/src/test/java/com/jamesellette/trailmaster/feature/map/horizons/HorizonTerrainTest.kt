/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map.horizons

import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.Horizons
import kotlin.math.floor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HorizonTerrainTest {
    private val boulder = GeoPoint(40.0150, -105.2705)

    @Test
    fun tilesCoverTheRangeEachWay() {
        val far = HorizonTerrain.tilesAround(HorizonTerrain.FAR_ZOOM, boulder, Horizons.RANGE_METERS)
        // Zoom 10 tiles are about 30 km wide here: 120 km each way needs 5 or 6 of them.
        val xs = far.map { it.second }.distinct()
        val ys = far.map { it.third }.distinct()
        assertTrue(xs.size in 4..6 && ys.size in 4..6)
        assertTrue(far.all { it.first == 10 })
        val (px, py) = HorizonTerrain.pixel(10, boulder.latitude, boulder.longitude)
        assertTrue(far.any { it.second == floor(px / 256).toInt() && it.third == floor(py / 256).toInt() })
        // Near tiles are few.
        assertTrue(HorizonTerrain.tilesAround(HorizonTerrain.NEAR_ZOOM, boulder, HorizonTerrain.NEAR_METERS).size <= 9)
    }

    @Test
    fun heightsAreReadBetweenPixels() {
        val (px, py) = HorizonTerrain.pixel(12, boulder.latitude, boulder.longitude)
        val tx = floor(px / 256).toInt()
        val ty = floor(py / 256).toInt()
        // A tile rising 1 m a pixel eastwards.
        val tile = FloatArray(256 * 256) { i -> (i % 256).toFloat() }
        val terrain = HorizonTerrain.of(mapOf(Triple(12, tx, ty) to tile))
        val expected = (px - tx * 256 - 0.5)
        assertEquals(expected, terrain.at(boulder.latitude, boulder.longitude, 0.0)!!, 0.01)
        // Far away the zoom 10 tile is wanted, but the zoom 12 one answers when that's all there is.
        assertEquals(expected, terrain.at(boulder.latitude, boulder.longitude, 20_000.0)!!, 0.01)
        // Outside the tile: nothing.
        assertNull(terrain.at(boulder.latitude + 1, boulder.longitude, 0.0))
        assertEquals(1.0, terrain.coverage, 1e-9)
    }

    @Test
    fun aPhonePreviewFillsTheScreenAt66DegreesAcrossItsLongSide() {
        // A 4:3 preview cropped to fill a 1080 × 2400 portrait screen: its long side spans the screen's height.
        val f = CameraOptics.focalPixels(1_080, 2_400, null, null)
        assertEquals(66.0, Horizons.fieldOfView(f, 2_400.0), 0.01)
        // Turned to landscape, the same.
        val g = CameraOptics.focalPixels(2_400, 1_080, null, null)
        assertEquals(f, g, 1e-9)
    }
}
