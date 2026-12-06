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
import com.jamesellette.trailmaster.core.model.TripPlanDraft
import com.jamesellette.trailmaster.core.model.TripPlanStatus
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LocatorTest {
    private val server = MockWebServer()
    private val now = Instant.parse("2026-12-06T16:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private lateinit var config: LocatorConfig
    private lateinit var client: SupabaseClient
    private lateinit var store: CredentialStore
    private lateinit var account: AccountRepository
    private lateinit var queue: LivePositionQueue
    private lateinit var plans: TripPlanRepository

    /** Plain bytes: the Keystore isn't available under Robolectric. */
    private object Clear : SecretBox {
        override fun seal(plain: ByteArray) = plain
        override fun open(sealed: ByteArray) = sealed
    }

    @Before
    fun setUp() {
        server.start()
        config = LocatorConfig(url = server.url("/").toString().trimEnd('/'), key = "sb_publishable_test")
        client = SupabaseClient(config, OkHttpClient())
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        File(context.noBackupFilesDir, "integrations").deleteRecursively()
        store = CredentialStore(context, Clear)
        account = AccountRepository(client, store, clock, config)
        queue = LivePositionQueue(File(context.cacheDir, "positions-test.txt").also { it.delete() })
        plans = TripPlanRepository(client, account, store, clock, queue)
    }

    @After
    fun tearDown() = server.shutdown()

    private fun json(body: String, code: Int = 200) = MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    private fun sessionJson(access: String, expiresAt: Long = now.epochSecond + 3600) =
        """{"access_token":"$access","refresh_token":"r-$access","expires_at":$expiresAt,"expires_in":3600,"user":{"id":"u1","email":"sam@example.com"}}"""

    private val planRow = """{"id":"p1","link_token":"AbCdEfGhIjKlMnOpQrStUv-_","hiker_name":"Sam","title":"Mesa Trail",
        "trailhead_name":null,"trailhead_lat":39.999,"trailhead_lon":-105.2935,"route":[[-105.29,39.99],[-105.28,39.98]],
        "time_zone":"America/Denver","starts_at":"2026-12-06T15:00:00+00:00","return_by":"2026-12-06T23:30:00.5+00:00",
        "alert_after_minutes":60,"contact_name":"Alex","contact_email":"alex@example.com","instructions":"Call the sheriff",
        "live":true,"status":"planned","back_at":null,"alert_queued_at":null,"created_at":"2026-12-06T15:59:00+00:00"}"""

    private suspend fun signIn() {
        server.enqueue(json(sessionJson("a1")))
        account.verifyEmailCode(" sam@example.com ", "123 456")
        server.takeRequest()
    }

    @Test
    fun `email code sign-in keeps the session and survives a restart`() = runBlocking {
        server.enqueue(json("{}"))
        account.sendEmailCode("sam@example.com")
        val otp = server.takeRequest()
        assertEquals("/auth/v1/otp", otp.path)
        assertEquals("sb_publishable_test", otp.getHeader("apikey"))
        assertEquals("RidgelineGPS/1.0 (Android)", otp.getHeader("User-Agent"))
        assertEquals(JSONObject("""{"email":"sam@example.com","create_user":true}""").toString(), JSONObject(otp.body.readUtf8()).toString())

        server.enqueue(json(sessionJson("a1")))
        val signedIn = account.verifyEmailCode(" sam@example.com ", "123 456")
        assertEquals(Account("u1", "sam@example.com"), signedIn)
        val verify = server.takeRequest()
        assertEquals("/auth/v1/verify", verify.path)
        val body = JSONObject(verify.body.readUtf8())
        assertEquals("123456", body.getString("token"))
        assertEquals("email", body.getString("type"))

        val again = AccountRepository(client, store, clock, config)
        assertEquals(Account("u1", "sam@example.com"), again.account.value)
        assertEquals("a1", again.accessToken())
    }

    @Test
    fun `a wrong code and a rate limit read as such`() = runBlocking {
        server.enqueue(json("""{"code":403,"error_code":"otp_expired","msg":"Token has expired or is invalid"}""", 403))
        try {
            account.verifyEmailCode("sam@example.com", "000000")
            fail()
        } catch (e: LocatorException) {
            assertEquals(LocatorException.Reason.BAD_CODE, e.reason)
        }
        server.enqueue(json("""{"code":429,"error_code":"over_email_send_rate_limit","msg":"Rate limit"}""", 429))
        try {
            account.sendEmailCode("sam@example.com")
            fail()
        } catch (e: LocatorException) {
            assertEquals(LocatorException.Reason.RATE_LIMITED, e.reason)
        }
        assertNull(account.account.value)
    }

    @Test
    fun `an old token is renewed first, and a dead refresh token signs out`() = runBlocking {
        server.enqueue(json(sessionJson("a1", expiresAt = now.epochSecond + 60)))
        account.verifyEmailCode("sam@example.com", "123456")
        server.takeRequest()
        server.enqueue(json(sessionJson("a2")))
        assertEquals("a2", account.accessToken())
        val refresh = server.takeRequest()
        assertEquals("/auth/v1/token?grant_type=refresh_token", refresh.path)
        assertEquals("r-a1", JSONObject(refresh.body.readUtf8()).getString("refresh_token"))
        assertEquals("a2", account.accessToken())

        server.enqueue(json("""{"code":401,"msg":"JWT expired"}""", 401))
        server.enqueue(json("""{"code":400,"error_code":"refresh_token_not_found","msg":"Invalid Refresh Token: Refresh Token Not Found"}""", 400))
        try {
            account.authorized { token -> client.rpc(token, "check_in", JSONObject()) }
            fail()
        } catch (e: LocatorException) {
            assertEquals(LocatorException.Reason.SIGNED_OUT, e.reason)
        }
        assertNull(account.account.value)
    }

    @Test
    fun `Google sign-in sends the token and the raw nonce`() = runBlocking {
        server.enqueue(json(sessionJson("g1")))
        account.signInWithGoogle("google-id-token", "raw-nonce")
        val request = server.takeRequest()
        assertEquals("/auth/v1/token?grant_type=id_token", request.path)
        val body = JSONObject(request.body.readUtf8())
        assertEquals("google", body.getString("provider"))
        assertEquals("google-id-token", body.getString("id_token"))
        assertEquals("raw-nonce", body.getString("nonce"))
    }

    @Test
    fun `a plan is created as the user and kept on the phone`() = runBlocking {
        signIn()
        server.enqueue(json("[$planRow]", 201))
        val draft = TripPlanDraft(
            hikerName = " Sam ", title = "Mesa Trail", trailheadName = "  ", trailhead = GeoPoint(39.999, -105.2935),
            route = listOf(GeoPoint(39.99, -105.29), GeoPoint(39.98, -105.28)), timeZone = "America/Denver",
            startsAt = Instant.parse("2026-12-06T15:00:00Z"), returnBy = Instant.parse("2026-12-06T23:30:00Z"),
            alertAfterMinutes = 60, contactName = "Alex", contactEmail = " alex@example.com ", instructions = "Call the sheriff", live = true,
        )
        val plan = plans.create(draft)
        val insert = server.takeRequest()
        assertTrue(insert.path!!.startsWith("/rest/v1/trip_plans?select=id,link_token,"))
        assertEquals("Bearer a1", insert.getHeader("Authorization"))
        assertEquals("return=representation", insert.getHeader("Prefer"))
        val row = JSONArray(insert.body.readUtf8()).getJSONObject(0)
        assertEquals("Sam", row.getString("hiker_name"))
        assertTrue(row.isNull("trailhead_name"))
        assertEquals("alex@example.com", row.getString("contact_email"))
        assertEquals("[[-105.29,39.99],[-105.28,39.98]]", row.getJSONArray("route").toString())
        assertEquals("2026-12-06T23:30:00Z", row.getString("return_by"))
        assertFalse(row.has("owner_id"))

        assertEquals("p1", plan.id)
        assertEquals(Instant.parse("2026-12-06T23:30:00.5Z"), plan.draft.returnBy)
        assertEquals(GeoPoint(39.99, -105.29), plan.draft.route.first())
        // A restart still has it, without signal.
        val again = TripPlanRepository(client, account, store, clock, queue)
        assertEquals(plan, again.plan.value)
    }

    @Test
    fun `check-in closes the plan and drops its queued positions`() = runBlocking {
        signIn()
        server.enqueue(json("[$planRow]", 201))
        plans.create(TripPlanRepository.parse(JSONObject(planRow)).draft)
        server.takeRequest()
        queue.add(QueuedPosition("p1", now, 39.99, -105.29, 5f))
        server.enqueue(MockResponse().setResponseCode(204))
        plans.checkIn()
        val rpc = server.takeRequest()
        assertEquals("/rest/v1/rpc/check_in", rpc.path)
        assertEquals("p1", JSONObject(rpc.body.readUtf8()).getString("plan"))
        assertEquals(TripPlanStatus.BACK, plans.plan.value?.status)
        assertEquals(now, plans.plan.value?.backAt)
        assertEquals(0, queue.size())
    }

    @Test
    fun `refresh reads the newest plan and the Pro check`() = runBlocking {
        signIn()
        server.enqueue(json("[$planRow]"))
        server.enqueue(json("true"))
        plans.refresh()
        assertTrue(server.takeRequest().path!!.contains("order=created_at.desc&limit=1"))
        assertEquals("/rest/v1/rpc/is_pro", server.takeRequest().path)
        assertEquals("p1", plans.plan.value?.id)
        assertTrue(plans.serverPro.value)

        server.enqueue(json("[]"))
        server.enqueue(json("false"))
        plans.refresh()
        assertNull(plans.plan.value)
        assertFalse(plans.serverPro.value)
    }

    @Test
    fun `the queue keeps order, drops what was sent and forgets a closed plan`() {
        repeat(3) { queue.add(QueuedPosition("p1", now.plusSeconds(60L * it), 39.0 + it, -105.0, null)) }
        queue.add(QueuedPosition("p2", now, 40.0, -106.0, 3.5f))
        assertEquals(listOf(39.0, 40.0), queue.peek(2).map { it.latitude })
        queue.drop(2)
        assertEquals(listOf(41.0, 40.0), queue.peek(10).map { it.latitude })
        assertEquals(3.5f, queue.peek(10).last().accuracyMeters)
        queue.clear("p1")
        assertEquals(listOf("p2"), queue.peek(10).map { it.planId })
    }

    @Test
    fun `uploads go in batches, refused ones are dropped and offline ones wait`() = runBlocking {
        signIn()
        repeat(LiveUploader.BATCH + 5) { queue.add(QueuedPosition("p1", now.plusSeconds(it.toLong()), 39.0, -105.0, 4f)) }
        val uploader = LiveUploader(account, queue)
        val sent = mutableListOf<Int>()
        assertTrue(uploader.sendAll { _, rows -> sent += rows.length() })
        assertEquals(listOf(LiveUploader.BATCH, 5), sent)
        assertEquals(0, queue.size())

        queue.add(QueuedPosition("p1", now, 39.0, -105.0, 4f))
        assertFalse(uploader.sendAll { _, _ -> throw LocatorException(LocatorException.Reason.OFFLINE, "No connection") })
        assertEquals(1, queue.size())
        assertTrue(uploader.sendAll { _, _ -> throw LocatorException(LocatorException.Reason.REFUSED, "new row violates row-level security") })
        assertEquals(0, queue.size())
    }
}
