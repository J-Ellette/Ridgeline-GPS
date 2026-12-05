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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FollowingTest {
    // A straight line due north from Boulder, 2 km long, a point every 100 m.
    private val start = GeoPoint(40.0, -105.3)
    private val metersPerDegLat = 111_195.0
    private fun north(m: Double, east: Double = 0.0) =
        GeoPoint(start.latitude + m / metersPerDegLat, start.longitude + east / (metersPerDegLat * kotlin.math.cos(Math.toRadians(40.0))))
    private val line = (0..20).map { north(it * 100.0) }

    /** Out 1 km and back the same way. */
    private val outAndBack = (0..10).map { north(it * 100.0) } + (9 downTo 0).map { north(it * 100.0) }

    @Test
    fun aPositionIsMatchedAlongTheLineAndOffIt() {
        val t = LineTracker(line)
        val m = t.update(north(500.0, east = 30.0))
        assertEquals(500.0, m.alongMeters, 2.0)
        assertEquals(30.0, m.offMeters, 1.0)
        assertEquals(2000.0, t.lengthMeters, 2.0)
    }

    @Test
    fun onAnOutAndBackTheWayBackIsCountedOnlyAfterTheTurn() {
        val t = LineTracker(outAndBack)
        // Walking out: matched on the way out, though the way back is just as near.
        for (m in listOf(100.0, 300.0, 500.0, 700.0)) assertEquals(m, t.update(north(m)).alongMeters, 2.0)
        // Out to the turn and back down: now on the way back.
        for (m in listOf(900.0, 1000.0)) t.update(north(m))
        val back = t.update(north(800.0))
        assertEquals(1200.0, back.alongMeters, 2.0)
        assertEquals(1600.0, t.update(north(400.0)).alongMeters, 2.0)
    }

    @Test
    fun startingPartWayAlongJumpsToWhereTheHikerIs() {
        val t = LineTracker(line)
        assertEquals(1500.0, t.update(north(1500.0, east = 5.0)).alongMeters, 2.0)
    }

    @Test
    fun aShortcutJumpsAheadWhenTheLineIsClearlyNearerThere() {
        // A U: 1 km north, 200 m east, 1 km south. Cutting straight across from the start to the far leg.
        val u = (0..10).map { north(it * 100.0) } + listOf(north(1000.0, 100.0)) + (10 downTo 0).map { north(it * 100.0, 200.0) }
        val t = LineTracker(u)
        t.update(north(0.0))
        val m = t.update(north(0.0, east = 195.0))
        assertTrue("jumped to the far leg, got ${m.alongMeters}", m.alongMeters > 2100)
    }

    @Test
    fun offRouteNeedsTheDistanceForTheWholeDelay() {
        val monitor = OffRouteMonitor(OffRouteSettings(distanceMeters = 50, delaySeconds = 30))
        assertNull(monitor.update(80.0, 5f, 0))
        assertNull(monitor.update(80.0, 5f, 29_000))
        assertEquals(OffRouteMonitor.Event.OFF_ROUTE, monitor.update(80.0, 5f, 30_000))
        assertTrue(monitor.offRoute)
        // Only once.
        assertNull(monitor.update(90.0, 5f, 31_000))
    }

    @Test
    fun comingBackBrieflyRestartsTheDelay() {
        val monitor = OffRouteMonitor(OffRouteSettings(distanceMeters = 50, delaySeconds = 30))
        monitor.update(80.0, 5f, 0)
        monitor.update(20.0, 5f, 20_000)
        assertNull(monitor.update(80.0, 5f, 40_000))
        assertNull(monitor.update(80.0, 5f, 60_000))
        assertEquals(OffRouteMonitor.Event.OFF_ROUTE, monitor.update(80.0, 5f, 70_000))
    }

    @Test
    fun backOnRouteNeedsToBeWellInsideTheCorridor() {
        val monitor = OffRouteMonitor(OffRouteSettings(distanceMeters = 50, delaySeconds = 10))
        monitor.update(100.0, 5f, 0)
        monitor.update(100.0, 5f, 10_000)
        assertTrue(monitor.offRoute)
        // 40 m is inside 50 m but not inside 60% of it: still off.
        assertNull(monitor.update(40.0, 5f, 11_000))
        assertNull(monitor.update(40.0, 5f, 20_000))
        assertNull(monitor.update(10.0, 5f, 21_000))
        assertEquals(OffRouteMonitor.Event.BACK_ON_ROUTE, monitor.update(10.0, 5f, 26_000))
        assertFalse(monitor.offRoute)
    }

    @Test
    fun vagueFixesDontCount() {
        val monitor = OffRouteMonitor(OffRouteSettings(distanceMeters = 50, delaySeconds = 10))
        assertNull(monitor.update(200.0, 80f, 0))
        assertNull(monitor.update(200.0, 80f, 60_000))
        assertFalse(monitor.offRoute)
    }

    @Test
    fun aFlatLineTakesItsLengthAtThePace() {
        val table = TimeTable(4_000.0, null, HikingPace.AVERAGE)
        assertEquals(3600.0, table.secondsBetween(0.0), 1.0)
        assertEquals(1800.0, table.secondsBetween(2_000.0), 1.0)
    }

    @Test
    fun climbingTakesLongerThanTheFlat() {
        // 2 km climbing 300 m.
        val profile = ElevationProfile((0..40).map { i -> ProfilePoint(i * 50.0, north(i * 50.0), 2000.0 + i * 7.5) })
        val up = TimeTable(2_000.0, profile, HikingPace.AVERAGE).secondsBetween(0.0)
        assertTrue("climbing took $up s", up > 1800 * 1.4)
    }

    private val target = FollowTarget(FollowKind.ROUTE, "1", "Test route")
    private val t0 = Instant.parse("2026-12-04T15:00:00Z")

    @Test
    fun followingGivesWhatsLeftTheNextWaypointAndAnEta() {
        val follower = Follower(target, line, listOf(NamedPoint("Spring", north(1200.0, 20.0))), OffRouteSettings(), HikingPace.AVERAGE)
        val (g, event) = follower.update(north(400.0), 5f, t0, 0)
        assertNull(event)
        assertEquals(1600.0, g.remainingMeters, 2.0)
        assertEquals("Spring", g.next?.name)
        assertEquals(800.0, g.nextMeters!!, 3.0)
        // 1.6 km at 4 km/h is 24 minutes.
        assertEquals(24.0, g.remainingTime!!.toMinutes().toDouble(), 1.0)
        assertEquals(t0.plus(g.remainingTime), g.eta)
        assertNull(g.bearingDegrees)
        // Past the spring, the finish is next.
        val (later, _) = follower.update(north(1300.0), 5f, t0, 0)
        assertEquals(Follower.FINISH, later.next?.name)
    }

    @Test
    fun theEtaFollowsTheHikersOwnPace() {
        val follower = Follower(target, line, emptyList(), OffRouteSettings(), HikingPace.AVERAGE)
        follower.update(north(0.0), 5f, t0, 0)
        // 1 km took 30 minutes on the move, twice the planned 15.
        val (g, _) = follower.update(north(1000.0), 5f, t0.plusSeconds(1800), 1_800_000)
        assertEquals(30.0, g.remainingTime!!.toMinutes().toDouble(), 1.0)
    }

    @Test
    fun walking100MetresOffTheLineAlertsAfterTheDelayAndPointsBack() {
        val follower = Follower(target, line, emptyList(), OffRouteSettings(distanceMeters = 50, delaySeconds = 30), HikingPace.AVERAGE)
        follower.update(north(500.0), 5f, t0, 0)
        var alertAt: Long? = null
        var last: Guidance? = null
        for (s in 0..40L step 5) {
            val (g, event) = follower.update(north(500.0, east = 100.0), 5f, t0.plusSeconds(10 + s), 0)
            last = g
            if (event == OffRouteMonitor.Event.OFF_ROUTE) {
                alertAt = s
                break
            }
        }
        assertEquals(30L, alertAt)
        assertTrue(last!!.offRoute)
        // The line is to the west.
        assertEquals(270.0, last.bearingDegrees!!, 2.0)
        assertEquals(100.0, last.offMeters, 2.0)
        val (back, event) = follower.update(north(520.0), 5f, t0.plusSeconds(100), 0)
        assertNull(event)
        assertTrue(back.offRoute)
        assertEquals(OffRouteMonitor.Event.BACK_ON_ROUTE, follower.update(north(530.0), 5f, t0.plusSeconds(106), 0).event)
    }

    @Test
    fun farOffALineTheWayBackIsStraightToIt() {
        // A line running north-east, walked off due east: the nearest point is back to the north-west,
        // not the last place matched on the line.
        val ne = (0..20).map { north(it * 70.7, east = it * 70.7) }
        val follower = Follower(target, ne, emptyList(), OffRouteSettings(), HikingPace.AVERAGE)
        follower.update(north(707.0, 707.0), 5f, t0, 0)
        var g: Guidance? = null
        for (step in 1..12) g = follower.update(north(707.0, 707.0 + step * 10.0), 5f, t0.plusSeconds(step * 8L), 0).guidance
        assertEquals(315.0, g!!.bearingDegrees!!, 2.0)
        assertEquals(120.0 * kotlin.math.sqrt(0.5), g.offMeters, 2.0)
    }

    @Test
    fun arrivingAtTheEnd() {
        val follower = Follower(target, line, emptyList(), OffRouteSettings(), HikingPace.AVERAGE)
        follower.update(north(1900.0), 5f, t0, 0)
        val (g, _) = follower.update(north(1990.0), 5f, t0, 0)
        assertTrue(g.arrived)
        assertNull(g.next)
    }

    @Test
    fun goingToAPointGivesBearingAndDistance() {
        val point = north(500.0, east = 500.0)
        val follower = Follower(FollowTarget(FollowKind.POINT, "", "Car", point = point), emptyList(), emptyList(), OffRouteSettings(), HikingPace.AVERAGE)
        val (g, event) = follower.update(start, 5f, t0, 0)
        assertNull(event)
        assertEquals(707.0, g.remainingMeters, 3.0)
        assertEquals(45.0, g.bearingDegrees!!, 1.0)
        assertNotNull(g.eta)
        val (closer, _) = follower.update(north(250.0, 250.0), 5f, t0, 0)
        assertEquals(0.5f, closer.progress, 0.02f)
        assertTrue(follower.update(north(495.0, 495.0), 5f, t0, 0).guidance.arrived)
    }

    @Test
    fun alertsCanBeSwitchedOff() {
        val follower = Follower(target, line, emptyList(), OffRouteSettings(enabled = false, delaySeconds = 10), HikingPace.AVERAGE)
        for (s in 0..60L step 10) assertNull(follower.update(north(500.0, 300.0), 5f, t0.plusSeconds(s), 0).event)
        assertFalse(follower.update(north(500.0, 300.0), 5f, t0.plus(Duration.ofMinutes(2)), 0).guidance.offRoute)
    }
}
