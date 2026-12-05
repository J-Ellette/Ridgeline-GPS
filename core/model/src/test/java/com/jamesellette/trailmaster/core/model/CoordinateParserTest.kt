/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class CoordinateParserTest {
    private fun check(text: String, lat: Double, lon: Double) {
        val p = assertNotNull(text, CoordinateParser.parse(text)).let { CoordinateParser.parse(text)!! }
        assertEquals(text, lat, p.latitude, 1e-4)
        assertEquals(text, lon, p.longitude, 1e-4)
    }

    @Test
    fun decimalDegrees() {
        check("39.99850, -105.29312", 39.9985, -105.29312)
        check("39.9985,-105.29312", 39.9985, -105.29312)
        check("39.9985 -105.29312", 39.9985, -105.29312)
        check("39.9985 N, 105.29312 W", 39.9985, -105.29312)
        check("N39.9985 W105.29312", 39.9985, -105.29312)
        check("105.29312 W, 39.9985 N", 39.9985, -105.29312)
    }

    @Test
    fun degreesMinutesAndSeconds() {
        // As the app shows them (Session 18B).
        check(Coordinates.dms(GeoPoint(39.9985, -105.29312)), 39.9985, -105.29312)
        check("39°59'54.6\"N 105°17'35.2\"W", 39.99850, -105.29311)
        check("39 59 54.6 N 105 17 35.2 W", 39.99850, -105.29311)
        check("-33 51 54 S".replace("-", "") + " 151 12 36 E", -33.865, 151.21)
    }

    @Test
    fun degreesAndDecimalMinutes() {
        check("N 39° 59.910' W 105° 17.587'", 39.9985, -105.29312)
    }

    @Test
    fun nonsenseIsRefused() {
        assertNull(CoordinateParser.parse(""))
        assertNull(CoordinateParser.parse("Boulder"))
        assertNull(CoordinateParser.parse("95, 20"))
        assertNull(CoordinateParser.parse("40 N 41 N"))
        assertNull(CoordinateParser.parse("40 75 N 105 W"))
        assertNull(CoordinateParser.parse("12"))
    }

    @Test
    fun utmAndMgrs() {
        // Boulder, as the app shows it in each format (Session 18B).
        check("13T 476915 4429457", 40.015, -105.2705)
        check("13T 476915mE 4429457mN", 40.015, -105.2705)
        check("13T DE 76915 29457", 40.015, -105.2705)
        check("13tde7691529457", 40.015, -105.2705)
        // USNG to 100 m: the middle of the 100 m square.
        val coarse = CoordinateParser.parse("13T DE 769 294")!!
        assertEquals(40.015, coarse.latitude, 0.001)
        assertEquals(-105.2705, coarse.longitude, 0.001)
    }

    @Test
    fun gridRoundTripsEverywhere() {
        val places = listOf(
            GeoPoint(40.015, -105.2705), GeoPoint(-33.865, 151.21), GeoPoint(61.2, -149.9), GeoPoint(19.6, -155.5),
            GeoPoint(-54.8, -68.3), GeoPoint(0.2, 36.8), GeoPoint(-0.2, -78.5), GeoPoint(78.2, 15.6), GeoPoint(47.6, -122.33),
        )
        for (p in places) {
            for (format in listOf(CoordinateFormat.UTM, CoordinateFormat.MGRS)) {
                val text = Coordinates.format(p, format)
                val back = CoordinateParser.parse(text)
                assertNotNull(text, back)
                // Shown to the metre (floored), read back to the middle of that metre.
                assertEquals(text, 0.0, distanceMeters(p, back!!), 2.0)
            }
        }
    }

    @Test
    fun utmInverseIsExact() {
        for (lat in listOf(-79.0, -45.0, -1.0, 1.0, 33.0, 64.0, 83.0)) {
            for (lonOff in listOf(-3.0, -1.5, 0.0, 2.9)) {
                val p = GeoPoint(lat, -105.0 + lonOff)
                val u = Coordinates.utmInZone(p, 13)!!
                val back = Coordinates.fromUtm(13, lat >= 0, u.easting, u.northing)
                assertEquals("$lat $lonOff", 0.0, distanceMeters(p, back), 0.01)
            }
        }
    }

    @Test
    fun badGridReferencesAreRefused() {
        assertNull(CoordinateParser.parse("13T DE 7688 293"))
        assertNull(CoordinateParser.parse("61T DE 76887 29365"))
        assertNull(CoordinateParser.parse("13I DE 1 1"))
        // DE in band C is nowhere near band C.
        assertNull(CoordinateParser.parse("13C DE 76887 29365"))
        assertNull(CoordinateParser.parse("13T 4768 4429365"))
    }
}
