/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration.sync

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jamesellette.trailmaster.core.data.backup.KeptItems
import com.jamesellette.trailmaster.core.database.TrailMasterDatabase
import com.jamesellette.trailmaster.core.database.entity.RecordingEntity
import com.jamesellette.trailmaster.core.database.entity.TrackPointEntity
import com.jamesellette.trailmaster.core.integration.CredentialStore
import com.jamesellette.trailmaster.core.integration.SecretBox
import com.jamesellette.trailmaster.core.integration.locator.AccountRepository
import com.jamesellette.trailmaster.core.integration.locator.LocatorConfig
import com.jamesellette.trailmaster.core.integration.locator.SupabaseClient
import com.jamesellette.trailmaster.core.model.PolylineCodec
import com.jamesellette.trailmaster.core.model.RecordingStatus
import java.io.File
import java.net.URLDecoder
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Sync within the Free limit, and when Pro ends and comes back (Session W4), against a fake Supabase. */
@RunWith(AndroidJUnit4::class)
class CloudSyncTest {
    private val now = Instant.parse("2026-12-10T18:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private val server = MockWebServer()
    private val account = FakeAccount()
    private lateinit var db: TrailMasterDatabase
    private lateinit var sync: CloudSync

    private object Clear : SecretBox {
        override fun seal(plain: ByteArray) = plain
        override fun open(sealed: ByteArray) = sealed
    }

    /** sync_items with the limit the migration sets: the first [limit] saved, the rest paused without Pro. */
    private inner class FakeAccount : Dispatcher() {
        val limit = 2
        var pro = false
        var tick = 0L
        val rows = LinkedHashMap<String, JSONObject>()
        /** Uids in each upsert the phone sent. */
        val sent = mutableListOf<List<String>>()

        fun live() = rows.values.filter { !it.getBoolean("deleted") }.map { it.getString("uid") }
        private fun paused() = if (pro) emptyList() else live().drop(limit)

        override fun dispatch(request: RecordedRequest): MockResponse {
            val route = request.path!!.substringBefore('?')
            val query = URLDecoder.decode(request.path!!.substringAfter('?', ""), "UTF-8")
            return when {
                route.startsWith("/auth/v1/") -> json(
                    """{"access_token":"a1","refresh_token":"r1","expires_at":${now.epochSecond + 3600},"expires_in":3600,"user":{"id":"u1","email":"sam@example.com"}}""",
                )
                route == "/rest/v1/rpc/sync_allowance" -> json(
                    JSONObject().put("pro", pro).put("limit", limit).put("routes", 0).put("recordings", live().size)
                        .put("paused", JSONArray(paused().map { JSONObject().put("kind", "recording").put("uid", it) })).toString(),
                )
                route == "/rest/v1/sync_items" && request.method == "GET" -> {
                    if ("kind=eq.collection" in query) return json("[]")
                    val since = Regex("updated_at=gt\\.([^&]+)").find(query)?.groupValues?.get(1)?.let(Instant::parse)
                    json(JSONArray(rows.values.filter { since == null || Instant.parse(it.getString("updated_at")).isAfter(since) }).toString())
                }
                route == "/rest/v1/sync_items" && request.method == "POST" -> {
                    val list = JSONArray(request.body.readUtf8())
                    val incoming = (0 until list.length()).map { list.getJSONObject(it) }
                    sent += incoming.map { it.getString("uid") }
                    val saved = incoming.filter { r ->
                        val uid = r.getString("uid")
                        r.getBoolean("deleted") || pro || (if (uid in live()) uid !in paused() else live().size < limit)
                    }.onEach { r ->
                        r.put("updated_at", now.plusSeconds(600 * ++tick).toString())
                        rows[r.getString("uid")] = r
                    }
                    json(JSONArray(saved).toString())
                }
                else -> json("""{"message":"unexpected ${request.path}"}""", 500)
            }
        }
    }

    private fun json(body: String, code: Int = 200) = MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    @Before
    fun setUp() {
        server.dispatcher = account
        server.start()
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("cloud_sync", Context.MODE_PRIVATE).edit().clear().putBoolean("on", true).commit()
        File(context.noBackupFilesDir, "integrations").deleteRecursively()
        db = Room.inMemoryDatabaseBuilder(context, TrailMasterDatabase::class.java).allowMainThreadQueries().build()
        val config = LocatorConfig(url = server.url("/").toString().trimEnd('/'), key = "sb_publishable_test")
        val client = SupabaseClient(config, OkHttpClient())
        val auth = AccountRepository(client, CredentialStore(context, Clear), clock, config)
        runBlocking { auth.verifyEmailCode("sam@example.com", "123456") }
        sync = CloudSync(context, auth, KeptItems(db.backupDao()), client, clock)
    }

    @After
    fun tearDown() {
        db.close()
        server.shutdown()
    }

    private fun hike(name: String): Long = runBlocking {
        db.backupDao().putRecording(
            RecordingEntity(name = name, status = RecordingStatus.FINISHED, startedAt = now.minusSeconds(7200), endedAt = now, distanceMeters = 5000.0, movingTimeMillis = 3_000_000, ascentMeters = 300.0, descentMeters = 300.0, routeId = null),
            listOf(0, 1, 2).map {
                TrackPointEntity(recordingId = 0, timestamp = now.minusSeconds(7200L - it), lat = 40.0 + it * 0.001, lon = -105.0, elevationMeters = null, accuracyMeters = null, speedMetersPerSecond = null, bearingDegrees = null)
            },
            emptyList(),
        )
    }

    private fun names() = runBlocking { db.backupDao().recordings().map { it.name } }

    @Test
    fun `Free sends the first hikes and says how many wait, and Pro sends the rest`() = runBlocking {
        listOf("one", "two", "three", "four").forEach(::hike)
        sync.syncNow()
        assertEquals(listOf("one", "two"), account.rows.values.map { it.getJSONObject("payload").getString("name") })
        assertEquals(2, sync.state.value.waiting)
        assertEquals(2, sync.limitNotice.first())
        sync.dismissLimitNotice()
        assertEquals(null, sync.limitNotice.first())
        assertEquals(2, sync.state.value.sent)
        assertEquals("what would be skipped isn't sent", 2, account.sent.flatten().size)

        sync.syncNow()
        assertEquals(null, sync.limitNotice.first())
        assertEquals("and nothing is sent again", 2, account.sent.flatten().size)

        account.pro = true
        sync.syncNow()
        assertEquals(4, account.live().size)
        assertEquals(0, sync.state.value.waiting)
    }

    @Test
    fun `when Pro ends nothing leaves the phone, and what the account dropped goes up again with Pro`() = runBlocking {
        account.pro = true
        val ids = listOf("one", "two", "three").map(::hike)
        sync.syncNow()
        val third = account.live()[2]

        account.pro = false
        val row = db.backupDao().recording(ids[2])!!
        db.backupDao().putRecording(row.copy(name = "three, renamed"), db.backupDao().trackPoints(ids[2]), emptyList())
        account.sent.clear()
        sync.syncNow()
        assertEquals("a paused hike's change isn't sent", emptyList<String>(), account.sent.flatten())
        assertEquals(1, sync.state.value.waiting)

        // A year later the account drops it, with no deletion marker.
        account.rows.remove(third)
        sync.syncNow()
        assertEquals(listOf("one", "two", "three, renamed"), names())

        account.pro = true
        sync.syncNow()
        assertTrue(third in account.live())
        assertEquals("three, renamed", account.rows.getValue(third).getJSONObject("payload").getString("name"))
        assertEquals(3, names().size)
    }

    @Test
    fun `hikes carry a light line for the website and go once more after the update that added it`() = runBlocking {
        hike("one")
        sync.syncNow()
        val payload = account.rows.values.single().getJSONObject("payload")
        val line = PolylineCodec.decode(payload.getJSONArray("line").getString(0))
        assertEquals(40.0, line.first().latitude, 1e-6)
        assertEquals(40.002, line.last().latitude, 1e-6)
        assertNull("nothing passed, no forecast", payload.opt("story"))

        // A phone that synced before the update: its hikes are unchanged, but go again once.
        ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("cloud_sync", Context.MODE_PRIVATE).edit().remove("payload_version").commit()
        account.sent.clear()
        sync.syncNow()
        sync.syncNow()
        assertEquals(1, account.sent.flatten().size)
    }
}
