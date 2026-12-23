/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.offline

import android.content.Context
import com.jamesellette.trailmaster.core.data.usermaps.UserMapInterceptor
import com.jamesellette.trailmaster.core.data.usermaps.UserMaps
import com.jamesellette.trailmaster.core.data.vectormap.VectorMapArchives
import com.jamesellette.trailmaster.core.data.vectormap.VectorTileInterceptor
import com.jamesellette.trailmaster.core.database.OfflineTileDao
import com.jamesellette.trailmaster.core.model.HistoricSheet
import com.jamesellette.trailmaster.core.model.MapLayers
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import okhttp3.Cache
import okhttp3.Dispatcher
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

/**
 * The HTTP clients for map tiles.
 *
 * [mapClient] is what every map uses (the native map, the 3D WebView, slope shading): a tile
 * that's been downloaded for offline use is answered from the tile store without touching the
 * network, so downloaded areas work in flight mode; anything else goes to the network through a
 * disk cache. [downloadClient] fetches tiles for offline regions, gently.
 */
@Singleton
class TileNetwork @Inject constructor(
    @ApplicationContext context: Context,
    tiles: OfflineTileDao,
    userMaps: UserMaps,
) {
    private val userAgent = UserAgentInterceptor()

    /** Byte-range reads from our map host: no HTTP cache (206 responses aren't cacheable anyway). */
    private val rangeClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .addInterceptor(userAgent)
        .build()

    private val archives = VectorMapArchives(context, rangeClient)
    private val historicArchives = VectorMapArchives(context, rangeClient, VectorMapArchives.HISTORIC)
    private val vectorTiles = VectorTileInterceptor(archives)
    private val historicTiles = VectorTileInterceptor(historicArchives, MapLayers.HISTORIC_HOST, VectorTileInterceptor.WEBP)
    private val burnsArchives = VectorMapArchives(context, rangeClient, VectorMapArchives.BURNS)
    private val burnsTiles = VectorTileInterceptor(burnsArchives, MapLayers.BURNS_HOST)
    private val easementsTiles = VectorTileInterceptor(VectorMapArchives(context, rangeClient, VectorMapArchives.EASEMENTS), MapLayers.EASEMENTS_HOST)
    private val fsRoadsTiles = VectorTileInterceptor(VectorMapArchives(context, rangeClient, VectorMapArchives.FS_ROADS), MapLayers.FS_ROADS_HOST)
    private val coverageTiles = VectorTileInterceptor(VectorMapArchives(context, rangeClient, VectorMapArchives.COVERAGE), MapLayers.COVERAGE_HOST)
    private val userMapTiles = UserMapInterceptor(userMaps)

    /** The Ridgeline Outdoors map version on our host. Blocking (may read the manifest): call off the main thread. */
    fun outdoorsMapVersion(): String? = archives.version()

    @Volatile private var sheets: List<HistoricSheet>? = null

    /**
     * The historic sheets in the current archive (name, year, scale, bounds), or with no signal the list
     * saved when it was last opened. Empty if neither is available. Blocking: call off the main thread.
     */
    fun historicSheets(): List<HistoricSheet> {
        sheets?.let { return it }
        val live = runCatching { historicArchives.reader()?.metadata() }.getOrNull()
        if (live != null) return HistoricSheet.parseAll(live).also { sheets = it }
        // Not remembered: the live list replaces it once there's a connection.
        return historicArchives.savedMetadata()?.let { HistoricSheet.parseAll(it) }.orEmpty()
    }

    val mapClient: OkHttpClient = OkHttpClient.Builder()
        // MapLibre's own client allows 20 requests per host; OkHttp's default of 5 starves tile loading.
        .dispatcher(Dispatcher().apply { maxRequestsPerHost = 20 })
        .cache(Cache(File(context.cacheDir, "map-http"), CACHE_BYTES))
        .addInterceptor(userMapTiles)
        .addInterceptor(OfflineFirstInterceptor(tiles))
        .addInterceptor(vectorTiles)
        .addInterceptor(historicTiles)
        .addInterceptor(burnsTiles)
        .addInterceptor(easementsTiles)
        .addInterceptor(fsRoadsTiles)
        .addInterceptor(coverageTiles)
        .addInterceptor(userAgent)
        .build()

    /**
     * A fire history tile at [BURNS_MAX_ZOOM][MapLayers.BURNS_MAX_ZOOM] (Session M2), as the map gets it: from a
     * downloaded area, the map's disk cache, or our host. Empty when there are no burns there; null when it
     * can't be known now (no signal and no saved copy). Blocking: call off the main thread.
     */
    fun burnsTile(x: Int, y: Int): ByteArray? {
        val url = "https://${MapLayers.BURNS_HOST}/${MapLayers.BURNS_MAX_ZOOM}/$x/$y.mvt"
        return runCatching {
            mapClient.newCall(okhttp3.Request.Builder().url(url).build()).execute().use { response ->
                when {
                    response.code == 204 || response.code == 404 -> ByteArray(0)
                    response.isSuccessful -> response.body?.bytes()
                    else -> null
                }
            }
        }.getOrNull()
    }

    fun coverageTile(x: Int, y: Int): ByteArray? {
        val url = "https://${MapLayers.COVERAGE_HOST}/${MapLayers.COVERAGE_MAX_ZOOM}/$x/$y.mvt"
        return runCatching {
            mapClient.newCall(okhttp3.Request.Builder().url(url).build()).execute().use { response ->
                when {
                    response.code == 204 -> ByteArray(0)
                    response.isSuccessful -> response.body?.bytes()
                    else -> null
                }
            }
        }.getOrNull()
    }

    /** No cache (the tile store is the copy) and a few requests at a time, to be kind to the tile servers. */
    val downloadClient: OkHttpClient = OkHttpClient.Builder()
        .dispatcher(
            Dispatcher().apply {
                maxRequests = DOWNLOAD_PARALLELISM
                maxRequestsPerHost = DOWNLOAD_PARALLELISM
            },
        )
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .addInterceptor(vectorTiles)
        .addInterceptor(historicTiles)
        .addInterceptor(burnsTiles)
        .addInterceptor(easementsTiles)
        .addInterceptor(fsRoadsTiles)
        .addInterceptor(coverageTiles)
        .addInterceptor(userAgent)
        .build()

    companion object {
        private const val CACHE_BYTES = 150L * 1024 * 1024

        /** Concurrent tile requests while downloading a region. */
        const val DOWNLOAD_PARALLELISM = 4
    }
}

/** For classes Hilt can't inject into (the WebView host, MapLibre set-up) and instrumented tests. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface TileNetworkEntryPoint {
    fun tileNetwork(): TileNetwork
    fun offlineRegions(): com.jamesellette.trailmaster.core.data.repository.OfflineRegionRepository
    fun snow(): com.jamesellette.trailmaster.core.data.hazards.SnowRepository
    fun burns(): com.jamesellette.trailmaster.core.data.hazards.BurnRepository
    fun nightSky(): com.jamesellette.trailmaster.core.data.hazards.NightSkyRepository
    fun guardianFeeds(): com.jamesellette.trailmaster.core.data.guardian.GuardianSources
    fun tides(): com.jamesellette.trailmaster.core.data.hazards.TideRepository
    fun fireRules(): com.jamesellette.trailmaster.core.data.hazards.FireRulesRepository
    fun cellCoverage(): com.jamesellette.trailmaster.core.data.hazards.CellCoverageRepository
    fun preferences(): com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository
}

/** Answers from the offline tile store when the tile has been downloaded. */
internal class OfflineFirstInterceptor(private val tiles: OfflineTileDao) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.method != "GET") return chain.proceed(request)
        val stored = runCatching { tiles.tile(request.url.toString()) }.getOrNull() ?: return chain.proceed(request)
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(stored.httpCode)
            .message(if (stored.httpCode == 200) "OK" else "Not found (offline copy)")
            // Kept for offline use; MapLibre may hold it in its own cache too.
            .header("Cache-Control", "public, max-age=2592000")
            .header(OFFLINE_HEADER, "1")
            .body(stored.data.toResponseBody(stored.contentType?.toMediaTypeOrNull()))
            .build()
    }
}

/** Set on responses served from the offline store (tests and debugging use it). */
const val OFFLINE_HEADER = "X-Ridgeline-Offline"

/** Identifies the app to tile servers, as their usage policies ask. */
private class UserAgentInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.header("User-Agent")?.startsWith("RidgelineGPS") == true) return chain.proceed(request)
        return chain.proceed(request.newBuilder().header("User-Agent", "RidgelineGPS/1.0 (Android)").build())
    }
}
