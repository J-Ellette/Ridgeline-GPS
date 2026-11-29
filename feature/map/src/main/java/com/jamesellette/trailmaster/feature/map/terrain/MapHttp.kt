package com.jamesellette.trailmaster.feature.map.terrain

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.jamesellette.trailmaster.core.model.MapLayers
import java.io.ByteArrayOutputStream
import java.io.File
import okhttp3.Cache
import okhttp3.Dispatcher
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.maplibre.android.module.http.HttpRequestUtil

/**
 * The one HTTP client for map data, shared by the native map and the 3D WebView: a disk cache
 * (so the elevation tiles behind slope and 3D are fetched once) and the slope tile renderer.
 */
internal object MapHttp {
    private const val CACHE_BYTES = 150L * 1024 * 1024

    @Volatile private var client: OkHttpClient? = null

    fun client(context: Context): OkHttpClient = client ?: synchronized(this) {
        client ?: build(context.applicationContext).also { client = it }
    }

    /** Call after `MapLibre.getInstance`: MapLibre then fetches through our client. */
    fun installInMapLibre(context: Context) {
        HttpRequestUtil.setOkHttpClient(client(context))
    }

    private fun build(context: Context): OkHttpClient {
        // MapLibre's own client allows 20 requests per host; the default of 5 starves tile loading.
        val dispatcher = Dispatcher().apply { maxRequestsPerHost = 20 }
        val network = OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .cache(Cache(File(context.cacheDir, "map-http"), CACHE_BYTES))
            .build()
        return network.newBuilder().addInterceptor(SlopeTileInterceptor(network)).build()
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

    /** The slope PNG for [tile], or null if the elevation tile couldn't be fetched or read. */
    fun render(network: OkHttpClient, tile: Tile): ByteArray? {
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
        val size = SlopeShader.TILE_SIZE
        if (dem.width != size || dem.height != size) return null
        val rgb = IntArray(size * size).also { dem.getPixels(it, 0, size, 0, 0, size, size) }
        dem.recycle()
        val shaded = SlopeShader.shade(SlopeShader.decodeTerrarium(rgb), tile.z, tile.y)
        val out = Bitmap.createBitmap(shaded, size, size, Bitmap.Config.ARGB_8888)
        return ByteArrayOutputStream().use { stream ->
            out.compress(Bitmap.CompressFormat.PNG, 100, stream)
            out.recycle()
            stream.toByteArray()
        }
    }
}
