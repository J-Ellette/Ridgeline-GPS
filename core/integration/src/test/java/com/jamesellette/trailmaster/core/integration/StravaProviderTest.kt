/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jamesellette.trailmaster.core.integration.strava.StravaConfig
import com.jamesellette.trailmaster.core.integration.strava.StravaProvider
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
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

/** Strava and our sign-in service, faked with a local web server (Session 19B). */
@RunWith(AndroidJUnit4::class)
class StravaProviderTest {
    private val server = MockWebServer()
    private val broker = SignInBroker()
    private val now = Instant.parse("2026-12-04T18:00:00Z")
    private lateinit var strava: StravaProvider

    private val fresh = Credentials(mapOf("access_token" to "a1", "refresh_token" to "r1", "expires_at" to (now.epochSecond + 3600).toString()))
    private val hike = OutgoingHike(12, "Morning hike, Dec 4", byteArrayOf(14, 16, 1, 2))

    @Before
    fun setUp() {
        server.start()
        val base = server.url("/").toString().trimEnd('/')
        strava = StravaProvider(
            broker,
            Clock.fixed(now, ZoneOffset.UTC),
            StravaConfig(clientId = "12345", authBase = "$base/auth", apiBase = "$base/api", authorizeUrl = "$base/authorize", pollMillis = 0, polls = 2),
            OkHttpClient(),
        )
    }

    @After
    fun tearDown() = server.shutdown()

    private fun json(body: String, code: Int = 200) = MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    @Test
    fun `connect opens Strava's page and swaps the code through the sign-in service`() = runBlocking {
        server.enqueue(json("""{"access_token":"a1","refresh_token":"r1","expires_at":1796000000,"scope":"read,activity:write"}"""))
        val connecting = async { strava.connect() }
        val request = broker.request.filterNotNull().first()
        assertTrue(request.url.contains("client_id=12345"))
        assertTrue(request.url.contains("scope=read%2Cactivity%3Awrite"))
        assertTrue(request.url.contains("redirect_uri=" + java.net.URLEncoder.encode(server.url("/auth/strava/callback").toString(), "UTF-8")))
        // An answer for some other sign-in is ignored.
        assertEquals(false, broker.complete(mapOf("state" to "not-ours", "code" to "x")))
        assertTrue(broker.complete(mapOf("state" to request.state, "code" to "c0de12345678", "scope" to "read,activity:write")))
        val signIn = connecting.await()
        assertEquals(Credentials(mapOf("access_token" to "a1", "refresh_token" to "r1", "expires_at" to "1796000000")), signIn)
        val exchange = server.takeRequest()
        assertEquals("/auth/strava/token", exchange.path)
        assertEquals("code=c0de12345678", exchange.body.readUtf8())
    }

    @Test
    fun `connect stops when the user says no or unticks uploads`() = runBlocking {
        for (answer in listOf(mapOf("error" to "access_denied"), mapOf("code" to "c0de12345678", "scope" to "read"))) {
            val connecting = async { runCatching { strava.connect() } }
            val request = broker.request.filterNotNull().first()
            broker.complete(answer + ("state" to request.state))
            assertTrue(connecting.await().exceptionOrNull() is SignInDeclinedException)
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `a hike uploads as a FIT file and comes back with its activity`() = runBlocking {
        server.enqueue(json("""{"id":55,"id_str":"55","external_id":"ridgeline-hike-12.fit","error":null,"status":"Your activity is still being processed.","activity_id":null}""", 201))
        server.enqueue(json("""{"id_str":"55","error":null,"status":"Your activity is ready.","activity_id":777}"""))
        val result = strava.send(fresh, hike, null)
        assertEquals(SendResult.Sent("777"), result)
        val upload = server.takeRequest()
        assertEquals("/api/uploads", upload.path)
        assertEquals("Bearer a1", upload.getHeader("Authorization"))
        val body = upload.body.readUtf8()
        for (part in listOf("name=\"data_type\"", "fit", "name=\"sport_type\"", "Hike", "name=\"external_id\"", "ridgeline-hike-12", "filename=\"ridgeline-hike-12.fit\"", "Morning hike, Dec 4")) {
            assertTrue(part, body.contains(part))
        }
        assertEquals("/api/uploads/55", server.takeRequest().path)
        assertEquals("https://www.strava.com/activities/777", strava.linkTo("777"))
    }

    @Test
    fun `a hike Strava already has counts as sent, with the activity it names`() = runBlocking {
        server.enqueue(json("""{"id_str":"56","error":null,"status":"Your activity is still being processed.","activity_id":null}""", 201))
        server.enqueue(json("""{"id_str":"56","error":"ridgeline-hike-12.fit duplicate of activity 4242","status":"There was an error processing your activity.","activity_id":null}"""))
        assertEquals(SendResult.Sent("4242"), strava.send(fresh, hike, null))
    }

    @Test
    fun `a file Strava can't read is turned down, not retried`() = runBlocking {
        server.enqueue(json("""{"id_str":"57","error":"Improperly formatted data.","status":"There was an error processing your activity.","activity_id":null}""", 201))
        assertEquals(SendResult.Rejected("Improperly formatted data."), strava.send(fresh, hike, null))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `still processing is checked later without uploading again`() = runBlocking {
        server.enqueue(json("""{"id_str":"58","status":"Your activity is still being processed.","activity_id":null}""", 201))
        repeat(2) { server.enqueue(json("""{"id_str":"58","status":"Your activity is still being processed.","activity_id":null}""")) }
        val first = strava.send(fresh, hike, null)
        assertEquals(SendResult.Processing("58"), first)
        server.enqueue(json("""{"id_str":"58","status":"Your activity is ready.","activity_id":900}"""))
        assertEquals(SendResult.Sent("900"), strava.send(fresh, hike, "58"))
        val paths = (1..server.requestCount).map { server.takeRequest().path }
        assertEquals(listOf("/api/uploads", "/api/uploads/58", "/api/uploads/58", "/api/uploads/58"), paths)
    }

    @Test
    fun `an expired sign-in is refreshed first, and the new one handed back`() = runBlocking {
        val expired = Credentials(mapOf("access_token" to "a0", "refresh_token" to "r0", "expires_at" to (now.epochSecond - 10).toString()))
        server.enqueue(json("""{"access_token":"a2","refresh_token":"r2","expires_at":${now.epochSecond + 21600}}"""))
        server.enqueue(json("""{"id_str":"59","status":"Your activity is ready.","activity_id":901}""", 201))
        val result = strava.send(expired, hike, null)
        assertEquals("901", (result as SendResult.Sent).externalId)
        assertEquals("r2", result.credentials?.get("refresh_token"))
        val refresh = server.takeRequest()
        assertEquals("/auth/strava/refresh", refresh.path)
        assertEquals("refresh_token=r0", refresh.body.readUtf8())
        assertEquals("Bearer a2", server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun `a 401 refreshes once and tries again, and a refused refresh means sign in again`() = runBlocking {
        server.enqueue(json("""{"message":"Authorization Error"}""", 401))
        server.enqueue(json("""{"access_token":"a3","refresh_token":"r3","expires_at":${now.epochSecond + 21600}}"""))
        server.enqueue(json("""{"id_str":"60","status":"Your activity is ready.","activity_id":902}""", 201))
        assertEquals("902", (strava.send(fresh, hike, null) as SendResult.Sent).externalId)

        server.enqueue(json("""{"message":"Authorization Error"}""", 401))
        server.enqueue(json("""{"error":"invalid_grant"}""", 401))
        try {
            strava.send(fresh, hike, null)
            fail("Expected ProviderAuthException")
        } catch (e: ProviderAuthException) {
            // The user has to connect again.
        }
    }

    @Test
    fun `Strava busy or down is retried later`() = runBlocking {
        for (code in listOf(429, 503)) {
            server.enqueue(json("""{"message":"Rate Limit Exceeded"}""", code))
            try {
                strava.send(fresh, hike, null)
                fail("Expected IOException for $code")
            } catch (e: IOException) {
                // Queued for the next run.
            }
        }
    }

    @Test
    fun `disconnecting revokes the refresh token`() = runBlocking {
        server.enqueue(json("""{"revoked":true}"""))
        strava.disconnect(fresh)
        val revoke = server.takeRequest()
        assertEquals("/auth/strava/revoke", revoke.path)
        assertEquals("token=r1&token_type_hint=refresh_token", revoke.body.readUtf8())
    }
}
