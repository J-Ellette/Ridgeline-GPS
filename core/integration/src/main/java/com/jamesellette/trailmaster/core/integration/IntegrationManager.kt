/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration

import com.jamesellette.trailmaster.core.data.library.LibraryRepository
import com.jamesellette.trailmaster.core.data.library.LikelyDuplicate
import com.jamesellette.trailmaster.core.data.library.TracksAs
import com.jamesellette.trailmaster.core.database.dao.IntegrationDao
import com.jamesellette.trailmaster.core.database.entity.IntegrationConsentEntity
import com.jamesellette.trailmaster.core.database.entity.SyncJobEntity
import com.jamesellette.trailmaster.core.database.entity.SyncedActivityEntity
import com.jamesellette.trailmaster.core.interop.GeoFile
import java.io.IOException
import java.time.Clock
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/** How a connected app stands, for the Connected apps screen. */
data class IntegrationStatus(
    val provider: IntegrationProvider,
    val connected: Boolean,
    val connectedSince: Instant?,
    val lastSyncedAt: Instant?,
    val lastError: String?,
    /** Syncs waiting in the queue (for a connection, or to be retried). */
    val pendingSyncs: Int,
    /** The user agreed to an older wording of what's shared: ask again before the next sync. */
    val needsNewConsent: Boolean,
)

/** What a queued sync run came to, for the worker. */
enum class SyncOutcome {
    /** Done (or nothing to do). */
    DONE,

    /** Couldn't reach the provider: try again later. */
    RETRY,

    /** Can't go on without the user (signed out at the provider): don't retry. */
    STOPPED,
}

/** Runs queued syncs; WorkManager in the app ([WorkManagerSyncScheduler]). */
interface SyncScheduler {
    /** Makes sure the provider's queue runs (when there's a connection, if it needs one). */
    fun schedule(providerId: String, needsNetwork: Boolean = true)

    fun cancel(providerId: String)
}

/**
 * Connected apps (Session 14B): connects and disconnects providers with the user's consent, keeps their
 * sign-ins encrypted, and brings activities in through a sync queue that waits for a connection and
 * retries. Activities already on the phone (synced before, or recorded here at the same time) are
 * not added twice.
 */
@Singleton
class IntegrationManager @Inject constructor(
    providers: Set<@JvmSuppressWildcards IntegrationProvider>,
    private val dao: IntegrationDao,
    private val credentials: CredentialStore,
    private val library: LibraryRepository,
    private val scheduler: SyncScheduler,
    private val clock: Clock,
) {
    val providers: List<IntegrationProvider> = Providers.shippable(providers, BuildConfig.DEBUG)

    fun provider(id: String): IntegrationProvider? = providers.firstOrNull { it.id == id }

    fun observe(): Flow<List<IntegrationStatus>> = combine(dao.observeConsents(), dao.observeJobs()) { consents, jobs ->
        val byId = consents.associateBy { it.providerId }
        val pending = jobs.groupingBy { it.providerId }.eachCount()
        providers.map { p ->
            val c = byId[p.id]?.takeIf { it.revokedAt == null }
            IntegrationStatus(
                provider = p,
                connected = c != null,
                connectedSince = c?.grantedAt,
                lastSyncedAt = c?.lastSyncedAt,
                lastError = c?.lastError,
                pendingSyncs = pending[p.id] ?: 0,
                needsNewConsent = c != null && c.consentVersion < p.consentVersion,
            )
        }
    }

    /**
     * Connects [providerId] after the user agreed to what it shares: signs in, keeps the sign-in
     * encrypted, records the consent, and queues the first sync.
     */
    suspend fun connect(providerId: String) {
        val provider = requireNotNull(provider(providerId)) { "Unknown provider $providerId" }
        val signIn = provider.connect()
        credentials.save(providerId, signIn)
        dao.upsertConsent(IntegrationConsentEntity(providerId, clock.instant(), null, provider.consentVersion, null, null))
        requestSync(providerId)
    }

    /**
     * Disconnects: tells the provider (when it can be reached), deletes the sign-in, withdraws the
     * consent and drops queued syncs. Hikes it brought in stay on the phone.
     */
    suspend fun disconnect(providerId: String) {
        val provider = provider(providerId)
        val signIn = credentials.load(providerId)
        if (provider != null && signIn != null) runCatching { provider.disconnect(signIn) }
        scheduler.cancel(providerId)
        credentials.delete(providerId)
        dao.disconnect(providerId, clock.instant())
    }

    /** Queues a sync; it runs now if there's a connection, else when one returns. */
    suspend fun requestSync(providerId: String) {
        val consent = dao.consent(providerId)
        if (consent == null || consent.revokedAt != null) return
        if (dao.jobs(providerId).isEmpty()) dao.insertJob(SyncJobEntity(providerId = providerId, createdAt = clock.instant()))
        scheduler.schedule(providerId, provider(providerId)?.needsNetwork ?: true)
    }

    /** Runs the provider's queued syncs (called by the sync worker). */
    suspend fun runQueued(providerId: String): SyncOutcome {
        val jobs = dao.jobs(providerId)
        if (jobs.isEmpty()) return SyncOutcome.DONE
        val consent = dao.consent(providerId)
        val provider = provider(providerId)
        if (consent == null || consent.revokedAt != null || provider == null) {
            jobs.forEach { dao.deleteJob(it.id) }
            return SyncOutcome.DONE
        }
        val signIn = credentials.load(providerId)
        if (signIn == null) {
            dao.markError(providerId, SIGN_IN_AGAIN)
            return SyncOutcome.STOPPED
        }
        return try {
            val result = provider.sync(signIn, consent.lastSyncedAt)
            result.credentials?.let { credentials.save(providerId, it) }
            bringIn(providerId, provider, result.activities)
            jobs.forEach { dao.deleteJob(it.id) }
            dao.markSynced(providerId, clock.instant())
            SyncOutcome.DONE
        } catch (e: IOException) {
            jobs.forEach { dao.failJob(it.id, e.message) }
            dao.markError(providerId, NO_CONNECTION)
            SyncOutcome.RETRY
        } catch (e: ProviderAuthException) {
            jobs.forEach { dao.deleteJob(it.id) }
            dao.markError(providerId, SIGN_IN_AGAIN)
            SyncOutcome.STOPPED
        }
    }

    /** Adds activities not seen before; one matching a hike already on the phone is noted, not added. */
    private suspend fun bringIn(providerId: String, provider: IntegrationProvider, activities: List<ExternalActivity>) {
        if (activities.isEmpty()) return
        val known = activities.map { it.externalId }.chunked(500).flatMap { dao.syncedIds(providerId, it) }.toHashSet()
        for (activity in activities) {
            if (activity.externalId in known) continue
            val file = GeoFile(activity.name, tracks = listOf(activity.track.copy(name = activity.name)))
            val duplicate = library.findDuplicates(file).any { it.reason == LikelyDuplicate.Reason.SAME_START_TIME }
            if (!duplicate) library.import(file, TracksAs.RECORDINGS, activity.name ?: providerId)
            dao.insertSynced(SyncedActivityEntity(providerId, activity.externalId, activity.name.orEmpty(), duplicate, clock.instant()))
            known += activity.externalId
        }
    }

    companion object {
        /** Shown on the Connected apps screen (stored as the provider's last error). */
        const val NO_CONNECTION = "no-connection"
        const val SIGN_IN_AGAIN = "sign-in-again"
    }
}
