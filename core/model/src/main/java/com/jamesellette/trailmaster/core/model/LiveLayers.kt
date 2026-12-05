/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.PI

/**
 * Where the live layers (Session 21B) come from: each request to [MapLayers.LIVE_HOST] becomes a request
 * to NASA GIBS or NOAA, with the cache time that suits the source.
 */
object LiveLayers {
    /** A live tile request: the real URL and how long MapLibre may keep the answer. */
    data class Source(val url: String, val maxAge: Duration)

    private const val GIBS = "https://gibs.earthdata.nasa.gov/wmts/epsg3857/best"
    private const val NOHRSC =
        "https://mapservices.weather.noaa.gov/raster/rest/services/snow/NOHRSC_Snow_Analysis/MapServer/export"
    private const val MRMS =
        "https://mapservices.weather.noaa.gov/eventdriven/rest/services/radar/radar_base_reflectivity_time/ImageServer/exportImage"

    /**
     * VIIRS on NOAA-21 (checked Dec 5, 2026): MODIS Terra and VIIRS on Suomi NPP have stopped, and GIBS
     * answers their recent dates with blank tiles or 404s.
     */
    const val TRUE_COLOR_LAYER = "VIIRS_NOAA21_CorrectedReflectance_TrueColor"
    const val SNOW_COVER_LAYER = "VIIRS_NOAA21_NDSI_Snow_Cover"

    /**
     * The day of satellite pictures shown: yesterday (UTC), once its last passes have had 6 hours to be
     * processed. GIBS's "default" is today, still blank where the satellite hasn't passed yet.
     */
    fun imageryDate(now: Instant): LocalDate =
        now.minus(Duration.ofHours(IMAGERY_PROCESSING_HOURS)).atZone(ZoneOffset.UTC).toLocalDate().minusDays(1)

    /** A GIBS tile on [date] (`YYYY-MM-DD`). Missing dates answer 404. */
    fun gibsUrl(layer: String, date: String, z: Int, x: Int, y: Int): String {
        val (matrix, ext) = if (layer == SNOW_COVER_LAYER) "GoogleMapsCompatible_Level8" to "png" else "GoogleMapsCompatible_Level9" to "jpg"
        return "$GIBS/$layer/default/$date/$matrix/$z/$y/$x.$ext"
    }

    /** The real source for a path on the live host (`truecolor/z/x/y.jpg`, `radar/frame/z/x/y.png`, …), or null. */
    fun source(segments: List<String>, now: Instant): Source? {
        val kind = segments.firstOrNull() ?: return null
        val frame = if (kind == "radar") segments.getOrNull(1)?.toIntOrNull() ?: return null else null
        val rest = segments.drop(if (frame != null) 2 else 1)
        if (rest.size != 3) return null
        val z = rest[0].toIntOrNull() ?: return null
        val x = rest[1].toIntOrNull() ?: return null
        val y = rest[2].substringBefore('.').toIntOrNull() ?: return null
        if (z !in 0..22 || x !in 0 until (1 shl z) || y !in 0 until (1 shl z)) return null
        return when (kind) {
            "truecolor" -> Source(gibsUrl(TRUE_COLOR_LAYER, imageryDate(now).toString(), z, x, y), IMAGERY_CACHE)
            "snowcover" -> Source(gibsUrl(SNOW_COVER_LAYER, imageryDate(now).toString(), z, x, y), IMAGERY_CACHE)
            "snowdepth" -> Source("$NOHRSC?bbox=${bbox(z, x, y)}&bboxSR=3857&imageSR=3857&size=256,256&format=png32&transparent=true&layers=show:3&f=image", SNOW_CACHE)
            "radar" -> {
                if (frame!! !in 0 until MapLayers.RADAR_FRAMES) return null
                val time = radarFrameTime(frame, now).toEpochMilli()
                Source("$MRMS?bbox=${bbox(z, x, y)}&bboxSR=3857&imageSR=3857&size=256,256&format=png&transparent=true&time=$time&f=image", RADAR_CACHE)
            }
            else -> null
        }
    }

    /**
     * The time radar [frame] shows: the newest is the last whole 10 minutes at least 10 minutes ago (MRMS
     * runs a few minutes behind), and each earlier frame 10 minutes before it.
     */
    fun radarFrameTime(frame: Int, now: Instant): Instant {
        val step = Duration.ofMinutes(MapLayers.RADAR_STEP_MINUTES).toMillis()
        val newest = (now.toEpochMilli() - step) / step * step
        return Instant.ofEpochMilli(newest - (MapLayers.RADAR_FRAMES - 1 - frame) * step)
    }

    /** A web-mercator tile's bounds in EPSG:3857 metres: west,south,east,north. */
    fun bbox(z: Int, x: Int, y: Int): String {
        val size = 2 * PI * EARTH_RADIUS / (1 shl z)
        val west = -PI * EARTH_RADIUS + x * size
        val north = PI * EARTH_RADIUS - y * size
        return "%.2f,%.2f,%.2f,%.2f".format(java.util.Locale.ROOT, west, north - size, west + size, north)
    }

    private const val EARTH_RADIUS = 6_378_137.0
    private const val IMAGERY_PROCESSING_HOURS = 6L
    private val IMAGERY_CACHE: Duration = Duration.ofHours(3)
    private val SNOW_CACHE: Duration = Duration.ofHours(3)
    private val RADAR_CACHE: Duration = Duration.ofMinutes(5)
}
