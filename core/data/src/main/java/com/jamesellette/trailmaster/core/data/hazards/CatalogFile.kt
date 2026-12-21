/* Copyright (c) 2026 Ridgeline GPS. All rights reserved. */
package com.jamesellette.trailmaster.core.data.hazards

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.jamesellette.trailmaster.core.data.BuildConfig
import com.jamesellette.trailmaster.core.data.offline.TileNetwork
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import okhttp3.Request

/**
 * A read-only national catalog kept on the phone (R1, SP2): installed from the bundled [asset] on first
 * use, then refreshed from the map host's [remote] gzip with an ETag at most every six hours. A download
 * is checked by [valid] before it replaces the previous good copy. Nothing about the hiker is sent.
 */
internal class CatalogFile(
    private val context: Context,
    private val network: TileNetwork,
    name: String,
    private val asset: String,
    private val remote: String,
    private val valid: (SQLiteDatabase) -> Boolean,
) {
    private val file = File(context.noBackupFilesDir, "$name.db")
    private val tmpName = "$name.tmp"
    private val prefsName = name.substringBefore('-')
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var database: SQLiteDatabase? = null
    private var nextCheck = 0L
    private val _revision = MutableStateFlow(0)

    /** Bumps when a newer copy is installed, so readers query again. */
    val revision: StateFlow<Int> = _revision

    private fun open(path: File) = SQLiteDatabase.openDatabase(path.path, null, SQLiteDatabase.OPEN_READONLY)

    // Readers finish before the swap. A failed update never replaces the previous good snapshot.
    private fun install(stream: InputStream) {
        val tmp = File(file.parentFile, tmpName)
        try {
            GZIPInputStream(stream).use { input ->
                tmp.outputStream().buffered().use { out ->
                    val buffer = ByteArray(65536)
                    var total = 0L
                    while (true) {
                        val size = input.read(buffer)
                        if (size < 0) break
                        total += size
                        require(total <= 96L * 1024 * 1024)
                        out.write(buffer, 0, size)
                    }
                }
            }
            open(tmp).use { db ->
                require(db.version == 1)
                db.rawQuery("PRAGMA quick_check", null).use { require(it.moveToFirst() && it.getString(0) == "ok") }
                require(valid(db))
            }
            synchronized(this) {
                database?.close()
                database = null
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            tmp.delete()
        }
    }

    /** Runs [block] on the catalog; empty when storage is low or the file can't be read. */
    fun <T> read(empty: T, block: (SQLiteDatabase) -> T): T =
        try {
            readCatalog(block)
        } catch (_: java.io.IOException) {
            empty
        } catch (_: android.database.sqlite.SQLiteException) {
            empty
        } catch (_: IllegalArgumentException) {
            empty
        }

    @Synchronized
    private fun <T> readCatalog(block: (SQLiteDatabase) -> T): T {
        if (!file.exists()) context.assets.open(asset).use { install(it) }
        val now = System.currentTimeMillis()
        if (now >= nextCheck && BuildConfig.MAP_BASE_URL.isNotBlank()) {
            nextCheck = now + 6 * 3600_000L
            scope.launch {
                runCatching {
                    val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
                    val request = Request.Builder().url(BuildConfig.MAP_BASE_URL.trimEnd('/') + "/" + remote)
                    prefs.getString("etag", null)?.let { request.header("If-None-Match", it) }
                    network.downloadClient.newCall(request.build()).execute().use { response ->
                        if (response.code == 200) {
                            install(requireNotNull(response.body).byteStream())
                            prefs.edit().putString("etag", response.header("ETag")).apply()
                            _revision.value++
                        }
                    }
                }
            }
        }
        val db = database ?: open(file).also { database = it }
        return block(db)
    }
}
