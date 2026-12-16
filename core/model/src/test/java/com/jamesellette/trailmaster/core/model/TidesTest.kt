/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TidesTest {
    private val stations = TideStations(
        LocalDate.of(2026, 12, 15),
        TideFixtures.REFERENCES + listOf(TideFixtures.CHARLESTOWN, TideFixtures.KAMALO),
    )

    private fun gmt(s: String): Instant = LocalDateTime.parse(s.replace(' ', 'T')).toInstant(ZoneOffset.UTC)

    /** Each of NOAA's highs and lows matched to ours: the same kind, within [minutes] and [feet]. */
    private fun check(id: String, minutes: Long, feet: Double): Pair<Long, Double> {
        val station = stations.byId(id)!!
        val noaa = TideFixtures.NOAA.filter { it.station == id }
        assertTrue("no fixtures for $id", noaa.isNotEmpty())
        var worstMinutes = 0L
        var worstFeet = 0.0
        noaa.groupBy { gmt(it.gmt).atZone(ZoneOffset.UTC).year }.values.forEach { span ->
            val from = gmt(span.first().gmt).minus(Duration.ofHours(6))
            val to = gmt(span.last().gmt).plus(Duration.ofHours(6))
            val ours = Tides.curve(stations, station, from, to)!!.extremes()
            span.forEach { n ->
                val t = gmt(n.gmt)
                val match = ours.filter { it.high == n.high }.minByOrNull { abs(Duration.between(it.time, t).toMinutes()) }
                assertNotNull("$id: no ${if (n.high) "high" else "low"} near ${n.gmt}", match)
                val dm = abs(Duration.between(match!!.time, t).toSeconds()) / 60
                val df = abs(match.feet - n.feet)
                worstMinutes = maxOf(worstMinutes, dm)
                worstFeet = maxOf(worstFeet, df)
                assertTrue("$id ${n.gmt}: ${match.time} is $dm min off", dm <= minutes)
                assertTrue("$id ${n.gmt}: ${"%.2f".format(match.feet)} ft vs ${n.feet}", df <= feet)
            }
        }
        println("$id: worst ${worstMinutes} min, ${"%.3f".format(worstFeet)} ft over ${noaa.size} highs and lows")
        return worstMinutes to worstFeet
    }

    @Test
    fun matchesNoaaAtReferenceStations() {
        // NOAA publishes to the minute and the hundredth of a foot; ours must agree closely.
        listOf("9418024", "9442396", "8443970", "1612340", "8724580").forEach { check(it, minutes = 5, feet = 0.08) }
        // Pensacola's tide is once a day and flat at the turn: the minute of a high is loose there, its height isn't.
        check("8729840", minutes = 20, feet = 0.08)
        // Anchorage isn't checked here: NOAA predicts it with constituents its API doesn't list, so ours is out by
        // over a foot there. tides.py checks every station against NOAA and leaves such stations out of the file.
    }

    @Test
    fun matchesNoaaAtSubordinateStations() {
        check("8443838", minutes = 6, feet = 0.05)
        check("1613077", minutes = 6, feet = 0.05)
    }

    @Test
    fun shelterCoveMatchesTheBlmGuideChart() {
        // The BLM's Lost Coast tide guide shows NOAA's Shelter Cove tides for Jul 29, 2021: high about 5 ft before
        // dawn, low under 1 ft mid-morning, high about 5.4 ft late afternoon.
        val zone = ZoneId.of("America/Los_Angeles")
        val from = LocalDate.of(2021, 7, 29).atStartOfDay(zone).toInstant()
        val ex = Tides.curve(stations, TideFixtures.SHELTER_COVE, from, from.plus(Duration.ofDays(1)))!!.extremes()
        assertEquals(listOf(true, false, true, false), ex.map { it.high })
        assertEquals(5.0, ex[0].feet, 0.3)
        assertEquals(0.9, ex[1].feet, 0.3)
        assertEquals(9, ex[1].time.atZone(zone).hour)
    }

    @Test
    fun windowsMatchNoaasSixMinuteTable() {
        // NOAA's 6-minute Shelter Cove predictions for Dec 16, 2026 (LST, feet, MLLW) cross 2.5 ft rising between
        // 00:12 and 00:18 and falling between 19:30 and 19:36; 3 ft at 00:42-00:48 and 18:48-18:54. Never 6 ft.
        val zone = ZoneId.of("America/Los_Angeles")
        val day = LocalDate.of(2026, 12, 16)
        val from = day.atStartOfDay(zone).toInstant()
        val curve = Tides.curve(stations, TideFixtures.SHELTER_COVE, from, from.plus(Duration.ofDays(1)))!!
        fun at(h: Int, m: Int) = day.atTime(h, m).atZone(zone).toInstant()
        fun near(a: Instant, b: Instant) = assertTrue("$a vs $b", abs(Duration.between(a, b).toMinutes()) <= 8)
        val w25 = Tides.below(curve, 2.5 / Tides.FEET_PER_METER)
        assertEquals(2, w25.size)
        near(w25[0].end, at(0, 15))
        near(w25[1].start, at(19, 33))
        val w3 = Tides.below(curve, 3.0 / Tides.FEET_PER_METER)
        near(w3[0].end, at(0, 45))
        near(w3[1].start, at(18, 51))
        assertEquals(listOf(TideWindow(curve.from, curve.to)), Tides.below(curve, 6.0 / Tides.FEET_PER_METER))
    }

    @Test
    fun windowsBelowAHeightRunBetweenItsCrossings() {
        val zone = ZoneId.of("America/Los_Angeles")
        val from = LocalDate.of(2026, 12, 16).atStartOfDay(zone).toInstant()
        val curve = Tides.curve(stations, TideFixtures.SHELTER_COVE, from, from.plus(Duration.ofDays(1)))!!
        val meters = 3.0 / Tides.FEET_PER_METER
        val windows = Tides.below(curve, meters)
        assertTrue(windows.isNotEmpty())
        windows.forEach { w ->
            assertTrue(w.start < w.end)
            // Inside, below; just outside (unless at the day's edge), above.
            assertTrue(curve.metersAt(w.start.plus(w.duration.dividedBy(2))) < meters)
            if (w.start > curve.from) assertTrue(curve.metersAt(w.start.minusSeconds(120)) >= meters - 0.001)
            if (w.end < curve.to) assertTrue(curve.metersAt(w.end.plusSeconds(120)) >= meters - 0.001)
        }
        // Every low below the height sits in a window.
        curve.extremes().filter { !it.high && it.meters < meters }.forEach { low -> assertTrue(windows.any { low.time in it.start..it.end }) }
        // Nothing below a height under the day's lowest low; all day below one over its highest high.
        assertTrue(Tides.below(curve, -5.0).isEmpty())
        assertEquals(listOf(TideWindow(curve.from, curve.to)), Tides.below(curve, 10.0))
    }

    @Test
    fun aSubordinateStationNeedsItsReference() {
        val alone = TideStations(LocalDate.of(2026, 12, 15), listOf(TideFixtures.KAMALO))
        val from = Instant.parse("2026-12-15T00:00:00Z")
        assertNull(Tides.curve(alone, TideFixtures.KAMALO, from, from.plus(Duration.ofDays(1))))
    }

    private val zone2 = TideSection(
        id = "lost-coast-zone-2", name = "Sea Lion Gulch to Randall Creek", area = "Lost Coast", where = "Zone 2",
        belowFeet = 2.5, stationId = "9418024", source = "BLM", url = "https://www.blm.gov",
        line = listOf(GeoPoint(40.2402, -124.3314), GeoPoint(40.2200, -124.3050), GeoPoint(40.2007, -124.2825)),
        mph = 1.0,
    )
    private val headland = zone2.copy(id = "point", name = "A point", belowFeet = 6.0, mph = null, line = listOf(GeoPoint(40.2634, -124.3625), GeoPoint(40.2601, -124.3622)))

    @Test
    fun sectionsOnALineInOrder() {
        val trail = listOf(GeoPoint(40.27, -124.363), GeoPoint(40.2615, -124.3623), GeoPoint(40.2402, -124.3315), GeoPoint(40.2201, -124.3051), GeoPoint(40.2006, -124.2826), GeoPoint(40.15, -124.2))
        val on = TideSections.on(listOf(zone2, headland), trail)
        assertEquals(listOf("point", "lost-coast-zone-2"), on.map { it.section.id })
        assertTrue(on[1].toMeters > on[1].fromMeters)
        // A trail inland passes none.
        assertTrue(TideSections.on(listOf(zone2, headland), listOf(GeoPoint(40.2, -124.0), GeoPoint(40.3, -124.0))).isEmpty())
    }

    @Test
    fun aSectionDayHasDaylightWindowsLongEnoughToCross() {
        val day = TideSections.day(stations, zone2, LocalDate.of(2026, 12, 16))!!
        assertEquals("9418024", day.station.id)
        assertTrue(day.stationMeters > 20_000)
        val crossing = zone2.crossing!!
        // About 3.3 miles of line at 1 mph.
        assertTrue("${crossing.toMinutes()}", crossing.toMinutes() in 170..230)
        day.usable.forEach { assertTrue(it.duration >= crossing) }
        val sun = SunTimes.of(zone2.middle, day.date)
        day.daylight.forEach { assertTrue(it.start >= sun.sunrise && it.end <= sun.sunset) }
        assertEquals(day.usable.isNotEmpty(), day.passableInDaylight)
        // Without the station's constants, nothing.
        assertNull(TideSections.day(TideStations(LocalDate.now(), emptyList()), zone2, LocalDate.of(2026, 12, 16)))
    }

    @Test
    fun goodTodayCountsASectionWithNoDaylightWindowAgainstTheDay() {
        val noon = Instant.parse("2026-12-16T20:00:00Z")
        val zone = ZoneId.of("America/Los_Angeles")
        val day = TideSections.day(stations, zone2, LocalDate.of(2026, 12, 16))!!
        val none = day.copy(daylight = emptyList())
        val bad = GoodToday.of(noon, zone, emptyList(), null, null, tides = listOf(none))
        assertEquals(TodayVerdict.CHECK_FIRST, bad.verdict)
        assertTrue(bad.reasons.single() is TodayReason.TideLimited)
        assertEquals(ReasonTone.BAD, bad.reasons.single().tone)
        val window = TideWindow(noon, noon.plus(Duration.ofHours(4)))
        val open = day.copy(daylight = listOf(window))
        val ok = GoodToday.of(noon, zone, emptyList(), null, null, tides = listOf(open))
        assertEquals(ReasonTone.NOTE, ok.reasons.single().tone)
        assertFalse(ok.verdict == TodayVerdict.CHECK_FIRST)
    }

    @Test
    fun routeWarningsListTideSectionsWithToday() {
        val line = listOf(GeoPoint(40.27, -124.363), GeoPoint(40.2402, -124.3315), GeoPoint(40.2201, -124.3051), GeoPoint(40.2006, -124.2826))
        val draft = RouteDraft(listOf(line.first(), line.last()), listOf(PlannedLeg(RoutingMode.STRAIGHT_LINE, line, LegSource.ROUTED)))
        val ctx = TideContext(listOf(zone2), stations, LocalDate.of(2026, 12, 16))
        val w = RouteWarnings.find(draft, null, emptyList(), tides = ctx).single()
        assertEquals(RouteHazard.TIDE_LIMITED, w.hazard)
        assertEquals("lost-coast-zone-2", w.tide!!.section.id)
        assertNotNull(w.tideToday)
        // Before the tide file comes: the section, without today.
        assertNull(RouteWarnings.find(draft, null, emptyList(), tides = ctx.copy(stations = null)).single().tideToday)
        assertTrue(RouteWarnings.find(draft, null, emptyList()).isEmpty())
    }
}
