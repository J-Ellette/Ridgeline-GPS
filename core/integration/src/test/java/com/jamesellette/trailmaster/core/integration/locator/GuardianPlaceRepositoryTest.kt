/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration.locator

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jamesellette.trailmaster.core.integration.CredentialStore
import com.jamesellette.trailmaster.core.integration.SecretBox
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.GuardianKind
import com.jamesellette.trailmaster.core.model.GuardianPlace
import java.util.UUID
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GuardianPlaceRepositoryTest {
    private val server = MockWebServer()
    private val now = Instant.parse("2026-12-16T18:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private lateinit var store: CredentialStore
    private lateinit var account: AccountRepository
    private lateinit var client: SupabaseClient

    private object Clear : SecretBox {
        override fun seal(plain: ByteArray) = plain
        override fun open(sealed: ByteArray) = sealed
    }

    @Before
    fun setUp() {
        server.start()
        val config = LocatorConfig(url = server.url("/").toString().trimEnd('/'), key = "sb_publishable_test")
        client = SupabaseClient(config, OkHttpClient())
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        File(context.noBackupFilesDir, "integrations").deleteRecursively()
        store = CredentialStore(context, Clear)
        account = AccountRepository(client, store, clock, config)
    }

    @After
    fun tearDown() = server.shutdown()

    private fun json(body: String, code: Int = 200) = MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    private suspend fun signIn(user: String = "u-ben") {
        server.enqueue(json("""{"access_token":"a1","refresh_token":"r1","expires_at":${now.epochSecond + 3600},"expires_in":3600,"user":{"id":"$user","email":"ben@example.com"}}"""))
        account.verifyEmailCode("ben@example.com", "123456")
        server.takeRequest()
    }

    @Test fun damagedQueueCannotBeOverwrittenByAnotherRemoval() = runBlocking {
        signIn()
        val repo = GuardianPlaceRepository("u-ben", account, store, client)
        val id = UUID.randomUUID()
        server.enqueue(json("{}", 503))
        assertTrue(runCatching { repo.remove(id) }.isFailure)
        server.takeRequest()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val file = File(context.noBackupFilesDir, "integrations").listFiles()!!.single {
            it.name.startsWith("guardian-places-")
        }
        val intact = file.readBytes()
        file.writeText("unreadable")
        val before = server.requestCount
        assertTrue(runCatching { repo.remove(UUID.randomUUID()) }.isFailure)
        assertEquals(before, server.requestCount)
        assertEquals("unreadable", file.readText())
        file.writeBytes(intact)
        assertEquals(setOf(id), repo.localState().pendingRemoval)
    }

    @Test fun pendingRemovalsSurviveRestartAndStayWithOwner() = runBlocking {
        signIn()
        fun repo(owner: String = "u-ben") = GuardianPlaceRepository(owner, account, store, client)
        val first = UUID.randomUUID()
        val second = UUID.randomUUID()
        val place = GuardianPlace(first.toString(), "Private cabin", GeoPoint(44.0, -121.0),
            mapOf(GuardianKind.WARNINGS to 10), remoteConsent = true)
        server.enqueue(MockResponse().setResponseCode(204))
        repo().save(place)
        assertFalse(server.takeRequest().body.readUtf8().contains(place.label))
        for (id in listOf(first, second)) {
            server.enqueue(json("{}", 503))
            assertTrue(runCatching { repo().remove(id) }.isFailure)
            server.takeRequest()
        }
        val local = repo().localState()
        assertEquals(setOf(first, second), local.pendingRemoval)
        assertEquals(place.label, local.labels[first])
        assertFalse(local.toString().contains(place.label))
        assertTrue(runCatching { repo().save(place) }.isFailure)
        signIn("u-other")
        val before = server.requestCount
        assertTrue(runCatching { repo().retryPending() }.isFailure)
        assertTrue(runCatching { repo().localState() }.isFailure)
        val other = repo("u-other")
        other.retryPending()
        assertTrue(other.localState().labels.isEmpty())
        assertEquals(before, server.requestCount)
        signIn()
        server.enqueue(MockResponse().setResponseCode(204))
        server.enqueue(json("{}", 503))
        assertTrue(runCatching { repo().retryPending() }.isFailure)
        val confirmed = UUID.fromString(JSONObject(server.takeRequest().body.readUtf8()).getString("place"))
        val failed = UUID.fromString(JSONObject(server.takeRequest().body.readUtf8()).getString("place"))
        assertEquals(setOf(first, second), setOf(confirmed, failed))
        assertEquals(setOf(failed), repo().localState().pendingRemoval)
        server.enqueue(MockResponse().setResponseCode(204))
        server.enqueue(json("[]"))
        assertTrue(repo().list().isEmpty())
        assertEquals(failed.toString(), JSONObject(server.takeRequest().body.readUtf8()).getString("place"))
        assertEquals("/rest/v1/rpc/guardian_place_list", server.takeRequest().path)
        assertTrue(repo().localState().pendingRemoval.isEmpty())
        assertTrue(repo().localState().labels.isEmpty())
    }

    @Test fun consentAndAccountGuardEveryUpload() = runBlocking {
        signIn()
        val repo = GuardianPlaceRepository("u-ben", account, store, client)
        val id = UUID.randomUUID()
        val place = GuardianPlace(id.toString(), "Private cabin", GeoPoint(44.0, -121.0, 200.0),
            mapOf(GuardianKind.FIRES to 50))
        assertTrue(runCatching { repo.save(place) }.isFailure)
        assertTrue(runCatching { GuardianPlaceRepository("another", account, store, client).remove(id) }.isFailure)
        assertEquals(1, server.requestCount)
        server.enqueue(MockResponse().setResponseCode(204))
        repo.save(place.copy(remoteConsent = true))
        val request = server.takeRequest()
        assertEquals("/rest/v1/rpc/guardian_place_save", request.path)
        val payload = JSONObject(request.body.readUtf8())
        assertEquals(setOf("lat","lon","miles","place","consent"), payload.keys().asSequence().toSet())
        assertEquals(50, payload.getJSONObject("miles").getInt("FIRES"))
        assertTrue(payload.getBoolean("consent"))
        server.enqueue(json("""[{"place":"$id","lat":44,"lon":-121,"miles":{"FIRES":50},"consent_at":"2026-12-16T18:00:00+00:00","active":false}]"""))
        val remote = repo.list().single()
        assertFalse(remote.active)
        assertEquals(id, remote.id)
        assertEquals(place.radiiMiles, remote.radiiMiles)
        assertEquals("/rest/v1/rpc/guardian_place_list", server.takeRequest().path)
        server.enqueue(json("""{"message":"offline"}""", 503))
        assertTrue(runCatching { repo.remove(id) }.isFailure)
        server.takeRequest()
        server.enqueue(MockResponse().setResponseCode(204))
        repo.remove(id)
        assertEquals("/rest/v1/rpc/guardian_place_remove", server.takeRequest().path)
    }
}
