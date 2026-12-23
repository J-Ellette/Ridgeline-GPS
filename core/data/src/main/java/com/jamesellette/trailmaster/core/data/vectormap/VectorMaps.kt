/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.vectormap

import android.content.Context
import android.content.pm.ApplicationInfo
import com.jamesellette.trailmaster.core.data.BuildConfig
import com.jamesellette.trailmaster.core.model.MapLayers
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject

/**
 * Where one of our map products lives ("outdoors", "historic"). The app reads `<product>/manifest.json`
 * from our map host (Cloudflare R2) to find the current archive, e.g.
 * `{"version": "2026-11", "archive": "outdoors/us-2026-11.pmtiles"}`, so a rebuild needs no app update.
 */
internal class VectorMapArchives(
    private val context: Context,
    private val http: OkHttpClient,
    private val product: String = OUTDOORS,
    private val baseUrl: String = BuildConfig.MAP_BASE_URL,
) {
    private val lock = Any()
    private var reader: PmtilesReader? = null
    private var archive: String? = null
    private var version: String? = null
    private var checkedAt = 0L
    private var failedAt = 0L

    /**
     * The reader for the current archive, or null if there's no map host or it can't be reached now.
     * The manifest is checked again every few hours, so a monthly rebuild is picked up without a restart.
     */
    fun reader(): PmtilesReader? = synchronized(lock) {
        val now = System.currentTimeMillis()
        val current = reader
        if (current != null && now - checkedAt < RECHECK_AFTER_MS) return current
        // Don't hammer the manifest while offline: try again after a pause, keeping any open archive.
        if (now - failedAt < RETRY_AFTER_MS) return current
        val opened = runCatching { open() }.getOrNull()
        if (opened == null) {
            failedAt = now
            return current
        }
        checkedAt = now
        opened
    }

    /** The current map version from the manifest (e.g. "2026-11"), or null if unknown. */
    fun version(): String? {
        reader()
        return synchronized(lock) { version }
    }

    private fun open(): PmtilesReader? {
        // Debug builds can use a local archive pushed to the app's files (see tools/mapbuild/README.md).
        val local = File(context.filesDir, "dev-$product.pmtiles")
        if (local.exists() && context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            if (archive != local.path) {
                reader = PmtilesReader(FileRangeSource(local)).also { it.header() }
                archive = local.path
                version = "dev"
            }
            return reader
        }
        if (baseUrl.isBlank()) return null
        val manifest = http.newCall(Request.Builder().url("$baseUrl/$product/manifest.json").build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Map manifest: HTTP ${response.code}")
            JSONObject(response.body?.string().orEmpty())
        }
        val path = manifest.getString("archive")
        if (path != archive || reader == null) {
            val opened = PmtilesReader(HttpRangeSource(http, "$baseUrl/$path")).also { it.header() }
            // Keep a copy of the metadata (e.g. the historic sheet list) for when there's no signal.
            runCatching { savedMetadataFile().writeText(opened.metadata()) }
            reader = opened
            archive = path
            version = manifest.optString("version").ifBlank { null }
        }
        return reader
    }

    /**
     * The metadata saved when the archive was last opened (on any screen, or by an offline download),
     * or null if it never has been. For use with no signal; prefer [reader]'s when there is one.
     */
    fun savedMetadata(): String? = runCatching { savedMetadataFile().takeIf { it.exists() }?.readText() }.getOrNull()

    private fun savedMetadataFile() = File(context.filesDir, "map-$product-metadata.json")

    companion object {
        const val OUTDOORS = "outdoors"
        const val HISTORIC = "historic"
        const val BURNS = "burns"
        const val EASEMENTS = "easements"
        const val FS_ROADS = "fsroads"
        const val COVERAGE = "coverage"
        private const val RETRY_AFTER_MS = 30_000L
        private const val RECHECK_AFTER_MS = 6 * 60 * 60 * 1000L
    }
}

/**
 * Answers `https://<host>/{z}/{x}/{y}.<ext>` from one of our archives (e.g. outdoors.ridgeline.invalid
 * for the Outdoors map), so every renderer and the offline downloader see ordinary tile URLs.
 */
internal class VectorTileInterceptor(
    private val archives: VectorMapArchives,
    private val host: String = MapLayers.OUTDOORS_HOST,
    private val mediaType: MediaType = MVT,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.url.host != host) return chain.proceed(request)
        val segments = request.url.pathSegments
        val z = segments.getOrNull(0)?.toIntOrNull()
        val x = segments.getOrNull(1)?.toIntOrNull()
        val y = segments.getOrNull(2)?.substringBefore('.')?.toIntOrNull()
        if (z == null || x == null || y == null) return respond(request, 400, ByteArray(0))
        val reader = archives.reader() ?: return respond(request, 503, ByteArray(0))
        val tile = try {
            reader.tile(z, x, y)
        } catch (e: IOException) {
            return respond(request, 503, ByteArray(0))
        }
        // No tile means empty space (e.g. outside the map): "no content" is the right answer.
        return if (tile == null) respond(request, 204, ByteArray(0)) else respond(request, 200, tile)
    }

    private fun respond(request: Request, code: Int, body: ByteArray) = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message(if (code < 300) "OK" else "Unavailable")
        // Only real tiles are kept: a "nothing here" answer may come from an archive that didn't cover
        // the area (e.g. the Colorado-only map), and caching it left blank squares after the US map arrived.
        .header("Cache-Control", if (code == 200) "public, max-age=604800" else "no-store")
        .body(body.toResponseBody(mediaType))
        .build()

    companion object {
        val MVT = "application/vnd.mapbox-vector-tile".toMediaType()
        val WEBP = "image/webp".toMediaType()
    }
}

/** Reads byte ranges over HTTP (Cloudflare R2 supports range requests on public objects). */
internal class HttpRangeSource(private val http: OkHttpClient, private val url: String) : RangeSource {
    override fun read(offset: Long, length: Int): ByteArray {
        val request = Request.Builder().url(url).header("Range", "bytes=$offset-${offset + length - 1}").build()
        return http.newCall(request).execute().use { response ->
            when (response.code) {
                206 -> response.body?.bytes() ?: throw IOException("Empty range response")
                // A server that ignores Range sends everything: take our slice.
                200 -> response.body?.bytes()?.let { it.copyOfRange(offset.toInt(), minOf(it.size, (offset + length).toInt())) }
                    ?: throw IOException("Empty response")
                else -> throw IOException("Range request failed: HTTP ${response.code}")
            }
        }
    }
}

internal class FileRangeSource(private val file: File) : RangeSource {
    override fun read(offset: Long, length: Int): ByteArray = RandomAccessFile(file, "r").use { raf ->
        val size = minOf(length.toLong(), (raf.length() - offset).coerceAtLeast(0)).toInt()
        ByteArray(size).also {
            raf.seek(offset)
            raf.readFully(it)
        }
    }
}
