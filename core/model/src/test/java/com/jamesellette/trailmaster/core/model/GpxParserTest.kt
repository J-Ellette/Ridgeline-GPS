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

class GpxParserTest {
    private fun parse(xml: String) = GpxParser.parse(xml.byteInputStream())

    @Test
    fun readsTrackPointsElevationAndName() {
        val route = parse(
            """
            <?xml version="1.0"?>
            <gpx version="1.1" creator="test" xmlns="http://www.topografix.com/GPX/1/1">
              <wpt lat="1" lon="1"><name>Not this</name></wpt>
              <trk><name> Mount Sanitas </name>
                <trkseg>
                  <trkpt lat="40.0187" lon="-105.2981"><ele>1690.5</ele></trkpt>
                  <trkpt lat="40.0250" lon="-105.3050"/>
                </trkseg>
                <trkseg><trkpt lat="40.0300" lon="-105.3100"><ele>2068</ele></trkpt></trkseg>
              </trk>
            </gpx>
            """.trimIndent(),
        )
        assertEquals("Mount Sanitas", route.name)
        assertEquals(3, route.points.size)
        assertEquals(GeoPoint(40.0187, -105.2981, 1690.5), route.points.first())
        assertNull(route.points[1].elevationMeters)
        assertEquals(2068.0, route.points.last().elevationMeters!!, 0.0)
    }

    @Test
    fun fallsBackToRoutePointsWithoutNamespace() {
        val route = parse("""<gpx><rte><rtept lat="40" lon="-105"/><rtept lat="40.01" lon="-105"/></rte></gpx>""")
        assertNull(route.name)
        assertEquals(2, route.points.size)
        // 0.01° of latitude is about 1.11 km.
        assertEquals(1112.0, route.lengthMeters, 1.0)
    }

    @Test(expected = GpxFormatException::class)
    fun rejectsALineWithFewerThanTwoPoints() {
        parse("""<gpx><trk><trkseg><trkpt lat="40" lon="-105"/></trkseg></trk></gpx>""")
    }

    @Test(expected = GpxFormatException::class)
    fun rejectsNonXml() {
        parse("this is not gpx")
    }

    @Test(expected = GpxFormatException::class)
    fun rejectsDoctypeEntities() {
        parse(
            """<?xml version="1.0"?><!DOCTYPE gpx [<!ENTITY x SYSTEM "file:///etc/passwd">]>""" +
                """<gpx><trk><name>&x;</name><trkseg><trkpt lat="40" lon="-105"/><trkpt lat="41" lon="-105"/></trkseg></trk></gpx>""",
        )
    }
}
