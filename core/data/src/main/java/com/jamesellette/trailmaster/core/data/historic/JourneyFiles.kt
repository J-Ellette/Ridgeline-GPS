/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.historic

import com.jamesellette.trailmaster.core.model.HistoricJourney
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** The journeys of one build of the file; a higher [revision] is newer. */
data class JourneyCollection(val revision: Int, val journeys: List<HistoricJourney>)

/** journeys/v1/manifest.json on our map host (tools/mapbuild/publish.py): the latest journeys file. */
data class JourneyManifest(val revision: Int, val path: String, val bytes: Long, val sha256: String)

/**
 * The journeys file (Session W6): the newer of the copy [shipped] in the app, for the first launch and no
 * signal, and the one last fetched from our map host into [dir]. A fetched file is used only once its size,
 * checksum and every journey in it have been read, so a bad one leaves what the phone had.
 *
 * The host's folder is named after the file's format ([HistoricFileReader.VERSION]), so a later format
 * gets its own and this app goes on reading the one it knows.
 */
class JourneyFiles(
    private val dir: File,
    private val shipped: () -> InputStream,
    private val baseUrl: String,
    private val http: OkHttpClient,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val lock = Mutex()
    private val refreshing = Mutex()
    private val current = MutableStateFlow<JourneyCollection?>(null)
    private var checkedAt: Long? = null

    /** The journeys on the phone, and again when [refresh] brings newer ones. Needs [load] or [refresh] first. */
    val journeys: Flow<List<HistoricJourney>> = current.filterNotNull().map { it.journeys }

    /** The journeys on the phone, without the network. */
    suspend fun load(): JourneyCollection = current.value ?: lock.withLock {
        current.value ?: withContext(Dispatchers.IO) { newest() }.also { current.value = it }
    }

    /**
     * Looks for a newer file on the host, at most once every [CHECK_EVERY_MS] after it has answered.
     * True if newer journeys came; no signal or a bad file changes nothing.
     */
    suspend fun refresh(): Boolean = refreshing.withLock {
        val have = load()
        val last = checkedAt
        if (baseUrl.isBlank() || (last != null && now() - last < CHECK_EVERY_MS)) return false
        try {
            withContext(Dispatchers.IO) {
                val manifest = HistoricFileReader.manifest(get("$ROOT/manifest.json", MAX_MANIFEST_BYTES).toString(Charsets.UTF_8))
                if (manifest.revision <= have.revision) {
                    checkedAt = now()
                    return@withContext false
                }
                val file = get(manifest.path, manifest.bytes)
                val read = HistoricFileReader.fetched(file, manifest)
                val part = File(dir, "$SAVED.part")
                dir.mkdirs()
                part.writeBytes(file)
                if (!part.renameTo(File(dir, SAVED))) throw IOException("Couldn't save the journeys")
                current.value = read
                checkedAt = now()
                true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
    }

    /** The saved file if it reads and is newer than the app's own (an app update may bring a newer one). */
    private fun newest(): JourneyCollection {
        // A file saved by an app from before this format (Pro journeys came with format 2) is never used.
        File(dir, OLD_SAVED).delete()
        val own = shipped().use { HistoricFileReader.collection(it.readBytes().toString(Charsets.UTF_8)) }
        val saved = File(dir, SAVED)
        if (!saved.exists()) return own
        val fetched = runCatching { HistoricFileReader.collection(HistoricFileReader.unzip(saved.readBytes())) }.getOrNull()
        if (fetched != null && fetched.revision > own.revision) return fetched
        saved.delete()
        return own
    }

    /** [path]'s bytes, refusing more than [limit]. */
    private fun get(path: String, limit: Long): ByteArray =
        http.newCall(Request.Builder().url("$baseUrl/$path").build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Server answered ${response.code}")
            val body = response.body ?: throw IOException("Empty response")
            body.byteStream().use { HistoricFileReader.readAtMost(it, limit) }
        }

    private companion object {
        const val ROOT = "journeys/v${HistoricFileReader.VERSION}"
        const val SAVED = "journeys-v${HistoricFileReader.VERSION}.json.gz"
        const val OLD_SAVED = "journeys.json.gz"
        const val MAX_MANIFEST_BYTES = 64L * 1024
        const val CHECK_EVERY_MS = 60L * 60 * 1000
    }
}
