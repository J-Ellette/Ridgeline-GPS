/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AirAndHotspotsTest {
    // A trail running 2 km north from near Boulder.
    private val line = (0..20).map { GeoPoint(40.0 + it * 0.001, -105.3) }

    private fun square(lat: Double, lon: Double, half: Double) = listOf(
        GeoPoint(lat - half, lon - half), GeoPoint(lat - half, lon + half), GeoPoint(lat + half, lon + half), GeoPoint(lat + half, lon - half),
    )

    @Test
    fun theWorstAirAlongTheLine() {
        val hour = Instant.parse("2026-12-05T20:00:00Z")
        val good = AqiArea(AqiCategory.GOOD, hour, listOf(square(40.0, -105.3, 0.5)))
        // A smoky patch over the trail's north end.
        val smoke = AqiArea(AqiCategory.SENSITIVE, hour, listOf(square(40.02, -105.3, 0.005)))
        val elsewhere = AqiArea(AqiCategory.HAZARDOUS, hour, listOf(square(45.0, -110.0, 0.5)))
        val air = AirAndHotspots.airAlong(listOf(good, smoke, elsewhere), line)!!
        assertEquals(AqiCategory.SENSITIVE, air.category)
        assertEquals(hour, air.observedAt)
        assertTrue(air.category.warns)
        assertFalse(AqiCategory.MODERATE.warns)
        // No contour there (no monitors near): no reading, never "good".
        assertNull(AirAndHotspots.airAlong(listOf(elsewhere), line))
    }

    @Test
    fun hotspotsNearTheLine() {
        fun spot(lat: Double, lon: Double, at: String) = FireHotspot(GeoPoint(lat, lon), Instant.parse(at), "NOAA-21", "nominal", 3.2)
        val spots = listOf(
            spot(40.01, -105.25, "2026-12-05T09:00:00Z"), // about 4.3 km east of the line
            spot(40.01, -105.24, "2026-12-05T20:00:00Z"), // about 5.1 km east, later
            spot(40.5, -105.3, "2026-12-05T21:00:00Z"), // about 53 km north: too far
            spot(33.0, -112.0, "2026-12-05T21:00:00Z"), // Arizona
        )
        val near = AirAndHotspots.hotspotsNear(spots, line)!!
        assertEquals(2, near.count)
        assertEquals(4_260.0, near.nearestMeters, 100.0)
        assertEquals(Instant.parse("2026-12-05T20:00:00Z"), near.latest)
        assertTrue(near.nearestMeters <= RouteConditions.FIRE_WARN_METERS)
        assertNull(AirAndHotspots.hotspotsNear(spots.drop(2), line))
    }

    @Test
    fun categoriesByNameAndCode() {
        assertEquals(AqiCategory.SENSITIVE, AqiCategory.named("Unhealthy for Sensitive Groups"))
        assertEquals(AqiCategory.VERY_UNHEALTHY, AqiCategory.named(" very unhealthy "))
        assertNull(AqiCategory.named(" "))
        assertEquals(AqiCategory.HAZARDOUS, AqiCategory.of(6))
        assertNull(AqiCategory.of(0))
    }

    @Test
    fun forecastsFromTodayOn() {
        val today = LocalDate.of(2026, 12, 5)
        fun f(date: LocalDate, c: AqiCategory?) = AirForecast("Denver-Boulder", "CDPHE", date, c, "PM2.5", false)
        val list = AirAndHotspots.forecastsFor(
            listOf(f(today.plusDays(1), AqiCategory.GOOD), f(today.minusDays(1), AqiCategory.UNHEALTHY), f(today, AqiCategory.MODERATE)),
            today,
        )
        assertEquals(listOf(today, today.plusDays(1)), list.map { it.date })
    }
}
