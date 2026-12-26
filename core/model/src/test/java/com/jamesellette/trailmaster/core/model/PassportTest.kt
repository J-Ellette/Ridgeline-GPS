/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PassportTest {
    private val zone = ZoneId.of("America/Denver")
    private val origin = GeoPoint(40.0, -105.3)
    private val t0 = Instant.parse("2026-06-01T15:00:00Z")

    private fun north(meters: Double, east: Double = 0.0) =
        GeoPoint(origin.latitude + meters / 111_195.0, origin.longitude + east / (111_195.0 * kotlin.math.cos(Math.toRadians(origin.latitude))))

    private fun line(from: Double, to: Double, east: Double = 0.0, step: Double = 100.0): List<GeoPoint> {
        val n = (kotlin.math.abs(to - from) / step).toInt().coerceAtLeast(1)
        return (0..n).map { north(from + (to - from) * it / n, east) }
    }

    private fun trail(id: String, from: Double, to: Double, east: Double = 0.0, region: String? = "CO", park: String? = null, manager: LandManager = LandManager.UNKNOWN) =
        Trail(
            id = id, name = "Trail $id", lengthMeters = kotlin.math.abs(to - from), ascentMeters = 0.0, descentMeters = 0.0,
            shape = TrailShape.POINT_TO_POINT, difficulty = Difficulty.EASY, landManager = manager, start = north(from, east),
            bounds = BoundingBox.of(line(from, to, east))!!, geometry = line(from, to, east), updatedAt = t0,
        ).let { Passport.trail(it, regionCode = region, parkName = park) }

    private fun hike(id: Long, days: Long, source: AccomplishmentSource = AccomplishmentSource.RECORDED, meters: Double = 6000.0) =
        PassportHike(id, "Hike $id", t0.plusSeconds(days * 86_400), meters, source)

    /** Out to [to] and back the same way. */
    private fun outAndBack(to: Double, east: Double = 0.0) = listOf(line(0.0, to, east, 20.0) + line(to, 0.0, east, 20.0))

    @Test
    fun theSameOutAndBackTwiceIsTwoVisitsButTheTrailCountsOnce() {
        val t = trail("a", 0.0, 3000.0)
        val hikes = listOf(hike(1, 0), hike(2, 30))
        val coverage = hikes.flatMap { Passport.coverage(it.id, outAndBack(3000.0), listOf(t)) }
        val report = Passport.build(listOf(t), hikes, coverage, zone = zone)
        val p = report.trails.single()
        assertEquals(2, p.visits.size)
        assertEquals(1, p.repeats)
        assertEquals(1L, p.firstVisit!!.recordingId)
        assertEquals(1.0, p.share, 0.0)
        assertEquals(3000.0, p.coveredMeters, 1.0)
        assertEquals(3000.0, report.uniqueMeters, 1.0)
        assertTrue(p.done)
        assertEquals(hikes[0].startedAt, p.doneAt)
        // Removing either track keeps the trail walked by the other.
        for (gone in listOf(1L, 2L)) {
            val left = Passport.build(listOf(t), hikes.filter { it.id != gone }, coverage.filter { it.recordingId != gone }, zone = zone)
            val q = left.trails.single()
            assertEquals(1, q.visits.size)
            assertEquals(1.0, q.share, 0.0)
            assertEquals(3000.0, left.uniqueMeters, 1.0)
            assertTrue(q.done)
        }
    }

    @Test
    fun partialHikesAddUpAndRepeatedLegsCountOnce() {
        val t = trail("a", 0.0, 4000.0)
        val first = Passport.coverage(1, listOf(line(0.0, 2500.0, step = 20.0)), listOf(t))
        val second = Passport.coverage(2, listOf(line(1500.0, 4000.0, step = 20.0)), listOf(t))
        val report = Passport.build(listOf(t), listOf(hike(1, 0), hike(2, 400)), first + second, zone = zone)
        val p = report.trails.single()
        assertEquals(4000.0, report.uniqueMeters, 30.0)
        assertTrue(p.done)
        // Done once the second hike, a year later, made up 90%.
        assertEquals(hike(2, 400).startedAt, p.doneAt)
        val years = report.years.associateBy { it.year }
        assertEquals(2500.0, years.getValue(2026).newTrailMeters, 30.0)
        assertEquals(1500.0, years.getValue(2027).newTrailMeters, 30.0)
        assertEquals(1, years.getValue(2027).trailsDone)
        assertEquals(1, years.getValue(2026).trailsFirstVisited)
        assertEquals(1, years.getValue(2027).repeatVisits)
    }

    @Test
    fun gpsDriftStillCountsButAWalkFarAwayDoesNot() {
        val t = trail("a", 0.0, 2000.0)
        assertEquals(1.0, Passport.build(listOf(t), listOf(hike(1, 0)), Passport.coverage(1, listOf(line(0.0, 2000.0, east = 20.0, step = 20.0)), listOf(t))).trails.single().share, 0.0)
        assertTrue(Passport.coverage(2, listOf(line(0.0, 2000.0, east = 80.0, step = 20.0)), listOf(t)).isEmpty())
        // A short brush with a trail isn't a visit.
        val brush = Passport.coverage(3, listOf(line(-500.0, 100.0, step = 20.0)), listOf(t))
        assertTrue(Passport.build(listOf(t), listOf(hike(3, 0)), brush).trails.single().visits.isEmpty())
    }

    @Test
    fun trailsSharingGroundCountItOnce() {
        // B is a named piece of A (an alias, or two routes on one tread).
        val a = trail("a", 0.0, 3000.0)
        val b = trail("b", 1000.0, 2000.0)
        val c = Passport.coverage(1, listOf(line(0.0, 3000.0, step = 20.0)), listOf(a, b))
        val report = Passport.build(listOf(a, b), listOf(hike(1, 0)), c)
        assertEquals(3000.0, report.uniqueMeters, 30.0)
        assertEquals(0.0, report.uncertainMeters, 0.0)
        assertTrue(report.trails.all { it.done && it.ambiguousShare == 0.0 })
    }

    @Test
    fun parallelTrailsAreCountedOnceAndShownAsUncertain() {
        // Two trails 25 m apart: one walk along between them covers both.
        val a = trail("a", 0.0, 2000.0)
        val b = trail("b", 0.0, 2000.0, east = 25.0)
        val c = Passport.coverage(1, listOf(line(0.0, 2000.0, east = 12.0, step = 20.0)), listOf(a, b))
        val report = Passport.build(listOf(a, b), listOf(hike(1, 0)), c)
        assertEquals(2000.0, report.uniqueMeters, 40.0)
        assertEquals(2000.0, report.uncertainMeters, 40.0)
        assertTrue(report.trails.all { it.ambiguousShare > 0.9 })
    }

    @Test
    fun accomplishmentsSayHowTheyWereMade() {
        val rec = trail("rec", 0.0, 1000.0)
        val imp = trail("imp", 0.0, 1000.0, east = 2000.0)
        val manual = trail("man", 0.0, 1000.0, east = 4000.0).copy(markedDone = true)
        val coverage = Passport.coverage(1, listOf(line(0.0, 1000.0, step = 20.0)), listOf(rec, imp, manual)) +
            Passport.coverage(2, listOf(line(0.0, 1000.0, east = 2000.0, step = 20.0)), listOf(rec, imp, manual))
        val report = Passport.build(listOf(rec, imp, manual), listOf(hike(1, 0), hike(2, 1, AccomplishmentSource.IMPORTED)), coverage)
        val by = report.trails.associateBy { it.trail.id }
        assertEquals(AccomplishmentSource.RECORDED, by.getValue("rec").source)
        assertEquals(AccomplishmentSource.IMPORTED, by.getValue("imp").source)
        assertEquals(AccomplishmentSource.MANUAL, by.getValue("man").source)
        assertTrue(by.getValue("man").done)
        assertNull(by.getValue("man").doneAt)
        assertEquals(1, report.recordedHikes)
        assertEquals(1, report.importedHikes)
    }

    @Test
    fun aRerouteSinceItWasDoneIsShown() {
        // Done by a hike before; the trail now runs a new way the hikes don't cover.
        val moved = trail("a", 0.0, 2000.0).copy(doneByHike = true)
        val c = Passport.coverage(1, listOf(line(0.0, 1000.0, step = 20.0)), listOf(moved))
        val p = Passport.build(listOf(moved), listOf(hike(1, 0)), c).trails.single()
        assertTrue(p.rerouted)
        assertFalse(p.done)
        assertEquals(0.5, p.share, 0.05)
    }

    @Test
    fun coverageFromAnOlderLineIsIgnoredNotMisread() {
        // A row saved against a different number of samples (the trail files changed) doesn't count.
        val t = trail("a", 0.0, 1000.0)
        val stale = HikeCoverage(1, "a", BooleanArray(t.samples.size + 3) { true })
        val p = Passport.build(listOf(t), listOf(hike(1, 0)), listOf(stale)).trails.single()
        assertEquals(0.0, p.share, 0.0)
        assertTrue(p.visits.isEmpty())
    }

    @Test
    fun statesParksSummitsAndLongLines() {
        val park = trail("p", 0.0, 1000.0, park = "Rocky Mountain National Park", manager = LandManager.NATIONAL_PARK)
        val ut = trail("u", 0.0, 1000.0, east = 5000.0, region = "UT")
        val peak = Poi("peak", "Hallett Peak", PoiCategory.PEAK, north(1000.0), updatedAt = t0)
        val hikes = listOf(hike(1, 0), hike(2, 370))
        val coverage = Passport.coverage(1, listOf(line(0.0, 1000.0, step = 20.0)), listOf(park, ut)) +
            Passport.coverage(2, listOf(line(0.0, 1000.0, step = 20.0)), listOf(park, ut)) +
            Passport.coverage(2, listOf(line(0.0, 1000.0, east = 5000.0, step = 20.0)), listOf(park, ut))
        val reached = Passport.summitsReached(listOf(line(0.0, 1000.0, step = 20.0)), listOf(peak))
        assertEquals(listOf(peak), reached)
        val scenic = LinePassport("pct", "Pacific Crest Trail", LineProgress(1000.0, 4_265_000.0, 0, 120))
        val untouched = LinePassport("cdt", "Continental Divide Trail", LineProgress(0.0, 4_900_000.0, 0, 90))
        val report = Passport.build(
            listOf(park, ut), hikes, coverage, summits = listOf(peak to listOf(1L, 2L)), scenic = listOf(scenic, untouched),
            regionNames = mapOf("CO" to "Colorado", "UT" to "Utah"), regionTotals = mapOf("CO" to 120, "UT" to 80), zone = zone,
        )
        assertEquals(listOf("Colorado", "Utah"), report.states.map { it.name })
        assertEquals(120, report.states.first().trailsTotal)
        assertEquals(listOf("Rocky Mountain National Park"), report.parks.map { it.name })
        assertEquals(2, report.summits.single().visits.size)
        assertEquals(listOf("pct"), report.scenicTrails.map { it.id })
        val y2027 = report.years.first { it.year == 2027 }
        assertEquals(1, y2027.summitRepeats)
        assertEquals(0, y2027.summitsFirst)
        assertEquals(listOf("Colorado", "Utah"), y2027.states)
        assertEquals(listOf("Rocky Mountain National Park"), y2027.parks)
        // Newest year first.
        assertEquals(listOf(2027, 2026), report.years.map { it.year })
    }

    @Test
    fun theAnnualSummaryIsPlainTextWithNoRanking() {
        val year = YearPassport(2026, 12, 10, 2, 120_000.0, 40_000.0, 9, 3, 2, 4, 1, listOf("Colorado"), emptyList())
        val labels = Passport.SummaryLabels("%d in trails", "%d hikes (%d recorded, %d imported)", "Walked %s", "New trail %s",
            "%d new trails, %d repeat visits, %d done", "%d summits, %d again", "States: %s", "Parks: %s", "Made on my phone with Ridgeline GPS.")
        val text = Passport.summaryText(year, UnitFormatter(UnitSystem.IMPERIAL, Locale.US), labels)
        assertTrue(text.startsWith("2026 in trails"))
        assertTrue(text.contains("12 hikes (10 recorded, 2 imported)"))
        assertTrue(text.contains("States: Colorado"))
        assertFalse(text.contains("Parks:"))
        assertFalse(text.contains("rank", ignoreCase = true))
    }

    @Test
    fun scenicTrailsByName() {
        assertTrue(Passport.isScenicTrail("Appalachian Trail"))
        assertTrue(Passport.isScenicTrail("Pacific Crest Trail"))
        assertFalse(Passport.isScenicTrail("John Muir Trail"))
        assertFalse(Passport.isScenicTrail("Long Trail"))
    }
}
