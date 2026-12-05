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
}
