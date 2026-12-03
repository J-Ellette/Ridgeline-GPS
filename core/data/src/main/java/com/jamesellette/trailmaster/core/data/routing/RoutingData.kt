/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.routing

import android.content.Context
import com.jamesellette.trailmaster.core.data.BuildConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/** A file in the routing manifest. */
data class RoutingFile(val path: String, val bytes: Long, val sha256: String)

/** routing/manifest.json on our map host (tools/mapbuild/routing.py). */
data class RoutingManifest(
    val version: String,
    val lookups: RoutingFile,
    val profile: RoutingFile,
    val tiles: Map<String, RoutingFile>,
) {
    companion object {
        const val FORMAT_VERSION = 1

        fun parse(text: String): RoutingManifest {
            val o = JSONObject(text)
            if (o.optString("format") != "ridgeline-routing") throw IOException("Not a routing manifest")
            if (o.optInt("format_version") > FORMAT_VERSION) throw IOException("This routing data needs a newer version of the app")
            fun file(j: JSONObject) = RoutingFile(j.getString("path"), j.getLong("bytes"), j.getString("sha256"))
            val tiles = o.getJSONArray("tiles")
            return RoutingManifest(
                version = o.getString("version"),
                lookups = file(o.getJSONObject("lookups")),
                profile = file(o.getJSONObject("profile")),
                tiles = (0 until tiles.length()).associate { i -> tiles.getJSONObject(i).let { it.getString("name") to file(it) } },
            )
        }
    }
}

/**
 * BRouter's routing data on the phone (Session 15): 5x5 degree tiles (`.rd5`) from our map host, with
 * the lookups.dat and hiking profile they were built for. Tiles come with offline map downloads, or one
 * at a time when a route needs them and there's a signal.
 */
@Singleton
class RoutingData @Inject constructor(@ApplicationContext context: Context) {
    private val root = File(context.filesDir, "routing")
    val segmentDir = File(root, "segments")
    private val profileDir = File(root, "profiles")
    val profileFile = File(profileDir, PROFILE)
    private val lookupsFile = File(profileDir, "lookups.dat")
    private val cachedManifest = File(root, "manifest.json")
    private val lock = Mutex()
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private val _installed = MutableStateFlow(scan())

    /** Tiles on the phone, with their sizes in bytes. */
    val installed: StateFlow<Map<String, Long>> = _installed.asStateFlow()

    /** Routing works offline wherever every tile a leg needs is here, with the profile files. */
    fun missing(tiles: Set<String>): Set<String> =
        if (!lookupsFile.exists() || !profileFile.exists()) tiles else tiles.filterNot { File(segmentDir, "$it.rd5").exists() }.toSet()

    /** The manifest from our host, or the copy saved last time when there's no signal; null if neither. */
    suspend fun manifest(): RoutingManifest? = withContext(Dispatchers.IO) {
        val live = runCatching {
            if (BuildConfig.MAP_BASE_URL.isBlank()) return@runCatching null
            http.newCall(Request.Builder().url("${BuildConfig.MAP_BASE_URL}/routing/manifest.json").build()).execute().use { r ->
                if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                r.body!!.string()
            }
        }.getOrNull()
        if (live != null) {
            val parsed = runCatching { RoutingManifest.parse(live) }.getOrNull()
            if (parsed != null) {
                root.mkdirs()
                cachedManifest.writeText(live)
                return@withContext parsed
            }
        }
        runCatching { RoutingManifest.parse(cachedManifest.readText()) }.getOrNull()
    }

    /** Bytes to download for [tiles], from the manifest (null if it can't be had). */
    suspend fun downloadSize(tiles: Set<String>): Long? {
        val m = manifest() ?: return null
        return missing(tiles).sumOf { m.tiles[it]?.bytes ?: 0L }
    }

    /**
     * Downloads [tiles] that aren't here (tiles outside our coverage are skipped), each checked against
     * the manifest. If the data was rebuilt with a new lookups.dat, the old tiles can't be read with it,
     * so they're replaced too. [onProgress] gets bytes done and bytes in all.
     */
    suspend fun download(tiles: Set<String>, onProgress: (Long, Long) -> Unit = { _, _ -> }) = withContext(Dispatchers.IO) {
        lock.withLock {
            val m = manifest() ?: throw IOException("Routing data isn't available")
            segmentDir.mkdirs()
            profileDir.mkdirs()
            val newLookups = !lookupsFile.exists() || sha256(lookupsFile) != m.lookups.sha256
            if (newLookups) {
                // Tiles built for other lookups would be misread: they go, and the ones still wanted come back.
                val had = scan().keys
                segmentDir.listFiles()?.forEach { it.delete() }
                fetch(m.lookups, lookupsFile)
                fetch(m.profile, profileFile)
                return@withLock downloadTiles(m, (tiles + had).filter { it in m.tiles }.toSet(), onProgress)
            }
            if (!profileFile.exists() || sha256(profileFile) != m.profile.sha256) fetch(m.profile, profileFile)
            downloadTiles(m, missing(tiles).filter { it in m.tiles }.toSet(), onProgress)
        }
    }

    private fun downloadTiles(m: RoutingManifest, names: Set<String>, onProgress: (Long, Long) -> Unit) {
        val total = names.sumOf { m.tiles.getValue(it).bytes }
        var done = 0L
        for (name in names) {
            val file = m.tiles.getValue(name)
            fetch(file, File(segmentDir, "$name.rd5")) { n -> onProgress(done + n, total) }
            done += file.bytes
            _installed.value = scan()
        }
        onProgress(total, total)
    }

    fun delete(name: String) {
        File(segmentDir, "$name.rd5").delete()
        _installed.value = scan()
    }

    fun deleteAll() {
        segmentDir.listFiles()?.forEach { it.delete() }
        _installed.value = scan()
    }

    private fun fetch(file: RoutingFile, dest: File, onBytes: (Long) -> Unit = {}) {
        val part = File(dest.path + ".part")
        val digest = MessageDigest.getInstance("SHA-256")
        http.newCall(Request.Builder().url("${BuildConfig.MAP_BASE_URL}/${file.path}").build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code} for ${file.path}")
            val body = r.body ?: throw IOException("Empty response for ${file.path}")
            part.outputStream().use { out ->
                val buffer = ByteArray(256 * 1024)
                var n = 0L
                body.byteStream().use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        n += read
                        onBytes(n)
                    }
                }
            }
        }
        val hex = digest.digest().joinToString("") { "%02x".format(it) }
        if (part.length() != file.bytes || hex != file.sha256) {
            part.delete()
            throw IOException("Routing file ${file.path} didn't download correctly")
        }
        Files.move(part.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    private fun scan(): Map<String, Long> =
        segmentDir.listFiles { f -> f.name.endsWith(".rd5") }?.associate { it.name.removeSuffix(".rd5") to it.length() }.orEmpty()

    private fun sha256(f: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val PROFILE = "hiking-mountain.brf"
    }
}
