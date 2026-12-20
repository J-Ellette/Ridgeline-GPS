/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.trails

import com.jamesellette.trailmaster.core.model.GeoPoint
import kotlin.math.abs
import kotlin.math.cos

/** The dominant direction between the endpoints in walking order, accounting for longitude scale. */
internal fun routeDirectionLabel(walk: List<GeoPoint>, reversed: Boolean): Int {
    val start = walk.firstOrNull()
    val end = walk.lastOrNull()
    if (start == null || end == null ||
        (start.latitude == end.latitude && start.longitude == end.longitude)
    ) {
        return if (reversed) R.string.route_reversed_order else R.string.route_original_order
    }
    val north = end.latitude - start.latitude
    val longitude = (end.longitude - start.longitude + 540.0) % 360.0 - 180.0
    val east = longitude * cos(Math.toRadians((start.latitude + end.latitude) / 2))
    return when {
        abs(east) <= abs(north) -> if (north >= 0) R.string.route_northbound else R.string.route_southbound
        east > 0 -> R.string.route_eastbound
        else -> R.string.route_westbound
    }
}
