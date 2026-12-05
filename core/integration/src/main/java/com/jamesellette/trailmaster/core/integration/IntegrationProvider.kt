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

/** A finished hike to send out (Session 19B), as a FIT activity file. */
class OutgoingHike(val recordingId: Long, val name: String, val fit: ByteArray) {
    override fun toString() = "OutgoingHike($recordingId, ${fit.size} bytes)"
}

/** How sending a hike went. */
sealed interface SendResult {
    /** A refreshed sign-in to keep, if the provider refreshed it on the way. */
    val credentials: Credentials?

    /** The provider has it: [externalId] is its ID there (for a link to it). */
    data class Sent(val externalId: String, override val credentials: Credentials? = null) : SendResult

    /** The provider has the file and is still reading it: ask again later with [ref]. */
    data class Processing(val ref: String, override val credentials: Credentials? = null) : SendResult

    /** The provider turned it down (a bad file, deleted there): sending it again won't help. */
    data class Rejected(val reason: String, override val credentials: Credentials? = null) : SendResult
}

/** The user said no, or backed out, at the provider's sign-in page. */
class SignInDeclinedException(message: String) : Exception(message)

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

    /** False when this build lacks what the provider needs (Strava's client ID): then it isn't offered. */
    val configured: Boolean get() = true

    /**
     * Finished hikes go to this provider through the sync queue ([send]), each once (Session 19B:
     * Strava). Health Connect sends its own way.
     */
    val sendsHikes: Boolean get() = false

    /**
     * Sends one hike. [ref] is what an earlier call returned in [SendResult.Processing]: then check on
     * that instead of sending the file again. Network failures are [IOException] (retried later).
     */
    @Throws(IOException::class, ProviderAuthException::class)
    suspend fun send(credentials: Credentials, hike: OutgoingHike, ref: String?): SendResult = throw UnsupportedOperationException("$id doesn't send hikes")

    /** A web link to a hike the provider has (Strava's "View on Strava"), from its [SendResult.Sent] ID. */
    fun linkTo(externalId: String): String? = null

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
        all.filter { it.configured && if (it.debugOnly) debugBuild else it.termsCheck != null }.sortedBy { it.id }
}
