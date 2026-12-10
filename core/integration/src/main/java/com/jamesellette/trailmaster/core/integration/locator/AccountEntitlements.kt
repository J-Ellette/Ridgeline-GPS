/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration.locator

import com.jamesellette.trailmaster.core.data.repository.EntitlementRepository
import com.jamesellette.trailmaster.core.model.AccessTier
import java.time.Clock
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Pro from the account (Session 23H): the plan the server keeps for the signed-in account (its
 * `entitlements.pro_until`, which live track already checks), as last read and saved on the phone, so it
 * holds offline. Signed out, or with the plan run out, is Free. The plan is read again once at start-up
 * and whenever the account page refreshes. Session 27's Play purchases are recorded on the same row.
 */
@Singleton
class AccountEntitlements @Inject constructor(
    private val profiles: ProfileRepository,
    account: AccountRepository,
    private val clock: Clock,
) : EntitlementRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override val tier: StateFlow<AccessTier> = profiles.profile
        .map { tierOf(it?.plan, clock.instant()) }
        .stateIn(scope, SharingStarted.Eagerly, tierOf(profiles.profile.value?.plan, clock.instant()))

    init {
        if (account.account.value != null) scope.launch { runCatching { profiles.refresh() } }
    }

    companion object {
        fun tierOf(plan: Plan?, now: Instant): AccessTier = when (plan?.level) {
            PlanLevel.LIFETIME -> AccessTier.PRO
            PlanLevel.PRO -> if (plan.until == null || plan.until.isAfter(now)) AccessTier.PRO else AccessTier.FREE
            else -> AccessTier.FREE
        }
    }
}
