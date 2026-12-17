/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration.locator

import javax.inject.Inject
import javax.inject.Singleton

/**
 * Signing in and out, the same wherever it happens (Session 22B: first launch, the Profile tab, the trip
 * plan): after signing in, the trip plan and profile are read; signing out or deleting the account forgets
 * both on this phone.
 */
@Singleton
class AccountActions @Inject constructor(
    private val accounts: AccountRepository,
    private val plans: TripPlanRepository,
    private val profiles: ProfileRepository,
    private val hazards: HazardReportRepository,
    private val water: WaterReportRepository,
    private val groups: GroupHikeRepository,
) {
    suspend fun sendEmailCode(email: String) = accounts.sendEmailCode(email)

    suspend fun verifyEmailCode(email: String, code: String) {
        accounts.verifyEmailCode(email, code)
        afterSignIn()
    }

    suspend fun signInWithGoogle(idToken: String, nonce: String) {
        accounts.signInWithGoogle(idToken, nonce)
        afterSignIn()
    }

    suspend fun signOut() {
        accounts.signOut()
        forgetLocal()
    }

    suspend fun deleteAccount() {
        accounts.deleteAccount()
        forgetLocal()
    }

    private suspend fun forgetLocal() {
        plans.clearLocal()
        profiles.clear()
        hazards.forget()
        water.forget()
        groups.clearLocal()
    }

    /** Reads what the account has. Offline, the screens try again when they open. */
    suspend fun afterSignIn() {
        runCatching { plans.refresh() }
        runCatching { profiles.refresh() }
        runCatching { groups.refresh() }
        // Reports made while signed out can't exist, but one made before an expired session can wait here.
        runCatching { hazards.sendPending() }
        runCatching { water.sendPending() }
    }
}
