/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map.watch

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.graphics.scale
import com.jamesellette.trailmaster.core.data.offline.TileNetwork
import com.jamesellette.trailmaster.core.integration.watch.WatchMapPainter
import com.jamesellette.trailmaster.core.model.LayerSelection
import com.jamesellette.trailmaster.core.model.MapLayers
import com.jamesellette.trailmaster.core.model.UnitSystem
import com.jamesellette.trailmaster.core.watch.WatchPicture
import com.jamesellette.trailmaster.core.watch.WatchPictureAsk
import com.jamesellette.trailmaster.core.watch.WatchPictureHeader
import com.jamesellette.trailmaster.core.watch.WatchPictureResult
import com.jamesellette.trailmaster.core.watch.WatchPictures
import com.jamesellette.trailmaster.feature.map.MapStyle
import com.jamesellette.trailmaster.feature.map.OutdoorsPalette
import com.jamesellette.trailmaster.feature.map.terrain.MapHttp
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.ByteArrayOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.tan
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import org.maplibre.android.MapLibre
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.Style
import org.maplibre.android.snapshotter.MapSnapshotter

/**
 * The Outdoors map for the watch (Session 24F), drawn on the phone with MapLibre's snapshotter through the
 * same tile client as the map screens, so a downloaded area draws with no signal. The dark look: it suits the
 * watch's black screen and costs its OLED less to show. Contours, hillshade, trails, roads, water and names.
 */
@Singleton
class OutdoorsWatchPainter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val network: TileNetwork,
) : WatchMapPainter {

    override suspend fun paint(ask: WatchPictureAsk, units: UnitSystem): WatchPicture = try {
        if (!hasMap(ask)) {
            WatchPicture(WatchPictureHeader(WatchPictureResult.NOT_DOWNLOADED, ask.radiusMeters))
        } else {
            val bounds = WatchPictures.bounds(ask)
            val bitmap = withTimeoutOrNull(SNAPSHOT_MILLIS) { snapshot(ask, bounds, units) }
            val image = bitmap?.let { withContext(Dispatchers.Default) { compress(it, ask.pixels) } }
            if (image == null) WatchPicture(WatchPictureHeader(WatchPictureResult.FAILED, ask.radiusMeters))
            else WatchPicture(bounds, image)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        WatchPicture(WatchPictureHeader(WatchPictureResult.FAILED, ask.radiusMeters))
    }

    /** The Outdoors tile under the hiker can be had: downloaded, or the phone is online. */
    private suspend fun hasMap(ask: WatchPictureAsk): Boolean = withContext(Dispatchers.IO) {
        val z = MapLayers.OUTDOORS.bands.first().maxZoom
        val n = 1 shl z
        val x = floor((ask.longitude + 180) / 360 * n).toInt().coerceIn(0, n - 1)
        val lat = Math.toRadians(ask.latitude.coerceIn(-85.0, 85.0))
        val y = floor((1 - ln(tan(lat) + 1 / cos(lat)) / PI) / 2 * n).toInt().coerceIn(0, n - 1)
        val url = MapLayers.OUTDOORS.bands.first().url.replace("{z}", "$z").replace("{x}", "$x").replace("{y}", "$y")
        runCatching { network.mapClient.newCall(Request.Builder().url(url).build()).execute().use { it.isSuccessful } }.getOrDefault(false)
    }

    private suspend fun snapshot(ask: WatchPictureAsk, bounds: WatchPictureHeader, units: UnitSystem): Bitmap? = withContext(Dispatchers.Main) {
        MapLibre.getInstance(context)
        MapHttp.installInMapLibre(context)
        val palette = OutdoorsPalette.DARK
        val style = MapStyle.json(
            backgroundColor = palette.land,
            casingColor = "#000000",
            layers = listOf(MapLayers.OUTDOORS),
            selection = LayerSelection(MapLayers.OUTDOORS.id, emptySet()),
            units = units,
            palette = palette,
        )
        val logical = (ask.pixels / ask.density).roundToInt().coerceAtLeast(64)
        suspendCancellableCoroutine { done ->
            val snapshotter = MapSnapshotter(
                context,
                MapSnapshotter.Options(logical, logical)
                    .withStyleBuilder(Style.Builder().fromJson(style))
                    .withRegion(LatLngBounds.from(bounds.north, bounds.east, bounds.south, bounds.west))
                    .withPixelRatio(ask.density)
                    .withLogo(false)
                    .withAttribution(false),
            )
            snapshotter.start(
                { snap -> if (done.isActive) done.resume(snap.bitmap) },
                { _ -> if (done.isActive) done.resume(null) },
            )
            done.invokeOnCancellation { Handler(Looper.getMainLooper()).post { snapshotter.cancel() } }
        }
    }

    /** WebP, as good as fits in one message: lower quality first, then fewer pixels. */
    private fun compress(bitmap: Bitmap, pixels: Int): ByteArray? {
        var picture = if (bitmap.width != pixels) bitmap.scale(pixels, pixels) else bitmap
        @Suppress("DEPRECATION")
        val format = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
        repeat(3) {
            for (quality in QUALITIES) {
                val bytes = ByteArrayOutputStream().use { out ->
                    picture.compress(format, quality, out)
                    out.toByteArray()
                }
                if (bytes.size <= WatchPictures.MAX_BYTES) return bytes
            }
            picture = picture.scale((picture.width * 0.8).roundToInt(), (picture.height * 0.8).roundToInt())
        }
        return null
    }

    private companion object {
        const val SNAPSHOT_MILLIS = 20_000L
        val QUALITIES = listOf(80, 65, 50, 35)
    }
}

@Module
@InstallIn(SingletonComponent::class)
internal abstract class WatchMapModule {
    @Binds
    abstract fun painter(painter: OutdoorsWatchPainter): WatchMapPainter
}
