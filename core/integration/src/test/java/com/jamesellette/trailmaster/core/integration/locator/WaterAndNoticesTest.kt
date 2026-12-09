/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration.locator

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jamesellette.trailmaster.core.data.repository.TrailRepository
import com.jamesellette.trailmaster.core.database.TrailMasterDatabase
import com.jamesellette.trailmaster.core.integration.CredentialStore
import com.jamesellette.trailmaster.core.integration.SecretBox
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.Poi
import com.jamesellette.trailmaster.core.model.PoiCategory
import com.jamesellette.trailmaster.core.model.WaterDraft
import com.jamesellette.trailmaster.core.model.WaterStatus
import java.io.File
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WaterAndNoticesTest {
    private val server = MockWebServer()
    private val now = Instant.parse("2026-12-08T18:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private lateinit var db: TrailMasterDatabase
    private lateinit var account: AccountRepository
    private lateinit var client: SupabaseClient
    private var scheduled = 0

    private object Clear : SecretBox {
        override fun seal(plain: ByteArray) = plain
        override fun open(sealed: ByteArray) = sealed
    }

    private val spring = Poi("n42", "Cold Spring", PoiCategory.SPRING, GeoPoint(36.1, -96.2), updatedAt = now)
    private val area = BoundingBox(36.0, -96.5, 36.3, -96.0)

    @Before
    fun setUp() {
        server.start()
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, TrailMasterDatabase::class.java).allowMainThreadQueries().build()
        val config = LocatorConfig(url = server.url("/").toString().trimEnd('/'), key = "sb_publishable_test")
        client = SupabaseClient(config, OkHttpClient())
        File(context.noBackupFilesDir, "integrations").deleteRecursively()
        context.getSharedPreferences("hazard_notices", Context.MODE_PRIVATE).edit().clear().commit()
        account = AccountRepository(client, CredentialStore(context, Clear), clock, config)
    }

    @After
    fun tearDown() {
        db.close()
        server.shutdown()
    }

    private fun json(body: String, code: Int = 200) = MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    private suspend fun signIn() {
        server.enqueue(json("""{"access_token":"a1","refresh_token":"r1","expires_at":${now.epochSecond + 3600},"expires_in":3600,"user":{"id":"u1","email":"sam@example.com"}}"""))
        account.verifyEmailCode("sam@example.com", "123456")
        server.takeRequest()
    }

    private fun water() = WaterReportRepository(client, account, db.waterReportDao(), clock) { scheduled++ }

    @Test
    fun `a report from a marker keeps the marker's time, waits offline, then goes up`() = runBlocking {
        signIn()
        val reports = water()
        val seen = now.minus(Duration.ofDays(2))
        // No signal: the server is down.
        server.enqueue(MockResponse().setResponseCode(503))
        reports.report(WaterDraft(spring, WaterStatus.DRY, " trickle only ", seen, markerId = 7))
        server.takeRequest()
        assertEquals(1, scheduled)
        assertEquals(setOf(7L), reports.offeredMarkers().first())
        val waiting = reports.reports(area).first().single()
        assertFalse(waiting.synced)
        assertEquals("trickle only", waiting.note)

        // An area read meanwhile doesn't drop the one waiting.
        server.enqueue(json("[]"))
        reports.refreshArea(area)
        server.takeRequest()
        assertEquals(1, reports.reports(area).first().size)

        server.enqueue(MockResponse().setResponseCode(201))
        assertTrue(reports.sendPending())
        val sent = server.takeRequest()
        assertTrue(sent.path!!.startsWith("/rest/v1/water_reports"))
        val row = JSONArray(sent.body.readUtf8()).getJSONObject(0)
        assertEquals("dry", row.getString("status"))
        assertEquals("n42", row.getString("poi_id"))
        assertEquals(seen.toString(), row.getString("observed_at"))
        assertTrue(reports.reports(area).first().single().synced)
    }

    @Test
    fun `reports are read without an account, and old ones age out`() = runBlocking {
        val reports = water()
        server.enqueue(
            json(
                """[{"id":"w1","poi_id":"n42","lat":36.1,"lon":-96.2,"status":"low","note":"","observed_at":"2026-12-07T10:00:00+00:00","reported_at":"2026-12-07T10:00:00+00:00","mine":false},
                {"id":"w2","poi_id":null,"lat":36.11,"lon":-96.21,"status":"flowing","note":"","observed_at":"2026-10-01T10:00:00+00:00","reported_at":"2026-10-01T10:00:00+00:00","mine":false},
                {"id":"w3","poi_id":null,"lat":36.11,"lon":-96.21,"status":"muddy","note":"","observed_at":"2026-12-07T10:00:00+00:00","reported_at":"2026-12-07T10:00:00+00:00","mine":false}]""",
            ),
        )
        reports.refreshArea(area)
        val request = server.takeRequest()
        assertEquals("/rest/v1/rpc/water_reports_in_area", request.path)
        assertEquals(listOf("w1"), reports.reports(area).first().map { it.id })
    }

    @Test
    fun `a hazard ahead on the followed line is noticed once, and never the hiker's own`() = runBlocking {
        val store = HazardReportTest.FakeHazards()
        val hazards = HazardReportRepository(client, account, store, File(ApplicationProvider.getApplicationContext<Context>().cacheDir, "hp"), clock) {}
        val unusedTrails = java.lang.reflect.Proxy.newProxyInstance(TrailRepository::class.java.classLoader, arrayOf(TrailRepository::class.java)) { _, _, _ -> error("unused") } as TrailRepository
        val posted = mutableListOf<HazardNotice>()
        val notices = HazardNotices(ApplicationProvider.getApplicationContext(), hazards, store, unusedTrails, null, clock) { posted += it }
        val line = (0..100).map { GeoPoint(36.1 + it * 0.001, -96.2) }
        val rows = """[
            {"id":"behind","type":"blowdown","lat":36.105,"lon":-96.2,"note":"","photo_path":null,"reported_at":"2026-12-08T10:00:00+00:00","expires_at":"2026-12-20T10:00:00+00:00","confirms":0,"clears":0,"mine":false,"my_vote":null},
            {"id":"ahead","type":"washout","lat":36.17,"lon":-96.2001,"note":"Bridge out","photo_path":null,"reported_at":"2026-12-08T10:00:00+00:00","expires_at":"2026-12-20T10:00:00+00:00","confirms":0,"clears":0,"mine":false,"my_vote":null},
            {"id":"mine","type":"snow","lat":36.18,"lon":-96.2,"note":"","photo_path":null,"reported_at":"2026-12-08T10:00:00+00:00","expires_at":"2026-12-20T10:00:00+00:00","confirms":0,"clears":0,"mine":true,"my_vote":null},
            {"id":"far","type":"closure","lat":36.15,"lon":-96.3,"note":"","photo_path":null,"reported_at":"2026-12-08T10:00:00+00:00","expires_at":"2026-12-20T10:00:00+00:00","confirms":0,"clears":0,"mine":false,"my_vote":null}
        ]"""
        server.enqueue(json(rows))
        assertEquals(1, notices.checkAhead("Ridge Loop", line, alongMeters = 2_000.0))
        assertEquals("ahead", posted.single().hazard.id)
        assertEquals("Ridge Loop", posted.single().trailName)
        assertTrue(posted.single().aheadMeters!! > 5_000)

        server.enqueue(json(rows))
        assertEquals(0, notices.checkAhead("Ridge Loop", line, alongMeters = 2_000.0))
        assertEquals(1, posted.size)
    }
}
