/* Copyright (c) 2026 Ridgeline GPS. All rights reserved. */
package com.jamesellette.trailmaster.core.data.hazards

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.jamesellette.trailmaster.core.data.BuildConfig
import com.jamesellette.trailmaster.core.data.offline.TileNetwork
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.Poi
import com.jamesellette.trailmaster.core.model.PoiCategory
import com.jamesellette.trailmaster.core.model.RecFacility
import com.jamesellette.trailmaster.core.model.distanceMeters
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.util.zip.GZIPInputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import okhttp3.Request

/** R1. One read-only catalog for the whole country. No location or trail name leaves the device. */
@Singleton
class RecreationCatalog @Inject constructor(
    @ApplicationContext private val context: Context,
    private val network: TileNetwork,
) {
    private val file = File(context.noBackupFilesDir, "ridb-v1.db")
    private val revision = MutableStateFlow(0)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var database: SQLiteDatabase? = null
    private var nextCheck = 0L

    private fun open(path: File) = SQLiteDatabase.openDatabase(path.path, null, SQLiteDatabase.OPEN_READONLY)

    // Readers finish before the swap. A failed update never replaces the previous good snapshot.
    private fun install(stream: InputStream) {
        val tmp = File(file.parentFile, "ridb-v1.tmp")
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
                require(query(db, "1 LIMIT 1", emptyArray(), true).isNotEmpty())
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

    // Low storage must not prevent a trail page opening or hide the other place layers.
    private fun read(where: String, args: Array<String>, details: Boolean = false): List<Poi> =
        try {
            readCatalog(where, args, details)
        } catch (_: java.io.IOException) {
            emptyList()
        } catch (_: android.database.sqlite.SQLiteException) {
            emptyList()
        }

    @Synchronized
    private fun readCatalog(where: String, args: Array<String>, details: Boolean): List<Poi> {
        if (!file.exists()) context.assets.open("ridb-v1.bin").use { install(it) }
        val now = System.currentTimeMillis()
        if (now >= nextCheck && BuildConfig.MAP_BASE_URL.isNotBlank()) {
            nextCheck = now + 6 * 3600_000L
            scope.launch {
                runCatching {
                    val prefs = context.getSharedPreferences("ridb", Context.MODE_PRIVATE)
                    val request = Request.Builder().url(BuildConfig.MAP_BASE_URL.trimEnd('/') + "/ridb/places-v1.db.gz")
                    prefs.getString("etag", null)?.let { request.header("If-None-Match", it) }
                    network.downloadClient.newCall(request.build()).execute().use { response ->
                        if (response.code == 200) {
                            install(requireNotNull(response.body).byteStream())
                            prefs.edit().putString("etag", response.header("ETag")).apply()
                            revision.value++
                        }
                    }
                }
            }
        }
        val db = database ?: open(file).also { database = it }
        return query(db, where, args, details)
    }

    fun inArea(box: BoundingBox, sites: Boolean) = revision.map {
        val filter = if (sites) "" else " AND p.id NOT LIKE 's%'"
        read("p.lat BETWEEN ? AND ? AND p.lon BETWEEN ? AND ?$filter LIMIT 3000",
            arrayOf(box.south, box.north, box.west, box.east).map { it.toString() }.toTypedArray())
    }.flowOn(Dispatchers.IO)

    fun place(id: String) = revision.map {
        read("p.id = ?", arrayOf(id.removePrefix("ridb:")), true).firstOrNull()
    }.flowOn(Dispatchers.IO)

    fun nearby(start: GeoPoint) = revision.map {
        // A proximity suggestion, never a statement that the permit applies to this trail.
        val places = read("p.lat BETWEEN ? AND ? AND p.id NOT LIKE 's%'",
            arrayOf((start.latitude - 0.1).toString(), (start.latitude + 0.1).toString()), true)
        suggestions(start, places)
    }.flowOn(Dispatchers.IO)

    internal companion object {
        fun suggestions(start: GeoPoint, places: List<Poi>) = places
            .mapNotNull { poi ->
                val permit = poi.category == PoiCategory.RIDB_ENTRANCE
                val km = distanceMeters(start, poi.point) / 1000
                if (km > (if (permit) 1.0 else 10.0)) return@mapNotNull null
                val label = listOfNotNull(poi.name, poi.details["zone"]?.takeIf { it.isNotBlank() }).joinToString(" · ")
                RecFacility(poi.id, label, permit, km, poi.details["reservable"] == "1",
                    poi.details.getValue("url"), null)
            }.sortedBy { it.distanceKm }

        fun query(db: SQLiteDatabase, where: String, args: Array<String>, details: Boolean): List<Poi> {
            val extra = if (details) ",p.kind,p.note,p.zone,p.people,p.vehicles,f.agency,f.fee,f.stay,f.summary,f.reservable" else ""
            val sql = "SELECT p.id,p.lat,p.lon,p.name,f.id,f.name$extra FROM places p JOIN facilities f ON f.id=p.facility WHERE $where"
            return db.rawQuery(sql, args).use { c ->
                buildList {
                    while (c.moveToNext()) {
                        val key = c.getString(0)
                        val site = key.startsWith("s")
                        val permit = key.startsWith("p")
                        val category = when {
                            permit -> PoiCategory.RIDB_ENTRANCE
                            site -> PoiCategory.RIDB_SITE
                            else -> PoiCategory.RIDB_CAMPGROUND
                        }
                        val name = listOf(c.getString(5), c.getString(3)).filter { it.isNotBlank() }.joinToString(" · ")
                        val info: Map<String, String> = if (!details) emptyMap() else buildMap {
                            val path = when {
                                permit -> "permits/${c.getLong(4)}"
                                site -> "camping/campsites/${key.drop(1).toLong()}"
                                else -> "camping/campgrounds/${c.getLong(4)}"
                            }
                            put("url", "https://www.recreation.gov/$path")
                            put("agency", c.getString(11))
                            put("cost", c.getString(12))
                            put("stay", c.getString(13))
                            put("reservable", c.getString(15))
                            put("zone", c.getString(8))
                            if (site) {
                                put("loop", c.getString(7))
                                put("people", c.getString(9))
                                put("vehicles", c.getString(10))
                            }
                        }
                        val description = when {
                            !details -> ""
                            site -> c.getString(6)
                            permit -> listOf(c.getString(7), c.getString(14)).filter { it.isNotBlank() }.joinToString("\n\n")
                            else -> c.getString(14)
                        }
                        add(Poi("ridb:$key", name, category, GeoPoint(c.getDouble(1), c.getDouble(2)),
                            description, updatedAt = Instant.EPOCH, details = info))
                    }
                }
            }
        }
    }
}
