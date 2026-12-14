/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data

import com.jamesellette.trailmaster.core.data.historic.JourneyFiles
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Journeys from our map host (Session W6), against a host that's a map of paths to files; null is no signal. */
class JourneyFilesTest {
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

    private fun file(revision: Int, vararg ids: String, version: Int = 2): String = ids.joinToString(",", """{"version":$version,"revision":$revision,"journeys":[""", "]}") {
        """{"id":"$it","title":"$it","published":1900,"year":1899,"categories":["JOHN_MUIR"],"lengthMeters":1.0,
            "walkToday":{"name":"W","points":[]}}"""
    }

    private fun gzip(text: String) = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(text.toByteArray()) } }.toByteArray()

    private fun publish(revision: Int, text: String, sha256: String? = null, bytes: Int? = null) {
        val packed = gzip(text)
        val sum = sha256 ?: MessageDigest.getInstance("SHA-256").digest(packed).joinToString("") { "%02x".format(it) }
        val path = "journeys/v2/journeys-$revision.json.gz"
        host!![path] = packed
        host!![MANIFEST] = """{"format":"ridgeline-journeys","format_version":2,"revision":$revision,"path":"$path",
            "bytes":${bytes ?: packed.size},"sha256":"$sum","count":1}""".toByteArray()
    }

    /** The app started again, with [shipped] inside it. */
    private fun app(shipped: String = file(1, "muir")) = JourneyFiles(File(folder.root, "historic"), { shipped.byteInputStream() }, "https://maps.example", http) { time }

    private fun JourneyFiles.ids() = runBlocking { load().journeys.map { it.id } }
    private fun JourneyFiles.update() = runBlocking { refresh() }

    @Test
    fun theAppsOwnCopyWithNoSignal() {
        host = null
        val files = app()
        assertEquals(listOf("muir"), files.ids())
        assertFalse(files.update())
        assertEquals(listOf("muir"), files.ids())
    }

    @Test
    fun newerJourneysArriveAndStay() {
        publish(2, file(2, "muir", "bird"))
        val files = app()
        assertEquals(listOf("muir"), files.ids())
        assertTrue(files.update())
        assertEquals(listOf("muir", "bird"), runBlocking { files.journeys.first() }.map { it.id })
        host = null
        assertEquals("after a restart, with no signal", listOf("muir", "bird"), app().ids())
    }

    @Test
    fun nothingIsDownloadedUnlessItsNewer() {
        publish(1, file(1, "muir"))
        assertFalse(app().update())
        assertEquals(listOf(MANIFEST), asked)
    }

    @Test
    fun asksAgainOnlyAfterAnHourButAtOnceAfterAFailure() {
        host = null
        val files = app()
        files.update()
        host = mutableMapOf()
        publish(1, file(1, "muir"))
        files.update()
        files.update()
        assertEquals("the failed try and the one that answered", 2, asked.size)
        publish(2, file(2, "bird"))
        time += 60 * 60 * 1000
        assertTrue(files.update())
    }

    @Test
    fun aBadFileChangesNothing() {
        val bad: List<() -> Unit> = listOf(
            { publish(2, file(2, "bird"), sha256 = "0".repeat(64)) },
            { publish(2, file(2, "bird"), bytes = 10) },
            { publish(2, file(2)) }, // no journeys
            { publish(2, file(3, "bird")) }, // not the one the manifest lists
            { publish(2, file(2, "bird", version = 3)) }, // a format this app doesn't know
            { publish(2, file(2, "bird").replace("\"year\":1899,", "")) }, // a journey that doesn't read
            { publish(2, file(2, "bird")); host!!.remove("journeys/v2/journeys-2.json.gz") },
            { host!![MANIFEST] = "<html>Sign in to the hotel's Wi-Fi</html>".toByteArray() },
        )
        for ((i, publishBad) in bad.withIndex()) {
            host = mutableMapOf()
            publishBad()
            val files = app()
            assertFalse("case $i", files.update())
            assertEquals("case $i", listOf("muir"), files.ids())
            assertEquals("case $i", listOf("muir"), app().ids())
        }
    }

    @Test
    fun anAppUpdateWithNewerJourneysReplacesTheSavedOnes() {
        publish(2, file(2, "bird"))
        app().update()
        host = null
        assertEquals(listOf("king"), app(shipped = file(3, "king")).ids())
        assertFalse(File(folder.root, "historic/journeys-v2.json.gz").exists())
    }

    @Test
    fun aDamagedSavedFileFallsBackToTheApps() {
        publish(2, file(2, "bird"))
        app().update()
        File(folder.root, "historic/journeys-v2.json.gz").writeText("half a fi")
        val files = app()
        assertEquals(listOf("muir"), files.ids())
        assertTrue("and is fetched again", files.update())
    }

    /** An app from before the Pro collection saved free journeys under the old name; they're not used now. */
    @Test
    fun aFileSavedByAnOlderAppIsLeftBehind() {
        File(folder.root, "historic").mkdirs()
        File(folder.root, "historic/journeys.json.gz").writeBytes(gzip(file(5, "bird", version = 1)))
        host = null
        assertEquals(listOf("muir"), app().ids())
        assertFalse(File(folder.root, "historic/journeys.json.gz").exists())
    }

    private companion object {
        const val MANIFEST = "journeys/v2/manifest.json"
    }
}
