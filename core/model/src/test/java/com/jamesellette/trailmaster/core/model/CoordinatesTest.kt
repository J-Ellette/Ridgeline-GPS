/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Expected values from pyproj 3.8 (PROJ's UTM) and the `mgrs` package (NGA GeoTrans), to the metre. */
class CoordinatesTest {
    private data class Case(val lat: Double, val lon: Double, val utm: String, val mgrs: String)

    private val cases = listOf(
        Case(40.015, -105.2705, "13T 476915 4429457", "13T DE 76915 29457"), // Boulder
        Case(0.0, 0.0, "31N 166021 0", "31N AA 66021 00000"),
        Case(-33.8568, 151.2153, "56H 334900 6252288", "56H LH 34900 52288"), // Sydney
        Case(64.1466, -21.9426, "27W 454138 7113689", "27W VM 54138 13689"), // Reykjavík
        Case(78.2232, 15.6267, "33X 514278 8683355", "33X WG 14278 83355"), // Svalbard's wide zone
        Case(60.39, 5.32, "32V 297230 6700510", "32V KN 97230 00510"), // Bergen: Norway's zone 32
        Case(-79.9, -60.0, "21C 441292 1128062", "21C VM 41292 28062"),
        Case(83.9, 10.0, "33X 440754 9319502", "33X VP 40754 19502"),
        Case(47.6062, -122.3321, "10T 550200 5272748", "10T ET 50200 72748"), // Seattle
        Case(-0.000001, 179.999, "60M 833867 9999999", "60M ZE 33867 99999"),
    )

    @Test
    fun utmMatchesProj() = cases.forEach { c ->
        assertEquals("${c.lat}, ${c.lon}", c.utm, Coordinates.format(GeoPoint(c.lat, c.lon), CoordinateFormat.UTM))
    }

    @Test
    fun mgrsMatchesGeoTrans() = cases.forEach { c ->
        assertEquals("${c.lat}, ${c.lon}", c.mgrs, Coordinates.format(GeoPoint(c.lat, c.lon), CoordinateFormat.MGRS))
    }

    @Test
    fun decimalAndDms() {
        val p = GeoPoint(40.015, -105.2705)
        assertEquals("40.01500, -105.27050", Coordinates.format(p, CoordinateFormat.DECIMAL))
        assertEquals("40°00′54.0″ N 105°16′13.8″ W", Coordinates.format(p, CoordinateFormat.DMS))
        assertEquals("33°51′24.5″ S 151°12′55.1″ E", Coordinates.dms(GeoPoint(-33.8568, 151.2153)))
        // 59.97″ rounds up into the next minute instead of showing 60.0″.
        assertEquals("10°01′00.0″ N 020°00′00.0″ E", Coordinates.dms(GeoPoint(10.0 + 59.97 / 3600.0, 20.0)))
    }

    @Test
    fun outsideUtmFallsBackToDms() {
        val pole = GeoPoint(89.0, 0.0)
        assertNull(Coordinates.utm(pole))
        assertEquals(Coordinates.dms(pole), Coordinates.format(pole, CoordinateFormat.MGRS))
    }
}
