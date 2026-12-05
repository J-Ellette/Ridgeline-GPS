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
import java.time.Month
import java.time.ZoneOffset
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherTest {
    private val now = Instant.parse("2026-12-05T18:00:00Z")

    private fun alert(ends: Instant?) = WeatherAlert("a", "Winter Storm Warning", "Severe", null, "Snow.", null, "Boulder", null, ends)

    @Test
    fun alertsAreUnavailableUnlessRecentlyChecked() {
        assertEquals(AlertsStatus.Unavailable(null), AlertsStatus.of(null, emptyList(), now))
        val recent = now.minus(Duration.ofMinutes(30))
        assertEquals(AlertsStatus.NoneActive(recent, aging = false), AlertsStatus.of(recent, emptyList(), now))
        val twoHours = now.minus(Duration.ofHours(2))
        assertEquals(AlertsStatus.NoneActive(twoHours, aging = true), AlertsStatus.of(twoHours, emptyList(), now))
        // Old news is not "no alerts".
        val old = now.minus(Duration.ofHours(4))
        assertEquals(AlertsStatus.Unavailable(old), AlertsStatus.of(old, emptyList(), now))
        // An alert that has ended drops out; one that hasn't stays.
        val ended = alert(now.minus(Duration.ofHours(1)))
        val current = alert(now.plus(Duration.ofHours(6)))
        assertEquals(AlertsStatus.NoneActive(recent, false), AlertsStatus.of(recent, listOf(ended), now))
        assertTrue(AlertsStatus.of(recent, listOf(ended, current), now) is AlertsStatus.Active)
    }

    @Test
    fun forecastFreshness() {
        assertEquals(FreshnessLevel.NEVER, Freshness.of(Feed.FORECAST, null, now).level)
        assertEquals(FreshnessLevel.FRESH, Freshness.of(Feed.FORECAST, now.minus(Duration.ofHours(1)), now).level)
        assertEquals(FreshnessLevel.AGING, Freshness.of(Feed.FORECAST, now.minus(Duration.ofHours(8)), now).level)
        assertEquals(FreshnessLevel.EXPIRED, Freshness.of(Feed.FORECAST, now.minus(Duration.ofHours(30)), now).level)
    }

    @Test
    fun feelsLikeFollowsTheNws() {
        // Wind chill: 0 °C in a 20 km/h wind feels like about -5 °C.
        assertEquals(-5.2, FeelsLike.celsius(0.0, 70, 20.0), 0.1)
        // Heat index: 90 °F (32.2 °C) at 60% is 100 °F (37.8 °C) in the NWS table.
        assertEquals(37.8, FeelsLike.celsius(32.22, 60, 5.0), 0.4)
        // In between, it's the temperature.
        assertEquals(18.0, FeelsLike.celsius(18.0, 50, 15.0), 0.0)
    }

    @Test
    fun sunTimesForBoulder() {
        val boulder = GeoPoint(40.015, -105.27)
        val sun = SunTimes.of(boulder, LocalDate.of(2026, 12, 5))
        val mst = ZoneOffset.ofHours(-7)
        val rise = ZonedDateTime.ofInstant(sun.sunrise!!, mst)
        val set = ZonedDateTime.ofInstant(sun.sunset!!, mst)
        // Published times for Boulder that day: about 7:06 am and 4:36 pm MST.
        assertEquals(7 * 60 + 6.0, rise.hour * 60 + rise.minute.toDouble(), 4.0)
        assertEquals(16 * 60 + 36.0, set.hour * 60 + set.minute.toDouble(), 4.0)
        assertTrue(sun.dusk!!.isAfter(sun.sunset))
        // An hour before sunset there's an hour left; after it, none.
        assertEquals(60L, sun.daylightLeft(sun.sunset!!.minus(Duration.ofHours(1)))!!.toMinutes())
        assertEquals(Duration.ZERO, sun.daylightLeft(sun.sunset!!.plusSeconds(60)))
    }

    @Test
    fun polarDaysHaveNoSunrise() {
        val svalbard = GeoPoint(78.2, 15.6)
        val summer = SunTimes.of(svalbard, LocalDate.of(2026, 6, 21))
        assertNull(summer.sunrise)
        assertEquals(true, summer.allDay)
        assertNull(summer.daylightLeft(now))
        assertEquals(false, SunTimes.of(svalbard, LocalDate.of(2026, 12, 21)).allDay)
    }

    @Test
    fun clearSkyUvIsHighInSummerAndLowInWinter() {
        val boulder = GeoPoint(40.015, -105.27)
        val june = UvEstimate.clearSkyPeak(boulder, LocalDate.of(2026, 6, 21), 1650.0)
        val december = UvEstimate.clearSkyPeak(boulder, LocalDate.of(2026, 12, 21), 1650.0)
        assertTrue("june $june", june in 10..13)
        assertTrue("december $december", december in 1..3)
        assertEquals(UvLevel.VERY_HIGH, UvLevel.of(9))
    }

    @Test
    fun climbingIsNotAStormButAFallingBarometerIs() {
        val start = 1_000_000_000L
        val minute = 60_000L
        // Climbing 600 m in three hours on a steady day: station pressure drops, sea-level pressure doesn't.
        val climb = PressureTrend()
        for (i in 0..180) {
            val alt = 2000.0 + i * 600.0 / 180
            val station = 1013.0 * (1 - 0.0065 * alt / 288.15).let { Math.pow(it, 5.255) }
            climb.add(start + i * minute, station, alt)
        }
        assertEquals(PressureTendency.STEADY, climb.tendency())

        // At camp, a 4 hPa fall over three hours: the warning.
        val front = PressureTrend()
        for (i in 0..180) front.add(start + i * minute, 800.0 - 4.0 * i / 180, 2000.0)
        assertEquals(PressureTendency.FALLING_FAST, front.tendency())

        // Too little history to say.
        val short = PressureTrend()
        for (i in 0..30) short.add(start + i * minute, 800.0, 2000.0)
        assertNull(short.tendency())
    }

    @Test
    fun watchForOnlyInSeason() {
        fun s(name: String, months: List<Month>, n: Int = 5) = TrailSpecies(
            Species(name, null, SpeciesGroup.REPTILE), n, months.fold(0) { b, m -> b or (1 shl (m.value - 1)) },
        )
        val species = listOf(
            s("Crotalus viridis", listOf(Month.MAY, Month.JUNE, Month.JULY)),
            s("Ursus americanus", listOf(Month.NOVEMBER, Month.DECEMBER), n = 2),
            s("Toxicodendron rydbergii", emptyList(), n = 1),
            s("Sciurus aberti", listOf(Month.DECEMBER)),
        )
        val december = WatchFor.of(species, Month.DECEMBER)
        assertEquals(listOf(WatchKind.BLACK_BEARS, WatchKind.POISON_IVY), december.map { it.kind })
        val june = WatchFor.of(species, Month.JUNE)
        assertEquals(WatchKind.RATTLESNAKES, june.first().kind)
        assertFalse(WatchKind.RATTLESNAKES.matches("Crotaluspseudo x"))
        assertNotNull(june.firstOrNull { it.kind == WatchKind.POISON_IVY })
    }

    @Test
    fun hourAtAndFrom() {
        val h = { t: String -> HourlyForecast(Instant.parse(t), 1.0, null, null, null, null, "", true) }
        val r = WeatherReport(GeoPoint(40.0, -105.0), null, now, listOf(h("2026-12-05T17:00:00Z"), h("2026-12-05T18:00:00Z"), h("2026-12-05T19:00:00Z")), null, emptyList(), null)
        val at = now.plus(Duration.ofMinutes(20))
        assertEquals(Instant.parse("2026-12-05T18:00:00Z"), r.hourAt(at)!!.start)
        assertEquals(2, r.hoursFrom(at).size)
        assertNull(r.hourAt(Instant.parse("2026-12-05T21:00:00Z")))
    }
}
