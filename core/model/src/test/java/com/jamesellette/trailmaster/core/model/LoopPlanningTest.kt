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

class LoopPlanningTest {
    private val home = GeoPoint(40.0, -105.25)

    @Test
    fun destinationGoesTheRightWay() {
        val north = LoopPlanning.destination(home, 1000.0, 0.0)
        assertEquals(1000.0, distanceMeters(home, north), 1.0)
        assertTrue(north.latitude > home.latitude)
        val east = LoopPlanning.destination(home, 1000.0, 90.0)
        assertTrue(east.longitude > home.longitude)
    }

    @Test
    fun aCircleLoopPassesThroughTheStart() {
        val points = LoopPlanning.circle(home, 6_000.0, bearingDegrees = 90.0, count = 4)
        assertEquals(4, points.size)
        // The polygon start → points → start is a little shorter than the circle.
        val ring = listOf(home) + points + home
        val length = ring.zipWithNext { a, b -> distanceMeters(a, b) }.sum()
        assertTrue("$length", length in 5_000.0..6_000.0)
        // The centre is east, so every point is east of home.
        assertTrue(points.all { it.longitude > home.longitude })
    }

    private fun trail(id: String, line: List<GeoPoint>) = Trail(
        id = id, name = id, lengthMeters = 0.0, ascentMeters = 0.0, descentMeters = 0.0, shape = TrailShape.POINT_TO_POINT,
        difficulty = Difficulty.EASY, start = line.first(), bounds = BoundingBox.of(line)!!, geometry = line, updatedAt = Instant.EPOCH,
    )

    /** A 3 km trail running north, [offsetMeters] east of home. */
    private fun northTrail(id: String, offsetMeters: Double) =
        trail(id, (0..30).map { LoopPlanning.destination(LoopPlanning.destination(home, offsetMeters, 90.0), it * 100.0 - 1500.0, 0.0) })

    @Test
    fun theNearestTrailWithinReachComesFirst() {
        val near = northTrail("near", 800.0)
        val far = northTrail("far", 3_000.0)
        val reach = LoopPlanning.trailsWithinReach(home, listOf(far, near), maxAccessMeters = 2_000.0)
        assertEquals(listOf("near"), reach.map { it.trail.id })
        assertEquals(800.0, reach.single().accessMeters, 10.0)
        assertEquals(1_500.0, reach.single().entryAlongMeters, 20.0)
    }

    @Test
    fun walkingAlongATrailTurnsAtItsEnd() {
        val line = northTrail("t", 500.0).geometry // 3 km
        val along = DayPlanning.cumulative(line)
        // From the middle, 1.2 km forward: points every 500 m, ending 1.2 km on.
        val forward = LoopPlanning.walkAlong(line, 1_500.0, 1_200.0, forward = true)
        assertEquals(3, forward.size)
        assertEquals(1_500.0 + 1_200.0, DayPlanning.locate(line, along, forward.last())!!.alongMeters, 20.0)
        // 2 km forward from the middle runs out at the end (1.5 km) and comes back 500 m.
        val bounce = LoopPlanning.walkAlong(line, 1_500.0, 2_000.0, forward = true)
        assertTrue(bounce.any { distanceMeters(it, line.last()) < 5 })
        assertEquals(2_500.0, DayPlanning.locate(line, along, bounce.last())!!.alongMeters, 20.0)
    }

    @Test
    fun walkingOneWayStopsAtTheTrailsEnd() {
        val line = northTrail("t", 500.0).geometry // 3 km
        val (points, went) = LoopPlanning.walkAlongOneWay(line, 1_500.0, 2_000.0, forward = true)
        assertEquals(1_500.0, went, 1.0)
        assertTrue(distanceMeters(points.last(), line.last()) < 5)
        assertEquals(1_500.0, LoopPlanning.roomAlong(line, 1_500.0, forward = false), 1.0)
    }

    @Test
    fun anOutAndBackIsRetracedARingIsNot() {
        val out = (0..40).map { LoopPlanning.destination(home, it * 50.0, 0.0) }
        val outAndBack = out + out.reversed().drop(1)
        assertTrue(LoopPlanning.retraced(outAndBack) > 0.8)
        val ring = listOf(home) + LoopPlanning.circle(home, 6_000.0, 90.0, count = 40) + home
        assertTrue(LoopPlanning.retraced(ring) < 0.05)
    }

    @Test
    fun theWayHomeBulgesToOneSide() {
        val far = LoopPlanning.destination(home, 2_000.0, 0.0) // due north
        // Heading home (south), right is west.
        val via = LoopPlanning.returnVia(far, home, side = 1, bulge = 0.3)
        assertTrue(via.longitude < home.longitude)
        assertEquals(600.0, distanceMeters(via, LoopPlanning.destination(home, 1_000.0, 0.0)), 5.0)
        assertEquals(listOf(home, far, home), LoopPlanning.closedAt(home, listOf(far)))
    }

    @Test
    fun deadEndSpursAreTrimmed() {
        // East 1 km, then a 300 m dead end north to the waypoint, back down, and on east 1 km.
        val a = home
        val junction = LoopPlanning.destination(a, 1_000.0, 90.0)
        val spurEnd = LoopPlanning.destination(junction, 300.0, 0.0)
        val b = LoopPlanning.destination(junction, 1_000.0, 90.0)
        fun line(from: GeoPoint, to: GeoPoint, n: Int) = (0..n).map { k ->
            GeoPoint(from.latitude + (to.latitude - from.latitude) * k / n, from.longitude + (to.longitude - from.longitude) * k / n)
        }
        val legIn = PlannedLeg(RoutingMode.SNAP_TO_TRAILS, line(a, junction, 10) + line(junction, spurEnd, 6).drop(1), LegSource.ROUTED)
        val legOut = PlannedLeg(RoutingMode.SNAP_TO_TRAILS, line(spurEnd, junction, 6) + line(junction, b, 10).drop(1), LegSource.ROUTED)
        val draft = RouteDraft(listOf(a, spurEnd, b), listOf(legIn, legOut))
        val trimmed = LoopPlanning.trimSpurs(draft)
        assertTrue(distanceMeters(trimmed.points[1], junction) < 5)
        assertEquals(draft.lengthMeters - 600.0, trimmed.lengthMeters, 10.0)
        assertEquals(a, trimmed.points.first())
        // A clean corner is left alone.
        val corner = RouteDraft(listOf(a, junction, b), listOf(PlannedLeg(RoutingMode.SNAP_TO_TRAILS, line(a, junction, 10), LegSource.ROUTED), PlannedLeg(RoutingMode.SNAP_TO_TRAILS, line(junction, b, 10), LegSource.ROUTED)))
        assertEquals(corner, LoopPlanning.trimSpurs(corner))
    }

    // --- Session 22B: a tapped path's pieces, as map tiles cut them ---------------------------------------

    private fun east(from: GeoPoint, meters: Double) = LoopPlanning.destination(from, meters, 90.0)

    @Test
    fun `pieces cut by tiles, overlapping at the edges, join into one line`() {
        val a = GeoPoint(36.137, -96.256)
        // Three pieces along an east-west path, each running 20 m into the next tile.
        val p1 = listOf(a, east(a, 500.0), east(a, 1020.0))
        val p2 = listOf(east(a, 1000.0), east(a, 1500.0), east(a, 2020.0))
        val p3 = listOf(east(a, 2000.0), east(a, 2600.0))
        val line = LoopPlanning.stitch(listOf(p3, p1, p2), near = east(a, 1200.0))
        assertEquals(a.latitude, line.first().latitude, 1e-9)
        assertEquals(east(a, 2600.0).longitude, line.last().longitude, 1e-9)
        assertEquals(2600.0, DayPlanning.cumulative(line).last(), 30.0)
        // Running one way: longitudes only increase.
        assertTrue(line.zipWithNext().all { (p, q) -> q.longitude > p.longitude })
    }

    @Test
    fun `a piece drawn the other way round is turned, and an unconnected one left out`() {
        val a = GeoPoint(36.137, -96.256)
        val p1 = listOf(a, east(a, 520.0))
        val p2 = listOf(east(a, 1000.0), east(a, 500.0)) // runs west
        val far = listOf(east(a, 5000.0), east(a, 5500.0))
        val line = LoopPlanning.stitch(listOf(p1, p2, far), near = a)
        assertEquals(1000.0, DayPlanning.cumulative(line).last(), 30.0)
        assertTrue(line.zipWithNext().all { (p, q) -> q.longitude > p.longitude })
        assertTrue(LoopPlanning.stitch(emptyList(), a).isEmpty())
    }

    @Test
    fun `age from birth year`() {
        assertEquals(40, BodyStats(birthYear = 1986).age(2026))
        assertEquals(null, BodyStats().age(2026))
        assertEquals(null, BodyStats(birthYear = 2030).age(2026))
        assertTrue(BodyStats().isEmpty)
    }
}
