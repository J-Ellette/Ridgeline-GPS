/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration

import androidx.annotation.StringRes
import com.jamesellette.trailmaster.core.interop.Track
import java.io.IOException
import java.time.Instant
import java.time.LocalDate

/** What a connected app can do with Ridgeline GPS. */
enum class Capability {
    /** Bring the user's activities (hikes, walks, runs) in as recordings. */
    IMPORT_ACTIVITIES,

    /** Send the user's recordings out. */
    EXPORT_ACTIVITIES,

    /** Bring planned routes in. */
    IMPORT_ROUTES,

    /** Send routes out (e.g. to a watch). */
    EXPORT_ROUTES,
}

/**
 * Someone read the provider's API terms and found that what we do with it is allowed (no storage the
 * terms forbid, the required credit shown, no use the terms reserve). A provider can't ship in a
 * release build without one: the box to tick before it ships.
 */
data class TermsCheck(val termsUrl: String, val checkedOn: LocalDate, val summary: String)

/** A provider's sign-in (tokens, a server address). Kept encrypted on the phone; never logged. */
class Credentials(val values: Map<String, String>) {
    operator fun get(key: String): String? = values[key]

    override fun equals(other: Any?) = other is Credentials && other.values == values
    override fun hashCode() = values.hashCode()
    override fun toString() = "Credentials(${values.keys})"
}

/** One activity from a provider, with the provider's own ID for it. */
data class ExternalActivity(val externalId: String, val name: String?, val track: Track)

/** What a sync brought back, and the sign-in to keep if the provider refreshed it. */
data class SyncResult(val activities: List<ExternalActivity>, val credentials: Credentials? = null)

/** The provider no longer accepts the sign-in (revoked, expired): the user must connect again. Not retried. */
class ProviderAuthException(message: String) : Exception(message)

/**
 * A service the user can connect (Strava, Wanderer, Garmin, ...). Every provider is off until the user
 * switches it on, and each is switched on separately. Network failures are thrown as [IOException]:
 * the sync queue retries them when there's a connection.
 */
interface IntegrationProvider {
    /** Stable: it keys the consent record, the stored sign-in and the sync queue. */
    val id: String

    @get:StringRes val name: Int

    @get:StringRes val description: Int

    /** What connecting shares and stores, shown before the user agrees. */
    @get:StringRes val consentText: Int

    /** Raise when [consentText] changes in a way the user must agree to again. */
    val consentVersion: Int

    val capabilities: Set<Capability>

    /** Null until the provider's terms have been checked; see [TermsCheck]. */
    val termsCheck: TermsCheck?

    /** For development only (the test service): never in a release build. */
    val debugOnly: Boolean get() = false

    /** Syncs wait for a connection; on-phone providers (Health Connect) don't. */
    val needsNetwork: Boolean get() = true

    /** Signs in (later providers open the provider's own sign-in page) and returns what to keep. */
    suspend fun connect(): Credentials

    /** Tells the provider we're done (revokes the token), where it has a way to. Best effort. */
    suspend fun disconnect(credentials: Credentials)

    /** Fetches activities since [since] (everything on the first sync). */
    @Throws(IOException::class, ProviderAuthException::class)
    suspend fun sync(credentials: Credentials, since: Instant?): SyncResult
}

/** Which providers a build may offer. */
object Providers {
    /**
     * Release builds offer only providers whose terms have been checked; debug builds also offer the
     * debug-only ones (the test service).
     */
    fun shippable(all: Collection<IntegrationProvider>, debugBuild: Boolean): List<IntegrationProvider> =
        all.filter { if (it.debugOnly) debugBuild else it.termsCheck != null }.sortedBy { it.id }
}
