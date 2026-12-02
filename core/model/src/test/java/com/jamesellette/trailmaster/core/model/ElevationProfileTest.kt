/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ElevationProfileTest {
    private fun profile(vararg elevations: Double) = ElevationProfile(
        elevations.mapIndexed { i, e -> ProfilePoint(i * 25.0, GeoPoint(40.0, -105.0 + i * 0.0003), e) },
    )

    @Test
    fun climbIgnoresWobblesUnderThreeMetres() {
        // 1 m wobbles on the way up count only as part of the overall rise.
        val p = profile(100.0, 101.0, 100.0, 101.0, 100.0, 110.0, 109.0, 120.0, 100.0)
        assertEquals(20.0, p.ascentMeters, 1e-9)
        assertEquals(20.0, p.descentMeters, 1e-9)
        assertEquals(100.0, p.minElevation, 1e-9)
        assertEquals(120.0, p.maxElevation, 1e-9)
    }

    @Test
    fun reversingSwapsClimbAndDescentAndRestartsDistance() {
        val p = profile(100.0, 150.0, 140.0, 300.0)
        val r = p.reversed()
        assertEquals(p.ascentMeters, r.descentMeters, 1e-9)
        assertEquals(p.descentMeters, r.ascentMeters, 1e-9)
        assertEquals(0.0, r.points.first().distanceMeters, 1e-9)
        assertEquals(300.0, r.points.first().elevationMeters, 1e-9)
        assertEquals(p.lengthMeters, r.lengthMeters, 1e-9)
    }

    @Test
    fun atFindsTheNearestSample() {
        val p = profile(1.0, 2.0, 3.0)
        assertEquals(2.0, p.at(30.0)!!.elevationMeters, 1e-9)
        assertEquals(3.0, p.at(40.0)!!.elevationMeters, 1e-9)
        assertEquals(3.0, p.at(1_000.0)!!.elevationMeters, 1e-9)
        assertNull(ElevationProfile(emptyList()).at(0.0))
    }

    @Test
    fun positionsAreEvenlySpacedAndKeepBothEnds() {
        val line = listOf(GeoPoint(40.0, -105.0), GeoPoint(40.0, -104.99), GeoPoint(40.01, -104.99))
        val total = line.zipWithNext { a, b -> distanceMeters(a, b) }.sum()
        val samples = ProfileSampling.positions(line)
        assertEquals(line.first(), samples.first().second)
        assertEquals(total, samples.last().first, 1e-6)
        assertEquals(line.last().latitude, samples.last().second.latitude, 1e-9)
        val steps = samples.zipWithNext { a, b -> b.first - a.first }
        steps.forEach { assertEquals(steps.first(), it, 1e-6) }
        assert(steps.first() <= ProfileSampling.SPACING_METERS)
        // Points lie on the line: walking between them adds up to its length, less the corner they cut.
        assertEquals(total, samples.zipWithNext { a, b -> distanceMeters(a.second, b.second) }.sum(), 10.0)
    }

    @Test
    fun positionsAreCappedForLongLines() {
        val line = listOf(GeoPoint(35.0, -110.0), GeoPoint(40.0, -110.0))
        assertEquals(ProfileSampling.MAX_SAMPLES, ProfileSampling.positions(line).size)
    }

    @Test
    fun pixelMatchesWebMercator() {
        val (x, y) = ProfileSampling.pixel(GeoPoint(0.0, 0.0), 1)
        assertEquals(256.0, x, 1e-9)
        assertEquals(256.0, y, 1e-9)
        // Boulder at z13 lies in tile 1700/3100.
        val (bx, by) = ProfileSampling.pixel(GeoPoint(40.015, -105.27), 13)
        assertEquals(1700, (bx / 256).toInt())
        assertEquals(3100, (by / 256).toInt())
    }

    @Test
    fun hikeClimbAndOpenStreetMapLinks() {
        val line = Trail(
            id = "r12345", name = "Out and back", lengthMeters = 5_000.0, ascentMeters = 600.0, descentMeters = 50.0,
            shape = TrailShape.OUT_AND_BACK, difficulty = Difficulty.HARD, start = GeoPoint(40.0, -105.0),
            bounds = BoundingBox(40.0, -105.0, 40.1, -104.9), updatedAt = Instant.EPOCH,
        )
        assertEquals(650.0, line.hikeAscentMeters, 1e-9)
        assertEquals(10_000.0, line.hikeLengthMeters, 1e-9)
        assertEquals("https://www.openstreetmap.org/relation/12345", line.openStreetMapUrl)
        val loop = line.copy(id = "w77", shape = TrailShape.LOOP, descentMeters = 600.0)
        assertEquals(600.0, loop.hikeAscentMeters, 1e-9)
        assertEquals(5_000.0, loop.hikeLengthMeters, 1e-9)
        assertEquals("https://www.openstreetmap.org/way/77", loop.openStreetMapUrl)
        assertNull(loop.copy(id = "x1").openStreetMapUrl)
    }
}
