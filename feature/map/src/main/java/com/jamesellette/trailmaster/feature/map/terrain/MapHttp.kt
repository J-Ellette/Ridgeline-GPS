/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map.terrain

import android.content.Context
import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.jamesellette.trailmaster.core.model.MapLayers
import com.jamesellette.trailmaster.core.model.UnitSystem
import java.io.ByteArrayOutputStream
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import com.jamesellette.trailmaster.core.data.offline.TileNetworkEntryPoint
import dagger.hilt.android.EntryPointAccessors
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.maplibre.android.MapLibre
import org.maplibre.android.module.http.HttpRequestUtil
import org.maplibre.android.offline.OfflineManager

/**
 * The HTTP client every map uses (native map, 3D WebView, slope shading): the shared
 * [TileNetwork] map client, which answers downloaded tiles from the offline store first, plus the
 * slope tile renderer on top.
 */
internal object MapHttp {
    @Volatile private var client: OkHttpClient? = null

    fun client(context: Context): OkHttpClient = client ?: synchronized(this) {
        client ?: build(context.applicationContext).also { client = it }
    }

    private fun build(context: Context): OkHttpClient {
        val entry = EntryPointAccessors.fromApplication(context, TileNetworkEntryPoint::class.java)
        val network = entry.tileNetwork().mapClient
        val snow = entry.snow()
        val nightSky = entry.nightSky()
        // Slope reads elevation through the same client, so it works from downloaded elevation offline.
        return network.newBuilder()
            .addInterceptor(GlyphInterceptor(context.assets))
            .addInterceptor(SlopeTileInterceptor(network))
            .addInterceptor(ContourTileInterceptor(network))
            // The UTM grid overlay (Session 20B), drawn on the phone.
            .addInterceptor(GridTileInterceptor())
            // Night sky bands (Session M3), drawn on the phone from the year's grid.
            .addInterceptor(NightSkyTileInterceptor { nightSky.grid().also { if (it == null) nightSky.refreshInBackground() } })
            // Satellite, snow and radar (Session 21B), fetched live with cache times that suit each; snow depth
            // drawn on the phone from the day's grid when it has one (Session M1).
            .addInterceptor(
                LiveTileInterceptor(
                    snow = {
                        snow.grid(com.jamesellette.trailmaster.core.data.hazards.SnowRepository.OVERLAY_FOR)
                            .also { if (it == null || it.date.isBefore(java.time.LocalDate.now(java.time.ZoneOffset.UTC))) snow.refreshInBackground() }
                    },
                ),
            )
            .build()
    }

    /** Call after `MapLibre.getInstance`: MapLibre then fetches through our client. */
    fun installInMapLibre(context: Context) {
        HttpRequestUtil.setOkHttpClient(client(context))
        keepMapLibreAsking(context.applicationContext)
        clearCacheOnNewMap(context.applicationContext)
    }

    @Volatile private var checkedMapVersion = false

    /**
     * Outdoors tile URLs don't name the map version, so MapLibre's cache would keep last month's tiles
     * (or a "nothing here" answer from an archive that didn't cover the area) after a new map is
     * published. When the version differs from the one the cache was filled with, empty the cache.
     * Downloaded areas live in our own tile store and aren't touched.
     */
    private fun clearCacheOnNewMap(context: Context) {
        if (checkedMapVersion) return
        checkedMapVersion = true
        val network = EntryPointAccessors.fromApplication(context, TileNetworkEntryPoint::class.java).tileNetwork()
        Thread {
            val version = runCatching { network.outdoorsMapVersion() }.getOrNull()
            if (version == null) {
                checkedMapVersion = false // no signal: try again next time a map opens
                return@Thread
            }
            val prefs = context.getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE)
            if (prefs.getString(KEY_CACHED_MAP_VERSION, null) == version) return@Thread
            Handler(Looper.getMainLooper()).post {
                OfflineManager.getInstance(context).clearAmbientCache(
                    object : OfflineManager.FileSourceCallback {
                        override fun onSuccess() {
                            prefs.edit().putString(KEY_CACHED_MAP_VERSION, version).apply()
                        }

                        override fun onError(message: String) {
                            checkedMapVersion = false
                        }
                    },
                )
            }
        }.apply { isDaemon = true }.start()
    }

    private const val CACHE_PREFS = "map-cache"
    private const val KEY_CACHED_MAP_VERSION = "outdoors-version"

    @Volatile private var watchingNetwork = false

    /**
     * MapLibre stops requesting tiles while the phone is offline, so downloaded tiles (answered by
     * our client) would never be asked for. Telling it we're always connected keeps requests
     * flowing: downloaded tiles load from the store and the rest fail fast. When a network comes
     * back, a quick off/on makes MapLibre retry what failed instead of waiting out its back-off.
     */
    private fun keepMapLibreAsking(context: Context) {
        MapLibre.setConnected(true)
        if (watchingNetwork) return
        watchingNetwork = true
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return
        connectivity.registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    Handler(Looper.getMainLooper()).post {
                        MapLibre.setConnected(false)
                        MapLibre.setConnected(true)
                    }
                }
            },
        )
    }
}

/**
 * Answers `https://live.ridgeline.invalid/…` (Session 21B) from NASA GIBS and NOAA: the tile's real URL
 * (with the radar frame's time), and a cache time of minutes for radar and hours for imagery and snow,
 * instead of the servers' own, so MapLibre doesn't keep an old radar picture for half a day.
 *
 * Snow depth comes from the day's grid on the phone when there is one (Session M1), so it works offline;
 * NOAA's own map service otherwise.
 */
internal class LiveTileInterceptor(
    private val clock: () -> java.time.Instant = java.time.Instant::now,
    private val snow: () -> com.jamesellette.trailmaster.core.model.SnowGrid? = { null },
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.url.host != MapLayers.LIVE_HOST) return chain.proceed(request)
        if (request.url.pathSegments.firstOrNull() == "snowdepth") snowTile(request)?.let { return it }
        val source = com.jamesellette.trailmaster.core.model.LiveLayers.source(request.url.pathSegments, clock())
            ?: return empty(request, 404, "Not a live tile")
        val response = chain.proceed(request.newBuilder().url(source.url).build())
        if (!response.isSuccessful) {
            // GIBS has no tile where a day's swaths leave gaps; show nothing there rather than an error.
            response.close()
            return empty(request, 204, "No data")
        }
        return response.newBuilder()
            .request(request)
            .removeHeader("Expires")
            .removeHeader("Pragma")
            .header("Cache-Control", "public, max-age=${source.maxAge.seconds}")
            .build()
    }

    /** The snow depth tile drawn from the phone's grid, or null to ask NOAA (no grid, or not a tile). */
    private fun snowTile(request: Request): Response? {
        val tile = SlopeTiles.parse(request.url.pathSegments.drop(1)) ?: return null
        val grid = runCatching { snow() }.getOrNull() ?: return null
        val pixels = grid.tile(tile.z, tile.x, tile.y) ?: return empty(request, 204, "No snow", SNOW_GRID_CACHE_SECONDS)
        val size = com.jamesellette.trailmaster.core.model.SnowGrid.TILE
        val bitmap = Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
        val png = ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            bitmap.recycle()
            out.toByteArray()
        }
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            // An hour: a new day's grid shows soon after it arrives.
            .header("Cache-Control", "public, max-age=$SNOW_GRID_CACHE_SECONDS")
            .body(png.toResponseBody("image/png".toMediaType()))
            .build()
    }

    private fun empty(request: Request, code: Int, message: String, maxAge: Int = 300) = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message(message)
        .header("Cache-Control", "public, max-age=$maxAge")
        .body(ByteArray(0).toResponseBody("image/png".toMediaType()))
        .build()

    private companion object {
        const val SNOW_GRID_CACHE_SECONDS = 3600
    }
}

/**
 * Answers `https://nightsky.ridgeline.invalid/{z}/{x}/{y}.png` (Session M3) from the night sky bands on the phone;
 * nothing to draw (for now) when the phone has no bands yet.
 */
internal class NightSkyTileInterceptor(private val grid: () -> com.jamesellette.trailmaster.core.model.NightSkyGrid?) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.url.host != MapLayers.NIGHT_SKY_HOST) return chain.proceed(request)
        val tile = SlopeTiles.parse(request.url.pathSegments) ?: return respond(request, 400, null, 0)
        val g = runCatching { grid() }.getOrNull() ?: return respond(request, 204, null, NO_GRID_SECONDS)
        val pixels = g.tile(tile.z, tile.x, tile.y) ?: return respond(request, 204, null, DRAWN_SECONDS)
        val size = com.jamesellette.trailmaster.core.model.BlockGrid.TILE
        val bitmap = Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
        val png = ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            bitmap.recycle()
            out.toByteArray()
        }
        return respond(request, 200, png, DRAWN_SECONDS)
    }

    private fun respond(request: Request, code: Int, body: ByteArray?, maxAge: Int) = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message(if (code == 200) "OK" else "No night sky here")
        .header("Cache-Control", "public, max-age=$maxAge")
        .body((body ?: ByteArray(0)).toResponseBody("image/png".toMediaType()))
        .build()

    private companion object {
        /** Ask again soon while the phone is fetching the bands. */
        const val NO_GRID_SECONDS = 60

        /** The bands change once a year. */
        const val DRAWN_SECONDS = 7 * 24 * 3600
    }
}

/** Answers `https://glyphs.ridgeline.invalid/{fontstack}/{range}.pbf` from the fonts bundled in assets/glyphs. */
internal class GlyphInterceptor(private val assets: AssetManager) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.url.host != GLYPH_HOST) return chain.proceed(request)
        val segments = request.url.pathSegments
        // A font stack may list fallbacks ("A,B"); we bundle single fonts, so take the first.
        val font = segments.getOrNull(0)?.substringBefore(',')?.trim()
        val range = segments.getOrNull(1)
        val bytes = if (font != null && range != null && !font.contains("..") && !range.contains("..")) {
            runCatching { assets.open("glyphs/$font/$range").use { it.readBytes() } }.getOrNull()
        } else {
            null
        }
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(if (bytes != null) 200 else 404)
            .message(if (bytes != null) "OK" else "No such glyphs")
            .header("Cache-Control", "public, max-age=31536000")
            .body((bytes ?: ByteArray(0)).toResponseBody(PBF))
            .build()
    }

    private companion object {
        const val GLYPH_HOST = "glyphs.ridgeline.invalid"
        val PBF = "application/x-protobuf".toMediaType()
    }
}

/** Answers `https://slope.ridgeline.invalid/{z}/{x}/{y}.png` by shading the elevation tile on the phone. */
internal class SlopeTileInterceptor(private val network: OkHttpClient) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.url.host != MapLayers.SLOPE_HOST) return chain.proceed(request)
        val tile = SlopeTiles.parse(request.url.pathSegments)
            ?: return respond(request, 404, "Not a slope tile")
        val png = SlopeTiles.render(network, tile)
            ?: return respond(request, 502, "Elevation tile unavailable")
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            // Elevation data doesn't change: let MapLibre and the WebView keep the result.
            .header("Cache-Control", "public, max-age=2592000")
            .body(png.toResponseBody(PNG))
            .build()
    }

    private fun respond(request: Request, code: Int, message: String) = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message(message)
        .body(ByteArray(0).toResponseBody(PNG))
        .build()

    private companion object {
        val PNG = "image/png".toMediaType()
    }
}

/**
 * Answers `https://contours.ridgeline.invalid/{ft|m}/{z}/{x}/{y}.mvt` with contour lines traced on
 * the phone from the elevation tile (plus its east and south neighbours, so lines join across tiles).
 */
internal class ContourTileInterceptor(private val network: OkHttpClient) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.url.host != CONTOUR_HOST) return chain.proceed(request)
        val s = request.url.pathSegments
        val units = when (s.getOrNull(0)) {
            "ft" -> UnitSystem.IMPERIAL
            "m" -> UnitSystem.METRIC
            else -> null
        }
        val tile = SlopeTiles.parse(s.drop(1).mapIndexed { i, part -> if (i == 2) part.removeSuffix(".mvt") else part })
        val interval = tile?.let { units?.let { u -> ContourIntervals.forZoom(it.z, u) } }
        if (units == null || tile == null || interval == null) return empty(request, 204)
        val grid = ContourGrid.load(network, tile) ?: return empty(request, 503)
        val lines = ContourGenerator.lines(grid, SlopeShader.TILE_SIZE, interval, ContourIntervals.metersPerUnit(units))
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .header("Cache-Control", "public, max-age=2592000")
            .body(MvtEncoder.encode("contour", lines).toResponseBody(MVT))
            .build()
    }

    private fun empty(request: Request, code: Int) = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message(if (code < 300) "No contours" else "Elevation unavailable")
        .body(ByteArray(0).toResponseBody(MVT))
        .build()

    private companion object {
        const val CONTOUR_HOST = "contours.ridgeline.invalid"
        val MVT = "application/vnd.mapbox-vector-tile".toMediaType()
    }
}

/** A (size + 1)² elevation grid: the tile plus the first column and row of its east and south neighbours. */
internal object ContourGrid {
    fun load(network: OkHttpClient, tile: SlopeTiles.Tile): FloatArray? {
        val size = SlopeShader.TILE_SIZE
        val n = 1 shl tile.z
        val main = SlopeTiles.elevations(network, tile) ?: return null
        val east = SlopeTiles.elevations(network, tile.copy(x = (tile.x + 1) % n))
        val south = if (tile.y + 1 < n) SlopeTiles.elevations(network, tile.copy(y = tile.y + 1)) else null
        val corner = if (tile.y + 1 < n) SlopeTiles.elevations(network, SlopeTiles.Tile(tile.z, (tile.x + 1) % n, tile.y + 1)) else null
        val w = size + 1
        val grid = FloatArray(w * w)
        for (j in 0 until size) {
            System.arraycopy(main, j * size, grid, j * w, size)
            // A missing neighbour repeats the edge: lines stop at the tile edge instead of failing.
            grid[j * w + size] = east?.get(j * size) ?: main[j * size + size - 1]
        }
        for (i in 0 until size) grid[size * w + i] = south?.get(i) ?: main[(size - 1) * size + i]
        grid[size * w + size] = corner?.get(0) ?: grid[(size - 1) * w + size]
        return grid
    }
}

internal object SlopeTiles {
    data class Tile(val z: Int, val x: Int, val y: Int)

    fun parse(segments: List<String>): Tile? {
        if (segments.size != 3) return null
        val z = segments[0].toIntOrNull() ?: return null
        val x = segments[1].toIntOrNull() ?: return null
        val y = segments[2].removeSuffix(".png").toIntOrNull() ?: return null
        val n = 1 shl z.coerceIn(0, 30)
        return if (z in 0..MapLayers.DEM_MAX_ZOOM && x in 0 until n && y in 0 until n) Tile(z, x, y) else null
    }

    /** Elevations in metres for [tile] (row-major, 256 × 256), or null if the elevation tile is unavailable. */
    fun elevations(network: OkHttpClient, tile: Tile): FloatArray? {
        val url = MapLayers.TERRAIN_DEM_TILES
            .replace("{z}", tile.z.toString())
            .replace("{x}", tile.x.toString())
            .replace("{y}", tile.y.toString())
        val bytes = runCatching {
            network.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (response.isSuccessful) response.body?.bytes() else null
            }
        }.getOrNull() ?: return null
        val dem = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        // Previously (AWS 256 px PNG): if (dem.width != size || dem.height != size) return null, then
        // decode the 256 × 256 pixels directly.
        val size = SlopeShader.TILE_SIZE
        val width = dem.width
        if (dem.height != width || (width != size && width != size * 2)) { dem.recycle(); return null }
        val rgb = IntArray(width * width).also { dem.getPixels(it, 0, width, 0, 0, width, width) }
        dem.recycle()
        val full = SlopeShader.decodeTerrarium(rgb)
        return if (width == size) full else halve(full, width)
    }

    /** A 512 px tile's elevations averaged 2 × 2 down to 256 px, the grid the slope and contour code uses. */
    internal fun halve(full: FloatArray, width: Int): FloatArray {
        val half = width / 2
        return FloatArray(half * half) { i ->
            val x = (i % half) * 2
            val y = (i / half) * 2
            (full[y * width + x] + full[y * width + x + 1] + full[(y + 1) * width + x] + full[(y + 1) * width + x + 1]) / 4f
        }
    }

    /** The slope PNG for [tile], or null if the elevation tile couldn't be fetched or read. */
    fun render(network: OkHttpClient, tile: Tile): ByteArray? {
        val elevation = elevations(network, tile) ?: return null
        val size = SlopeShader.TILE_SIZE
        val shaded = SlopeShader.shade(elevation, tile.z, tile.y)
        val out = Bitmap.createBitmap(shaded, size, size, Bitmap.Config.ARGB_8888)
        return ByteArrayOutputStream().use { stream ->
            out.compress(Bitmap.CompressFormat.PNG, 100, stream)
            out.recycle()
            stream.toByteArray()
        }
    }
}
