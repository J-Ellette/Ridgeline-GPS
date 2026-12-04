/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class TrailMilesTest {
    @Test
    fun ourLineIsStretchedToThePublishedLength() {
        // Our AT is 3,404 km; the published length is 2,197.4 mi.
        val miles = TrailMiles(listOf(0.0 to 0.0, 3_404_000.0 to 2197.4), approximate = true)
        assertEquals(1098.7, miles.mileAt(1_702_000.0), 0.01)
        assertEquals(1_702_000.0, miles.metersAt(1098.7), 1.0)
        assertEquals(2197.4, miles.mileAt(3_404_000.0), 1e-9)
    }

    @Test
    fun landmarksBendTheScale() {
        // A landmark at mile 702 that our line reaches after 1,100 km.
        val miles = TrailMiles(listOf(0.0 to 0.0, 1_100_000.0 to 702.0, 4_270_000.0 to 2653.0), approximate = false)
        assertEquals(702.0, miles.mileAt(1_100_000.0), 1e-9)
        assertEquals(351.0, miles.mileAt(550_000.0), 1e-9)
        assertEquals(1_100_000.0, miles.metersAt(702.0), 1e-6)
    }
}
