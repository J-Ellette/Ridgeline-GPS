/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.hazards

import android.content.Context
import com.jamesellette.trailmaster.core.data.BuildConfig
import com.jamesellette.trailmaster.core.data.offline.TileNetwork
import com.jamesellette.trailmaster.core.model.SnowGrid
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/** snow/v1/manifest.json on our map host (tools/mapbuild/snow.py): the newest day's file. */
data class SnowManifest(val date: LocalDate, val path: String, val bytes: Long, val sha256: String) {
    companion object {
        fun parse(text: String): SnowManifest {
            val o = Json.parseToJsonElement(text) as JsonObject
            fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull ?: throw IOException("Manifest has no $k")
            require(s("format") == "ridgeline-snow") { "Not a snow manifest" }
            val bytes = (o["bytes"] as? JsonPrimitive)?.longOrNull ?: throw IOException("Manifest has no bytes")
            val path = s("path")
            require(!path.contains("..") && !path.startsWith("/")) { "Bad path" }
            return SnowManifest(LocalDate.parse(s("date")), path, bytes, s("sha256"))
        }
    }
}

/**
 * The day's snow depth grid on the phone (Session M1): the last file fetched from our map host into [dir],
 * so snow along trails and the Snow depth overlay work offline from the last refresh. A fetched file is kept
 * only once its size, checksum and header check out; a bad one leaves what the phone had.
 */
class SnowFiles(
    private val dir: File,
    private val baseUrl: String,
    private val http: OkHttpClient,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val refreshing = Mutex()
    @Volatile private var memo: Pair<Long, SnowGrid>? = null
    @Volatile private var checkedAt: Long? = null
    private val file get() = File(dir, SAVED)

    /** The grid on the phone, or null if there's none (or it doesn't read). No network. */
    fun grid(): SnowGrid? {
        val f = file
        if (!f.exists()) return null
        memo?.takeIf { it.first == f.lastModified() }?.let { return it.second }
        val grid = runCatching { SnowGrid.read(f.readBytes()) }.getOrNull()
        if (grid == null) {
            f.delete() // damaged: the next refresh fetches it again
            return null
        }
        memo = f.lastModified() to grid
        return grid
    }

    /**
     * Fetches a newer day if the host has one, asking at most once every [CHECK_EVERY]. True if a newer grid
     * came; no signal or a bad file changes nothing.
     */
    suspend fun refresh(): Boolean = refreshing.withLock {
        val last = checkedAt
        if (baseUrl.isBlank() || (last != null && now() - last < CHECK_EVERY.toMillis())) return false
        try {
            withContext(Dispatchers.IO) {
                val have = grid()?.date
                val manifest = SnowManifest.parse(get("snow/v$FORMAT/manifest.json", MAX_MANIFEST_BYTES).toString(Charsets.UTF_8))
                if (have != null && !manifest.date.isAfter(have)) {
                    checkedAt = now()
                    return@withContext false
                }
                val bytes = get(manifest.path, manifest.bytes)
                if (bytes.size.toLong() != manifest.bytes) throw IOException("Snow file is the wrong size")
                val sum = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
                if (!sum.equals(manifest.sha256, ignoreCase = true)) throw IOException("Snow file checksum differs")
                val grid = SnowGrid.read(bytes)
                if (grid.date != manifest.date) throw IOException("Snow file is for another day")
                dir.mkdirs()
                val part = File(dir, "$SAVED.part")
                part.writeBytes(bytes)
                java.nio.file.Files.move(part.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
                memo = file.lastModified() to grid
                checkedAt = now()
                true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
    }

    /** [path]'s bytes, refusing more than [limit]. */
    private fun get(path: String, limit: Long): ByteArray =
        http.newCall(Request.Builder().url("$baseUrl/$path").build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Server answered ${response.code}")
            val body = response.body ?: throw IOException("Empty response")
            body.byteStream().use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > limit) throw IOException("Response larger than expected")
                }
                out.toByteArray()
            }
        }

    companion object {
        const val FORMAT = 1
        const val SAVED = "snow.bin"
        const val MAX_MANIFEST_BYTES = 16L * 1024
        val CHECK_EVERY: Duration = Duration.ofHours(3)
    }
}

/**
 * The snow grid for the rest of the app: trail and route conditions, Good Today and the Snow depth overlay.
 * Fetched in the background when something asks and the phone's day is old.
 */
@Singleton
class SnowRepository @Inject constructor(
    @ApplicationContext context: Context,
    network: TileNetwork,
    private val clock: Clock,
) {
    private val files = SnowFiles(File(context.filesDir, "snow"), BuildConfig.MAP_BASE_URL, network.downloadClient, clock::millis)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlight = AtomicBoolean(false)

    /** The grid if it's no older than [maxAge] (the analysis is valid at 06 UTC on its day). */
    fun grid(maxAge: Duration = USE_FOR): SnowGrid? =
        files.grid()?.takeIf { Duration.between(it.validAt, clock.instant()) <= maxAge }

    suspend fun refresh(): Boolean = files.refresh()

    /** [refresh] without waiting, one at a time; for the map overlay and pages opening. */
    fun refreshInBackground() {
        if (!inFlight.compareAndSet(false, true)) return
        scope.launch {
            try {
                files.refresh()
            } finally {
                inFlight.set(false)
            }
        }
    }

    companion object {
        /** Snow along trails and in Good Today: up to a week old, shown with its date. */
        val USE_FOR: Duration = Duration.ofDays(7)

        /** The overlay draws from the phone's grid up to this old; past it, NOAA's own map online. */
        val OVERLAY_FOR: Duration = Duration.ofDays(3)
    }
}
