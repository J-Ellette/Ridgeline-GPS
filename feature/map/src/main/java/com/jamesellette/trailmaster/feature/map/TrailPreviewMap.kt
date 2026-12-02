/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.LayerSelection
import com.jamesellette.trailmaster.core.model.MapLayers
import com.jamesellette.trailmaster.core.model.Trail
import com.jamesellette.trailmaster.core.ui.component.color
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme

/** The trail's start on its page's map. */
private const val START_COLOR = "#2E7D32"

/**
 * A still map of one trail for its page: the trail highlighted on the user's chosen layers, its
 * start marked, and [cursor] (a point picked on the elevation profile) if there is one. It doesn't
 * pan or zoom, so it scrolls with the page.
 */
@Composable
fun TrailPreviewMap(
    trail: Trail,
    layers: LayerSelection?,
    cursor: GeoPoint?,
    modifier: Modifier = Modifier,
) {
    val controller = rememberTrailMapController()
    val style = controller.style
    val density = LocalDensity.current
    val appearance = TrailTheme.appearance
    val styleJson = MapStyle.json(
        backgroundColor = MaterialTheme.colorScheme.surfaceContainer.toHex(),
        casingColor = "#FFFFFF",
        units = TrailTheme.units.unitSystem,
        palette = OutdoorsPalette.of(appearance.dark, appearance.highContrast),
    )
    val initialCamera = remember(trail.id) { CameraSnapshot(trail.bounds.center.latitude, trail.bounds.center.longitude, 12.0) }
    val trailColor = trail.difficulty.color.toHex()

    LaunchedEffect(layers, style) {
        val selection = layers ?: return@LaunchedEffect
        // The historic overlay needs its compare divider, which a still map hasn't got.
        if (style != null) controller.applyLayers(selection.copy(overlayIds = selection.overlayIds - MapLayers.HISTORIC.id))
    }
    LaunchedEffect(trail, style, trailColor) {
        if (style == null) return@LaunchedEffect
        controller.setSelectedGeoJson(trailsGeoJson(listOf(trail)) { trailColor })
        controller.showBounds(trail.bounds, with(density) { 32.dp.roundToPx() })
    }
    LaunchedEffect(trail.start, cursor, style) {
        if (style != null) controller.setMarkersGeoJson(markersGeoJson(listOfNotNull(trail.start to START_COLOR, cursor?.let { it to MapStyle.ROUTE_COLOR })))
    }

    TrailMap(
        controller = controller,
        styleJson = styleJson,
        initialCamera = initialCamera,
        onCameraIdle = {},
        modifier = modifier,
        overlay = true,
    )
}

private fun markersGeoJson(points: List<Pair<GeoPoint, String>>): String = buildString {
    append("""{"type":"FeatureCollection","features":[""")
    points.forEachIndexed { i, (p, color) ->
        if (i > 0) append(',')
        append("""{"type":"Feature","properties":{"color":""").append(jsonString(color))
        append("""},"geometry":{"type":"Point","coordinates":[""").append(p.longitude).append(',').append(p.latitude).append("]}}")
    }
    append("]}")
}

private fun Color.toHex(): String = "#%06X".format(0xFFFFFF and toArgb())
