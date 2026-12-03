/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data

import com.jamesellette.trailmaster.core.data.library.LibraryFiles
import com.jamesellette.trailmaster.core.data.library.RoomLibraryRepository
import com.jamesellette.trailmaster.core.interop.TrackPoint
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.Difficulty
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.Trail
import com.jamesellette.trailmaster.core.model.TrailShape
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryTest {
    private val t0 = Instant.parse("2026-11-28T15:00:00Z")
    private fun p(seconds: Long, northMeters: Double) = TrackPoint(GeoPoint(40.0 + northMeters / 111_195.0, -105.0), t0.plusSeconds(seconds))

    @Test
    fun movingTimeSkipsStopsAndLongGaps() {
        val walk = listOf(p(0, 0.0), p(60, 60.0), p(120, 120.0)) // 1 m/s: moving
        val stop = listOf(p(120, 120.0), p(300, 121.0)) // 3 minutes standing still
        val gap = listOf(p(300, 121.0), p(1200, 1500.0)) // 15 minutes without a fix
        assertEquals(120_000L, RoomLibraryRepository.movingMillis(listOf(walk + stop.drop(1) + gap.drop(1))))
    }

    @Test
    fun similarLengthsAllowFivePercent() {
        assertTrue(RoomLibraryRepository.similar(10_000.0, 10_400.0))
        assertFalse(RoomLibraryRepository.similar(10_000.0, 11_000.0))
    }

    @Test
    fun trailFilesCarryBranchesAndTheStart() {
        val trail = Trail(
            id = "r1", name = "Loop", lengthMeters = 1000.0, ascentMeters = 10.0, descentMeters = 10.0, shape = TrailShape.LOOP,
            difficulty = Difficulty.EASY, start = GeoPoint(40.0, -105.0), bounds = BoundingBox(40.0, -105.0, 40.1, -104.9),
            geometry = listOf(GeoPoint(40.0, -105.0), GeoPoint(40.1, -105.0)), branches = listOf(listOf(GeoPoint(40.05, -105.0), GeoPoint(40.05, -104.9))),
            updatedAt = t0,
        )
        val file = LibraryFiles.trailFile(trail)
        assertEquals(listOf("Loop", "Loop (branch 1)"), file.routes.map { it.name })
        assertEquals("Loop: start", file.waypoints.single().name)
    }
}
