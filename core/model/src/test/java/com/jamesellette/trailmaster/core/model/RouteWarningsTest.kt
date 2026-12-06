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

class RouteWarningsTest {
    @Test
    fun tagsBecomeHazards() {
        assertEquals(listOf(RouteHazard.SCRAMBLE to 4), WayFlags.hazardsOf("highway=path sac_scale=alpine_hiking surface=rock"))
        // T2 is an ordinary mountain path.
        assertEquals(emptyList<Pair<RouteHazard, Int?>>(), WayFlags.hazardsOf("highway=path sac_scale=mountain_hiking"))
        assertEquals(listOf(RouteHazard.FAINT_PATH to null), WayFlags.hazardsOf("highway=path trail_visibility=bad"))
        assertEquals(emptyList<Pair<RouteHazard, Int?>>(), WayFlags.hazardsOf("highway=path trail_visibility=intermediate"))
        assertEquals(listOf(RouteHazard.VIA_FERRATA to null, RouteHazard.FORD to null), WayFlags.hazardsOf("highway=via_ferrata ford=yes"))
        assertEquals(emptyList<Pair<RouteHazard, Int?>>(), WayFlags.hazardsOf(null))
    }

    @Test
    fun runsCoverTheNodesEitherSide() {
        val tags = listOf(null, "highway=path", "highway=path sac_scale=demanding_mountain_hiking", "highway=path sac_scale=demanding_mountain_hiking", "highway=path", "highway=path ford=yes")
        // The scramble is the ways reaching nodes 2 and 3: from node 1 to node 3. The ford reaches node 5.
        assertEquals(
            listOf(LegFlag(RouteHazard.SCRAMBLE, 1, 3, 3), LegFlag(RouteHazard.FORD, 4, 5)),
            WayFlags.runs(tags),
        )
    }

    @Test
    fun flagsSurviveTheDatabaseAndReversing() {
        val flags = listOf(LegFlag(RouteHazard.SCRAMBLE, 1, 3, 4), LegFlag(RouteHazard.FORD, 4, 5))
        assertEquals(flags, WayFlags.decode(WayFlags.encode(flags)))
        assertEquals(null, WayFlags.encode(emptyList()))
        assertEquals(emptyList<LegFlag>(), WayFlags.decode("NEW_THING:1:2:;garbage"))
        // Six points walked back: node 5 becomes node 0.
        assertEquals(listOf(LegFlag(RouteHazard.FORD, 0, 1), LegFlag(RouteHazard.SCRAMBLE, 2, 4, 4)), WayFlags.reversed(flags, 6))
    }

    /** Points every 100 m north from 40 N. */
    private fun north(from: Int, to: Int) = (from..to).map { GeoPoint(40.0 + it * 100.0 / 111_320.0, -105.3) }

    @Test
    fun warningsAreListedWithDistancesAlongTheRoute() {
        val legA = PlannedLeg(RoutingMode.SNAP_TO_TRAILS, north(0, 5), LegSource.ROUTED, listOf(LegFlag(RouteHazard.SCRAMBLE, 2, 4, 4)))
        val legB = PlannedLeg(RoutingMode.SNAP_TO_TRAILS, north(5, 10), LegSource.ROUTED, listOf(LegFlag(RouteHazard.FAINT_PATH, 1, 2)))
        val draft = RouteDraft(listOf(legA.points.first(), legA.points.last(), legB.points.last()), listOf(legA, legB))
        // A crossing 10 m off the line at 850 m, and one 200 m away that isn't on it.
        val crossing = GeoPoint(40.0 + 850.0 / 111_320.0, -105.3 + 10.0 / 85_000.0)
        val far = GeoPoint(40.0 + 300.0 / 111_320.0, -105.3 + 200.0 / 85_000.0)
        val warnings = RouteWarnings.find(draft, profile = null, crossings = listOf(crossing, far))
        assertEquals(listOf(RouteHazard.SCRAMBLE, RouteHazard.FAINT_PATH, RouteHazard.STREAM_CROSSING), warnings.map { it.hazard })
        assertEquals(200.0, warnings[0].fromMeters, 1.0)
        assertEquals(400.0, warnings[0].toMeters, 1.0)
        assertEquals(4, warnings[0].grade)
        // The second leg's flag counts from the route's start, not the leg's.
        assertEquals(600.0, warnings[1].fromMeters, 1.0)
        assertEquals(850.0, warnings[2].fromMeters, 15.0)
    }

    @Test
    fun theSameHazardAcrossALegJoinIsOneSection() {
        val legA = PlannedLeg(RoutingMode.SNAP_TO_TRAILS, north(0, 5), LegSource.ROUTED, listOf(LegFlag(RouteHazard.SCRAMBLE, 3, 5, 3)))
        val legB = PlannedLeg(RoutingMode.SNAP_TO_TRAILS, north(5, 10), LegSource.ROUTED, listOf(LegFlag(RouteHazard.SCRAMBLE, 0, 2, 3)))
        val draft = RouteDraft(listOf(legA.points.first(), legA.points.last(), legB.points.last()), listOf(legA, legB))
        val warnings = RouteWarnings.find(draft, null, emptyList())
        assertEquals(1, warnings.size)
        assertEquals(300.0, warnings[0].fromMeters, 1.0)
        assertEquals(700.0, warnings[0].toMeters, 1.0)
    }

    @Test
    fun veryLongSteepPitchesComeFromTheProfile() {
        // 500 m flat, 200 m at 40%, 500 m flat.
        val profile = ElevationProfile(
            (0..48).map { k ->
                val d = k * 25.0
                val e = when {
                    d < 500 -> 2000.0
                    d < 700 -> 2000.0 + (d - 500) * 0.4
                    else -> 2080.0
                }
                ProfilePoint(d, GeoPoint(40.0 + d / 111_320.0, -105.3), e)
            },
        )
        val draft = RouteDraft(listOf(profile.points.first().point, profile.points.last().point), listOf(PlannedLeg.straight(profile.points.first().point, profile.points.last().point, RoutingMode.STRAIGHT_LINE)))
        val steep = RouteWarnings.find(draft, profile, emptyList()).single()
        assertEquals(RouteHazard.STEEP, steep.hazard)
        assertTrue(steep.fromMeters in 450.0..550.0)
        assertEquals(40.0, steep.steepestPercent!!, 1.0)
        // An easy route has nothing to say.
        val flat = ElevationProfile(profile.points.map { it.copy(elevationMeters = 2000.0) })
        assertTrue(RouteWarnings.find(draft, flat, emptyList()).isEmpty())
    }

    @Test
    fun avalancheTerrainInTheSnowSeasonOnly() {
        // A flat line past a 100 m stretch of 34° slope beside it, and a single steep sample (a road cut) later.
        val profile = ElevationProfile(
            (0..40).map { k ->
                val d = k * 25.0
                val slope = when {
                    d in 300.0..400.0 -> 34.0
                    d == 700.0 -> 41.0
                    else -> 12.0
                }
                ProfilePoint(d, GeoPoint(40.0 + d / 111_320.0, -105.3), 3000.0, slope)
            },
        )
        val draft = RouteDraft(listOf(profile.points.first().point, profile.points.last().point), listOf(PlannedLeg.straight(profile.points.first().point, profile.points.last().point, RoutingMode.STRAIGHT_LINE)))
        val found = RouteWarnings.find(draft, profile, emptyList(), avalancheTerrain = true).single()
        assertEquals(RouteHazard.AVALANCHE_TERRAIN, found.hazard)
        assertEquals(300.0, found.fromMeters, 0.1)
        assertEquals(400.0, found.toMeters, 0.1)
        assertEquals(34.0, found.steepestDegrees!!, 0.01)
        // Out of season, or with no slopes measured, nothing.
        assertTrue(RouteWarnings.find(draft, profile, emptyList()).isEmpty())
        val unmeasured = ElevationProfile(profile.points.map { it.copy(slopeDegrees = null) })
        assertTrue(RouteWarnings.find(draft, unmeasured, emptyList(), avalancheTerrain = true).isEmpty())
        assertTrue(RouteWarnings.avalancheSeason(1) && RouteWarnings.avalancheSeason(11) && RouteWarnings.avalancheSeason(5))
        assertTrue(!RouteWarnings.avalancheSeason(7) && !RouteWarnings.avalancheSeason(9))
    }
}
