/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteStatsTest {
    /** A profile sampled every 25 m, with elevation from [height] of the distance. */
    private fun profile(lengthM: Double, height: (Double) -> Double) = ElevationProfile(
        (0..(lengthM / 25).toInt()).map { k ->
            val d = k * 25.0
            ProfilePoint(d, GeoPoint(40.0 + d / 111_320.0, -105.0), height(d))
        },
    )

    @Test
    fun flatGroundGoesAtThePace() {
        val flat = profile(4000.0) { 1600.0 }
        assertEquals(60.0, RouteStats.movingTime(flat, HikingPace.AVERAGE).toMinutes().toDouble(), 1.0)
        assertEquals(50.0, RouteStats.movingTime(flat, HikingPace.BRISK).toMinutes().toDouble(), 1.0)
        assertEquals(60, RouteStats.movingTime(4000.0, HikingPace.AVERAGE).toMinutes())
    }

    @Test
    fun climbingTakesLonger() {
        // 2 km at 15% up: Tobler gives about 2.1 km/h at an average pace, so near an hour.
        val up = profile(2000.0) { 1600.0 + it * 0.15 }
        val minutes = RouteStats.movingTime(up, HikingPace.AVERAGE).toMinutes()
        assertTrue("$minutes min", minutes in 50..65)
        // Coming back down it is quicker than going up, though not as quick as the flat.
        val down = up.reversed()
        assertTrue(RouteStats.movingTime(down, HikingPace.AVERAGE) < RouteStats.movingTime(up, HikingPace.AVERAGE))
    }

    @Test
    fun steepnessBandsFollowTheGrade() {
        // 1 km flat, 500 m at 25%, 1 km flat.
        val p = profile(2500.0) { d ->
            when {
                d < 1000 -> 1600.0
                d < 1500 -> 1600.0 + (d - 1000) * 0.25
                else -> 1725.0
            }
        }
        val runs = RouteStats.steepness(p)
        assertEquals(listOf(Steepness.GENTLE, Steepness.MODERATE, Steepness.STEEP, Steepness.MODERATE, Steepness.GENTLE), runs.map { it.steepness })
        val steep = runs.first { it.steepness == Steepness.STEEP }
        // The grade window blurs the edges by up to half its width.
        assertEquals(1000.0, steep.fromMeters, 60.0)
        assertEquals(1500.0, steep.toMeters, 60.0)
        assertEquals(25.0, RouteStats.steepestPercent(p), 0.5)
        // Runs share their end points, so the coloured line has no gaps.
        runs.zipWithNext { a, b -> assertEquals(a.points.last(), b.points.first()) }
    }

    @Test
    fun downhillIsSteepToo() {
        assertEquals(Steepness.VERY_STEEP, Steepness.of(-35.0))
        assertEquals(Steepness.GENTLE, Steepness.of(-9.9))
        assertEquals(Steepness.MODERATE, Steepness.of(10.0))
    }
}
