/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.jamesellette.trailmaster.core.data.library.LibraryRepository
import com.jamesellette.trailmaster.core.data.library.LikelyDuplicate
import com.jamesellette.trailmaster.core.data.library.TracksAs
import com.jamesellette.trailmaster.core.database.TrailMasterDatabase
import com.jamesellette.trailmaster.core.interop.GeoFile
import com.jamesellette.trailmaster.core.interop.Track
import com.jamesellette.trailmaster.core.interop.TrackPoint
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.ImportCounts
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class IntegrationManagerTest {
    private lateinit var context: Context
    private lateinit var db: TrailMasterDatabase
    private val clock = Clock.fixed(Instant.parse("2026-12-03T18:00:00Z"), ZoneOffset.UTC)
    private val library = FakeLibrary()
    private val provider = FakeProvider()
    private val scheduler = FakeScheduler()
    private lateinit var credentials: CredentialStore
    private lateinit var manager: IntegrationManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, TrailMasterDatabase::class.java).allowMainThreadQueries().build()
        credentials = CredentialStore(context, XorBox())
        manager = IntegrationManager(setOf(provider), db.integrationDao(), credentials, library, scheduler, clock)
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun everythingIsOffUntilTheUserConnects() = runTest {
        val status = manager.observe().first().single()
        assertFalse(status.connected)
        assertEquals(0, status.pendingSyncs)
        // A sync for a provider that isn't connected does nothing.
        manager.requestSync(provider.id)
        assertTrue(db.integrationDao().jobs(provider.id).isEmpty())
    }

    @Test
    fun connectSyncAfterAnOutageAndDisconnect() = runTest {
        manager.connect(provider.id)
        assertEquals(Credentials(mapOf("token" to "t1")), credentials.load(provider.id))
        assertEquals(listOf(provider.id), scheduler.scheduled)
        var status = manager.observe().first().single()
        assertTrue(status.connected)
        assertEquals(1, status.pendingSyncs)

        // No signal: the sync stays queued and is retried.
        provider.online = false
        assertEquals(SyncOutcome.RETRY, manager.runQueued(provider.id))
        status = manager.observe().first().single()
        assertEquals(1, status.pendingSyncs)
        assertEquals(IntegrationManager.NO_CONNECTION, status.lastError)
        assertEquals(1, db.integrationDao().jobs(provider.id).single().attempts)
        assertTrue(library.imported.isEmpty())

        // Back online: the queued sync runs and brings the hikes in.
        provider.online = true
        assertEquals(SyncOutcome.DONE, manager.runQueued(provider.id))
        status = manager.observe().first().single()
        assertEquals(0, status.pendingSyncs)
        assertNull(status.lastError)
        assertEquals(clock.instant(), status.lastSyncedAt)
        assertEquals(listOf("Morning loop", "Ridge walk"), library.imported.map { it.name })
        // The refreshed sign-in is kept.
        assertEquals("t2", credentials.load(provider.id)?.get("token"))

        // Syncing again brings nothing twice; a hike already recorded on the phone isn't added.
        library.alreadyRecorded += provider.recordedHere.externalId
        provider.extra = listOf(provider.recordedHere)
        manager.requestSync(provider.id)
        assertEquals(SyncOutcome.DONE, manager.runQueued(provider.id))
        assertEquals(2, library.imported.size)
        assertEquals(setOf("a1", "a2", "a3"), db.integrationDao().syncedIds(provider.id, listOf("a1", "a2", "a3")).toSet())

        // Disconnect: the provider is told, the sign-in deleted, consent withdrawn, nothing left queued.
        manager.requestSync(provider.id)
        manager.disconnect(provider.id)
        assertEquals(listOf("t2"), provider.disconnectedTokens)
        assertNull(credentials.load(provider.id))
        assertEquals(listOf(provider.id), scheduler.cancelled)
        status = manager.observe().first().single()
        assertFalse(status.connected)
        assertEquals(0, status.pendingSyncs)
        assertEquals(clock.instant(), db.integrationDao().consent(provider.id)?.revokedAt)
        // The hikes it brought in stay.
        assertEquals(2, library.imported.size)
    }

    @Test
    fun aRevokedSignInStopsWithoutRetrying() = runTest {
        manager.connect(provider.id)
        provider.revoked = true
        assertEquals(SyncOutcome.STOPPED, manager.runQueued(provider.id))
        val status = manager.observe().first().single()
        assertEquals(IntegrationManager.SIGN_IN_AGAIN, status.lastError)
        assertEquals(0, status.pendingSyncs)
    }

    @Test
    fun theQueueRunsOnWorkManagerOnceTheNetworkIsBack() {
        val config = Configuration.Builder()
            .setExecutor(SynchronousExecutor())
            .setWorkerFactory(object : WorkerFactory() {
                override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters): ListenableWorker =
                    IntegrationSyncWorker(appContext, workerParameters, realManager)
            })
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, config)
        runBlocking { realManager.connect(provider.id) }
        val work = WorkManager.getInstance(context)
        val name = IntegrationSyncWorker.workName(provider.id)
        val id = work.getWorkInfosForUniqueWork(name).get().single().id
        // Waiting for a network: nothing has run.
        assertEquals(WorkInfo.State.ENQUEUED, work.getWorkInfoById(id).get()!!.state)
        assertTrue(library.imported.isEmpty())

        WorkManagerTestInitHelper.getTestDriver(context)!!.setAllConstraintsMet(id)
        // A coroutine worker finishes on its own dispatcher: wait for it.
        val deadline = System.currentTimeMillis() + 10_000
        while (work.getWorkInfoById(id).get()!!.state != WorkInfo.State.SUCCEEDED && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertEquals(WorkInfo.State.SUCCEEDED, work.getWorkInfoById(id).get()!!.state)
        assertEquals(2, library.imported.size)
        assertTrue(runBlocking { db.integrationDao().jobs(provider.id) }.isEmpty())
    }

    private val realManager by lazy {
        IntegrationManager(setOf(provider), db.integrationDao(), credentials, library, WorkManagerSyncScheduler(context), clock)
    }

    @Test
    fun releaseBuildsOfferOnlyProvidersWithCheckedTerms() {
        val checked = FakeProvider("checked", TermsCheck("https://example.com/terms", LocalDate.of(2026, 12, 3), "Allowed"))
        val unchecked = FakeProvider("unchecked", null)
        val debug = FakeProvider("debug-only", null, debugOnly = true)
        assertEquals(listOf("checked"), Providers.shippable(listOf(unchecked, checked, debug), debugBuild = false).map { it.id })
        assertEquals(listOf("checked", "debug-only"), Providers.shippable(listOf(unchecked, checked, debug), debugBuild = true).map { it.id })
    }

    @Test
    fun credentialsAreStoredSealed() {
        credentials.save("strava", Credentials(mapOf("token" to "secret-token")))
        val raw = java.io.File(context.noBackupFilesDir, "integrations/strava.bin").readBytes()
        assertFalse(String(raw, Charsets.ISO_8859_1).contains("secret-token"))
        assertEquals("secret-token", credentials.load("strava")?.get("token"))
        credentials.delete("strava")
        assertNull(credentials.load("strava"))
    }

    @Test
    fun aFinishedHikeIsSentOnceAndDisconnectingForgetsWhatWasSent() = runTest {
        val sender = FakeSender()
        val m = IntegrationManager(setOf(provider, sender), db.integrationDao(), credentials, library, scheduler, clock)
        library.recordings[7] = GeoFile(
            "Evening hike",
            tracks = listOf(Track("Evening hike", listOf((0..5).map { TrackPoint(GeoPoint(40.0 + it * 0.001, -105.3, 1700.0), Instant.parse("2026-12-03T17:00:00Z").plusSeconds(it * 60L)) }))),
        )
        // Not connected: nothing is queued.
        m.hikeFinished(7)
        assertTrue(m.observeHikeSends(7).first().isEmpty())

        m.connect(sender.id)
        assertEquals(HikeSend.State.NOT_SENT, m.observeHikeSends(7).first().single().state)
        m.hikeFinished(7)
        m.hikeFinished(7) // twice: still one
        assertEquals(1, m.observe().first().first { it.provider.id == sender.id }.pendingSends)
        assertEquals(HikeSend.State.SENDING, m.observeHikeSends(7).first().single().state)

        // No signal: it waits, and is sent once the signal is back.
        sender.online = false
        assertEquals(SyncOutcome.RETRY, m.runQueued(sender.id))
        sender.online = true
        // The provider is still reading the file: checked again later, not sent again.
        sender.processFirst = true
        assertEquals(SyncOutcome.RETRY, m.runQueued(sender.id))
        assertEquals(SyncOutcome.DONE, m.runQueued(sender.id))
        assertEquals(listOf(7L), sender.uploads.map { it.recordingId })
        assertEquals(listOf<String?>(null, "upload-1"), sender.refs)
        assertTrue(sender.uploads.single().fit.size > 100) // a real FIT file
        assertEquals("Evening hike", sender.uploads.single().name)
        val sent = m.observeHikeSends(7).first().single()
        assertEquals(HikeSend.State.SENT, sent.state)
        assertEquals("https://example.com/activities/501", sent.link)
        assertEquals("t2", credentials.load(sender.id)?.get("token")) // the refreshed sign-in is kept

        // Finished again (or sent from its page): never a second copy.
        m.hikeFinished(7)
        m.sendHike(sender.id, 7)
        m.requestSync(sender.id)
        assertEquals(SyncOutcome.DONE, m.runQueued(sender.id))
        assertEquals(1, sender.uploads.size)

        // A hike the provider turned down can be sent again from its page.
        library.recordings[8] = library.recordings.getValue(7)
        sender.reject = true
        m.sendHike(sender.id, 8)
        m.runQueued(sender.id)
        assertEquals(HikeSend.State.FAILED, m.observeHikeSends(8).first().single().state)
        assertEquals("Bad file", m.observeHikeSends(8).first().single().error)
        sender.reject = false
        m.sendHike(sender.id, 8)
        m.runQueued(sender.id)
        assertEquals(HikeSend.State.SENT, m.observeHikeSends(8).first().single().state)

        // Disconnecting drops what came from the provider (its IDs for the hikes).
        m.disconnect(sender.id)
        m.connect(sender.id)
        assertEquals(HikeSend.State.NOT_SENT, m.observeHikeSends(7).first().single().state)
    }

    // --- Fakes ---

    /** A provider hikes are sent to, like Strava. */
    private class FakeSender : IntegrationProvider {
        override val id = "sender"
        override val termsCheck = TermsCheck("https://example.com/terms", LocalDate.of(2026, 12, 4), "Test")
        override val name = 0
        override val description = 0
        override val consentText = 0
        override val consentVersion = 1
        override val capabilities = setOf(Capability.EXPORT_ACTIVITIES)
        override val sendsHikes = true
        var online = true
        var processFirst = false
        var reject = false
        val uploads = mutableListOf<OutgoingHike>()
        val refs = mutableListOf<String?>()

        override suspend fun connect() = Credentials(mapOf("token" to "t1"))
        override suspend fun disconnect(credentials: Credentials) = Unit
        override suspend fun sync(credentials: Credentials, since: Instant?) = throw AssertionError("Nothing to import")
        override suspend fun send(credentials: Credentials, hike: OutgoingHike, ref: String?): SendResult {
            if (!online) throw IOException("offline")
            if (reject) return SendResult.Rejected("Bad file")
            refs += ref
            if (ref == null) uploads += hike
            if (processFirst) {
                processFirst = false
                return SendResult.Processing("upload-1", Credentials(mapOf("token" to "t2")))
            }
            return SendResult.Sent("${500 + uploads.size}")
        }
        override fun linkTo(externalId: String) = "https://example.com/activities/$externalId"
    }

    /** Stands in for the Keystore (not available under Robolectric): reversible, not readable. */
    private class XorBox : SecretBox {
        override fun seal(plain: ByteArray) = ByteArray(plain.size) { (plain[it].toInt() xor 0x5A).toByte() }
        override fun open(sealed: ByteArray) = seal(sealed)
    }

    private class FakeScheduler : SyncScheduler {
        val scheduled = mutableListOf<String>()
        val cancelled = mutableListOf<String>()
        override fun schedule(providerId: String, needsNetwork: Boolean) {
            scheduled += providerId
        }
        override fun cancel(providerId: String) {
            cancelled += providerId
        }
    }

    private class FakeProvider(
        override val id: String = "fake",
        override val termsCheck: TermsCheck? = TermsCheck("https://example.com/terms", LocalDate.of(2026, 12, 3), "Test"),
        override val debugOnly: Boolean = false,
    ) : IntegrationProvider {
        override val name = 0
        override val description = 0
        override val consentText = 0
        override val consentVersion = 1
        override val capabilities = setOf(Capability.IMPORT_ACTIVITIES)
        var online = true
        var revoked = false
        var extra = emptyList<ExternalActivity>()
        val disconnectedTokens = mutableListOf<String>()

        private fun hike(id: String, name: String, start: String) = ExternalActivity(
            id, name,
            Track(segments = listOf((0..5).map { TrackPoint(GeoPoint(40.0 + it * 0.001, -105.3), Instant.parse(start).plusSeconds(it * 60L)) })),
        )
        val recordedHere = hike("a3", "Also recorded on the phone", "2026-12-03T07:00:00Z")

        override suspend fun connect() = Credentials(mapOf("token" to "t1"))
        override suspend fun disconnect(credentials: Credentials) {
            disconnectedTokens += credentials["token"].orEmpty()
        }
        override suspend fun sync(credentials: Credentials, since: Instant?): SyncResult {
            if (revoked) throw ProviderAuthException("revoked")
            if (!online) throw IOException("offline")
            return SyncResult(
                listOf(hike("a1", "Morning loop", "2026-12-01T15:00:00Z"), hike("a2", "Ridge walk", "2026-12-02T15:00:00Z")) + extra,
                Credentials(mapOf("token" to "t2")),
            )
        }
    }

    /** Remembers what was imported; a hike whose external ID is in [alreadyRecorded] looks like one on the phone. */
    private class FakeLibrary : LibraryRepository {
        val imported = mutableListOf<GeoFile>()
        val alreadyRecorded = mutableSetOf<String>()
        override suspend fun findDuplicates(file: GeoFile): List<LikelyDuplicate> =
            if (file.name == "Also recorded on the phone") listOf(LikelyDuplicate("Hike", LikelyDuplicate.Reason.SAME_START_TIME)) else emptyList()
        override suspend fun import(file: GeoFile, tracksAs: TracksAs, fallbackName: String): ImportCounts {
            assertEquals(TracksAs.RECORDINGS, tracksAs)
            imported += file
            return ImportCounts(0, 1, 0)
        }
        override fun observeRoutes() = throw NotImplementedError()
        override fun observeRecordings() = throw NotImplementedError()
        override fun observePlaces() = throw NotImplementedError()
        override suspend fun routeFile(id: Long) = throw NotImplementedError()
        val recordings = mutableMapOf<Long, GeoFile>()
        override suspend fun recordingFile(id: Long): GeoFile? = recordings[id]
        override suspend fun placesFile() = throw NotImplementedError()
        override suspend fun recordingStats() = throw NotImplementedError()
        override suspend fun deleteRoute(id: Long) = throw NotImplementedError()
        override suspend fun deleteRecording(id: Long) = throw NotImplementedError()
        override suspend fun deletePlace(id: Long) = throw NotImplementedError()
        override suspend fun savePlace(name: String, point: com.jamesellette.trailmaster.core.model.GeoPoint, description: String?): Long = throw NotImplementedError()
        override suspend fun recordingToRoute(id: Long, name: String): Long? = throw NotImplementedError()
        override suspend fun lineToRoute(name: String, line: List<com.jamesellette.trailmaster.core.model.GeoPoint>): Long? = throw NotImplementedError()
    }
}
