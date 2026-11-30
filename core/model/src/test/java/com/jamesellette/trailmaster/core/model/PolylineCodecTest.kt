/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class PolylineCodecTest {
    @Test
    fun emptyRoundTrip() {
        assertEquals("", PolylineCodec.encode(emptyList()))
        assertEquals(emptyList<GeoPoint>(), PolylineCodec.decode(""))
    }

    @Test
    fun roundTripWithinTenCentimetres() {
        val points = listOf(
            GeoPoint(34.626693, -84.193853), // Springer Mountain, AT southern terminus
            GeoPoint(34.6271234, -84.1941119),
            GeoPoint(45.904354, -68.921274), // Katahdin
            GeoPoint(-33.8688197, 151.2092955),
            GeoPoint(0.0, 0.0),
        )
        val decoded = PolylineCodec.decode(PolylineCodec.encode(points))
        assertEquals(points.size, decoded.size)
        points.zip(decoded).forEach { (a, b) ->
            assertTrue(abs(a.latitude - b.latitude) <= 5e-7)
            assertTrue(abs(a.longitude - b.longitude) <= 5e-7)
        }
    }

    @Test
    fun matchesKnownEncodingAtPrecisionSix() {
        // Reference value for the polyline6 format used by OSRM and Valhalla.
        val encoded = PolylineCodec.encode(listOf(GeoPoint(38.5, -120.2), GeoPoint(40.7, -120.95)))
        assertEquals("_izlhA~rlgdF_{geC~ywl@", encoded)
    }

    @Test
    fun extremeCoordinatesRoundTrip() {
        val points = listOf(GeoPoint(90.0, 180.0), GeoPoint(-90.0, -180.0), GeoPoint(90.0, 180.0))
        assertEquals(points, PolylineCodec.decode(PolylineCodec.encode(points)))
    }

    @Test(expected = IllegalArgumentException::class)
    fun truncatedInputFails() {
        PolylineCodec.decode("_izlhA~rlgdF_{ge")
    }
}
