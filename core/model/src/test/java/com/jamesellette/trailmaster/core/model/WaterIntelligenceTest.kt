/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Instant
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WaterIntelligenceTest {
    private val now = Instant.parse("2026-12-23T12:00:00Z")
    private val origin = GeoPoint(40.0, -105.0)

    private fun point(meters: Double, off: Double = 0.0) =
        GeoPoint(origin.latitude + meters / 111_195.0, origin.longitude + off / (111_195.0 * kotlin.math.cos(Math.toRadians(origin.latitude))))

    private fun poi(id: String, at: Double, category: PoiCategory = PoiCategory.SPRING, off: Double = 0.0) =
        Poi(id, id, category, point(at, off), updatedAt = now.minusSeconds(86_400), seasonalNotes = if (id == "seasonal") "summer" else null)

    private fun route(length: Double) = WaterRoute.of(listOf(origin, point(length)), length)

    private fun report(id: String, poi: Poi, status: WaterStatus, ageDays: Long) =
        WaterReport(id, poi.id, poi.point, status, observedAt = now.minusSeconds(ageDays * 86_400), reportedAt = now.minusSeconds(ageDays * 86_400))

    @Test
    fun knownNinePointFourMileGapIncludesStartFinishAndInterpolatedClimb() {
        val gap = 9.4 * 1609.344
        val a = poi("A", 1000.0)
        val b = poi("B", 1000.0 + gap, PoiCategory.DRINKING_WATER)
        val length = 1000.0 + gap + 1000.0
        val route = route(length)
        val profile = ElevationProfile(listOf(
            ProfilePoint(0.0, origin, 100.0),
            ProfilePoint(5000.0, point(5000.0), 200.0),
            ProfilePoint(10000.0, point(10000.0), 100.0),
            ProfilePoint(length, point(length), 300.0),
        ))
        val result = WaterIntelligence.analyze(route, listOf(b, a), profile = profile, now = now)
        assertEquals(listOf("A", "B"), result.stops.map { it.poi.id })
        assertEquals(3, result.gaps.size)
        assertEquals(gap, result.longest!!.distanceMeters, 0.01)
        assertEquals("A", result.longest!!.from.name)
        assertEquals("B", result.longest!!.to.name)
        assertEquals(0.0, result.gaps.first().from.alongMeters, 0.01)
        assertEquals(length, result.gaps.last().to.alongMeters, 0.01)
        assertEquals(20.0, result.gaps.first().ascentMeters!!, 0.01)
        val endElevation = 100.0 + (1000.0 + gap - 10_000.0) / (length - 10_000.0) * 200.0
        assertEquals(80.0 + endElevation - 100.0, result.longest!!.ascentMeters!!, 0.01)
    }

    @Test
    fun offRouteDistanceDoesNotAddADetourAndFarWaterIsIgnored() {
        val route = route(4000.0)
        val near = poi("near", 2000.0, off = 120.0)
        val far = poi("far", 3000.0, off = 301.0)
        val result = WaterIntelligence.analyze(route, listOf(far, near), now = now)
        assertEquals(listOf("near"), result.stops.map { it.poi.id })
        assertEquals(120.0, result.stops.single().offMeters, 0.1)
        assertEquals(2000.0, result.stops.single().alongMeters, 0.1)
        result.gaps.forEach { assertEquals(2000.0, it.distanceMeters, 0.01) }
        assertTrue(result.gaps.all { it.ascentMeters == null })
    }

    @Test
    fun reversalAndOutAndBackKeepRepeatedVisitsInWalkingOrder() {
        val a = poi("A", 1000.0)
        val b = poi("B", 3000.0)
        val line = listOf(origin, point(4000.0), origin)
        val route = WaterRoute.of(line)
        val outAndBack = WaterIntelligence.analyze(route, listOf(a, b), now = now)
        assertEquals(listOf("A", "B", "B", "A"), outAndBack.stops.map { it.poi.id })
        listOf(1000.0, 3000.0, 5000.0, 7000.0).zip(outAndBack.stops).forEach { (expected, stop) -> assertEquals(expected, stop.alongMeters, 0.01) }
        val reverse = WaterIntelligence.analyze(WaterRoute.of(listOf(origin, point(4000.0))).reversed(), listOf(a, b), now = now)
        assertEquals(listOf("B", "A"), reverse.stops.map { it.poi.id })
        listOf(1000.0, 3000.0).zip(reverse.stops).forEach { (expected, stop) -> assertEquals(expected, stop.alongMeters, 0.01) }
        val turnaround = WaterIntelligence.analyze(route, listOf(poi("turn", 4000.0)), now = now)
        assertEquals(1, turnaround.stops.size)
        assertEquals(4000.0, turnaround.stops.single().alongMeters, 0.01)
    }

    @Test
    fun stagesUseTheirOwnBoundariesAndWholeRouteHasNoFalseGapWithoutSources() {
        val route = route(10_000.0)
        val stages = listOf(WaterStage("One", 0.0, 4000.0), WaterStage("Two", 4000.0, 10_000.0))
        val source = poi("A", 1000.0)
        val result = WaterIntelligence.analyze(route, listOf(source), stages = stages, now = now)
        assertEquals(3000.0, result.stages[0].longest!!.distanceMeters, 0.01)
        assertEquals("A", result.stages[0].longest!!.from.name)
        assertEquals(6000.0, result.stages[1].longest!!.distanceMeters, 0.01)
        assertFalse(result.stages[1].hasMappedSources)
        val empty = WaterIntelligence.analyze(route, listOf(poi("crossing", 2000.0, PoiCategory.STREAM_CROSSING)), stages = stages, now = now)
        assertFalse(empty.hasMappedSources)
        assertTrue(empty.gaps.isEmpty())
        assertTrue(empty.stages.all { it.longest == null })
        assertEquals(1, empty.crossings.size)
    }

    @Test
    fun reportsAreRecentAndCrossingsAndGaugesAreSeparateEvidence() {
        val route = route(4000.0)
        val spring = poi("seasonal", 1000.0)
        val crossing = poi("crossing", 2500.0, PoiCategory.STREAM_CROSSING)
        val gauge = GaugeReading("site", "Gauge", 200.0, 12.0, null, now.minusSeconds(86_400), now)
        val result = WaterIntelligence.analyze(route, listOf(spring, crossing), listOf(
            report("old", spring, WaterStatus.DRY, 31),
            report("dry", spring, WaterStatus.DRY, 2),
            report("flow", spring, WaterStatus.FLOWING, 1),
        ), mapOf(crossing.id to gauge), now = now)
        assertEquals(listOf("flow", "dry"), result.stops.single().reports.map { it.id })
        assertEquals("summer", result.stops.single().poi.seasonalNotes)
        assertEquals(WaterKind.GAUGE, result.crossings.single().kind)
        assertEquals(gauge, result.crossings.single().gauge)
        assertEquals(3000.0, result.longest!!.distanceMeters, 0.01)
        assertEquals("Finish", result.longest!!.to.name ?: "Finish")
    }

    @Test
    fun sectionLengthsDoNotInventAConnectionAcrossAGap() {
        val route = WaterRoute(listOf(
            WaterRoutePart(listOf(origin, point(1000.0)), 1200.0),
            WaterRoutePart(listOf(point(10_000.0), point(11_000.0)), 1200.0),
        ))
        val source = poi("A", 10_500.0)
        val result = WaterIntelligence.analyze(route, listOf(source), now = now)
        assertEquals(2400.0, result.lengthMeters, 0.01)
        assertEquals(1800.0, result.stops.single().alongMeters, 0.01)
        assertEquals(1800.0, result.longest!!.distanceMeters, 0.01)
        assertEquals(listOf("A"), result.stops.map { it.poi.id })
        assertTrue(WaterIntelligence.boxes(route).all { it.north - it.south <= 5 && it.east - it.west <= 5 })
    }

    @Test
    fun missingProfileNeverLooksLikeZeroClimb() {
        val route = route(4000.0)
        val source = poi("A", 1000.0)
        val result = WaterIntelligence.analyze(route, listOf(source), profile = ElevationProfile(listOf(ProfilePoint(0.0, origin, 10.0))), now = now)
        assertNull(result.gaps.first().ascentMeters)
        assertTrue(result.gaps.all { it.distanceMeters > 0 })
        assertTrue(abs(result.lengthMeters - 4000.0) < 0.01)
    }

    @Test
    fun profileScalesToKnownRouteLengthOnlyWhenBothEndsArePresent() {
        val route = route(4000.0)
        val source = poi("A", 1000.0)
        val profile = ElevationProfile(listOf(ProfilePoint(0.0, origin, 100.0), ProfilePoint(3800.0, point(4000.0), 200.0)))
        val scaled = WaterIntelligence.analyze(route, listOf(source), profile = profile, now = now)
        assertEquals(25.0, scaled.gaps.first().ascentMeters!!, 0.01)
        val missingEnd = ElevationProfile(listOf(ProfilePoint(0.0, origin, 100.0), ProfilePoint(3800.0, point(3800.0), 200.0)))
        val unscaled = WaterIntelligence.analyze(route, listOf(source), profile = missingEnd, now = now)
        assertNull(unscaled.gaps.last().ascentMeters)
    }

    @Test
    fun northernLongitudeCorridorStillIncludesThreeHundredMetres() {
        val start = GeoPoint(65.0, -150.0)
        val end = GeoPoint(65.0 + 4000.0 / 111_195.0, -150.0)
        val route = WaterRoute.of(listOf(start, end), 4000.0)
        val off = 290.0 / (111_195.0 * kotlin.math.cos(Math.toRadians(65.0)))
        val source = Poi("north", "North", PoiCategory.SPRING, GeoPoint(65.0 + 2000.0 / 111_195.0, -150.0 + off), updatedAt = now)
        val result = WaterIntelligence.analyze(route, listOf(source), now = now)
        assertEquals(290.0, result.stops.single().offMeters, 0.25)
        assertTrue(WaterIntelligence.boxes(route).any { source.point in it })
    }
}
