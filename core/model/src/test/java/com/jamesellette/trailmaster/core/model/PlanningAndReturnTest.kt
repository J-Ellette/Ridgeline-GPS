/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Session 23H: following your track back with its gaps, Good today and comparing routes. */
class PlanningAndReturnTest {
    private val start = Instant.parse("2026-07-04T15:00:00Z")
    private val zone = ZoneId.of("America/Denver")

    /** A line due north from 40°N 105°W, a point every ~11 m. */
    private fun line(points: Int, fromLat: Double = 40.0) = List(points) { GeoPoint(fromLat + it * 0.0001, -105.0) }

    private fun fix(i: Int, p: GeoPoint, segment: Int) =
        TrackPoint(recordingId = 1, timestamp = start.plusSeconds(60L * i), point = p, segment = segment)

    // --- Follow my track back ---

    @Test
    fun retraceRunsBackwardsAndFindsTheGap() {
        // 10 points, then lost GPS for ~330 m, then 10 more.
        val first = line(10)
        val second = line(10, fromLat = 40.0039)
        val track = first.mapIndexed { i, p -> fix(i, p, 0) } + second.mapIndexed { i, p -> fix(i + 20, p, 1) }
        val r = Retrace.of(track.shuffled())
        assertEquals(20, r.points.size)
        assertEquals(second.last(), r.points.first())
        assertEquals(first.first(), r.points.last())
        assertEquals(1, r.gaps.size)
        val gap = r.gaps.single()
        assertEquals(9, gap.index)
        assertEquals(second.first(), r.points[gap.index])
        assertEquals(first.last(), r.points[gap.index + 1])
        assertEquals(distanceMeters(first.last(), second.first()), gap.meters, 0.5)
        assertEquals(distanceMeters(second.last(), second.first()), gap.fromMeters, 0.5)
    }

    @Test
    fun aPauseStandingStillIsNoGap() {
        val pts = line(10)
        // Paused at point 4 and resumed from the same spot a little later: a new segment, but no jump.
        val track = pts.take(5).mapIndexed { i, p -> fix(i, p, 0) } + pts.drop(4).mapIndexed { i, p -> fix(i + 10, p, 1) }
        val r = Retrace.of(track)
        assertEquals(10, r.points.size)
        assertTrue(r.gaps.isEmpty())
    }

    @Test
    fun gapNotesSayAheadThenInside() {
        val gaps = listOf(TrackGap(5, 1_000.0, 1_500.0))
        assertNull(Retrace.noteAt(gaps, 200.0))
        val ahead = Retrace.noteAt(gaps, 700.0) as GapNote.Ahead
        assertEquals(300.0, ahead.inMeters, 1e-9)
        val inside = Retrace.noteAt(gaps, 1_100.0) as GapNote.Inside
        assertEquals(400.0, inside.leftMeters, 1e-9)
        assertNull(Retrace.noteAt(gaps, 1_600.0))
        assertTrue(Retrace.inGap(gaps, 1_510.0))
        assertFalse(Retrace.inGap(gaps, 1_600.0))
    }

    @Test
    fun splitDrawsTheGapsApart() {
        val pts = line(6)
        val (pieces, gaps) = Retrace.split(pts, listOf(TrackGap(2, 0.0, 0.0)))
        assertEquals(listOf(pts.subList(0, 3), pts.subList(3, 6)), pieces)
        assertEquals(listOf(listOf(pts[2], pts[3])), gaps)
    }

    // --- Good today ---

    private val noon = Instant.parse("2026-07-04T18:00:00Z") // noon in Denver

    private fun hours(temp: Double = 17.0, rain: Int = 10, summary: String = "Sunny", wind: Double? = 10.0) =
        (0 until 8).map { h -> HourlyForecast(noon.plus(Duration.ofHours(h.toLong())), temp, 30, wind, "W", rain, summary, true) }

    private fun weather(hours: List<HourlyForecast>, fetched: Instant = noon.minus(Duration.ofHours(1))) =
        WeatherReport(GeoPoint(40.0, -105.0), "Boulder, CO", fetched, hours, fetched, emptyList(), null, "America/Denver")

    private val checked = noon.minus(Duration.ofHours(2))

    @Test
    fun aClearDayLooksGoodWithItsReasons() {
        val summary = listOf(
            SummaryLine.NoClosuresReported(parkChecked = false, at = null),
            SummaryLine.NoSnow(3, 9_000.0, checked),
            SummaryLine.NoFire(RouteConditions.FIRE_NEAR_METERS, checked),
        )
        val conditions = RouteConditions(firesFetchedAt = checked, snotelFetchedAt = checked, airFetchedAt = checked, air = AirNow(AqiCategory.GOOD, checked))
        val c = GoodToday.of(noon, zone, summary, conditions, weather(hours()))
        assertEquals(TodayVerdict.LOOKS_GOOD, c.verdict)
        assertTrue(c.reasons.contains(TodayReason.SnowFree))
        assertTrue(c.reasons.any { it is TodayReason.Fair && it.highC == 17.0 })
        assertTrue(c.reasons.contains(TodayReason.Air(AqiCategory.GOOD)))
        assertEquals(checked, c.asOf)
    }

    @Test
    fun freshSnowSaysCheckFirstWithTheReason() {
        val summary = listOf(SummaryLine.Snow(lowestFeet = 8_200.0, stations = 2, deepestInches = 6.0, at = checked))
        val c = GoodToday.of(noon, zone, summary, RouteConditions(snotelFetchedAt = checked), weather(hours()))
        assertEquals(TodayVerdict.CHECK_FIRST, c.verdict)
        val snow = c.reasons.first() as TodayReason.Snow
        assertEquals(8_200.0, snow.fromFeet!!, 1e-9)
        assertEquals(6, snow.inches)
    }

    @Test
    fun snowWellAboveTheTrailIsOnlyANote() {
        val summary = listOf(SummaryLine.Snow(lowestFeet = 11_000.0, stations = 1, deepestInches = 4.0, at = checked))
        // The trail tops out at 2,500 m (8,200 ft).
        val c = GoodToday.of(noon, zone, summary, RouteConditions(snotelFetchedAt = checked), weather(hours()), highestMeters = 2_500.0)
        assertEquals(TodayVerdict.LOOKS_GOOD, c.verdict)
        assertEquals(ReasonTone.NOTE, c.reasons.first { it is TodayReason.Snow }.tone)
    }

    @Test
    fun stormsRainHeatAndHardTrailsAreAgainstTheDay() {
        val storms = GoodToday.of(noon, zone, emptyList(), null, weather(hours(summary = "Chance Showers And Thunderstorms", rain = 40)))
        assertEquals(TodayVerdict.CHECK_FIRST, storms.verdict)
        assertTrue(storms.against.any { it is TodayReason.Thunder })
        assertEquals(ReasonTone.NOTE, storms.reasons.first { it is TodayReason.Rain }.tone)

        val hot = GoodToday.of(noon, zone, emptyList(), null, weather(hours(temp = 35.0)))
        assertTrue(hot.against.any { it is TodayReason.Heat })

        val hard = GoodToday.of(noon, zone, emptyList(), null, null, difficulty = Difficulty.STRENUOUS, hardest = Difficulty.MODERATE)
        assertEquals(listOf(TodayReason.Harder(Difficulty.STRENUOUS, Difficulty.MODERATE)), hard.against)
    }

    @Test
    fun tooLittleKnownSaysSoAndAnOldForecastIsntUsed() {
        assertEquals(TodayVerdict.NOT_ENOUGH, GoodToday.of(noon, zone, emptyList(), null, null).verdict)
        val stale = weather(hours(), fetched = noon.minus(Duration.ofDays(2)))
        val c = GoodToday.of(noon, zone, listOf(SummaryLine.NoSnow(2, null, checked)), RouteConditions(snotelFetchedAt = checked), stale)
        assertEquals(TodayVerdict.NOT_ENOUGH, c.verdict)
        assertTrue(c.reasons.none { it is TodayReason.Fair })
    }

    @Test
    fun afterDarkTomorrowsDaylightIsUsed() {
        val evening = Instant.parse("2026-07-05T04:00:00Z") // 10 pm in Denver
        val tomorrow = (0 until 24).map { h ->
            val t = evening.plus(Duration.ofHours(h.toLong()))
            val local = t.atZone(zone).hour
            HourlyForecast(t, 15.0, 40, 5.0, "N", 0, "Clear", local in 6..19)
        }
        val day = GoodToday.daytime(weather(tomorrow, fetched = evening), evening, zone)
        assertTrue(day.isNotEmpty())
        assertTrue(day.all { it.isDaytime && it.start.atZone(zone).dayOfMonth == 5 })
    }

    // --- Compare routes ---

    private fun item(n: Int, length: Double, climb: Double, water: Int?, warnings: Int? = 0) = CompareItem(
        ref = ItemRef(ItemKind.ROUTE, n.toString()), name = "R$n", line = emptyList(),
        lengthMeters = length, ascentMeters = climb, descentMeters = climb, water = water, warnings = warnings,
    )

    @Test
    fun theBestValueInEachRowIsMarked() {
        val items = listOf(item(1, 8_000.0, 400.0, 2), item(2, 6_000.0, 650.0, 0), item(3, 6_020.0, 300.0, null))
        assertEquals(setOf(1, 2), RouteComparison.best(CompareRow.DISTANCE, items)) // 20 m apart: a tie
        assertEquals(setOf(2), RouteComparison.best(CompareRow.CLIMB, items))
        assertEquals(setOf(0), RouteComparison.best(CompareRow.WATER, items)) // more water is better
        assertTrue(RouteComparison.best(CompareRow.CONDITIONS, items).isEmpty()) // all the same
        assertTrue(RouteComparison.best(CompareRow.STEEPEST, items).isEmpty()) // not known yet
    }

    @Test
    fun summaryWarningsMatchTheCard() {
        assertTrue(RouteComparison.warns(SummaryLine.Snow(null, 1, 3.0, null)))
        assertTrue(RouteComparison.warns(SummaryLine.Fire("Cal Wood", 5_000.0, null)))
        assertFalse(RouteComparison.warns(SummaryLine.Fire("Far Fire", 30_000.0, null)))
        assertFalse(RouteComparison.warns(SummaryLine.NoSnow(2, null, null)))
    }
}
