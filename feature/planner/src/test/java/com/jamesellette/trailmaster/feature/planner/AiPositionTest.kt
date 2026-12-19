package com.jamesellette.trailmaster.feature.planner

import com.jamesellette.trailmaster.core.data.navigation.TimedPosition
import com.jamesellette.trailmaster.core.model.GeoPoint
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AiPositionTest {
    private val now = Instant.parse("2026-12-18T22:00:00Z")
    private val point = GeoPoint(36.06, -96.0)

    @Test
    fun autoCenterOnlyUsesARecentPhonePosition() {
        assertEquals(point, recentAiPosition(TimedPosition(point, now.minusSeconds(3599)), now))
        assertNull(recentAiPosition(TimedPosition(point, now.minusSeconds(3600)), now))
        assertNull(recentAiPosition(TimedPosition(point, now.minusSeconds(86400)), now))
        assertNull(recentAiPosition(null, now))
    }
}
