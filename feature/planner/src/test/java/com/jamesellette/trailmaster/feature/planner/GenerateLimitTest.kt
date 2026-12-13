/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.planner

import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Test

class GenerateLimitTest {
    private val december = YearMonth.of(2026, 12)

    @Test
    fun countsOnlyThisMonth() {
        assertEquals(2, GenerateLimit.used("2026-12", 2, december))
        assertEquals(0, GenerateLimit.used("2026-11", 3, december))
        assertEquals(0, GenerateLimit.used(null, 0, december))
    }

    @Test
    fun threeFreeAMonth() {
        assertEquals(3, GenerateLimit.left(0))
        assertEquals(1, GenerateLimit.left(2))
        assertEquals(0, GenerateLimit.left(3))
        assertEquals(0, GenerateLimit.left(7))
    }
}
