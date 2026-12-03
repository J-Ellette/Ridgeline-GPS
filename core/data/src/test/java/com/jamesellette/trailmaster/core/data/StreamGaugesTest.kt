/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data

import com.jamesellette.trailmaster.core.data.pois.StreamGauges
import com.jamesellette.trailmaster.core.model.GeoPoint
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StreamGaugesTest {
    // Trimmed from api.waterdata.usgs.gov's latest-continuous answer near Boulder (Dec 2, 2026).
    private val answer = """{"type":"FeatureCollection","features":[
        {"type":"Feature","properties":{"monitoring_location_id":"USGS-06730160","parameter_code":"00065","time":"2026-10-01T07:05:00+00:00","value":null},
         "geometry":{"type":"Point","coordinates":[-105.348777,40.057611]}},
        {"type":"Feature","properties":{"monitoring_location_id":"USGS-06730200","parameter_code":"00060","time":"2026-12-03T00:15:00+00:00","value":"2.44"},
         "geometry":{"type":"Point","coordinates":[-105.178333,40.051667]}},
        {"type":"Feature","properties":{"monitoring_location_id":"USGS-06730200","parameter_code":"00065","time":"2026-12-03T00:15:00+00:00","value":"3.64"},
         "geometry":{"type":"Point","coordinates":[-105.178333,40.051667]}},
        {"type":"Feature","properties":{"monitoring_location_id":"USGS-06726900","parameter_code":"00060","time":"1995-04-01T06:45:00+00:00","value":"0.25"},
         "geometry":{"type":"Point","coordinates":[-105.3486,40.0116]}}]}"""

    @Test
    fun keepsRecentReadingsBySite() {
        val readings = StreamGauges.parseLatest(answer, GeoPoint(40.05, -105.2), Instant.parse("2026-12-03T01:00:00Z"))
        val r = readings.single()
        assertEquals("USGS-06730200", r.siteId)
        assertEquals(2.44, r.dischargeCfs!!, 1e-9)
        assertEquals(3.64, r.gaugeHeightFeet!!, 1e-9)
        assertEquals(Instant.parse("2026-12-03T00:15:00Z"), r.observedAt)
        assertEquals(1900.0, r.distanceMeters, 100.0)
    }

    @Test
    fun noRecentReadingsMeansNoGauge() {
        assertNull(StreamGauges.parseLatest(answer, GeoPoint(40.05, -105.2), Instant.parse("2026-12-10T00:00:00Z")).firstOrNull())
    }

    @Test
    fun tidiesSiteNames() {
        assertEquals("Boulder Creek at North 75th Street near Boulder, CO", StreamGauges.tidy("BOULDER CREEK AT NORTH 75TH STREET NEAR BOULDER, CO"))
        assertEquals("Bummers Gulch near El Vado, CO.", StreamGauges.tidy("BUMMERS GULCH NEAR EL VADO, CO."))
        assertEquals("Big Thompson below Moraine Park near Estes Park, CO", StreamGauges.tidy("BIG THOMPSON BL MORAINE PARK NR ESTES PARK, CO"))
        assertEquals("North Fork Big Thompson River at Drake, CO", StreamGauges.tidy("NF BIG THOMPSON R AT DRAKE, CO"))
    }
}
