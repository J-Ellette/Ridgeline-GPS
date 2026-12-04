/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CaloriesTest {
    private val t0 = Instant.parse("2026-12-04T15:00:00Z")

    /** A walk north at [mps] for [minutes], a point a minute, climbing [climbPerMin] metres a minute. */
    private fun walk(mps: Double, minutes: Int, climbPerMin: Double = 0.0, segment: Int = 0, start: Instant = t0) = (0..minutes).map { i ->
        TrackPoint(
            recordingId = 1, timestamp = start.plusSeconds(i * 60L),
            point = GeoPoint(40.0 + i * mps * 60 / 111_195.0, -105.0, 1600.0 + i * climbPerMin), segment = segment,
        )
    }

    @Test
    fun flatWalkIsAboutThreeAndAHalfMets() {
        // 5 km/h on the flat for an hour, 70 kg: ACSM gives 11.83 ml/kg/min, ~248 kcal.
        val kcal = Calories.hiking(walk(5000.0 / 3600, 60), 70.0)
        assertEquals(248.5, kcal, 3.0)
    }

    @Test
    fun climbingCostsMoreAndDescentCountsAsFlat() {
        val flat = Calories.hiking(walk(1.0, 60), 70.0)
        val up = Calories.hiking(walk(1.0, 60, climbPerMin = 6.0), 70.0) // a 10% grade
        val down = Calories.hiking(walk(1.0, 60, climbPerMin = -6.0), 70.0)
        // VO2 rises by 1.8 × 60 × 0.1 = 10.8 ml/kg/min: 9.5 + 10.8 against 9.5.
        assertEquals(flat * (20.3 / 9.5), up, 3.0)
        assertEquals(flat, down, 0.5)
    }

    @Test
    fun stopsGapsAndCarsAreLeftOut() {
        val standing = (0..30).map { i -> TrackPoint(recordingId = 1, timestamp = t0.plusSeconds(i * 60L), point = GeoPoint(40.0, -105.0)) }
        assertEquals(0.0, Calories.hiking(standing, 70.0), 1e-9)
        val driving = walk(15.0, 10)
        assertEquals(0.0, Calories.hiking(driving, 70.0), 1e-9)
        // Two segments: the time between them isn't counted.
        val two = walk(1.0, 30) + walk(1.0, 30, segment = 1, start = t0.plusSeconds(7200))
        assertEquals(Calories.hiking(walk(1.0, 60), 70.0), Calories.hiking(two, 70.0), 2.0)
        assertTrue(Calories.hiking(walk(1.0, 30), 0.0) == 0.0)
    }
}
