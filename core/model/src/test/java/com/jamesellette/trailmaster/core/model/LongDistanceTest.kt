/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LongDistanceTest {
    /** A line north from [lat] for [km] kilometres. */
    private fun line(lat: Double, km: Double): List<GeoPoint> {
        val degrees = km * 1000 / 111_195.0
        return (0..10).map { GeoPoint(lat + degrees * it / 10, -110.0) }
    }

    /** Two 2 km sections: the first climbs 200 m, the second drops 50 m. Profile every 100 m. */
    private val route: LongDistanceRoute = run {
        val a = line(40.0, 2.0)
        val b = line(a.last().latitude, 2.0)
        fun len(l: List<GeoPoint>) = l.zipWithNext { p, q -> distanceMeters(p, q) }.sum()
        val up = (0..20).map { 1000.0 + it * 10 }
        val down = (0..20).map { 1200.0 - it * 2.5 }
        LongDistanceRoute(
            id = "test", name = "Test Trail", officialName = null,
            lengthMeters = len(a) + len(b), ascentMeters = 200.0, descentMeters = 50.0,
            bounds = BoundingBox(40.0, -110.0, b.last().latitude, -110.0), profileSpacingMeters = 100.0, agencyMatch = null,
            sections = listOf(
                RouteSection(0, "r1", "North Section A", len(a), 200.0, 0.0, 0.0, a, up),
                RouteSection(1, "r2", "North Section B", len(b), 0.0, 50.0, 0.0, b, down),
            ),
        )
    }

    @Test
    fun stagesStartAsTheSections() {
        val stages = Stages.of(route, StagePlan())
        assertEquals(listOf("North Section A", "North Section B"), stages.map { it.sectionName })
        assertEquals(200.0, stages[0].ascentMeters, 1.0)
        assertEquals(50.0, stages[1].descentMeters, 1.0)
        assertEquals(route.lengthMeters, stages.last().toMeters, 1e-6)
    }

    @Test
    fun reversingFlipsTheProfileAndTheStageOrder() {
        val forward = Stages.of(route, StagePlan())
        val back = Stages.of(route, Stages.reverse(StagePlan()))
        assertEquals(listOf("North Section B", "North Section A"), back.map { it.sectionName })
        // Walking north the route starts low and ends high; walking south it starts high.
        assertEquals(1000.0, route.profile.points.first().elevationMeters, 1e-6)
        assertEquals(1150.0, back.first().profile.points.first().elevationMeters, 1e-6)
        assertEquals(1000.0, back.last().profile.points.last().elevationMeters, 1e-6)
        // The climbs swap: what went up now comes down.
        assertEquals(forward[0].ascentMeters, back[1].descentMeters, 1.0)
        assertEquals(forward[1].descentMeters, back[0].ascentMeters, 1.0)
        assertEquals(0.0, back.first().fromMeters, 1e-6)
    }

    @Test
    fun splitAndMergeStages() {
        val split = Stages.splitInHalf(route, StagePlan(), 1)
        val stages = Stages.of(route, split)
        assertEquals(3, stages.size)
        assertNull(stages[0].sectionName)
        assertEquals(stages[0].lengthMeters, stages[1].lengthMeters, 1.0)
        assertEquals(100.0, stages[0].ascentMeters, 1.0)
        val merged = Stages.mergeWithNext(route, split, 1)
        assertEquals(listOf("North Section A", "North Section B"), Stages.of(route, merged).map { it.sectionName })
        val one = Stages.mergeWithNext(route, merged, 1)
        assertEquals(1, Stages.of(route, one).size)
        // Merging the last stage does nothing.
        assertEquals(one, Stages.mergeWithNext(route, one, 1))
    }

    @Test
    fun splittingWhileReversedCutsWhereTheHikerIs() {
        val plan = Stages.reverse(StagePlan(cuts = emptyList()))
        // 1 km into the southbound walk is 1 km from the northern end.
        val split = Stages.split(route, plan, 1000.0)
        assertEquals(route.lengthMeters - 1000.0, split.cuts!!.single(), 1e-6)
        val stages = Stages.of(route, split)
        assertEquals(1000.0, stages[0].lengthMeters, 1e-6)
        // Too close to an end or to another cut: unchanged.
        assertEquals(split, Stages.split(route, split, 1020.0))
        assertEquals(split, Stages.split(route, split, 10.0))
    }

    @Test
    fun linesAndProfilesFollowTheSections() {
        val p = route.profile
        assertEquals(route.lengthMeters, p.lengthMeters, 1e-6)
        assertEquals(1200.0, p.maxElevation, 1e-6)
        val firstHalf = route.lineBetween(0.0, route.sections[0].lengthMeters)
        assertEquals(40.0, firstHalf.first().latitude, 1e-9)
        assertEquals(route.sections[0].geometry.last().latitude, firstHalf.last().latitude, 1e-6)
        val middle = route.lineBetween(1000.0, 3000.0)
        assertTrue(middle.size > 2)
        assertEquals(2000.0, middle.zipWithNext { a, b -> distanceMeters(a, b) }.sum(), 5.0)
    }
}
