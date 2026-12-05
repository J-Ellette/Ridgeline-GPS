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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Session 20B: junction cues, difficult sections ahead and when they're announced. */
class NavigationCuesTest {
    private val start = GeoPoint(40.0, -105.0)
    private fun north(m: Double, east: Double = 0.0) = GeoPoint(
        start.latitude + m / 111_195.0,
        start.longitude + east / (111_195.0 * kotlin.math.cos(Math.toRadians(start.latitude))),
    )
    private val line = (0..20).map { north(it * 100.0) }
    private val target = FollowTarget(FollowKind.ROUTE, "1", "Test")
    private val t0 = Instant.parse("2026-12-05T15:00:00Z")

    private fun junction(command: Int, vararg alternatives: Pair<String?, Float>) = RawJunction(5, command, "highway=path", alternatives.toList())

    @Test
    fun realForksAreCued() {
        assertEquals(Turn.KEEP_LEFT, JunctionFilter.cue(junction(8, "highway=path" to 20f)))
        assertEquals(Turn.RIGHT, JunctionFilter.cue(junction(5, "highway=track" to 0f)))
    }

    @Test
    fun socialTrailsSpursAndPrivateWaysAreNotJunctions() {
        assertNull(JunctionFilter.cue(junction(8, "highway=path informal=yes" to 20f)))
        assertNull(JunctionFilter.cue(junction(5, "highway=path noexit=yes" to 0f)))
        assertNull(JunctionFilter.cue(junction(5, "highway=track access=private" to 0f)))
        assertNull(JunctionFilter.cue(junction(5, "highway=footway footway=sidewalk" to 0f)))
        // A private track the hiker may walk is a real way.
        assertEquals(Turn.RIGHT, JunctionFilter.cue(junction(5, "highway=track access=private foot=yes" to 0f)))
        // One real way among the trivial ones is enough.
        assertEquals(Turn.LEFT, JunctionFilter.cue(junction(2, "highway=path informal=yes" to 10f, "highway=path" to 60f)))
    }

    @Test
    fun straightOnIsCuedOnlyWhereItIsAChoice() {
        assertNull(JunctionFilter.cue(junction(1, "highway=path" to 85f)))
        assertEquals(Turn.STRAIGHT, JunctionFilter.cue(junction(1, "highway=path" to 18f)))
        // The end and roundabouts aren't junction cues.
        assertNull(JunctionFilter.cue(junction(100, "highway=path" to 18f)))
        assertNull(JunctionFilter.cue(junction(13, "highway=path" to 18f)))
    }

    @Test
    fun stretchesOverlapAndCoverTheLine() {
        val s = CueMatching.stretches(0.0, 2000.0, 2000.0)
        assertEquals(0.0, s.first().start, 0.0)
        assertEquals(2000.0, s.last().endInclusive, 0.0)
        s.zipWithNext { a, b -> assertEquals(CueMatching.OVERLAP_METERS, a.endInclusive - b.start, 1e-6) }
        // Trusted parts of neighbouring stretches still meet.
        val trusted = s.map { CueMatching.trusted(it.start, it.endInclusive, 2000.0) }
        assertTrue(CuePlan(emptyList(), CuePlan.mergeRanges(trusted)).covers(0.0, 2000.0))
    }

    @Test
    fun viasHoldTheRouterToTheDrawnLine() {
        // 500 m north: points at 120, 240 and 360 m, none at the ends (the last is 140 m short of the end).
        val vias = CueMatching.vias(listOf(start, north(500.0)))
        assertEquals(3, vias.size)
        vias.forEachIndexed { i, p -> assertEquals(120.0 * (i + 1), distanceMeters(start, p), 1.0) }
        // A short stretch needs none.
        assertTrue(CueMatching.vias(listOf(start, north(150.0))).isEmpty())
    }

    @Test
    fun aParallelPathIsNotTheSameWay() {
        val slice = line.take(6)
        assertTrue(CueMatching.follows(slice.map { GeoPoint(it.latitude, it.longitude + 0.00005) }, slice))
        assertFalse(CueMatching.follows(slice.map { GeoPoint(it.latitude, it.longitude + 0.0008) }, slice))
    }

    @Test
    fun aCueIsGivenOnlyWhenTheWayToItIsMatched() {
        val cue = TurnCue(600.0, Turn.KEEP_LEFT, north(600.0))
        val plan = CuePlan(listOf(cue), listOf(0.0..1000.0))
        assertEquals(cue, plan.next(400.0))
        val gap = CuePlan(listOf(cue), listOf(0.0..300.0, 500.0..1000.0))
        assertNull(gap.next(200.0))
        assertEquals(cue, gap.next(550.0))
        // Seen from two stretches: one junction.
        assertEquals(1, plan.plus(CuePlan(listOf(cue.copy(alongMeters = 610.0)), listOf(900.0..1500.0))).cues.size)
    }

    @Test
    fun junctionsAreAnnouncedSoonThenNowOnce() {
        val follower = Follower(target, line, emptyList(), OffRouteSettings(), HikingPace.AVERAGE)
        val cue = TurnCue(600.0, Turn.KEEP_RIGHT, north(600.0))
        follower.setCues(CuePlan(listOf(cue), listOf(0.0..2000.0)), CueState.ON)
        val far = follower.update(north(300.0), 5f, t0, 0)
        assertEquals(CueState.ON, far.guidance.cues)
        assertEquals(300.0, far.guidance.cueMeters!!, 2.0)
        assertTrue(far.announcements.isEmpty())
        assertFalse(far.guidance.attention)
        val soon = follower.update(north(470.0), 5f, t0, 0)
        assertTrue(soon.guidance.attention)
        assertEquals(listOf(true), soon.announcements.map { (it as Announcement.Junction).soon })
        assertTrue(follower.update(north(480.0), 5f, t0, 0).announcements.isEmpty())
        val now = follower.update(north(585.0), 5f, t0, 0)
        assertEquals(listOf(false), now.announcements.map { (it as Announcement.Junction).soon })
        assertTrue(follower.update(north(590.0), 5f, t0, 0).announcements.isEmpty())
        // Past it: no cue left.
        assertNull(follower.update(north(700.0), 5f, t0, 0).guidance.cue)
    }

    @Test
    fun anUnmatchedStretchFadesTheCuesOut() {
        val follower = Follower(target, line, emptyList(), OffRouteSettings(), HikingPace.AVERAGE)
        follower.setCues(CuePlan(listOf(TurnCue(1500.0, Turn.LEFT, north(1500.0))), listOf(0.0..400.0, 900.0..2000.0)), CueState.ON)
        val g = follower.update(north(600.0), 5f, t0, 0).guidance
        assertEquals(CueState.UNMATCHED, g.cues)
        assertNull(g.cue)
        assertEquals(300.0, g.cuesResumeMeters!!, 2.0)
    }

    @Test
    fun difficultSectionsAheadAreRepeated() {
        val follower = Follower(target, line, emptyList(), OffRouteSettings(), HikingPace.AVERAGE)
        val scramble = RouteWarning(RouteHazard.SCRAMBLE, 1000.0, 1200.0, north(1000.0), grade = 4)
        follower.setWarnings(listOf(scramble))
        val ahead = follower.update(north(500.0), 5f, t0, 0).guidance
        assertEquals(scramble, ahead.section)
        assertEquals(500.0, ahead.sectionMeters!!, 2.0)
        val said = follower.update(north(800.0), 5f, t0, 0).announcements
        assertEquals(1, said.size)
        assertTrue(said.single() is Announcement.Section)
        val inIt = follower.update(north(1100.0), 5f, t0, 0).guidance
        assertEquals(0.0, inIt.sectionMeters!!, 0.0)
        assertNull(follower.update(north(1300.0), 5f, t0, 0).guidance.section)
    }

    @Test
    fun nothingIsAnnouncedOffRoute() {
        val a = Announcer()
        val cue = TurnCue(600.0, Turn.LEFT, north(600.0))
        assertTrue(a.update(500.0, cue, 100.0, null, null, offRoute = true).isEmpty())
        assertTrue(a.attention(null, null, offRoute = true))
        assertEquals(1, a.update(500.0, cue, 100.0, null, null, offRoute = false).size)
    }

    @Test
    fun distancesAreSpokenAsPeopleSayThem() {
        val imperial = UnitFormatter(UnitSystem.IMPERIAL, java.util.Locale.US)
        assertEquals("200 feet", imperial.spokenDistance(61.0).toString())
        assertEquals("0.3 miles", imperial.spokenDistance(480.0).toString())
        assertEquals("1.0 mile", imperial.spokenDistance(1609.0).toString())
        val metric = UnitFormatter(UnitSystem.METRIC, java.util.Locale.US)
        assertEquals("150 metres", metric.spokenDistance(148.0).toString())
        assertEquals("2.5 kilometres", metric.spokenDistance(2480.0).toString())
    }
}

/** Session 20B: the readiness check's coverage along a line. */
class ReadinessTest {
    private val line = (0..30).map { GeoPoint(40.0 + it * 0.001, -105.0) } // about 3.3 km north

    @Test
    fun uncoveredStretchesAreFoundWithTheirShare() {
        val (share, gaps) = LineCoverage.check(line) { it.latitude < 40.015 }
        assertEquals(1, gaps.size)
        val gap = gaps.single()
        assertEquals(1668.0, gap.fromMeters, 120.0)
        assertEquals(3336.0, gap.toMeters, 1.0)
        assertTrue(gap.points.first().latitude in 40.0145..40.0155)
        assertEquals(0.5, share, 0.05)
    }

    @Test
    fun everythingCoveredHasNoGaps() {
        val (share, gaps) = LineCoverage.check(line) { true }
        assertEquals(1.0, share, 0.0)
        assertTrue(gaps.isEmpty())
    }

    @Test
    fun nearbyGapsAreJoined() {
        val a = LineGap(0.0, 100.0, listOf(line[0], line[1]))
        val b = LineGap(400.0, 600.0, listOf(line[4], line[5]))
        val c = LineGap(2000.0, 2100.0, listOf(line[18], line[19]))
        val merged = LineCoverage.merge(listOf(c, b, a))
        assertEquals(2, merged.size)
        assertEquals(0.0, merged[0].fromMeters, 0.0)
        assertEquals(600.0, merged[0].toMeters, 0.0)
    }

    @Test
    fun aCorridorDownloadCoversWithinItsBuffer() {
        val now = Instant.parse("2026-12-05T15:00:00Z")
        val region = OfflineRegion(
            name = "Corridor", bounds = BoundingBox.of(line)!!, minZoom = 10, maxZoom = 16, layerIds = listOf(MapLayers.TOPO.id),
            status = DownloadStatus.COMPLETE, createdAt = now, updatedAt = now, corridor = line, corridorBufferMeters = 500.0,
        )
        assertTrue(RegionCoverage.covers(region, GeoPoint(40.01, -105.004)))
        assertFalse(RegionCoverage.covers(region, GeoPoint(40.01, -105.01)))
        assertFalse(RegionCoverage.covers(region.copy(status = DownloadStatus.DOWNLOADING), GeoPoint(40.01, -105.0)))
        assertFalse(RegionCoverage.hasElevation(region))
        assertTrue(RegionCoverage.hasElevation(region.copy(includeElevation = true)))
    }

    @Test
    fun notApplicableIsNeverReadyButNeverBlocks() {
        val r = Readiness(listOf(ReadinessItem(ReadinessKind.MAPS, ReadinessStatus.READY), ReadinessItem(ReadinessKind.WEATHER, ReadinessStatus.NOT_APPLICABLE)))
        assertTrue(r.ready)
        assertFalse(Readiness(r.items + ReadinessItem(ReadinessKind.POIS, ReadinessStatus.PARTIAL, 0.5)).ready)
    }
}

/** Session 20B: UTM grid lines. */
class UtmGridTest {
    @Test
    fun linesLieOnTheirEastingsAndNorthings() {
        val box = BoundingBox(39.98, -105.32, 40.04, -105.22)
        val lines = UtmGrid.lines(box, 1_000)
        val eastings = lines.filter { it.easting }
        val northings = lines.filterNot { it.easting }
        assertEquals(8.5, eastings.size.toDouble(), 1.5) // about 8.5 km wide
        assertEquals(6.7, northings.size.toDouble(), 1.5)
        for (l in lines) {
            for (p in l.points) {
                val u = Coordinates.utmInZone(p, 13)!!
                assertEquals(l.value.toDouble(), if (l.easting) u.easting else u.northing, 1.0)
                assertTrue(p.latitude in box.south - 1e-6..box.north + 1e-6)
            }
        }
        assertNotNull(eastings.firstOrNull { it.value == 477_000L })
    }

    @Test
    fun linesStopAtZoneEdges() {
        // -108° is the edge of zones 12 and 13.
        val box = BoundingBox(40.0, -108.3, 40.2, -107.7)
        val lines = UtmGrid.lines(box, 10_000)
        assertTrue(lines.any { it.zone == 12 } && lines.any { it.zone == 13 })
        for (l in lines) {
            for (p in l.points) {
                if (l.zone == 12) assertTrue(p.longitude <= -108.0 + 1e-6) else assertTrue(p.longitude >= -108.0 - 1e-6)
            }
        }
        assertEquals(listOf(-108.0), UtmGrid.zoneEdges(box))
    }

    @Test
    fun hundredKilometreSquaresAreNamed() {
        val squares = UtmGrid.squares(BoundingBox(39.0, -106.5, 41.0, -104.0))
        assertTrue(squares.any { it.name == "13T DE" })
        assertEquals("4", UtmGrid.label(476_000, 100_000))
        assertEquals("476", UtmGrid.label(476_000, 1_000))
    }
}
