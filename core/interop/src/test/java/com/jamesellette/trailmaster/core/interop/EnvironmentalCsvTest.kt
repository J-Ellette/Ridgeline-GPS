/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.interop

import com.jamesellette.trailmaster.core.model.GeoPoint
import java.io.ByteArrayOutputStream
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class EnvironmentalCsvTest {
    @Test fun missingValuesAreBlankAndZeroIsPreserved() {
        val output = ByteArrayOutputStream()
        EnvironmentalCsv.write(listOf(
            TrackPoint(GeoPoint(1.0, 2.0, 3.0), Instant.ofEpochSecond(10), temperatureC = 0.0, humidityPercent = 55.0),
            TrackPoint(GeoPoint(1.0, 2.0), Instant.ofEpochSecond(11), pressureHpa = 1013.25),
        ), output)
        assertEquals(
            "timestamp,latitude,longitude,elevation_m,temperature_c,humidity_pct,pressure_hpa\r\n" +
                "1970-01-01T00:00:10Z,1,2,3,0,55,\r\n" +
                "1970-01-01T00:00:11Z,1,2,,,,1013.25\r\n",
            output.toString(Charsets.UTF_8.name()),
        )
    }
}
