/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.usermaps

import java.nio.file.StandardCopyOption
import java.nio.file.Files
import com.jamesellette.trailmaster.core.interop.readAtMost
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.graphics.BitmapFactory
import android.net.Uri
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.LayerKind
import com.jamesellette.trailmaster.core.model.LayerLicense
import com.jamesellette.trailmaster.core.model.MapLayer
import com.jamesellette.trailmaster.core.model.MapLayers
import com.jamesellette.trailmaster.core.model.TileBand
import com.jamesellette.trailmaster.core.data.usermaps.geopdf.GeoPdfTiler
import com.jamesellette.trailmaster.core.data.usermaps.geopdf.TilePlan
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject

/** One map the user added, as kept in maps.json. */
data class UserMap(
    val id: String,
    val name: String,
    val format: TileFormat,
    val minZoom: Int,
    val maxZoom: Int,
    val bounds: BoundingBox?,
    val attribution: String?,
    val overlay: Boolean,
    val tileSize: Int,
    val bytes: Long,
) {
    /** The layer for the layer registry: its tiles come from our on-device host. */
    fun layer(): MapLayer = MapLayer(
        id = id,
        kind = if (overlay) LayerKind.OVERLAY else LayerKind.BASE,
        bands = listOf(
            TileBand(
                url = "https://${MapLayers.USER_MAPS_HOST}/$id/{z}/{x}/{y}",
                minZoom = minZoom,
                maxZoom = maxZoom,
                tileSize = tileSize,
            ),
        ),
        attribution = attribution ?: name,
        license = LayerLicense.USER_PROVIDED,
        // Already on the phone: nothing to download.
        offlineAllowed = false,
        userName = name,
    )
}

/**
 * Raster MBTiles maps the user added (Session 14B), and GeoPDFs drawn into MBTiles (Session X2), kept in the app's files and shown as layers in the
 * layer switcher. They work with no signal: tiles are read straight from the file.
 */
@Singleton
class UserMaps @Inject constructor(@ApplicationContext private val context: Context) {
    private val dir = File(context.filesDir, "maps")
    private val index = File(dir, "maps.json")
    private val lock = Any()
    private val open = HashMap<String, SQLiteDatabase>()
    @Volatile private var maps: List<UserMap> = emptyList()

    /** Reads the list of maps and puts them in the layer registry. Call once at start-up, before preferences are read. */
    fun load() {
        maps = runCatching { if (index.exists()) parse(index.readText()) else emptyList() }.getOrDefault(emptyList())
            .filter { file(it.id).exists() }
        publish()
    }

    fun all(): List<UserMap> = maps

    /**
     * Copies the MBTiles file at [uri] into the app, checks it, and adds it as a layer.
     * Throws [UserMapException] if it can't be used (nothing is kept), or IOException if it can't be read.
     */
    suspend fun add(uri: Uri, displayName: String?): UserMap = withContext(Dispatchers.IO) {
        dir.mkdirs()
        val id = "user-" + UUID.randomUUID().toString().take(8)
        val incoming = File(dir, "$id.part")
        try {
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException("Can't open the file")
            input.use { src -> incoming.outputStream().use { src.copyTo(it, 256 * 1024) } }
            val header = incoming.inputStream().use { it.readAtMost(16) }
            if (!Mbtiles.isSqlite(header)) throw UserMapException("This isn't an MBTiles map file")
            val map = inspect(id, incoming, displayName?.substringBeforeLast('.')?.ifBlank { null } ?: "My map")
            if (!incoming.renameTo(file(id))) throw IOException("Couldn't keep the map file")
            synchronized(lock) {
                maps = maps + map
                save()
            }
            publish()
            map
        } catch (e: Exception) {
            incoming.delete()
            File(dir, "$id.preview").delete()
            throw e
        }
    }

    /**
     * Adds a GeoPDF's map (Session X2): [tiler] draws it into an MBTiles file, which is then kept and
     * shown like any other. [onProgress] gets 0 to 1. Cancelling leaves nothing behind.
     */
    suspend fun addGeoPdf(tiler: GeoPdfTiler, plan: TilePlan, name: String, attribution: String?, onProgress: (Float) -> Unit): UserMap =
        withContext(Dispatchers.IO) {
            dir.mkdirs()
            val id = "user-" + UUID.randomUUID().toString().take(8)
            val incoming = File(dir, "$id.part")
            try {
                tiler.write(incoming, plan, name, attribution, onProgress)
                // Android leaves an empty rollback journal next to a closed database.
                File(dir, "$id.part-journal").delete()
                val map = inspect(id, incoming, name)
                if (!incoming.renameTo(file(id))) throw IOException("Couldn't keep the map file")
                synchronized(lock) {
                    maps = maps + map
                    save()
                }
                publish()
                map
            } catch (e: Throwable) {
                incoming.delete()
                File(dir, "$id.part-journal").delete()
                File(dir, "$id.preview").delete()
                throw e
            }
        }

    suspend fun remove(id: String) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            open.remove(id)?.close()
            maps = maps.filterNot { it.id == id }
            save()
            file(id).delete()
            File(dir, "$id.preview").delete()
            File(dir, "$id.part-journal").delete()
        }
        publish()
    }

    /** Shows a map as an overlay (drawn over the base map) or as a base map. */
    suspend fun setOverlay(id: String, overlay: Boolean) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            maps = maps.map { if (it.id == id) it.copy(overlay = overlay) else it }
            save()
        }
        publish()
    }

    /** A tile from the map's file, preview size, for the layer switcher; null if there isn't one. */
    fun preview(id: String): File? = File(dir, "$id.preview").takeIf { it.exists() }

    /** The tile at XYZ [z]/[x]/[y], or null if the file has none there. */
    fun tile(id: String, z: Int, x: Int, y: Int): ByteArray? {
        val db = database(id) ?: return null
        return db.rawQuery(
            "SELECT tile_data FROM tiles WHERE zoom_level = ? AND tile_column = ? AND tile_row = ?",
            arrayOf(z.toString(), x.toString(), Mbtiles.tmsRow(z, y).toString()),
        ).use { c -> if (c.moveToFirst()) c.getBlob(0) else null }
    }

    fun format(id: String): TileFormat? = maps.firstOrNull { it.id == id }?.format

    private fun database(id: String): SQLiteDatabase? = synchronized(lock) {
        open[id] ?: run {
            val f = file(id).takeIf { it.exists() } ?: return null
            SQLiteDatabase.openDatabase(f.path, null, SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS)
                .also { open[id] = it }
        }
    }

    private fun inspect(id: String, file: File, fallbackName: String): UserMap {
        val db = try {
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS)
        } catch (e: Exception) {
            throw UserMapException("This map file can't be opened")
        }
        return db.use {
            val metadata = try {
                it.rawQuery("SELECT name, value FROM metadata", null).use { c ->
                    buildMap<String, String> { while (c.moveToNext()) put(c.getString(0).orEmpty().lowercase(), c.getString(1).orEmpty()) }
                }
            } catch (e: Exception) {
                throw UserMapException("This isn't an MBTiles map file (no metadata)")
            }
            val zooms = try {
                it.rawQuery("SELECT MIN(zoom_level), MAX(zoom_level) FROM tiles", null).use { c ->
                    if (c.moveToFirst() && !c.isNull(0)) c.getInt(0)..c.getInt(1) else null
                }
            } catch (e: Exception) {
                throw UserMapException("This isn't an MBTiles map file (no tiles)")
            }
            val sample = zooms?.let { z -> anyTile(it, z.first) }
            val info = Mbtiles.info(metadata, zooms, sample, fallbackName)
            // A preview near the middle of the map, a little zoomed in.
            val pz = Mbtiles.previewZoom(info)
            val preview = info.bounds?.let { b -> tileAt(it, pz, (b.south + b.north) / 2, (b.west + b.east) / 2) } ?: anyTile(it, pz) ?: sample
            preview?.let { p -> File(dir, "$id.preview").writeBytes(p) }
            val size = sample?.let { s ->
                BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { o -> BitmapFactory.decodeByteArray(s, 0, s.size, o) }.outWidth
            }?.takeIf { it == 256 || it == 512 } ?: 256
            UserMap(id, info.name, info.format, info.minZoom, info.maxZoom, info.bounds, info.attribution, info.overlay, size, file.length())
        }
    }

    private fun anyTile(db: SQLiteDatabase, z: Int): ByteArray? =
        db.rawQuery("SELECT tile_data FROM tiles WHERE zoom_level = ? LIMIT 1", arrayOf(z.toString())).use { c ->
            if (c.moveToFirst()) c.getBlob(0) else null
        }

    private fun tileAt(db: SQLiteDatabase, z: Int, lat: Double, lon: Double): ByteArray? {
        val n = 1 shl z
        val x = ((lon + 180.0) / 360.0 * n).toInt().coerceIn(0, n - 1)
        val r = Math.toRadians(lat)
        val y = ((1.0 - Math.log(Math.tan(r) + 1.0 / Math.cos(r)) / Math.PI) / 2.0 * n).toInt().coerceIn(0, n - 1)
        return db.rawQuery(
            "SELECT tile_data FROM tiles WHERE zoom_level = ? AND tile_column = ? AND tile_row = ?",
            arrayOf(z.toString(), x.toString(), Mbtiles.tmsRow(z, y).toString()),
        ).use { c -> if (c.moveToFirst()) c.getBlob(0) else null }
    }

    private fun file(id: String) = File(dir, "$id.mbtiles")

    private fun publish() = MapLayers.setUserMaps(maps.map { it.layer() })

    private fun save() {
        dir.mkdirs()
        val tmp = File(dir, "maps.json.part")
        tmp.writeText(JSONArray(maps.map(::toJson)).toString())
        Files.move(tmp.toPath(), index.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    private fun toJson(m: UserMap) = JSONObject().apply {
        put("id", m.id)
        put("name", m.name)
        put("format", m.format.name)
        put("minzoom", m.minZoom)
        put("maxzoom", m.maxZoom)
        m.bounds?.let { put("bounds", JSONArray(listOf(it.south, it.west, it.north, it.east))) }
        put("attribution", m.attribution ?: JSONObject.NULL)
        put("overlay", m.overlay)
        put("tile_size", m.tileSize)
        put("bytes", m.bytes)
    }

    private fun parse(text: String): List<UserMap> {
        val array = JSONArray(text)
        return (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            UserMap(
                id = o.getString("id"),
                name = o.getString("name"),
                format = TileFormat.valueOf(o.getString("format")),
                minZoom = o.getInt("minzoom"),
                maxZoom = o.getInt("maxzoom"),
                bounds = o.optJSONArray("bounds")?.let { b -> BoundingBox(b.getDouble(0), b.getDouble(1), b.getDouble(2), b.getDouble(3)) },
                attribution = o.optString("attribution").takeIf { !o.isNull("attribution") && it.isNotEmpty() },
                overlay = o.optBoolean("overlay"),
                tileSize = o.optInt("tile_size", 256),
                bytes = o.optLong("bytes"),
            )
        }
    }
}

/** Answers `https://mbtiles.ridgeline.invalid/<map id>/{z}/{x}/{y}` from the user's MBTiles files. */
internal class UserMapInterceptor(private val maps: UserMaps) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.url.host != MapLayers.USER_MAPS_HOST) return chain.proceed(request)
        val s = request.url.pathSegments
        val id = s.getOrNull(0)
        val z = s.getOrNull(1)?.toIntOrNull()
        val x = s.getOrNull(2)?.toIntOrNull()
        val y = s.getOrNull(3)?.toIntOrNull()
        val format = id?.let { maps.format(it) }
        if (format == null || z == null || x == null || y == null) return respond(request, 404, ByteArray(0), "image/png")
        val tile = runCatching { maps.tile(id, z, x, y) }.getOrNull()
        return if (tile == null) respond(request, 204, ByteArray(0), format.mimeType) else respond(request, 200, tile, format.mimeType)
    }

    private fun respond(request: Request, code: Int, body: ByteArray, type: String) = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message(if (code < 300) "OK" else "Not found")
        // The file is the copy; don't fill the HTTP cache with it.
        .header("Cache-Control", "no-store")
        .body(body.toResponseBody(type.toMediaType()))
        .build()
}
