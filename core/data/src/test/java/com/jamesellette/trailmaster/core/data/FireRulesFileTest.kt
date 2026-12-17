/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data

import com.jamesellette.trailmaster.core.data.hazards.FireRulesFile
import com.jamesellette.trailmaster.core.data.hazards.FireRulesFiles
import com.jamesellette.trailmaster.core.model.FireStage
import com.jamesellette.trailmaster.core.model.GeoPoint
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The fire restrictions file (Session X6), read from the fixture tools/mapbuild/firerules.py writes
 * (test_firerules.py keeps it in step), and fetched from a host that's a map of paths to files.
 */
class FireRulesFileTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val sample: ByteArray = javaClass.classLoader!!.getResourceAsStream("firerules-sample.json.gz")!!.use { it.readBytes() }
    private val today = LocalDate.of(2026, 12, 17)

    @Test
    fun readsWhatTheBuildWrites() {
        val rules = FireRulesFile.read(sample)
        assertEquals(Instant.parse("2026-12-17T15:00:00Z"), rules.version)
        assertEquals(listOf("usfs-r3", "nps", "mt"), rules.sources.map { it.id })
        val mt = rules.sources.last()
        assertFalse(mt.ok)
        assertEquals(Instant.parse("2026-12-17T11:00:00Z"), mt.lastGoodCheck)
        assertEquals(LocalDate.of(2026, 8, 31), rules.sources.first().updated)

        val forest = rules.at(GeoPoint(36.1, -103.4), today)
        assertEquals(listOf(FireStage.STAGE_1), forest.restrictions.map { it.stage })
        val order = forest.restrictions.single().area
        assertEquals("Cibola National Forest", order.unit)
        assertEquals("https://www.fs.usda.gov/r03/cibola/alerts", order.link)
        assertEquals(LocalDate.of(2026, 12, 31), order.until)
        // The ended Stage 2 order over the same land is left out.
        assertTrue(forest.campfireBan)
        // A hole in the area: no order there, and nothing else covers it.
        assertFalse(rules.at(GeoPoint(36.25, -103.25), today).covered)
    }

    @Test
    fun noneFailedAndNoSourceAreTold() {
        val rules = FireRulesFile.read(sample)
        val park = rules.at(GeoPoint(44.5, -109.5), today)
        assertTrue(park.restrictions.isEmpty())
        assertEquals(listOf("nps"), park.noneFrom.map { it.id })
        // A source that failed keeps its last areas, and says so.
        val closed = rules.at(GeoPoint(46.5, -111.5), today)
        assertTrue(closed.closure)
        assertEquals(listOf("mt"), closed.failed.map { it.id })
        assertEquals("North of the river", closed.restrictions.single().area.where)
        val nowhere = rules.at(GeoPoint(40.0, -80.0), today)
        assertFalse(nowhere.covered)
    }

    @Test
    fun alongALine() {
        val rules = FireRulesFile.read(sample)
        val line = listOf(GeoPoint(35.9, -103.6), GeoPoint(36.1, -103.4), GeoPoint(46.5, -111.5))
        val along = rules.along(line, today)
        assertEquals(listOf(FireStage.CLOSURE, FireStage.STAGE_1), along.restrictions.map { it.stage })
        assertEquals(FireStage.CLOSURE, along.worst)
    }

    @Test(expected = IllegalArgumentException::class)
    fun refusesAnotherFormat() {
        FireRulesFile.read(gzip(ungzip(sample).replace("ridgeline-firerules", "ridgeline-other")))
    }

    // --- Fetching: replaced when the manifest names another version, kept with the host's last check otherwise.

    private var host: MutableMap<String, ByteArray>? = mutableMapOf()
    private val asked = mutableListOf<String>()
    private var time = 0L
    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val path = chain.request().url.encodedPath.removePrefix("/")
        asked += path
        val file = (host ?: throw IOException("No signal"))[path]
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
            .code(if (file == null) 404 else 200).message("").body((file ?: ByteArray(0)).toResponseBody()).build()
    }.build()

    private fun publish(bytes: ByteArray, version: String, checked: String) {
        val sum = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val path = "firerules/v1/us-${version.take(16).replace("-", "").replace(":", "").replace("T", "-")}.json.gz"
        host!![path] = bytes
        host!![MANIFEST] = (
            """{"format":"ridgeline-firerules","format_version":1,"date":"${version.take(10)}","version":"$version",""" +
                """"checked":"$checked","path":"$path","bytes":${bytes.size},"sha256":"$sum"}"""
            ).toByteArray()
    }

    private fun files() = FireRulesFiles(folder.root, "https://maps.example", http) { time }

    @Test
    fun fetchesOnceAndKeepsTheHostsCheck() = runBlocking {
        publish(sample, "2026-12-17T15:00:00Z", "2026-12-17T15:00:00Z")
        val files = files()
        assertNull(files.grid())
        assertTrue(files.refresh())
        assertEquals(Instant.parse("2026-12-17T15:00:00Z"), files.hostChecked())

        // The job ran again and found nothing new: only the manifest's check moved.
        publish(sample, "2026-12-17T15:00:00Z", "2026-12-17T19:00:00Z")
        time += FireRulesFiles.CHECK_EVERY.toMillis()
        asked.clear()
        assertFalse(files.refresh())
        assertEquals(listOf(MANIFEST), asked)
        assertEquals(Instant.parse("2026-12-17T19:00:00Z"), files.hostChecked())

        // A new version the same day is fetched.
        val newer = gzip(ungzip(sample).replace("2026-12-17T15:00:00Z", "2026-12-17T19:00:00Z"))
        publish(newer, "2026-12-17T19:00:00Z", "2026-12-17T19:00:00Z")
        time += FireRulesFiles.CHECK_EVERY.toMillis()
        assertTrue(files.refresh())
        assertEquals(Instant.parse("2026-12-17T19:00:00Z"), files.grid()!!.version)

        // No signal: the file stays for offline use.
        host = null
        time += FireRulesFiles.CHECK_EVERY.toMillis()
        assertFalse(files.refresh())
        assertEquals(Instant.parse("2026-12-17T19:00:00Z"), files.grid()!!.version)
    }

    @Test
    fun aFileThatIsntTheManifestsVersionIsRefused() = runBlocking {
        publish(sample, "2026-12-17T19:00:00Z", "2026-12-17T19:00:00Z")
        val files = files()
        assertFalse(files.refresh())
        assertNull(files.grid())
    }

    private fun ungzip(b: ByteArray) = GZIPInputStream(b.inputStream()).use { it.readBytes() }.toString(Charsets.UTF_8)

    private fun gzip(s: String): ByteArray = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(s.toByteArray()) } }.toByteArray()

    private companion object {
        const val MANIFEST = "firerules/v1/manifest.json"
    }
}
