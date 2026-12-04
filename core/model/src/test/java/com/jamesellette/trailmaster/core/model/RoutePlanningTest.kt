/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutePlanningTest {
    private val a = GeoPoint(40.00, -105.30)
    private val b = GeoPoint(40.01, -105.29)
    private val c = GeoPoint(40.02, -105.28)
    private val d = GeoPoint(40.03, -105.27)

    @Test
    fun tileNamesFollowBRoutersSouthWestCorners() {
        assertEquals("W110_N40", RoutingTiles.nameAt(GeoPoint(40.02, -105.29)))
        assertEquals("W110_N35", RoutingTiles.nameAt(GeoPoint(39.99, -105.29)))
        assertEquals("W70_N40", RoutingTiles.nameAt(GeoPoint(44.35, -68.2)))
        assertEquals("E0_N50", RoutingTiles.nameAt(GeoPoint(51.5, 0.1)))
        assertEquals("W5_N50", RoutingTiles.nameAt(GeoPoint(51.5, -0.1)))
        assertEquals("E175_N50", RoutingTiles.nameAt(GeoPoint(52.0, 179.9)))
        assertEquals("W160_N20", RoutingTiles.nameAt(GeoPoint(21.3, -157.8)))
        assertEquals("E145_S40", RoutingTiles.nameAt(GeoPoint(-37.8, 145.0)))
    }

    @Test
    fun aLegNearATileEdgeNeedsBothTiles() {
        // Chautauqua sits just south of 40 N: a leg there reaches into both tiles' data.
        assertEquals(setOf("W110_N40", "W110_N35"), RoutingTiles.forLeg(GeoPoint(39.998, -105.28), GeoPoint(40.01, -105.29)))
        assertEquals(setOf("W110_N40"), RoutingTiles.forLeg(GeoPoint(42.0, -107.0), GeoPoint(42.1, -107.1)))
        assertEquals(
            setOf("W110_N35", "W105_N35", "W110_N40", "W105_N40"),
            RoutingTiles.forBounds(BoundingBox(39.0, -106.0, 41.0, -104.0)),
        )
    }

    @Test
    fun appendingMakesAPlaceholderInTheChosenMode() {
        val d1 = RouteDraft().append(a, RoutingMode.SNAP_TO_TRAILS)
        assertEquals(listOf(a), d1.points)
        assertTrue(d1.legs.isEmpty())
        val d2 = d1.append(b, RoutingMode.SNAP_TO_TRAILS).append(c, RoutingMode.STRAIGHT_LINE)
        assertEquals(listOf(LegSource.PLACEHOLDER, LegSource.STRAIGHT), d2.legs.map { it.source })
        assertEquals(listOf(0), d2.placeholders)
        assertEquals(listOf(a, b, c), d2.line)
    }

    @Test
    fun movingAWaypointRedrawsTheLegsEitherSide() {
        val routed = PlannedLeg(RoutingMode.SNAP_TO_TRAILS, listOf(a, GeoPoint(40.005, -105.3), b), LegSource.ROUTED)
        val draft = RouteDraft(listOf(a, b, c, d), listOf(routed, PlannedLeg.straight(b, c, RoutingMode.SNAP_TO_ROADS), routed.copy(points = listOf(c, d))))
        val moved = draft.move(1, GeoPoint(40.011, -105.291))
        assertEquals(LegSource.PLACEHOLDER, moved.legs[0].source)
        assertEquals(RoutingMode.SNAP_TO_ROADS, moved.legs[1].mode)
        assertEquals(LegSource.ROUTED, moved.legs[2].source)
    }

    @Test
    fun deletingJoinsTheLegsOrDropsAnEnd() {
        val draft = RouteDraft().append(a, RoutingMode.SNAP_TO_TRAILS).append(b, RoutingMode.SNAP_TO_TRAILS)
            .append(c, RoutingMode.STRAIGHT_LINE).append(d, RoutingMode.SNAP_TO_ROADS)
        val middle = draft.delete(1)
        assertEquals(listOf(a, c, d), middle.points)
        assertEquals(listOf(RoutingMode.SNAP_TO_TRAILS, RoutingMode.SNAP_TO_ROADS), middle.legs.map { it.mode })
        assertEquals(listOf(a, c), middle.legs[0].points)
        assertEquals(listOf(b, c, d), draft.delete(0).points)
        assertEquals(2, draft.delete(0).legs.size)
        assertEquals(listOf(a, b, c), draft.delete(3).points)
        assertEquals(RouteDraft(), RouteDraft().append(a, RoutingMode.SNAP_TO_TRAILS).delete(0))
    }

    @Test
    fun aRoutedLegIsKeptOnlyIfItsWaypointsAreStillThere() {
        val draft = RouteDraft().append(a, RoutingMode.SNAP_TO_TRAILS).append(b, RoutingMode.SNAP_TO_TRAILS)
        val leg = PlannedLeg(RoutingMode.SNAP_TO_TRAILS, listOf(a, GeoPoint(40.004, -105.299), b), LegSource.ROUTED)
        assertEquals(leg, draft.withRoutedLeg(0, a, b, leg).legs[0])
        // The user moved b while the router was working: the result is stale.
        val moved = draft.move(1, c)
        assertSame(moved, moved.withRoutedLeg(0, a, b, leg))
        // Or switched the leg to another mode.
        val straight = draft.withLegMode(0, RoutingMode.STRAIGHT_LINE)
        assertSame(straight, straight.withRoutedLeg(0, a, b, leg))
    }

    @Test
    fun reversingFlipsPointsAndLegs() {
        val leg = PlannedLeg(RoutingMode.SNAP_TO_TRAILS, listOf(a, GeoPoint(40.004, -105.299), b), LegSource.ROUTED)
        val draft = RouteDraft(listOf(a, b, c), listOf(leg, PlannedLeg.straight(b, c, RoutingMode.STRAIGHT_LINE)))
        val r = draft.reversed()
        assertEquals(listOf(c, b, a), r.points)
        assertEquals(LegSource.STRAIGHT, r.legs[0].source)
        assertEquals(listOf(b, GeoPoint(40.004, -105.299), a), r.legs[1].points)
        assertEquals(draft.lengthMeters, r.lengthMeters, 1e-6)
    }

    @Test
    fun undoAndRedo() {
        val h = EditHistory(0)
        h.edit(1)
        h.edit(2)
        // A routed leg arriving isn't a step of its own.
        h.replace(3)
        assertTrue(h.canUndo)
        assertFalse(h.canRedo)
        assertEquals(1, h.undo())
        assertEquals(0, h.undo())
        assertEquals(0, h.undo())
        assertEquals(1, h.redo())
        h.edit(5)
        assertFalse(h.canRedo)
        assertEquals(5, h.current)
        // An edit that changes nothing isn't recorded.
        h.edit(5)
        assertEquals(1, h.undo())
    }

    @Test
    fun undoKeepsALimitedHistory() {
        val h = EditHistory(0, limit = 3)
        (1..10).forEach { h.edit(it) }
        repeat(10) { h.undo() }
        assertEquals(7, h.current)
    }

    private fun route(waypoints: List<Waypoint>, geometry: List<GeoPoint>) = Route(
        name = "R", routingMode = RoutingMode.SNAP_TO_TRAILS, geometry = geometry, waypoints = waypoints,
        createdAt = Instant.EPOCH, updatedAt = Instant.EPOCH,
    )

    @Test
    fun savedLegsComeBackAsTheyWere() {
        val draft = RouteDraft(listOf(a, b, c), listOf(
            PlannedLeg(RoutingMode.SNAP_TO_TRAILS, listOf(a, GeoPoint(40.004, -105.299), b), LegSource.ROUTED),
            PlannedLeg.straight(b, c, RoutingMode.STRAIGHT_LINE),
        ))
        val waypoints = RouteDrafts.waypoints(draft)
        assertNull(waypoints[0].leg)
        assertEquals(draft, RouteDrafts.of(route(waypoints, draft.line)))
    }

    @Test
    fun anOlderRouteIsCutAtItsWaypoints() {
        val line = listOf(a, GeoPoint(40.005, -105.295), b, GeoPoint(40.015, -105.285), c)
        val waypoints = listOf(a, b, c).mapIndexed { i, p -> Waypoint(order = i, point = p) }
        val draft = RouteDrafts.of(route(waypoints, line))
        assertEquals(listOf(a, b, c), draft.points)
        assertEquals(listOf(listOf(line[0], line[1], line[2]), listOf(line[2], line[3], line[4])), draft.legs.map { it.points })
        assertTrue(draft.legs.all { it.source == LegSource.ROUTED })
        // An imported line with no waypoints: its ends.
        val imported = RouteDrafts.of(route(emptyList(), line))
        assertEquals(listOf(a, c), imported.points)
        assertEquals(line, imported.line)
    }

    @Test
    fun elevationsSurviveTheLegEncoding() {
        val points = listOf(GeoPoint(40.0, -105.3, 1712.3), GeoPoint(40.001, -105.301, 1715.0), GeoPoint(40.002, -105.3, 1709.9))
        assertEquals(points, PolylineCodec.decodeWithElevation(PolylineCodec.encodeWithElevation(points)))
        // Without elevations it's an ordinary polyline, which the elevation reader also reads.
        val flat = points.map { GeoPoint(it.latitude, it.longitude) }
        assertEquals(PolylineCodec.encode(flat), PolylineCodec.encodeWithElevation(flat))
        assertEquals(flat, PolylineCodec.decodeWithElevation(PolylineCodec.encode(flat)))
    }

    /** A finger's line due north from [start]: a point every [stepM] metres for [lengthM]. */
    private fun northLine(start: GeoPoint, lengthM: Double, stepM: Double = 10.0): List<GeoPoint> =
        (0..(lengthM / stepM).toInt()).map { GeoPoint(start.latitude + it * stepM / 111_320.0, start.longitude) }

    @Test
    fun aSketchIsCutEveryFewHundredMetres() {
        val sketch = northLine(a, 1000.0)
        val cuts = Sketches.waypoints(sketch, spacing = 250.0)
        assertEquals(0, cuts.first())
        assertEquals(sketch.lastIndex, cuts.last())
        assertEquals(5, cuts.size) // 0, 250, 500, 750, 1000 m
        // A short tail joins the stretch before it rather than making a tiny leg.
        assertEquals(4, Sketches.waypoints(northLine(a, 800.0), spacing = 250.0).size)
        // A dab of the finger isn't a route.
        assertTrue(Sketches.waypoints(northLine(a, 15.0)).isEmpty())
    }

    @Test
    fun aRoutedStretchCountsOnlyIfItFollowsTheSketch() {
        val drawn = northLine(a, 500.0)
        // A trail 30 m east of where the finger went: it follows.
        val nearby = drawn.map { GeoPoint(it.latitude, it.longitude + 30.0 / 85_000.0) }
        assertTrue(Sketches.follows(nearby, drawn))
        // A road that swings 400 m out and back: it doesn't.
        val mid = GeoPoint(drawn[25].latitude, drawn[25].longitude + 400.0 / 85_000.0)
        assertFalse(Sketches.follows(listOf(drawn.first(), mid, drawn.last()), drawn))
    }

    @Test
    fun simplifyingKeepsTheCorners() {
        val corner = GeoPoint(40.01, -105.30)
        val line = northLine(a, 1113.0, 50.0).dropLast(1) + corner + (1..10).map { GeoPoint(40.01, -105.30 + it * 0.001) }
        val simple = Sketches.simplify(line, tolerance = 5.0)
        assertTrue(simple.size <= 4)
        assertTrue(simple.any { distanceMeters(it, corner) < 60 })
    }

    @Test
    fun aFreehandLegKeepsTheDrawnShape() {
        val bend = GeoPoint(40.005, -105.31)
        val draft = RouteDraft().append(a, RoutingMode.SNAP_TO_TRAILS).append(b, RoutingMode.SNAP_TO_TRAILS)
        val free = draft.withFreehandLeg(0, a, b, listOf(a, bend, b))
        assertEquals(PlannedLeg(RoutingMode.STRAIGHT_LINE, listOf(a, bend, b), LegSource.STRAIGHT), free.legs[0])
        assertTrue(free.placeholders.isEmpty())
        // Stale: b has moved.
        val moved = draft.move(1, c)
        assertSame(moved, moved.withFreehandLeg(0, a, b, listOf(a, bend, b)))
    }

    /** Points every 100 m north, as one routed leg with a scramble over points 3..6. */
    private fun longLeg() = PlannedLeg(
        RoutingMode.SNAP_TO_TRAILS,
        (0..10).map { GeoPoint(40.0 + it * 100.0 / 111_320.0, -105.3, 2000.0 + it) },
        LegSource.ROUTED,
        listOf(LegFlag(RouteHazard.SCRAMBLE, 3, 6, 3)),
    )

    @Test
    fun splittingALegKeepsItsShapeAndFlags() {
        val leg = longLeg()
        val draft = RouteDraft(listOf(leg.points.first(), leg.points.last()), listOf(leg))
        val (split, index) = draft.splitAt(450.0)
        assertEquals(1, index)
        assertEquals(3, split.points.size)
        assertEquals(2, split.legs.size)
        // The same line and length, with a waypoint 450 m along it.
        assertEquals(draft.lengthMeters, split.lengthMeters, 0.01)
        assertEquals(450.0, split.waypointMeters[1], 0.5)
        assertEquals(2004.5, split.points[1].elevationMeters!!, 0.01)
        assertEquals(listOf(LegSource.ROUTED, LegSource.ROUTED), split.legs.map { it.source })
        // The scramble (points 3..6) is cut at the new waypoint: 3..5 (p) on the first leg, 0..2 on the second.
        assertEquals(listOf(LegFlag(RouteHazard.SCRAMBLE, 3, 5, 3)), split.legs[0].flags)
        assertEquals(listOf(LegFlag(RouteHazard.SCRAMBLE, 0, 2, 3)), split.legs[1].flags)
        // The warnings find it in the same place as before.
        val before = RouteWarnings.find(draft, null, emptyList()).single()
        val after = RouteWarnings.find(split, null, emptyList()).single()
        assertEquals(before.fromMeters, after.fromMeters, 0.5)
        assertEquals(before.toMeters, after.toMeters, 0.5)
    }

    @Test
    fun splittingNearAWaypointUsesIt() {
        val leg = longLeg()
        val (split, _) = RouteDraft(listOf(leg.points.first(), leg.points.last()), listOf(leg)).splitAt(500.0)
        val (again, index) = split.splitAt(515.0)
        assertSame(split, again)
        assertEquals(1, index)
        assertEquals(split.legs[0].points + split.legs[1].points.drop(1), split.lineBetween(0, 2))
    }
}
