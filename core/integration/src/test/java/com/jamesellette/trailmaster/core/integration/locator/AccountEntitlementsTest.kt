/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration.locator

import com.jamesellette.trailmaster.core.model.AccessTier
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

/** Session 23H: Pro comes from the account's plan. */
class AccountEntitlementsTest {
    private val now = Instant.parse("2026-12-09T12:00:00Z")

    @Test
    fun theAccountsPlanDecidesPro() {
        assertEquals(AccessTier.FREE, AccountEntitlements.tierOf(null, now))
        assertEquals(AccessTier.FREE, AccountEntitlements.tierOf(Plan(), now))
        assertEquals(AccessTier.PRO, AccountEntitlements.tierOf(Plan(PlanLevel.LIFETIME), now))
        assertEquals(AccessTier.PRO, AccountEntitlements.tierOf(Plan(PlanLevel.PRO, now.plusSeconds(3600)), now))
        // Saved on the phone before it ran out: Free once the date has passed.
        assertEquals(AccessTier.FREE, AccountEntitlements.tierOf(Plan(PlanLevel.PRO, now.minusSeconds(1)), now))
    }
}
