/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BoundingBoxTest {
    @Test
    fun ofPointsCoversAll() {
        val box = BoundingBox.of(listOf(GeoPoint(1.0, 2.0), GeoPoint(-1.0, 5.0), GeoPoint(3.0, -4.0)))
        assertEquals(BoundingBox(-1.0, -4.0, 3.0, 5.0), box)
        assertNull(BoundingBox.of(emptyList()))
    }

    @Test
    fun containsAndIntersects() {
        val box = BoundingBox(0.0, 0.0, 10.0, 10.0)
        assertTrue(GeoPoint(5.0, 5.0) in box)
        assertFalse(GeoPoint(11.0, 5.0) in box)
        assertTrue(box.intersects(BoundingBox(9.0, 9.0, 12.0, 12.0)))
        assertFalse(box.intersects(BoundingBox(11.0, 11.0, 12.0, 12.0)))
    }
}
