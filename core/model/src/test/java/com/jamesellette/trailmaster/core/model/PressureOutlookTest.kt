/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class PressureOutlookTest {
    private val start = 1_000_000_000L
    private val minute = 60_000L

    private fun steady(trend: PressureTrend = PressureTrend(), count: Int = 180, altitude: Double = 2_000.0): PressureTrend {
        for (i in 0..count) trend.add(start + i * minute, 800.0, altitude)
        return trend
    }

    @Test fun steadyRisingAndFallingHaveReliableOutlooks() {
        val steady = steady().outlook(start + 180 * minute)
        assertEquals(PressureReliability.READY, steady.status)
        assertEquals(PressureTendency.STEADY, steady.tendency)
        assertEquals(180 * minute, steady.observationMillis)
        assertEquals(181, steady.sampleCount)
        assertEquals(181, steady.samples.size)
        val rising = PressureTrend()
        val falling = PressureTrend()
        for (i in 0..180) {
            rising.add(start + i * minute, 800.0 + 4.0 * i / 180, 2_000.0)
            falling.add(start + i * minute, 800.0 - 4.0 * i / 180, 2_000.0)
        }
        assertEquals(PressureTendency.RISING, rising.outlook(start + 180 * minute).tendency)
        assertEquals(PressureTendency.FALLING_FAST, falling.outlook(start + 180 * minute).tendency)
    }

    @Test fun climbWithStableSeaLevelDoesNotWarn() {
        val trend = PressureTrend()
        for (i in 0..180) {
            val altitude = 2_000.0 + i * 600.0 / 180
            val station = 1013.0 * (1 - 0.0065 * altitude / 288.15).pow(5.255)
            trend.add(start + i * minute, station, altitude)
        }
        val outlook = trend.outlook(start + 180 * minute)
        assertEquals(PressureReliability.READY, outlook.status)
        assertEquals(PressureTendency.STEADY, outlook.tendency)
    }

    @Test fun missingPoorAndStaleAltitudeSuppressPredictionButKeepStationPressure() {
        val trend = steady()
        trend.add(start + 181 * minute, 799.0, null)
        val missing = trend.outlook(start + 181 * minute)
        assertEquals(PressureReliability.ALTITUDE_MISSING, missing.status)
        assertEquals(799.0, missing.latestStationHpa!!, 0.0)
        assertNull(missing.latestSeaLevelHpa)
        assertNull(missing.change3hHpa)
        trend.add(start + 182 * minute, 799.0, 2_000.0, 30f)
        assertEquals(PressureReliability.ALTITUDE_POOR, trend.outlook(start + 182 * minute).status)
        trend.add(start + 182 * minute + 60_000, 799.0, 2_000.0, null)
        assertEquals(PressureReliability.ALTITUDE_POOR, trend.outlook(start + 183 * minute).status)
        trend.add(start + 183 * minute, 799.0, 2_000.0, 10f, start + 180 * minute)
        assertEquals(PressureReliability.ALTITUDE_STALE, trend.outlook(start + 183 * minute).status)
    }

    @Test fun gapsBreakHistoryAndItCanRebuildAfterwards() {
        val trend = steady(count = 100)
        for (i in 110..130) trend.add(start + i * minute, 800.0, 2_000.0)
        val gap = trend.outlook(start + 130 * minute)
        assertEquals(PressureReliability.GAP, gap.status)
        assertNull(gap.change3hHpa)
        assertEquals(21, gap.sampleCount)
        assertTrue(gap.samples.size > gap.sampleCount)
        for (i in 131..220) trend.add(start + i * minute, 800.0, 2_000.0)
        assertEquals(PressureReliability.READY, trend.outlook(start + 220 * minute).status)
    }

    @Test fun staleSensorAndRapidElevationChangeSuppressOutlook() {
        val trend = steady()
        assertEquals(PressureReliability.STALE, trend.outlook(start + 186 * minute).status)
        trend.add(start + 181 * minute, 790.0, 2_200.0)
        assertEquals(PressureReliability.ELEVATION_CHANGE, trend.outlook(start + 181 * minute).status)
        assertNull(trend.outlook(start + 181 * minute).change3hHpa)
    }

    @Test fun shortHistoryRemainsBuildingAndLegacyTrendStillWorks() {
        val trend = steady(count = 30)
        assertEquals(PressureReliability.BUILDING, trend.outlook(start + 30 * minute).status)
        assertNull(trend.changeOver3h())
        assertEquals(PressureTendency.STEADY, steady().tendency())
    }

    @Test fun sameMinuteAltitudeLossUpdatesTheLatestSampleImmediately() {
        val trend = steady(count = 100)
        trend.add(start + 100 * minute + 30_000, 800.0, null)
        val outlook = trend.outlook(start + 100 * minute + 30_000)
        assertEquals(PressureReliability.ALTITUDE_MISSING, outlook.status)
        assertEquals(start + 100 * minute + 30_000, outlook.latestAtMillis)
        assertEquals(101, outlook.samples.size)
    }
}
