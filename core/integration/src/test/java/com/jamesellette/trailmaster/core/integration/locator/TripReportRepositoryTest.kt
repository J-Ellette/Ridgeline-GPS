/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration.locator

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jamesellette.trailmaster.core.integration.CredentialStore
import com.jamesellette.trailmaster.core.integration.SecretBox
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TripReportRepositoryTest {
    private val server = MockWebServer()
    private val now = Instant.parse("2026-12-09T18:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private lateinit var account: AccountRepository
    private lateinit var reports: TripReportRepository

    private object Clear : SecretBox {
        override fun seal(plain: ByteArray) = plain
        override fun open(sealed: ByteArray) = sealed
    }

    @Before
    fun setUp() {
        server.start()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val base = server.url("/").toString().trimEnd('/')
        val config = LocatorConfig(url = base, key = "sb_publishable_test")
        val client = SupabaseClient(config, OkHttpClient())
        File(context.noBackupFilesDir, "integrations").deleteRecursively()
        account = AccountRepository(client, CredentialStore(context, Clear), clock, config)
        reports = TripReportRepository(client, account, OkHttpClient(), base)
    }

    @After
    fun tearDown() = server.shutdown()

    private fun json(body: String, code: Int = 200) = MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    private suspend fun signIn() {
        server.enqueue(json("""{"access_token":"a1","refresh_token":"r1","expires_at":${now.epochSecond + 3600},"expires_in":3600,"user":{"id":"u1","email":"sam@example.com"}}"""))
        account.verifyEmailCode("sam@example.com", "123456")
        server.takeRequest()
    }

    @Test
    fun `publishing sends the report and photos as the hiker and returns the page`() = runBlocking {
        signIn()
        server.enqueue(json("""{"id":"AbCdEfGhIjKlMnOp","url":"https://share.ridgelinegps.com/h/AbCdEfGhIjKlMnOp"}"""))
        val url = reports.publish("""{"v":1}""", listOf(byteArrayOf(-1, -40, 1), byteArrayOf(-1, -40, 2)))
        assertEquals("https://share.ridgelinegps.com/h/AbCdEfGhIjKlMnOp", url)
        val request = server.takeRequest()
        assertEquals("/api/reports", request.path)
        assertEquals("Bearer a1", request.getHeader("Authorization"))
        assertTrue(request.getHeader("Content-Type")!!.startsWith("multipart/form-data"))
        val body = request.body.readUtf8()
        assertTrue(body.contains("name=\"report\""))
        assertTrue(body.contains("name=\"photo1\"; filename=\"1.jpg\""))
        assertTrue(body.contains("name=\"photo2\"; filename=\"2.jpg\""))
    }

    @Test
    fun `no Pro and too many are told apart`() = runBlocking {
        signIn()
        server.enqueue(json("""{"error":"pro"}""", 403))
        try {
            reports.publish("{}", emptyList())
            fail()
        } catch (e: LocatorException) {
            assertEquals(LocatorException.Reason.REFUSED, e.reason)
        }
        server.enqueue(json("""{"error":"limit"}""", 429))
        try {
            reports.publish("{}", emptyList())
            fail()
        } catch (e: LocatorException) {
            assertEquals(LocatorException.Reason.RATE_LIMITED, e.reason)
        }
    }

    @Test
    fun `a hike's pages are listed by its start and deleted by id`() = runBlocking {
        signIn()
        server.enqueue(json("""[{"id":"AbCdEfGhIjKlMnOp","title":"Sanitas","created_at":"2026-12-09T17:00:00+00:00","photo_count":3,"hidden":false},{"id":"bad"}]"""))
        val shared = reports.sharedFrom(Instant.parse("2026-12-05T14:00:00Z"))
        assertEquals(1, shared.size)
        assertEquals(3, shared[0].photos)
        assertEquals("https://share.ridgelinegps.com/h/AbCdEfGhIjKlMnOp", shared[0].url)
        val list = server.takeRequest()
        assertTrue(list.path!!, list.path!!.contains("hike_started_at=eq.2026-12-05T14%3A00%3A00Z"))
        server.enqueue(MockResponse().setResponseCode(204))
        reports.delete("AbCdEfGhIjKlMnOp")
        val delete = server.takeRequest()
        assertEquals("DELETE", delete.method)
        assertEquals("/rest/v1/trip_reports?id=eq.AbCdEfGhIjKlMnOp", delete.path)
    }

    @Test
    fun `signed out, nothing is sent`() = runBlocking {
        try {
            reports.publish("{}", emptyList())
            fail()
        } catch (e: LocatorException) {
            assertEquals(LocatorException.Reason.SIGNED_OUT, e.reason)
        }
        assertEquals(emptyList<SharedReport>(), reports.sharedFrom(now))
        assertEquals(0, server.requestCount)
    }
}
