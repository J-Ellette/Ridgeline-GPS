/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingTest {
    private val t0 = Instant.parse("2026-12-04T15:00:00Z")
    private val start = GeoPoint(40.0, -105.28)
    private fun at(seconds: Long, northMeters: Double, accuracy: Float = 5f) =
        Fix(t0.plusSeconds(seconds), LoopPlanning.destination(start, northMeters, 0.0), accuracy, null, null)

    @Test
    fun theFilterKeepsWalkingAndDropsJunk() {
        val f = TrackFilter(RecordingMode.HIGH_ACCURACY)
        assertEquals(FixDecision.Keep(newSegment = true), f.accept(at(0, 0.0)))
        assertEquals(FixDecision.Keep(newSegment = false), f.accept(at(5, 6.0)))
        // A 60 m wobble: worse than high-accuracy mode allows.
        assertEquals(FixDecision.TooInaccurate, f.accept(at(6, 8.0, accuracy = 60f)))
        // 500 m in a second: a bad fix, not a hiker.
        assertEquals(FixDecision.Jump, f.accept(at(7, 506.0)))
        // Standing still: jitter of a metre isn't a step.
        assertEquals(FixDecision.Stationary, f.accept(at(8, 7.0)))
        // Three minutes without a fix (a tunnel, a canyon): the next one starts a new segment.
        assertEquals(FixDecision.Keep(newSegment = true), f.accept(at(200, 120.0)))
    }

    @Test
    fun battterySaverAcceptsLooserFixes() {
        val f = TrackFilter(RecordingMode.BATTERY_SAVER)
        f.accept(at(0, 0.0))
        assertEquals(FixDecision.Keep(newSegment = false), f.accept(at(10, 15.0, accuracy = 40f)))
    }

    @Test
    fun statsCountDistanceMovingTimeAndClimb() {
        val acc = StatsAccumulator()
        // 10 minutes walking north at 1 m/s, climbing 1 m every 10 s, a point every 10 s.
        for (k in 0..60) acc.add(t0.plusSeconds(k * 10L), LoopPlanning.destination(start, k * 10.0, 0.0), 2000.0 + k, 5f, newSegment = k == 0)
        val s = acc.stats
        assertEquals(600.0, s.distanceMeters, 1.0)
        assertEquals(600_000, s.movingMillis)
        assertEquals(60.0, s.ascentMeters, 3.0)
        assertEquals(0.0, s.headingDegrees!!, 0.5)
        assertEquals(10.0, s.gradePercent!!, 0.5)
        assertEquals(1000.0, s.paceSecondsPerKm!!, 1.0)
        // Then two minutes standing still: moving time stops after a minute of it.
        for (k in 1..12) acc.add(t0.plusSeconds(600 + k * 10L), LoopPlanning.destination(start, 600.0 + (k % 2) * 0.1, 0.0), 2060.0, 5f, newSegment = false)
        assertTrue(acc.stats.autoPaused)
        assertEquals(660_000.0, acc.stats.movingMillis.toDouble(), 10_000.0)
        assertEquals(720_000, acc.stats.elapsedMillis)
    }

    @Test
    fun aNewSegmentIsntWalked() {
        val acc = StatsAccumulator()
        acc.add(t0, start, null, 5f, newSegment = true)
        acc.add(t0.plusSeconds(10), LoopPlanning.destination(start, 10.0, 0.0), null, 5f, newSegment = false)
        // Resumed an hour later, 2 km away (the phone was off): neither the distance nor the time counts.
        acc.add(t0.plusSeconds(3600), LoopPlanning.destination(start, 2010.0, 0.0), null, 5f, newSegment = true)
        assertEquals(10.0, acc.stats.distanceMeters, 0.5)
        assertEquals(10_000, acc.stats.movingMillis)
    }

    @Test
    fun theBarometerIsPulledTowardsGps() {
        val b = AltitudeBlender()
        // The barometer reads 50 m low (weather); GPS says 2000 m.
        assertEquals(2000.0, b.update(2000.0, 5f, 1950.0)!!, 1e-9)
        // A GPS altitude with no vertical accuracy isn't trusted.
        assertEquals(1950.0 + 50.0, b.update(0.0, null, 1950.0)!!, 1e-9)
        // A 10 m climb shows at once from the barometer, even with noisy GPS.
        assertEquals(2010.0, b.update(2030.0, 5f, 1960.0)!!, 1.0)
        // Without a barometer: GPS, smoothed.
        val g = AltitudeBlender()
        assertNull(g.update(1000.0, null, null))
        assertEquals(1000.0, g.update(1000.0, 5f, null)!!, 1e-9)
        assertEquals(1002.0, g.update(1010.0, 5f, null)!!, 1e-9)
        assertNull(AltitudeBlender().update(null, null, null))
        // A barometer but no GPS altitude yet: its own reading, so climb still counts.
        assertEquals(1600.0, AltitudeBlender().update(null, null, 1600.0)!!, 1e-9)
    }

    @Test
    fun aJumpInAltitudeIsntClimb() {
        val acc = StatsAccumulator()
        // The first point at 0 m (a bad GPS altitude), then the barometer's 1,650 m, then a real 10 m climb.
        acc.add(t0, start, 0.0, 5f, newSegment = true)
        acc.add(t0.plusSeconds(5), LoopPlanning.destination(start, 5.0, 0.0), 1650.0, 5f, newSegment = false)
        acc.add(t0.plusSeconds(60), LoopPlanning.destination(start, 60.0, 0.0), 1660.0, 5f, newSegment = false)
        assertEquals(10.0, acc.stats.ascentMeters, 1e-9)
    }

    @Test
    fun fixQuality() {
        assertEquals(FixQuality.GOOD, FixQuality.of(8f, 1_000))
        assertEquals(FixQuality.POOR, FixQuality.of(40f, 1_000))
        assertEquals(FixQuality.NONE, FixQuality.of(8f, 45_000))
        assertFalse(FixQuality.of(8f, null) == FixQuality.GOOD)
    }

    @Test
    fun savedPointsGiveTheSameStatsAfterARestart() {
        val points = (0..30).map { k ->
            TrackPoint(recordingId = 1, timestamp = t0.plusSeconds(k * 10L), point = LoopPlanning.destination(start, k * 10.0, 0.0).copy(elevationMeters = 2000.0 + k), accuracyMeters = 5f, segment = if (k > 20) 1 else 0)
        }
        val s = StatsAccumulator.of(points)
        // The jump from point 20 to 21 starts segment 1: 200 m + 90 m walked.
        assertEquals(290.0, s.distanceMeters, 1.0)
    }
}
