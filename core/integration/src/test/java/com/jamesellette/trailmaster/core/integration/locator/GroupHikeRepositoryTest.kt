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
import com.jamesellette.trailmaster.core.model.GroupPosition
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GroupHikeRepositoryTest {
    private val server = MockWebServer()
    private val now = Instant.parse("2026-12-16T18:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private lateinit var store: CredentialStore
    private lateinit var account: AccountRepository
    private lateinit var client: SupabaseClient
    private lateinit var groups: GroupHikeRepository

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
        groups = GroupHikeRepository(client, account, store, clock)
    }

    @After
    fun tearDown() = server.shutdown()

    private fun json(body: String, code: Int = 200) = MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    private suspend fun signIn() {
        server.enqueue(json("""{"access_token":"a1","refresh_token":"r1","expires_at":${now.epochSecond + 3600},"expires_in":3600,"user":{"id":"u-ben","email":"ben@example.com"}}"""))
        account.verifyEmailCode("ben@example.com", "123456")
        server.takeRequest()
    }

    private fun state(ended: String = "null", regroup: String = "null") = """{"id":"g1","invite_code":"ABCDEFGH","title":"Devils Head",
        "route":[[-105.1,39.3],[-105.1,39.31],[-105.1,39.32]],"trail_id":"osm-1","leader":"u-ann","me":"u-ben",
        "starts_at":"2026-12-16T17:00:00+00:00","ends_at":"2026-12-17T01:00:00+00:00","ended_at":$ended,"regroup":$regroup,
        "members":[{"id":"u-ann","name":"Ann","joined_at":"2026-12-16T17:00:00+00:00",
          "position":{"lat":39.305,"lon":-105.1,"accuracy_m":5,"recorded_at":"2026-12-16T17:59:20.5+00:00"}},
          {"id":"u-ben","name":"Ben","joined_at":"2026-12-16T17:10:00+00:00","position":null}],
        "now":"2026-12-16T18:00:00+00:00"}"""

    @Test
    fun `joining reads the group and keeps it for offline`() = runBlocking {
        signIn()
        server.enqueue(json("\"g1\""))
        server.enqueue(json(state(regroup = """{"lat":39.31,"lon":-105.1,"name":"Saddle","at":"2026-12-16T17:55:00+00:00"}""")))
        val g = groups.join("abcd-efgh", " Ben ")
        val join = server.takeRequest()
        assertEquals("/rest/v1/rpc/group_join", join.path)
        assertEquals("Bearer a1", join.getHeader("Authorization"))
        assertEquals(JSONObject("""{"code":"abcd-efgh","display_name":"Ben"}""").toString(), JSONObject(join.body.readUtf8()).toString())
        assertEquals("""{"grp":"g1"}""", server.takeRequest().body.readUtf8())
        assertEquals("Devils Head", g.title)
        assertFalse(g.iLead)
        assertEquals(listOf("Ann", "Ben"), g.members.map { it.name })
        assertEquals(Instant.parse("2026-12-16T17:59:20.5Z"), g.members[0].position!!.recordedAt)
        assertNull(g.members[1].position)
        assertEquals("Saddle", g.regroup!!.name)
        assertEquals(3, g.route.size)
        assertEquals(g, groups.current())

        // A restart without signal still has it.
        val again = GroupHikeRepository(client, account, store, clock)
        assertEquals(g, again.group.value)
    }

    @Test
    fun `the server's reasons are told apart`() = runBlocking {
        signIn()
        for ((code, word, problem) in listOf(
            Triple(409, "busy", GroupProblem.BUSY), Triple(404, "gone", GroupProblem.GONE), Triple(409, "full", GroupProblem.FULL),
            Triple(403, "removed", GroupProblem.REMOVED), Triple(403, "pro", GroupProblem.PRO), Triple(400, "name", GroupProblem.INVALID),
        )) {
            server.enqueue(json("""{"code":"PT$code","message":"$word"}""", code))
            try {
                groups.join("ABCDEFGH", "Ben")
                fail("joined")
            } catch (e: LocatorException) {
                assertEquals(word, problem, GroupProblem.of(e))
            }
            server.takeRequest()
        }
        assertNull(groups.group.value)
    }

    @Test
    fun `sending a position and leaving`() = runBlocking {
        signIn()
        server.enqueue(json("\"g1\""))
        server.enqueue(json(state()))
        groups.join("ABCDEFGH", "Ben")
        server.takeRequest(); server.takeRequest()

        server.enqueue(json("null"))
        groups.sendPosition(GroupPosition(GeoPoint(39.306, -105.1), 4f, Instant.parse("2026-12-16T17:59:50Z")))
        val sent = server.takeRequest()
        assertEquals("/rest/v1/rpc/group_position", sent.path)
        val body = JSONObject(sent.body.readUtf8())
        assertEquals("g1", body.getString("grp"))
        assertEquals("2026-12-16T17:59:50Z", body.getString("recorded_at"))
        assertEquals(39.306, body.getDouble("lat"), 1e-9)
        assertEquals(4.0, body.getDouble("accuracy_m"), 1e-9)

        server.enqueue(json("null"))
        groups.leave()
        assertEquals("/rest/v1/rpc/group_leave", server.takeRequest().path)
        assertNull(groups.group.value)
        assertNull(GroupHikeRepository(client, account, store, clock).group.value)
    }

    @Test
    fun `refreshing finds the account's group, and forgets one it's no longer in`() = runBlocking {
        signIn()
        server.enqueue(json("\"g1\""))
        server.enqueue(json(state()))
        assertEquals("g1", groups.refresh()!!.id)
        assertEquals("/rest/v1/rpc/group_mine", server.takeRequest().path)
        server.takeRequest()

        server.enqueue(json(state(ended = "\"2026-12-16T17:58:00+00:00\"")))
        val ended = groups.refresh()!!
        assertTrue(ended.ended)
        assertNull("not open", groups.current())
        assertEquals("/rest/v1/rpc/group_state", server.takeRequest().path)

        server.enqueue(json("null"))
        assertNull(groups.refresh())
        assertNull(groups.group.value)
    }

    @Test
    fun `the pretend group never goes to the server`() = runBlocking {
        val line = (0..40).map { GeoPoint(39.3 + it * 0.001, -105.1) }
        val g = groups.startPretend("Try it", line, "Me")
        assertTrue(g.iLead)
        assertEquals(3, g.members.size)
        groups.sendPosition(GroupPosition(line[5], 5f, now))
        groups.regroup(line[10], "Saddle")
        assertEquals("Saddle", groups.group.value!!.regroup!!.name)
        // After a restart the pretend group is gone, not taken for a real one.
        assertNull(GroupHikeRepository(client, account, store, clock).group.value)
        groups.remove("pretend-kai")
        assertEquals(2, groups.group.value!!.members.size)
        groups.end()
        assertTrue(groups.group.value!!.ended)
        groups.dismiss()
        assertNull(groups.group.value)
        assertEquals(0, server.requestCount)
    }
}
