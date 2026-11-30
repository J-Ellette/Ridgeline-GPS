/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.repository

import com.jamesellette.trailmaster.core.model.AccessTier
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What this user's account unlocks. Every layer and download checks it. */
interface EntitlementRepository {
    val tier: StateFlow<AccessTier>
}

/**
 * Everyone is on the free tier until purchases exist. Session 27 replaces this with Google Play
 * Billing (subscription state verified by our backend), behind the same interface.
 */
internal class FreeTierEntitlements @Inject constructor() : EntitlementRepository {
    private val current = MutableStateFlow(AccessTier.FREE)
    override val tier: StateFlow<AccessTier> = current.asStateFlow()
}
