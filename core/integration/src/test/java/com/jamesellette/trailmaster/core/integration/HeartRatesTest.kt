/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration

import com.jamesellette.trailmaster.core.integration.health.HeartRates
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.TrackPoint
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class HeartRatesTest {
    private val t0 = Instant.parse("2026-12-04T15:00:00Z")
    private fun point(id: Long, seconds: Long) = TrackPoint(id = id, recordingId = 1, timestamp = t0.plusSeconds(seconds), point = GeoPoint(40.0, -105.0))

    @Test
    fun eachPointTakesTheNearestSampleWithinAMinute() {
        val points = listOf(point(1, 0), point(2, 25), point(3, 50), point(4, 400))
        val samples = listOf(t0.plusSeconds(10) to 100, t0.plusSeconds(40) to 120, t0.plusSeconds(500) to 140)
        // 25 s is 15 s from the first sample and 15 s from the second: either is fine, but it's one of them.
        val matched = HeartRates.match(points, samples)
        assertEquals(100, matched[1])
        assertEquals(120, matched[3])
        assertEquals(true, matched[2] in setOf(100, 120))
        // 400 s is 100 s from the nearest sample: no heart rate rather than a stale one.
        assertEquals(null, matched[4])
    }

    @Test
    fun noSamplesNoHeartRate() {
        assertEquals(emptyMap<Long, Int>(), HeartRates.match(listOf(point(1, 0)), emptyList()))
    }
}
