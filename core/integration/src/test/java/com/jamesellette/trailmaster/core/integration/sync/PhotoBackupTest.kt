/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration.sync

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.testing.WorkManagerTestInitHelper
import com.jamesellette.trailmaster.core.data.backup.KeptItems
import com.jamesellette.trailmaster.core.data.repository.RecordingRepository
import com.jamesellette.trailmaster.core.data.story.HikePhotos
import com.jamesellette.trailmaster.core.database.TrailMasterDatabase
import com.jamesellette.trailmaster.core.database.entity.HikePhotoEntity
import com.jamesellette.trailmaster.core.database.entity.RecordingEntity
import com.jamesellette.trailmaster.core.database.entity.SyncIdEntity
import com.jamesellette.trailmaster.core.integration.CredentialStore
import com.jamesellette.trailmaster.core.integration.SecretBox
import com.jamesellette.trailmaster.core.integration.locator.AccountRepository
import com.jamesellette.trailmaster.core.integration.locator.LocatorConfig
import com.jamesellette.trailmaster.core.integration.locator.LocatorException
import com.jamesellette.trailmaster.core.integration.locator.SupabaseClient
import com.jamesellette.trailmaster.core.model.ItemKind
import com.jamesellette.trailmaster.core.model.PhotoPlacement
import com.jamesellette.trailmaster.core.model.RecordingStatus
import java.io.File
import java.lang.reflect.Proxy
import java.net.URLDecoder
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Photo backup (Session W3) between two phones on one account, against a fake Worker and Supabase. */
@RunWith(AndroidJUnit4::class)
class PhotoBackupTest {
    private val now = Instant.parse("2026-12-10T18:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private val server = MockWebServer()
    private val account = FakeAccount()
    private val phones = mutableListOf<Phone>()

    private object Clear : SecretBox {
        override fun seal(plain: ByteArray) = plain
        override fun open(sealed: ByteArray) = sealed
    }

    /** What the account holds: the photo rows and files, and tombstones. */
    private inner class FakeAccount : Dispatcher() {
        val rows = LinkedHashMap<String, JSONObject>()
        val files = HashMap<String, ByteArray>()
        val tombstones = LinkedHashMap<String, Instant>()
        var full = false
        var pro = true
        var tick = 0L

        override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.path!!
            val route = path.substringBefore('?')
            val query = path.substringAfter('?', "").split('&').filter { it.isNotEmpty() }
                .associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
            return when {
                route.startsWith("/auth/v1/") -> json(
                    """{"access_token":"a1","refresh_token":"r1","expires_at":${now.epochSecond + 3600},"expires_in":3600,"user":{"id":"u1","email":"sam@example.com"}}""",
                )
                route == "/rest/v1/photo_backups" -> {
                    val after = query["uid"]?.removePrefix("gt.")
                    json(JSONArray(rows.values.filter { after == null || it.getString("uid") > after }.sortedBy { it.getString("uid") }).toString())
                }
                route == "/rest/v1/photo_backup_tombstones" -> {
                    val after = query["deleted_at"]?.removePrefix("gt.")?.let(Instant::parse)
                    val list = tombstones.filter { after == null || it.value.isAfter(after) }.entries.sortedBy { it.value }
                    json(JSONArray(list.map { JSONObject().put("uid", it.key).put("deleted_at", it.value.toString()) }).toString())
                }
                route == "/rest/v1/rpc/delete_photo_backups" -> {
                    val uids = JSONObject(request.body.readUtf8()).getJSONArray("uids")
                    for (i in 0 until uids.length()) {
                        val uid = uids.getString(i)
                        rows.remove(uid)
                        files.remove(uid)
                        tombstones[uid] = now.plusSeconds(++tick)
                    }
                    json(uids.length().toString())
                }
                route == "/rest/v1/rpc/photo_backup_usage" -> json("""[{"photos":${rows.size},"bytes":${files.values.sumOf { it.size.toLong() }},"cap":10737418240}]""")
                route.startsWith("/api/photos/") && request.method == "PUT" -> {
                    val uid = route.removePrefix("/api/photos/")
                    when {
                        !pro -> json("""{"error":"pro"}""", 403)
                        full -> json("""{"error":"full"}""", 507)
                        else -> {
                            files[uid] = request.body.readByteArray()
                            rows[uid] = JSONObject().put("uid", uid).put("hike_uid", query["hike"]).put("content_type", "image/jpeg")
                                .put("taken_at", query["taken"]).put("lat", query["lat"]?.toDouble() ?: JSONObject.NULL)
                                .put("lon", query["lon"]?.toDouble() ?: JSONObject.NULL).put("placed_by", query["placed"])
                            json("""{"ok":true}""")
                        }
                    }
                }
                route.startsWith("/api/photos/") -> files[route.removePrefix("/api/photos/")]
                    ?.let { MockResponse().setResponseCode(200).setBody(Buffer().write(it)) }
                    ?: json("""{"error":"not_found"}""", 404)
                else -> json("""{"message":"unexpected $path"}""", 500)
            }
        }
    }

    /** One phone: its own database, files, preferences and sign-in. */
    private inner class Phone(name: String) {
        val context = object : ContextWrapper(ApplicationProvider.getApplicationContext<Context>()) {
            val root = File(baseContext.cacheDir, "phone-$name").apply { deleteRecursively(); mkdirs() }
            override fun getFilesDir() = File(root, "files").apply { mkdirs() }
            override fun getNoBackupFilesDir() = File(root, "nobackup").apply { mkdirs() }
            override fun getSharedPreferences(prefs: String, mode: Int): SharedPreferences = baseContext.getSharedPreferences("$name-$prefs", mode)
        }
        val db: TrailMasterDatabase = Room.inMemoryDatabaseBuilder(context, TrailMasterDatabase::class.java).allowMainThreadQueries().build()
        val kept = KeptItems(db.backupDao())
        val photos = HikePhotos(context, db.storyDao(), unusedRecordings(), clock)
        val config = LocatorConfig(url = server.url("/").toString().trimEnd('/'), key = "sb_publishable_test")
        val client = SupabaseClient(config, OkHttpClient())
        val auth = AccountRepository(client, CredentialStore(context, Clear), clock, config)
        var pro = true
        val backup = PhotoBackup(
            context, auth, photos, kept, client, OkHttpClient(), config.url,
            isPro = { pro }, syncOn = { true }, metered = { false }, clock = clock,
        )

        init {
            context.getSharedPreferences("photo_backup", Context.MODE_PRIVATE).edit().clear().commit()
            runBlocking { auth.verifyEmailCode("sam@example.com", "123456") }
            backup.setOn(true)
        }

        /** A finished hike, synced as [uid] when [synced]. Returns its local ID. */
        fun hike(uid: String, synced: Boolean = true): Long = runBlocking {
            val id = db.backupDao().putRecording(
                RecordingEntity(name = "Sanitas", status = RecordingStatus.FINISHED, startedAt = now.minusSeconds(7200), endedAt = now.minusSeconds(3600), distanceMeters = 5000.0, movingTimeMillis = 3_000_000, ascentMeters = 300.0, descentMeters = 300.0, routeId = null),
                emptyList(),
                emptyList(),
            )
            db.backupDao().putSyncId(SyncIdEntity(ItemKind.RECORDING, id.toString(), uid, if (synced) "fp" else null, if (synced) 1L else null))
            id
        }

        fun photo(hike: Long, bytes: ByteArray, lat: Double? = 40.01, lon: Double? = -105.29): Long = runBlocking {
            val file = File(File(context.filesDir, "photos/$hike").apply { mkdirs() }, "cam-${bytes.contentHashCode()}.jpg")
            file.writeBytes(bytes)
            db.storyDao().insertPhoto(HikePhotoEntity(0, hike, "photos/$hike/${file.name}", lat, lon, now.minusSeconds(5000), PhotoPlacement.CAMERA.name))
        }

        fun rows(): List<HikePhotoEntity> = runBlocking { db.storyDao().finishedHikePhotos() }
    }

    private fun unusedRecordings(): RecordingRepository =
        Proxy.newProxyInstance(RecordingRepository::class.java.classLoader, arrayOf(RecordingRepository::class.java)) { _, _, _ ->
            throw UnsupportedOperationException()
        } as RecordingRepository

    private fun json(body: String, code: Int = 200) = MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(ApplicationProvider.getApplicationContext())
        server.dispatcher = account
        server.start()
    }

    @After
    fun tearDown() {
        phones.forEach { it.db.close() }
        server.shutdown()
    }

    private fun phone(name: String) = Phone(name).also { phones += it }

    private val jpeg = byteArrayOf(-1, -40, -1, -31, 0, 4, 1, 2, -1, -39)

    @Test
    fun `a photo goes up as it is, once, and only for a synced hike`() = runBlocking {
        val a = phone("a")
        val hike = a.hike("hike-1")
        val unsynced = a.hike("hike-2", synced = false)
        a.photo(hike, jpeg)
        a.photo(unsynced, byteArrayOf(-1, -40, -1, 9))
        a.backup.run()

        assertEquals(1, account.rows.size)
        val (uid, row) = account.rows.entries.single()
        assertArrayEquals("the original file, untouched", jpeg, account.files[uid])
        assertEquals("hike-1", row.getString("hike_uid"))
        assertEquals("CAMERA", row.getString("placed_by"))
        assertEquals(40.01, row.getDouble("lat"), 1e-9)
        assertEquals(now.minusSeconds(5000).toString(), row.getString("taken_at"))
        val rows = a.rows()
        assertTrue(rows.single { it.recordingId == hike }.backedUp)
        assertFalse(rows.single { it.recordingId == unsynced }.backedUp)
        assertEquals(1, a.backup.state.value.sent)
        assertEquals(jpeg.size.toLong(), a.backup.state.value.usedBytes)

        val puts = server.requestCount
        a.backup.run()
        assertEquals(0, a.backup.state.value.sent)
        assertTrue("nothing is sent twice", (server.requestCount - puts) < 6)
    }

    @Test
    fun `another phone gets it on the same hike, and a deletion on either reaches the other`() = runBlocking {
        val a = phone("a")
        val b = phone("b")
        a.photo(a.hike("hike-1"), jpeg)
        a.backup.run()

        val bHike = b.hike("hike-1")
        b.backup.run()
        val brought = b.rows().single()
        assertEquals(bHike, brought.recordingId)
        assertTrue(brought.backedUp)
        assertEquals(PhotoPlacement.CAMERA.name, brought.placedBy)
        assertEquals(40.01, brought.lat!!, 1e-9)
        assertArrayEquals(jpeg, b.photos.file(brought).readBytes())
        assertEquals(1, b.backup.state.value.received)

        // Deleted on B: gone from the account at B's next run, and from A at A's.
        b.photos.delete(b.photos.photos(bHike).single())
        b.backup.run()
        assertTrue(account.rows.isEmpty())
        assertEquals(1, account.tombstones.size)
        a.backup.run()
        assertTrue("deleted on A too", a.rows().isEmpty())
        assertTrue("and not sent again", account.rows.isEmpty())
    }

    @Test
    fun `a photo missing from the account for another reason is sent again, never deleted here`() = runBlocking {
        val a = phone("a")
        a.photo(a.hike("hike-1"), jpeg)
        a.backup.run()
        // Pro ended over a year ago and the photos were purged: no tombstone.
        account.rows.clear()
        account.files.clear()
        a.backup.run()
        assertEquals(1, a.rows().size)
        assertEquals(1, account.rows.size)
        assertTrue(a.rows().single().backedUp)
    }

    @Test
    fun `a full account stops uploads and says so`() = runBlocking {
        val a = phone("a")
        a.photo(a.hike("hike-1"), jpeg)
        account.full = true
        a.backup.run()
        assertTrue(a.backup.state.value.full)
        assertFalse(a.rows().single().backedUp)
        assertTrue(account.rows.isEmpty())
        account.full = false
        a.backup.run()
        assertFalse(a.backup.state.value.full)
        assertTrue(a.rows().single().backedUp)
    }

    @Test
    fun `without Pro nothing is sent`() = runBlocking {
        val a = phone("a")
        a.photo(a.hike("hike-1"), jpeg)
        a.pro = false
        try {
            a.backup.run()
            fail()
        } catch (e: LocatorException) {
            assertEquals(LocatorException.Reason.REFUSED, e.reason)
        }
        assertEquals(LocatorException.Reason.REFUSED, a.backup.state.value.lastError)
        assertTrue(account.rows.isEmpty())
        // And the server says no too, if the phone thinks it has Pro but the account doesn't.
        a.pro = true
        account.pro = false
        try {
            a.backup.run()
            fail()
        } catch (e: LocatorException) {
            assertEquals(LocatorException.Reason.REFUSED, e.reason)
        }
        assertFalse(a.rows().single().backedUp)
    }
}
