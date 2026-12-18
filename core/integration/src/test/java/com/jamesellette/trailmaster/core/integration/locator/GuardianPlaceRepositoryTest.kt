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

    private suspend fun signIn() {
        server.enqueue(json("""{"access_token":"a1","refresh_token":"r1","expires_at":${now.epochSecond + 3600},"expires_in":3600,"user":{"id":"u-ben","email":"ben@example.com"}}"""))
        account.verifyEmailCode("ben@example.com", "123456")
        server.takeRequest()
    }

    @Test fun consentAndAccountGuardEveryUpload() = runBlocking {
        signIn()
        val repo = GuardianPlaceRepository("u-ben", account, client)
        val id = UUID.randomUUID()
        val place = GuardianPlace(id.toString(), "Private cabin", GeoPoint(44.0, -121.0, 200.0),
            mapOf(GuardianKind.FIRES to 50))
        assertTrue(runCatching { repo.save(place) }.isFailure)
        assertTrue(runCatching { GuardianPlaceRepository("another", account, client).remove(id) }.isFailure)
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
