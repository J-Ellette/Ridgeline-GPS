/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HeartRateTest {
    private fun bytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }

    @Test
    fun `8-bit rate with skin contact and an RR interval, as a Polar H10 sends it`() {
        val m = HeartRateMeasurement.parse(bytes(0x16, 72, 0x2C, 0x03))!!
        assertEquals(72, m.bpm)
        assertEquals(true, m.skinContact)
        assertNull(m.energyKj)
        assertEquals(listOf(793), m.rrIntervalsMs) // 812/1024 s
    }

    @Test
    fun `16-bit rate, energy, two intervals and no contact`() {
        val m = HeartRateMeasurement.parse(bytes(0x1D, 0x8C, 0x00, 0x10, 0x00, 0x00, 0x04, 0x00, 0x02))!!
        assertEquals(140, m.bpm)
        assertEquals(false, m.skinContact)
        assertEquals(16, m.energyKj)
        assertEquals(listOf(1000, 500), m.rrIntervalsMs)
    }

    @Test
    fun `contact not supported, and short packets`() {
        assertEquals(HeartRateMeasurement(60, null), HeartRateMeasurement.parse(bytes(0x00, 60)))
        assertNull(HeartRateMeasurement.parse(bytes()))
        assertNull(HeartRateMeasurement.parse(bytes(0x01, 0x50))) // says 16-bit, has one byte
        assertNull(HeartRateMeasurement.parse(bytes(0x08, 0x50, 0x01))) // says energy, has half
    }

    @Test
    fun zones() {
        assertEquals(0, HeartRateZones.zone(90, 190))
        assertEquals(1, HeartRateZones.zone(95, 190)) // 50 %
        assertEquals(3, HeartRateZones.zone(140, 190)) // 74 %
        assertEquals(5, HeartRateZones.zone(185, 190))
        assertEquals(5, HeartRateZones.zone(200, 190))
        assertEquals(0, HeartRateZones.zone(120, 0))
        assertEquals(listOf(95..113, 114..132, 133..151, 152..170, 171..190), HeartRateZones.ranges(190))
        assertEquals(180, HeartRateZones.estimateMax(40))
    }

    @Test
    fun exertion() {
        assertEquals(Exertion.EASY, Exertion.fromHeartRate(110, 190))
        assertEquals(Exertion.MODERATE, Exertion.fromHeartRate(130, 190))
        assertEquals(Exertion.HARD, Exertion.fromHeartRate(160, 190))
        assertEquals(Exertion.VERY_HARD, Exertion.fromHeartRate(185, 190))
        assertNull(Exertion.fromHeartRate(120, 0))
        assertEquals(Exertion.EASY, Exertion.fromMets(2.5))
        assertEquals(Exertion.MODERATE, Exertion.fromMets(4.0))
        assertEquals(Exertion.HARD, Exertion.fromMets(7.0))
        assertEquals(Exertion.VERY_HARD, Exertion.fromMets(10.0))
    }

    private fun point(sec: Long, north: Double, ele: Double = 1000.0, segment: Int = 0) =
        TrackPoint(recordingId = 1, timestamp = Instant.ofEpochSecond(1_700_000_000 + sec), point = GeoPoint(40.0 + north, -105.0, ele), segment = segment)

    @Test
    fun `heart rate average and max, ignoring junk`() {
        val acc = PhysicalAccumulator(null)
        listOf(100, 120, 140, 0, 400).forEach { acc.heartRate(it, 0) }
        assertEquals(120, acc.stats.averageHeartRate)
        assertEquals(140, acc.stats.maxHeartRate)
        assertNull(acc.stats.caloriesKcal) // no weight
    }

    @Test
    fun `calories match the whole-hike equation, and a new segment isn't a stretch`() {
        val acc = PhysicalAccumulator(70.0)
        // 1.4 m/s (about 0.0000126° of latitude a second) for 10 minutes, a pause, then 10 more.
        val pts = (0..60).map { point(it * 10L, it * 10 * 0.0000126) } +
            (0..60).map { point(2000 + it * 10L, 0.01 + it * 10 * 0.0000126, segment = 1) }
        pts.forEach(acc::point)
        val whole = Calories.hiking(pts, 70.0)
        assertEquals(whole, acc.stats.caloriesKcal!!, 0.001)
        // About 3.3 METs at this speed on the flat.
        assertEquals(3.4, acc.stats.mets!!, 0.15)
    }

    @Test
    fun `steps and cadence from the phone's counter, through a phone restart`() {
        val acc = PhysicalAccumulator(null)
        acc.stepCounter(5000, 0)
        acc.stepCounter(5050, 30_000)
        acc.stepCounter(5110, 60_000)
        assertEquals(110L, acc.stats.steps)
        assertEquals(110, acc.stats.cadence)
        acc.stepCounter(20, 90_000) // the counter started again from 0
        acc.stepCounter(80, 120_000)
        assertEquals(110L + 60, acc.stats.steps)
    }

    @Test
    fun `totals carry on after a restart`() {
        val acc = PhysicalAccumulator(null)
        acc.restore(averageHeartRate = 100, maxHeartRate = 150, heartRateSamples = 10, caloriesKcal = null, steps = 900)
        acc.heartRate(210, 0)
        assertEquals(110, acc.stats.averageHeartRate)
        assertEquals(210, acc.stats.maxHeartRate)
        acc.stepCounter(40, 0)
        acc.stepCounter(60, 10_000)
        assertEquals(920L, acc.stats.steps)
    }
}
