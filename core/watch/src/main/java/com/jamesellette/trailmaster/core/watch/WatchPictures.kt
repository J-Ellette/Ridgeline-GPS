/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.watch

import com.jamesellette.trailmaster.core.model.GeoPoint
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.tan

/**
 * The Outdoors map under the watch's map (Session 24F). The phone draws one square picture around the hiker,
 * a little wider than the screen, so the hiker can walk a way, or the map turn, before another is needed.
 * The watch asks only while its map is on screen, and again when the screen would reach past the picture's edge
 * or the zoom changes.
 */
object WatchPictures {
    /** The picture reaches this many times the screen's radius from its middle. */
    const val COVER = 1.4

    /** Under the Data Layer's 100 KB a message, and what the emulator bridge can pass in one go. */
    const val MAX_BYTES = 88_000

    /** Big enough for a 480-pixel watch with [COVER] around it. */
    const val MAX_PIXELS = 720

    /** What the watch asks for: around [centre], [radiusMeters] to the edge of a screen [screenPixels] across. */
    fun ask(centre: GeoPoint, radiusMeters: Double, screenPixels: Int, density: Float) = WatchPictureAsk(
        latitude = centre.latitude,
        longitude = centre.longitude,
        radiusMeters = radiusMeters,
        pixels = min(MAX_PIXELS, ceil(screenPixels * COVER).toInt()),
        density = density.coerceIn(1f, 3f),
    )

    /**
     * The picture's edges: [COVER] times the radius each way from the middle, square on the Web Mercator
     * map the phone draws, so it fills a square image without stretching.
     */
    fun bounds(ask: WatchPictureAsk): WatchPictureHeader {
        val half = ask.radiusMeters * COVER
        val lat = ask.latitude.coerceIn(-85.0, 85.0)
        val halfLon = Math.toDegrees(half / (EARTH_METERS * max(0.01, cos(Math.toRadians(lat)))))
        // The same distance north and south in Mercator units as east and west.
        val y = ln(tan(PI / 4 + Math.toRadians(lat) / 2))
        val dy = Math.toRadians(halfLon)
        fun latOf(y: Double) = Math.toDegrees(2 * atan(exp(y)) - PI / 2)
        return WatchPictureHeader(
            result = WatchPictureResult.OK,
            radiusMeters = ask.radiusMeters,
            north = latOf(y + dy),
            south = latOf(y - dy),
            west = ask.longitude - halfLon,
            east = ask.longitude + halfLon,
        )
    }

    /** Does [picture] reach past the screen's edge all round, with the screen [radiusMeters] around [centre]? */
    fun covers(picture: WatchPictureHeader, centre: GeoPoint, radiusMeters: Double): Boolean {
        val dLat = radiusMeters / METERS_PER_DEGREE
        val dLon = dLat / max(0.01, cos(Math.toRadians(centre.latitude)))
        return centre.latitude + dLat <= picture.north && centre.latitude - dLat >= picture.south &&
            centre.longitude - dLon >= picture.west && centre.longitude + dLon <= picture.east
    }

    /** Should the watch ask for a new picture? None yet, a different zoom, or the screen past its edge. */
    fun needed(picture: WatchPictureHeader?, centre: GeoPoint, radiusMeters: Double): Boolean =
        picture == null || picture.radiusMeters != radiusMeters || !covers(picture, centre, radiusMeters)

    private const val EARTH_METERS = 6_378_137.0
    private const val METERS_PER_DEGREE = 111_320.0
}
