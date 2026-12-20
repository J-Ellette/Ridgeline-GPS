/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.trails

import com.jamesellette.trailmaster.core.model.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Test

class RouteDirectionTest {
    @Test
    fun boundaryTrailRunsEastFromHummocks() {
        val line = listOf(GeoPoint(46.286991, -122.271689), GeoPoint(46.264450, -121.620649))
        assertEquals(R.string.route_eastbound, routeDirectionLabel(line, false))
        assertEquals(R.string.route_westbound, routeDirectionLabel(line.reversed(), true))
    }

    @Test
    fun longitudeIsScaledAtHighLatitudesAndWrapsAcrossTheDateLine() {
        val line = listOf(GeoPoint(65.0, -150.0), GeoPoint(66.0, -148.0))
        assertEquals(R.string.route_northbound, routeDirectionLabel(line, false))
        assertEquals(R.string.route_southbound, routeDirectionLabel(line.reversed(), true))
        val crossing = listOf(GeoPoint(51.0, 179.0), GeoPoint(51.0, -179.0))
        assertEquals(R.string.route_eastbound, routeDirectionLabel(crossing, false))
    }

    @Test
    fun closedRouteUsesWalkingOrder() {
        val point = GeoPoint(40.0, -105.0)
        val loop = listOf(point, GeoPoint(41.0, -105.0), point)
        assertEquals(R.string.route_original_order, routeDirectionLabel(loop, false))
        assertEquals(R.string.route_reversed_order, routeDirectionLabel(loop.reversed(), true))
    }
}
