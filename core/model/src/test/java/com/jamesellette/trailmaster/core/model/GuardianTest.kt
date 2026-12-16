/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuardianTest {
    private val t0 = Instant.parse("2026-08-01T12:00:00Z")
    private fun later(hours: Long) = t0.plus(Duration.ofHours(hours))

    private fun warning(id: String, event: String = "Red Flag Warning", refs: List<String> = emptyList()) =
        GuardianWarning(id, event, "$event until tonight", "Somewhere", null, refs)

    private fun fire(id: String, acres: Double?) = GuardianFire(FirePerimeter(id, "Fire $id", acres, 0.0, null, listOf(listOf(GeoPoint(0.0, 0.0)))))

    /** A started memory with nothing told, as after the first check. */
    private val started = GuardianMemory(started = true)

    @Test
    fun firstCheck_tellsNothing_butRemembers() {
        val (notices, memory) = Guardian.decide(listOf(warning("a"), fire("f", 50.0)), GuardianMemory(), t0)
        assertTrue(notices.isEmpty())
        assertTrue(memory.started)
        val (again, _) = Guardian.decide(listOf(warning("a"), fire("f", 50.0)), memory, later(1))
        assertTrue(again.isEmpty())
    }

    @Test
    fun aWarning_isToldOnce_andItsUpdateIsNot() {
        val (first, m1) = Guardian.decide(listOf(warning("a")), started, t0)
        assertEquals(1, first.size)
        val (same, m2) = Guardian.decide(listOf(warning("a")), m1, later(1))
        assertTrue(same.isEmpty())
        // NWS updates get a new id and list the old one.
        val (update, _) = Guardian.decide(listOf(warning("b", refs = listOf("a"))), m2, later(2))
        assertTrue(update.isEmpty())
    }

    @Test
    fun aWatchUpgradedToAWarning_isTold() {
        val (_, m1) = Guardian.decide(listOf(warning("w", "Fire Weather Watch")), started, t0)
        val (upgrade, _) = Guardian.decide(listOf(warning("r", "Red Flag Warning", refs = listOf("w"))), m1, later(6))
        assertEquals(listOf("r"), upgrade.map { (it.report as GuardianWarning).id })
    }

    @Test
    fun aFire_isToldNew_thenOnlyWhenItGrowsAQuarterAndAHundredAcres() {
        val (new, m1) = Guardian.decide(listOf(fire("f", 400.0)), started, t0)
        assertEquals(1, new.size)
        assertFalse(new[0].growing)
        // 480 acres: 20% larger, not yet growing.
        val (small, m2) = Guardian.decide(listOf(fire("f", 480.0)), m1, later(1))
        assertTrue(small.isEmpty())
        val (grown, m3) = Guardian.decide(listOf(fire("f", 520.0)), m2, later(2))
        assertEquals(1, grown.size)
        assertTrue(grown[0].growing)
        // Told at 520 now: 600 isn't a quarter more.
        val (again, _) = Guardian.decide(listOf(fire("f", 600.0)), m3, later(3))
        assertTrue(again.isEmpty())
        // A tiny fire doubling from 10 to 20 acres isn't "growing" news.
        val (_, t1) = Guardian.decide(listOf(fire("g", 10.0)), started, t0)
        assertTrue(Guardian.decide(listOf(fire("g", 20.0)), t1, later(1)).first.isEmpty())
    }

    @Test
    fun hotspots_onlyTheNewOnesAreCounted() {
        val (first, m1) = Guardian.decide(listOf(GuardianHotspots(listOf("spot:1", "spot:2"), t0)), started, t0)
        assertEquals(2, first.single().newHotspots)
        val (same, m2) = Guardian.decide(listOf(GuardianHotspots(listOf("spot:1", "spot:2"), t0)), m1, later(1))
        assertTrue(same.isEmpty())
        val (more, _) = Guardian.decide(listOf(GuardianHotspots(listOf("spot:2", "spot:3"), t0)), m2, later(2))
        assertEquals(1, more.single().newHotspots)
    }

    @Test
    fun air_unhealthyIsTold_worseAgain_andTheSameOnlyAfterTwelveHours() {
        val (moderate, m0) = Guardian.decide(listOf(GuardianAir(AqiCategory.SENSITIVE, t0)), started, t0)
        assertTrue(moderate.isEmpty())
        val (bad, m1) = Guardian.decide(listOf(GuardianAir(AqiCategory.UNHEALTHY, t0)), m0, t0)
        assertEquals(1, bad.size)
        val (same, m2) = Guardian.decide(listOf(GuardianAir(AqiCategory.UNHEALTHY, t0)), m1, later(3))
        assertTrue(same.isEmpty())
        val (worse, m3) = Guardian.decide(listOf(GuardianAir(AqiCategory.VERY_UNHEALTHY, t0)), m2, later(4))
        assertEquals(1, worse.size)
        // Back to Unhealthy the same day: not news.
        val (down, m4) = Guardian.decide(listOf(GuardianAir(AqiCategory.UNHEALTHY, t0)), m3, later(6))
        assertTrue(down.isEmpty())
        val (nextDay, _) = Guardian.decide(listOf(GuardianAir(AqiCategory.UNHEALTHY, t0)), m4, later(17))
        assertEquals(1, nextDay.size)
    }

    @Test
    fun floods_toldWhenTheyRise_andAgainAfterTheyveGoneForADay() {
        fun flood(c: FloodCategory) = GuardianFlood("ABCD1", "Some River", c, 12.0, t0)
        val (minor, m1) = Guardian.decide(listOf(flood(FloodCategory.MINOR)), started, t0)
        assertEquals(1, minor.size)
        val (moderate, m2) = Guardian.decide(listOf(flood(FloodCategory.MODERATE)), m1, later(1))
        assertEquals(1, moderate.size)
        val (falling, m3) = Guardian.decide(listOf(flood(FloodCategory.MINOR)), m2, later(2))
        assertTrue(falling.isEmpty())
        // Receded (not in the feed) for over a day, then floods again.
        val (_, m4) = Guardian.decide(emptyList(), m3, later(30))
        val (again, _) = Guardian.decide(listOf(flood(FloodCategory.MINOR)), m4, later(31))
        assertEquals(1, again.size)
    }

    @Test
    fun area_samplesBoundsAndReach() {
        val center = GeoPoint(38.58, -121.49)
        val area = GuardianArea(center, 25 * GuardianSettings.METERS_PER_MILE)
        val samples = area.samples()
        assertEquals(17, samples.size)
        assertTrue(samples.all { distanceMeters(center, it) <= area.radiusMeters + 1 })
        val b = area.bounds
        assertTrue(b.north > center.latitude && b.south < center.latitude && b.east > center.longitude && b.west < center.longitude)
        // A square 30 miles east reaches the 25-mile area only if its edge comes within 25 miles.
        fun square(milesEast: Double): List<List<GeoPoint>> {
            val c = LoopPlanning.destination(center, milesEast * GuardianSettings.METERS_PER_MILE, 90.0)
            val d = 0.02
            return listOf(listOf(GeoPoint(c.latitude - d, c.longitude - d), GeoPoint(c.latitude - d, c.longitude + d), GeoPoint(c.latitude + d, c.longitude + d), GeoPoint(c.latitude + d, c.longitude - d), GeoPoint(c.latitude - d, c.longitude - d)))
        }
        assertTrue(area.reaches(square(20.0)))
        assertFalse(area.reaches(square(30.0)))
        // Inside a polygon is distance 0.
        assertEquals(0.0, Guardian.distance(center, listOf(listOf(GeoPoint(38.0, -122.0), GeoPoint(38.0, -121.0), GeoPoint(39.0, -121.0), GeoPoint(39.0, -122.0)))), 0.0)
    }

    @Test
    fun hotspots_lowConfidenceIsLeftOut() {
        fun spot(c: String?) = FireHotspot(GeoPoint(1.0, 1.0), t0, "NOAA-20", c, 1.0)
        assertFalse(Guardian.confident(spot("l")))
        assertFalse(Guardian.confident(spot("low")))
        assertFalse(Guardian.confident(spot("20")))
        assertTrue(Guardian.confident(spot("n")))
        assertTrue(Guardian.confident(spot("h")))
        assertTrue(Guardian.confident(spot("80")))
        assertTrue(Guardian.confident(spot(null)))
    }
}
