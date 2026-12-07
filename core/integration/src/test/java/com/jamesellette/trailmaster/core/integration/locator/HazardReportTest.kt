/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration.locator

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jamesellette.trailmaster.core.data.repository.HazardRepository
import com.jamesellette.trailmaster.core.integration.CredentialStore
import com.jamesellette.trailmaster.core.integration.SecretBox
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.Hazard
import com.jamesellette.trailmaster.core.model.HazardDraft
import com.jamesellette.trailmaster.core.model.HazardType
import com.jamesellette.trailmaster.core.model.HazardVote
import java.io.File
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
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
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HazardReportTest {
    private val server = MockWebServer()
    private val now = Instant.parse("2026-12-06T18:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private lateinit var account: AccountRepository
    private lateinit var reports: HazardReportRepository
    private lateinit var photos: File
    private val store = FakeHazards()
    private var scheduled = 0

    private object Clear : SecretBox {
        override fun seal(plain: ByteArray) = plain
        override fun open(sealed: ByteArray) = sealed
    }

    /** The phone's hazards table, in memory. */
    class FakeHazards : HazardRepository {
        val rows = MutableStateFlow<Map<String, Hazard>>(emptyMap())
        override fun activeHazards(bounds: BoundingBox) = rows.map { it.values.toList() }
        override suspend fun report(hazard: Hazard) { rows.value = rows.value + (hazard.id to hazard) }
        override suspend fun deleteExpired() = 0
        override fun observe(id: String) = rows.map { it[id] }
        override suspend fun get(id: String) = rows.value[id]
        override suspend fun delete(id: String) { rows.value = rows.value - id }
        override suspend fun unsent() = rows.value.values.filter { !it.synced }.sortedBy { it.reportedAt }
        override suspend fun replaceArea(bounds: BoundingBox, fetched: List<Hazard>) {
            val waiting = rows.value.filterValues { !it.synced }
            rows.value = fetched.associateBy { it.id } + waiting
        }
        override suspend fun forgetMine() { rows.value = rows.value.filterValues { !it.mine && it.synced } }
    }

    @Before
    fun setUp() {
        server.start()
        val config = LocatorConfig(url = server.url("/").toString().trimEnd('/'), key = "sb_publishable_test")
        val client = SupabaseClient(config, OkHttpClient())
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        File(context.noBackupFilesDir, "integrations").deleteRecursively()
        account = AccountRepository(client, CredentialStore(context, Clear), clock, config)
        photos = File(context.cacheDir, "hazard-photos-test").also { it.deleteRecursively() }
        reports = HazardReportRepository(client, account, store, photos, clock) { scheduled++ }
    }

    @After
    fun tearDown() = server.shutdown()

    private fun json(body: String, code: Int = 200) = MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    private suspend fun signIn() {
        server.enqueue(json("""{"access_token":"a1","refresh_token":"r1","expires_at":${now.epochSecond + 3600},"expires_in":3600,"user":{"id":"u1","email":"sam@example.com"}}"""))
        account.verifyEmailCode("sam@example.com", "123456")
        server.takeRequest()
    }

    private val area = BoundingBox(36.0, -96.5, 36.3, -96.0)

    @Test
    fun `signed out, reports in an area are read without an account`() = runBlocking {
        server.enqueue(
            json(
                """[{"id":"h1","type":"washout","lat":36.1,"lon":-96.2,"note":"Bridge out","photo_path":"u9/h1.jpg",
                "reported_at":"2026-12-06T10:00:00+00:00","expires_at":"2026-12-20T10:00:00+00:00","confirms":2,"clears":0,
                "mine":false,"my_vote":null},
                {"id":"h2","type":"snow","lat":36.2,"lon":-96.1,"note":"","photo_path":null,
                "reported_at":"2026-12-01T10:00:00+00:00","expires_at":"2026-12-06T17:00:00+00:00","confirms":0,"clears":0,
                "mine":false,"my_vote":null}]""",
            ),
        )
        reports.refreshArea(area)
        val request = server.takeRequest()
        assertEquals("/rest/v1/rpc/hazards_in_area", request.path)
        assertNull(request.getHeader("Authorization"))
        assertEquals(36.3, JSONObject(request.body.readUtf8()).getDouble("north"), 0.0)
        // h2 ended an hour ago: not kept.
        val h1 = store.rows.value.values.single()
        assertEquals(HazardType.WASHOUT, h1.type)
        assertEquals("Bridge out", h1.description)
        assertEquals(server.url("/storage/v1/object/public/hazard-photos/u9/h1.jpg").toString(), h1.photoUrl)
        assertTrue(h1.synced)
    }

    @Test
    fun `a report made without signal waits on the phone, then goes up with its photo`() = runBlocking {
        signIn()
        // No signal (any failed send works the same way: the report waits and a retry is scheduled).
        server.enqueue(json("""{"message":"unavailable"}""", 503))
        val id = reports.report(HazardDraft(HazardType.BLOWDOWN, GeoPoint(36.1, -96.2), " Two trees ", Duration.ofDays(30)), byteArrayOf(1, 2, 3))
        server.takeRequest()
        val waiting = store.rows.value.getValue(id)
        assertFalse(waiting.synced)
        assertTrue(waiting.mine)
        assertEquals("Two trees", waiting.description)
        assertEquals(now.plus(Duration.ofDays(30)), waiting.expiresAt)
        assertEquals(1, scheduled)
        assertTrue(File(photos, "$id.jpg").exists())

        server.enqueue(json("{}"))
        server.enqueue(MockResponse().setResponseCode(201))
        assertTrue(reports.sendPending())
        val upload = server.takeRequest()
        assertEquals("/storage/v1/object/hazard-photos/u1/$id.jpg", upload.path)
        val insert = server.takeRequest()
        assertEquals("/rest/v1/hazards", insert.path)
        assertTrue(insert.getHeader("Prefer")!!.contains("resolution=ignore-duplicates"))
        val row = JSONArray(insert.body.readUtf8()).getJSONObject(0)
        assertEquals(id, row.getString("id"))
        assertEquals("blowdown", row.getString("type"))
        assertEquals("u1/$id.jpg", row.getString("photo_path"))
        assertEquals("2027-01-05T18:00:00Z", row.getString("expires_at"))
        val sent = store.rows.value.getValue(id)
        assertTrue(sent.synced)
        assertEquals(server.url("/storage/v1/object/public/hazard-photos/u1/$id.jpg").toString(), sent.photoUrl)
        assertFalse(File(photos, "$id.jpg").exists())
    }

    @Test
    fun `voting changes the counts at once, and signing out forgets my reports`() = runBlocking {
        signIn()
        store.report(Hazard("h1", HazardType.SNOW, GeoPoint(36.1, -96.2), reportedAt = now, expiresAt = now.plusSeconds(3600), confirmations = 1, synced = true))
        server.enqueue(json(""))
        reports.vote("h1", HazardVote.CLEAR)
        val vote = server.takeRequest()
        assertEquals("/rest/v1/rpc/vote_hazard", vote.path)
        assertEquals("Bearer a1", vote.getHeader("Authorization"))
        server.enqueue(json(""))
        reports.vote("h1", HazardVote.CONFIRM)
        server.takeRequest()
        val h1 = store.rows.value.getValue("h1")
        assertEquals(2, h1.confirmations)
        assertEquals(0, h1.clears)
        assertEquals(HazardVote.CONFIRM, h1.myVote)

        // One of mine still waiting: taking it down needs no signal.
        store.report(Hazard("m1", HazardType.CLOSURE, GeoPoint(36.1, -96.2), reportedAt = now, expiresAt = now.plusSeconds(3600), synced = false, mine = true))
        reports.takeDown("m1")
        assertNull(store.rows.value["m1"])
        store.report(Hazard("m2", HazardType.CLOSURE, GeoPoint(36.1, -96.2), reportedAt = now, expiresAt = now.plusSeconds(3600), synced = true, mine = true))
        reports.forget()
        assertEquals(setOf("h1"), store.rows.value.keys)
    }
}
