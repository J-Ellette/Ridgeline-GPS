/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.safety

import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.Difficulty
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.Route
import com.jamesellette.trailmaster.core.model.Trail
import com.jamesellette.trailmaster.core.model.TrailShape
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class GroupLinesTest {
    private val line = listOf(GeoPoint(40.0, -105.3), GeoPoint(40.01, -105.3))
    private val route = Route(id = 1, name = "Saved", geometry = line, createdAt = Instant.EPOCH, updatedAt = Instant.EPOCH)

    private fun trail(id: String, geometry: List<GeoPoint> = line) = Trail(
        id = id, name = id, lengthMeters = 1.0, ascentMeters = 0.0, descentMeters = 0.0, shape = TrailShape.entries.first(),
        difficulty = Difficulty.entries.first(), start = line.first(), bounds = BoundingBox.of(line)!!, geometry = geometry, updatedAt = Instant.EPOCH,
    )

    @Test fun openedTrailComesFirstWithoutBeingOnTheWishlist() {
        val lines = groupLines(trail("a"), listOf(route), listOf(trail("b")))
        assertEquals(listOf("ta", "r1", "tb"), lines.map { it.key })
        assertEquals("a", lines.first().trailId)
    }

    @Test fun aWishlistTrailIsListedOnce() =
        assertEquals(listOf("tb", "r1", "ta"), groupLines(trail("b"), listOf(route), listOf(trail("a"), trail("b"))).map { it.key })

    @Test fun fromProfileOrWithAMissingOrEmptyTrailTheListIsAsBefore() {
        assertEquals(listOf("r1", "tb"), groupLines(null, listOf(route), listOf(trail("b"))).map { it.key })
        assertEquals(listOf("r1"), groupLines(trail("a", line.take(1)), listOf(route), emptyList()).map { it.key })
    }
}
