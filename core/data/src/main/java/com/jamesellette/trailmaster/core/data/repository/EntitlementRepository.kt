/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.repository

import com.jamesellette.trailmaster.core.model.AccessTier
import kotlinx.coroutines.flow.StateFlow

/**
 * What this user's account unlocks. Every layer and download checks it. Since Session 23H it's the account's
 * plan as the server records it (core:integration's AccountEntitlements); Session 27's Play purchases set
 * the same record.
 */
interface EntitlementRepository {
    val tier: StateFlow<AccessTier>
}
