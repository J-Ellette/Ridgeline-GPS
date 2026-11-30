/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

/** A WGS84 position. Elevation is optional and in metres above sea level. */
data class GeoPoint(
    val latitude: Double,
    val longitude: Double,
    val elevationMeters: Double? = null,
) {
    init {
        require(latitude in -90.0..90.0) { "latitude out of range: $latitude" }
        require(longitude in -180.0..180.0) { "longitude out of range: $longitude" }
    }
}

/** An axis-aligned lat/lon rectangle. Does not handle antimeridian crossing (not needed for the US). */
data class BoundingBox(
    val south: Double,
    val west: Double,
    val north: Double,
    val east: Double,
) {
    init {
        require(south <= north) { "south ($south) must be <= north ($north)" }
        require(west <= east) { "west ($west) must be <= east ($east)" }
    }

    val center: GeoPoint get() = GeoPoint((south + north) / 2, (west + east) / 2)

    operator fun contains(point: GeoPoint): Boolean =
        point.latitude in south..north && point.longitude in west..east

    fun intersects(other: BoundingBox): Boolean =
        south <= other.north && north >= other.south && west <= other.east && east >= other.west

    companion object {
        fun of(points: Iterable<GeoPoint>): BoundingBox? {
            val iterator = points.iterator()
            if (!iterator.hasNext()) return null
            val first = iterator.next()
            var s = first.latitude
            var n = first.latitude
            var w = first.longitude
            var e = first.longitude
            for (p in iterator) {
                s = minOf(s, p.latitude)
                n = maxOf(n, p.latitude)
                w = minOf(w, p.longitude)
                e = maxOf(e, p.longitude)
            }
            return BoundingBox(s, w, n, e)
        }
    }
}
