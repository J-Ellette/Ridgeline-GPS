/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data

import com.jamesellette.trailmaster.core.data.hazards.NightSkyFiles
import com.jamesellette.trailmaster.core.data.hazards.SnowFiles
import com.jamesellette.trailmaster.core.model.SkyBand
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.time.LocalDate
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

/** The day's snow grid from our map host (Session M1), against a host that's a map of paths to files; null is no signal. */
class SnowFilesTest {
    @get:Rule
    val folder = TemporaryFolder()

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

    /** A one-cell grid of [inches] for [day], as snow.py writes it (a block of one cell, stored as is). */
    private fun grid(day: LocalDate, inches: Int, magic: String = "RSNOW1\n\u0000"): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).apply {
            write(magic.toByteArray(Charsets.ISO_8859_1))
            writeInt(day.year * 10_000 + day.monthValue * 100 + day.dayOfMonth)
            writeInt(1)
            writeInt(1)
            writeDouble(-106.0)
            writeDouble(40.0)
            writeDouble(0.01)
            writeInt(1)
            if (inches == 0) {
                writeInt(0)
                writeInt(0)
            } else {
                val d = java.util.zip.Deflater().apply { setInput(byteArrayOf(inches.toByte())); finish() }
                val buf = ByteArray(64)
                val n = d.deflate(buf)
                writeInt(56)
                writeInt(n)
                write(buf, 0, n)
            }
        }
        return out.toByteArray()
    }

    private fun publish(day: LocalDate, inches: Int, sha256: String? = null) {
        val bytes = grid(day, inches)
        val sum = sha256 ?: MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val path = "snow/v1/us-$day.bin"
        host!![path] = bytes
        host!![MANIFEST] = """{"format":"ridgeline-snow","format_version":1,"date":"$day","path":"$path","bytes":${bytes.size},"sha256":"$sum"}""".toByteArray()
    }

    private fun files() = SnowFiles(folder.root, "https://maps.example", http) { time }

    private val day = LocalDate.of(2026, 12, 13)

    @Test
    fun fetchesTheDayAndKeepsItOffline() = runBlocking {
        publish(day, 14)
        assertNull(files().grid())
        assertTrue(files().refresh())
        host = null
        val grid = files().grid()!!
        assertEquals(day, grid.date)
        assertEquals(14, grid.depthInches(39.995, -105.995))
    }

    @Test
    fun takesOnlyANewerDayAndAsksEveryFewHours() = runBlocking {
        publish(day, 14)
        val f = files()
        assertTrue(f.refresh())
        publish(day.plusDays(1), 3)
        time += 60_000
        assertFalse(f.refresh()) // asked a minute ago
        asked.clear()
        time += SnowFiles.CHECK_EVERY.toMillis()
        assertTrue(f.refresh())
        assertEquals(listOf(MANIFEST, "snow/v1/us-${day.plusDays(1)}.bin"), asked)
        assertEquals(3, f.grid()!!.depthInches(39.995, -105.995))
        // The same day again: only the manifest is read.
        asked.clear()
        time += SnowFiles.CHECK_EVERY.toMillis()
        assertFalse(f.refresh())
        assertEquals(listOf(MANIFEST), asked)
    }

    @Test
    fun aBadFileLeavesWhatThePhoneHad() = runBlocking {
        publish(day, 14)
        assertTrue(files().refresh())
        publish(day.plusDays(1), 3, sha256 = "00")
        assertFalse(files().refresh())
        assertEquals(day, files().grid()!!.date)
    }

    @Test
    fun noSignalChangesNothing() = runBlocking {
        host = null
        assertFalse(files().refresh())
        assertNull(files().grid())
    }

    @Test
    fun theNightSkyYearComesTheSameWay() = runBlocking {
        // Session M3: the night sky bands share the snow file's blocks and the fetch; a yearly file, read as 1 January.
        val bytes = grid(LocalDate.of(2025, 1, 1), SkyBand.DARK.ordinal, magic = "RNSKY1\n\u0000")
        val sum = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        host!!["nightsky/v1/us-2025.bin"] = bytes
        host!!["nightsky/v1/manifest.json"] = ("""{"format":"ridgeline-nightsky","format_version":1,"year":2025,"date":"2025-01-01",""" +
            """"path":"nightsky/v1/us-2025.bin","bytes":${bytes.size},"sha256":"$sum"}""").toByteArray()
        val sky = NightSkyFiles(folder.root, "https://maps.example", http) { time }
        assertTrue(sky.refresh())
        host = null
        val grid = NightSkyFiles(folder.root, "https://maps.example", http) { time }.grid()!!
        assertEquals(2025, grid.year)
        assertEquals(SkyBand.DARK, grid.band(39.995, -105.995))
        // The snow reader doesn't take it, even in the same folder.
        assertNull(files().grid())
    }

    private companion object {
        const val MANIFEST = "snow/v1/manifest.json"
    }
}
