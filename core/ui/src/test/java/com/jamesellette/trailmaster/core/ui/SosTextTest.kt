/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.ui

import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.UnitSystem
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class SosTextTest {
    @Test fun numbersStayOutOfTheMessageAndCannotInjectUriParameters() {
        assertEquals(listOf("+15555550101"), recipients("+1 (555) 555-0101\n+15555550101"))
        assertNull(recipients("5555550101?body=unsafe"))
        assertNull(recipients("911"))
        assertEquals(emptyList<String>(), recipients(""))
    }

    @Test fun freshStaleAndMissingLocations() {
        val fix = SosPosition(GeoPoint(37.81187, -107.66372), 5f, 100000)
        fun draft(position: SosPosition?, now: Long) = sosDraft(position, now, UnitSystem.IMPERIAL, ZoneOffset.UTC)
        val fresh = draft(fix, 102000)
        assertTrue(fresh.contains("37.81187, -107.66372 (±17 ft)"))
        assertTrue(fresh.contains("mlat=37.81187&mlon=-107.66372"))
        assertTrue(draft(fix, 200000).contains("Last known position"))
        assertFalse(draft(null, 200000).contains("https"))
    }
}
