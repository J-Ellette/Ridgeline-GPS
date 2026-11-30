/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import com.jamesellette.trailmaster.core.model.UnitSystem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScaleBarTest {
    @Test
    fun niceFloorPicksOneTwoOrFive() {
        assertEquals(1.0, niceFloor(1.9), 0.0)
        assertEquals(2.0, niceFloor(4.99), 0.0)
        assertEquals(5.0, niceFloor(9.9), 0.0)
        assertEquals(500.0, niceFloor(730.0), 0.0)
        assertEquals(0.2, niceFloor(0.3), 1e-12)
    }

    @Test
    fun metricUsesMetresUpCloseAndKilometresFarOut() {
        // 2 m per px, 300 px available -> 600 m fits -> 500 m.
        val close = scaleBarFor(2.0, 300f, UnitSystem.METRIC)!!
        assertEquals("500 m", close.label)
        assertEquals(250f, close.widthPx, 0.01f)

        // 50 m per px, 300 px -> 15 km fits -> 10 km.
        val far = scaleBarFor(50.0, 300f, UnitSystem.METRIC)!!
        assertEquals("10 km", far.label)
        assertEquals(200f, far.widthPx, 0.01f)
    }

    @Test
    fun imperialUsesFeetBelowAQuarterMile() {
        // 1 m per px, 300 px = 984 ft -> 500 ft.
        val close = scaleBarFor(1.0, 300f, UnitSystem.IMPERIAL)!!
        assertEquals("500 ft", close.label)
        assertEquals(152.4f, close.widthPx, 0.1f)

        // 20 m per px, 300 px = 3.73 mi -> 2 mi.
        val far = scaleBarFor(20.0, 300f, UnitSystem.IMPERIAL)!!
        assertEquals("2 mi", far.label)
    }

    @Test
    fun fractionalMilesAreLabelledWithDecimals() {
        // 2 m per px, 300 px = 0.37 mi -> 0.2 mi.
        val spec = scaleBarFor(2.0, 300f, UnitSystem.IMPERIAL)!!
        assertEquals("0.2 mi", spec.label)
    }

    @Test
    fun barNeverExceedsTheSpaceGiven() {
        for (mpp in listOf(0.05, 0.7, 3.3, 41.0, 900.0, 25_000.0)) {
            for (system in UnitSystem.entries) {
                val spec = scaleBarFor(mpp, 240f, system)!!
                assertTrue("$mpp $system ${spec.widthPx}", spec.widthPx in 1f..240f)
            }
        }
    }

    @Test
    fun noBarWithoutAProjection() {
        assertNull(scaleBarFor(0.0, 240f, UnitSystem.METRIC))
    }
}
