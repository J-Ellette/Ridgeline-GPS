/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class HikeTotalsTest {
    private fun hike(start: String, meters: Double, status: RecordingStatus = RecordingStatus.FINISHED) =
        Recording(name = "h", status = status, startedAt = Instant.parse(start), distanceMeters = meters, ascentMeters = meters / 10, movingTimeMillis = 1000)

    private val chicago = ZoneId.of("America/Chicago")
    private val hikes = listOf(
        hike("2026-03-01T15:00:00Z", 1000.0),
        // New Year's Eve evening in Chicago is already 2027 in UTC: it counts for 2026 there.
        hike("2027-01-01T02:00:00Z", 2000.0),
        hike("2027-02-01T15:00:00Z", 4000.0),
        hike("2026-06-01T15:00:00Z", 8000.0, RecordingStatus.RECORDING),
    )

    @Test
    fun allTimeCountsFinishedHikesOnly() {
        assertEquals(HikeTotals(3, 7000.0, 700.0, 3000), HikeTotals.of(hikes, zone = chicago))
    }

    @Test
    fun aYearIsTheHikersYear() {
        assertEquals(HikeTotals(2, 3000.0, 300.0, 2000), HikeTotals.of(hikes, year = 2026, zone = chicago))
        assertEquals(HikeTotals(1, 4000.0, 400.0, 1000), HikeTotals.of(hikes, year = 2027, zone = chicago))
        assertEquals(HikeTotals(), HikeTotals.of(hikes, year = 2020, zone = chicago))
    }
}
