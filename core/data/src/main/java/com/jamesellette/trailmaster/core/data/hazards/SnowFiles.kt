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
import com.jamesellette.trailmaster.core.model.NightSkyGrid
import com.jamesellette.trailmaster.core.model.SnowGrid
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.time.Clock
import java.time.Duration
import java.time.Instant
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

/**
 * A grid's manifest on our map host (snow/v1/manifest.json, nightsky/v1/manifest.json): the current file. Fire
 * restrictions (Session X6) add [version], the file's content stamp, and [checked], when our job last confirmed it.
 */
data class GridManifest(
    val date: LocalDate,
    val path: String,
    val bytes: Long,
    val sha256: String,
    val version: String? = null,
    val checked: Instant? = null,
) {
    companion object {
        fun parse(text: String, format: String): GridManifest {
            val o = Json.parseToJsonElement(text) as JsonObject
            fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull ?: throw IOException("Manifest has no $k")
            require(s("format") == format) { "Not a $format manifest" }
            val bytes = (o["bytes"] as? JsonPrimitive)?.longOrNull ?: throw IOException("Manifest has no bytes")
            val path = s("path")
            require(!path.contains("..") && !path.startsWith("/")) { "Bad path" }
            val version = (o["version"] as? JsonPrimitive)?.contentOrNull
            val checked = (o["checked"] as? JsonPrimitive)?.contentOrNull?.let { runCatching { Instant.parse(it) }.getOrNull() }
            return GridManifest(LocalDate.parse(s("date")), path, bytes, s("sha256"), version, checked)
        }
    }
}

/**
 * What a kind of grid file is: where its manifest lives, what it's saved as, how it's read and dated. A kind with
 * [version] is replaced whenever the manifest names another version (it can change more than once a day).
 */
class GridKind<T>(
    val format: String,
    val manifestPath: String,
    val saved: String,
    val checkEvery: Duration,
    val read: (ByteArray) -> T,
    val version: ((T) -> String)? = null,
    val date: (T) -> LocalDate,
)

/**
 * A grid file on the phone (the day's snow, Session M1; the year's night sky, M3): the last file fetched from our
 * map host into [dir], so it works offline from the last refresh. A fetched file is kept only once its size,
 * checksum and header check out; a bad one leaves what the phone had.
 */
open class GridFiles<T : Any>(
    private val dir: File,
    private val baseUrl: String,
    private val http: OkHttpClient,
    private val kind: GridKind<T>,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val refreshing = Mutex()
    @Volatile private var memo: Pair<Long, T>? = null
    @Volatile private var checkedAt: Long? = null
    private val file get() = File(dir, kind.saved)
    private val checkedFile get() = File(dir, "${kind.saved}.checked")

    /** When our host last confirmed the file on the phone is its current one (from the manifest), if it says. */
    fun hostChecked(): Instant? =
        runCatching { Instant.parse(checkedFile.readText().trim()) }.getOrNull()

    private fun saveHostChecked(at: Instant?) {
        if (at == null) return
        runCatching {
            dir.mkdirs()
            checkedFile.writeText(at.toString())
        }
    }

    /** The grid on the phone, or null if there's none (or it doesn't read). No network. */
    fun grid(): T? {
        val f = file
        if (!f.exists()) return null
        memo?.takeIf { it.first == f.lastModified() }?.let { return it.second }
        val grid = runCatching { kind.read(f.readBytes()) }.getOrNull()
        if (grid == null) {
            f.delete() // damaged: the next refresh fetches it again
            return null
        }
        memo = f.lastModified() to grid
        return grid
    }

    /**
     * Fetches a newer file if the host has one, asking at most once every [GridKind.checkEvery]. True if a newer
     * grid came; no signal or a bad file changes nothing.
     */
    suspend fun refresh(): Boolean = refreshing.withLock {
        val last = checkedAt
        if (baseUrl.isBlank() || (last != null && now() - last < kind.checkEvery.toMillis())) return false
        try {
            withContext(Dispatchers.IO) {
                val have = grid()
                val manifest = GridManifest.parse(get(kind.manifestPath, MAX_MANIFEST_BYTES).toString(Charsets.UTF_8), kind.format)
                val stamp = kind.version
                val current = have != null &&
                    if (stamp != null) stamp(have) == manifest.version else !manifest.date.isAfter(kind.date(have))
                if (current) {
                    saveHostChecked(manifest.checked)
                    checkedAt = now()
                    return@withContext false
                }
                val bytes = get(manifest.path, manifest.bytes)
                if (bytes.size.toLong() != manifest.bytes) throw IOException("Grid file is the wrong size")
                val sum = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
                if (!sum.equals(manifest.sha256, ignoreCase = true)) throw IOException("Grid file checksum differs")
                val grid = kind.read(bytes)
                if (kind.date(grid) != manifest.date) throw IOException("Grid file is for another date")
                if (stamp != null && stamp(grid) != manifest.version) throw IOException("Grid file is another version")
                dir.mkdirs()
                val part = File(dir, "${kind.saved}.part")
                part.writeBytes(bytes)
                java.nio.file.Files.move(part.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
                memo = file.lastModified() to grid
                saveHostChecked(manifest.checked)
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
        const val MAX_MANIFEST_BYTES = 16L * 1024
    }
}

/** The day's snow depth grid on the phone (Session M1): snow/v1/ on our map host, checked every 3 hours. */
class SnowFiles(dir: File, baseUrl: String, http: OkHttpClient, now: () -> Long = System::currentTimeMillis) :
    GridFiles<SnowGrid>(dir, baseUrl, http, KIND, now) {
    companion object {
        const val FORMAT = 1
        const val SAVED = "snow.bin"
        val CHECK_EVERY: Duration = Duration.ofHours(3)
        val KIND = GridKind("ridgeline-snow", "snow/v$FORMAT/manifest.json", SAVED, CHECK_EVERY, SnowGrid::read) { it.date }
    }
}

/** The year's night sky bands on the phone (Session M3): nightsky/v1/ on our map host, checked once a week. */
class NightSkyFiles(dir: File, baseUrl: String, http: OkHttpClient, now: () -> Long = System::currentTimeMillis) :
    GridFiles<NightSkyGrid>(dir, baseUrl, http, KIND, now) {
    companion object {
        const val FORMAT = 1
        val KIND = GridKind(
            "ridgeline-nightsky", "nightsky/v$FORMAT/manifest.json", "nightsky.bin", Duration.ofDays(7), NightSkyGrid::read,
        ) { LocalDate.of(it.year, 1, 1) }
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

/**
 * The night sky bands for the rest of the app: the Night sky overlay and the night sky line on campsite and
 * trail pages. Fetched in the background when something asks and the phone has none or hasn't checked in a week.
 */
@Singleton
class NightSkyRepository @Inject constructor(
    @ApplicationContext context: Context,
    network: TileNetwork,
    private val clock: Clock,
) {
    private val files = NightSkyFiles(File(context.filesDir, "nightsky"), BuildConfig.MAP_BASE_URL, network.downloadClient, clock::millis)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlight = AtomicBoolean(false)

    /** The bands on the phone (any year: dark places change slowly), or null if none yet. No network. */
    fun grid(): NightSkyGrid? = files.grid()

    suspend fun refresh(): Boolean = files.refresh()

    /** [refresh] without waiting, one at a time. */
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
}
