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

class DayPlanningTest {
    /** A 30 km route north from 40 N with waypoints every 5 km, each leg routed. */
    private fun route(): RouteDraft {
        val pts = (0..300).map { GeoPoint(40.0 + it * 100.0 / 111_320.0, -105.3) }
        val wps = (0..6).map { pts[it * 50] }
        val legs = (0 until 6).map { k -> PlannedLeg(RoutingMode.SNAP_TO_TRAILS, pts.subList(k * 50, k * 50 + 51), LegSource.ROUTED) }
        return RouteDraft(wps, legs)
    }

    @Test
    fun daysRunBetweenTheirEnds() {
        val draft = route()
        val stages = DayPlanning.stages(draft, listOf(2, 4))
        assertEquals(listOf(0 to 2, 2 to 4, 4 to 6), stages.map { it.startWaypoint to it.endWaypoint })
        assertEquals(listOf("Day 1", "Day 2", "Day 3"), stages.map { it.name })
        val days = DayPlanning.days(draft, stages)
        days.forEach { assertEquals(10_000.0, it.lengthMeters, 20.0) }
        assertEquals(draft.line.size, days.sumOf { it.line.size } - 2) // the days share their end points
        // One day isn't a multi-day route.
        assertTrue(DayPlanning.stages(draft, emptyList()).isEmpty())
    }

    @Test
    fun aDayKeepsItsNameAndStopWhereItStillEnds() {
        val draft = route()
        val before = DayPlanning.stages(draft, listOf(2, 4)).map { if (it.endWaypoint == 4) it.copy(name = "To the lake", overnightPoiId = "n1") else it }
        // A waypoint is added on day 1: indexes shift, but day 2 still ends at the same place.
        val (split, _) = draft.splitAt(2_500.0)
        val after = DayPlanning.stages(split, listOf(3, 5), before, mapOf(before[1] to draft.points[4]))
        assertEquals("To the lake", after[1].name)
        assertEquals("n1", after[1].overnightPoiId)
        assertEquals("Day 1", after[0].name)
    }

    @Test
    fun evenSplitsPreferANearbyStop() {
        // Flat: three days of 10 km by distance; a shelter 800 m short of the first cut takes it.
        val cuts = DayPlanning.evenSplits(30_000.0, null, HikingPace.AVERAGE, 3, stops = listOf(9_200.0, 25_000.0))
        assertEquals(listOf(9_200.0, 20_000.0), cuts)
        // With a profile, a steep first half takes longer, so day 1 is shorter.
        val profile = ElevationProfile((0..1200).map { k ->
            val d = k * 25.0
            ProfilePoint(d, GeoPoint(40.0 + d / 111_320.0, -105.3), if (d < 15_000) 2000.0 + d * 0.15 else 4250.0)
        })
        val timed = DayPlanning.evenSplits(30_000.0, profile, HikingPace.AVERAGE, 2, emptyList())
        assertTrue("first day ends at ${timed.single()}", timed.single() < 15_000.0)
    }

    @Test
    fun locatingAStopAlongTheRoute() {
        val line = route().line
        val along = DayPlanning.cumulative(line)
        val shelter = GeoPoint(40.0 + 12_340.0 / 111_320.0, -105.3 + 120.0 / 85_000.0)
        val where = DayPlanning.locate(line, along, shelter)!!
        assertEquals(120.0, where.offMeters, 5.0)
        assertEquals(12_340.0, where.alongMeters, 60.0)
    }
}
