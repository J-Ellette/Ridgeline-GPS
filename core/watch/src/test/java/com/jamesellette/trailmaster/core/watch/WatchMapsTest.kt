/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.watch

import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.NamedPoint
import com.jamesellette.trailmaster.core.model.PolylineCodec
import com.jamesellette.trailmaster.core.model.distanceMeters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchMapsTest {
    /** Due north from 40°N, a point every [step] metres. */
    private fun north(meters: Double, step: Double = 10.0): List<GeoPoint> =
        (0..(meters / step).toInt()).map { GeoPoint(40.0 + it * step / 111_195.0, -105.0) }

    /** A zigzag that can't be simplified away: 30 m east and back every 20 m north. */
    private fun zigzag(meters: Double): List<GeoPoint> =
        (0..(meters / 20).toInt()).map { GeoPoint(40.0 + it * 20 / 111_195.0, -105.0 + (it % 2) * 30 / 85_000.0) }

    @Test
    fun aShortLineGoesWholeAndItsKeyMovesWithTheWalking() {
        assertEquals(0.0, WatchMaps.windowStart(20_000.0, 15_000.0), 0.0)
        val key = WatchMaps.key("ROUTE:1", 0.0, 1_200.0)
        assertEquals(key, WatchMaps.key("ROUTE:1", 0.0, 1_400.0))
        assertNotEquals(key, WatchMaps.key("ROUTE:1", 0.0, 1_600.0))
        assertNotEquals(key, WatchMaps.key("TRAIL:1", 0.0, 1_200.0))
    }

    @Test
    fun aLongLineGoesAsAStretchAroundTheHikerThatMovesOnInSteps() {
        val length = 4_000_000.0
        assertEquals(0.0, WatchMaps.windowStart(length, 5_000.0), 0.0)
        assertEquals(1_180_000.0, WatchMaps.windowStart(length, 1_204_000.0), 0.0)
        assertEquals(1_180_000.0, WatchMaps.windowStart(length, 1_209_000.0), 0.0)
        assertEquals(1_190_000.0, WatchMaps.windowStart(length, 1_211_000.0), 0.0)
        // Never past the end.
        assertEquals(length - WatchMaps.WINDOW_METERS, WatchMaps.windowStart(length, length), 0.0)
    }

    @Test
    fun theStretchReachesBothEnds() {
        val line = north(10_000.0, step = 100.0)
        val cut = WatchMaps.cut(line, 2_050.0, 3_050.0)
        assertTrue(WatchMaps.lengthOf(cut) in 1_000.0..1_300.0)
        // One long segment across the whole stretch still gives it.
        assertEquals(2, WatchMaps.cut(listOf(line.first(), line.last()), 2_000.0, 3_000.0).size)
    }

    @Test
    fun theTailIsTheLastStretchWalked() {
        val track = north(10_000.0)
        val tail = WatchMaps.tail(track, 2_000.0)
        assertEquals(track.last(), tail.last())
        assertEquals(2_000.0, WatchMaps.lengthOf(tail), 15.0)
    }

    @Test
    fun aStraightLineNeedsOnlyItsEnds() {
        assertEquals(2, WatchMaps.fit(north(5_000.0), 100).size)
        assertTrue(WatchMaps.fit(zigzag(5_000.0), 100).size <= 100)
    }

    @Test
    fun thePctFitsInOneMessageWithThePlacesNearTheHiker() {
        // 2,000 km of switchbacks, the hiker 1,000 km along.
        val line = zigzag(2_000_000.0)
        // Each zigzag step is about 36 m: the place 5 km past the hiker.
        val near = generateSequence(0 to 0.0) { (i, along) -> i + 1 to along + distanceMeters(line[i], line[i + 1]) }
            .first { it.second >= 1_005_000.0 }.first
        val waypoints = listOf(
            NamedPoint("Near", line[near]),
            NamedPoint("Far behind", line[1_000]),
        )
        val map = WatchMaps.build("k", "Pacific Crest Trail", line, waypoints, 1_000_000.0, zigzag(40_000.0))
        assertTrue(WatchJson.encode(map).size <= WatchMaps.MAX_BYTES)
        assertEquals(listOf("Near"), map.places.map { it.name })
        val stretch = PolylineCodec.decodeParts(map.line).single()
        assertTrue(WatchMaps.lengthOf(stretch) > 30_000.0)
        assertEquals(map, WatchJson.map(WatchJson.encode(map)))
    }

    @Test
    fun withNothingFollowedItsTheTrackAlone() {
        val map = WatchMaps.build("k", null, emptyList(), emptyList(), null, north(3_000.0))
        assertEquals("", map.line)
        assertEquals(2, PolylineCodec.decodeParts(map.track).single().size)
    }
}
