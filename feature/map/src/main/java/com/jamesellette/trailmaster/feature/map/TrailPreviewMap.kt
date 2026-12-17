/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.HistoricSheet
import com.jamesellette.trailmaster.core.model.LayerSelection
import com.jamesellette.trailmaster.core.model.MapLayers
import com.jamesellette.trailmaster.core.model.Trail
import com.jamesellette.trailmaster.core.ui.component.color
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme

/** The trail's start on its page's map. */
private const val START_COLOR = "#2E7D32"

/** A long-distance route's line: the flyover orange's darker cousin, apart from difficulty colours. */
private const val ROUTE_LINE_COLOR = "#C2410C"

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
    /** Stretches missing a download (Session 20B's readiness check), in amber over the trail. */
    gaps: List<List<GeoPoint>> = emptyList(),
) {
    val trailColor = trail.difficulty.color.toHex()
    val json = remember(trail, gaps) {
        if (gaps.isEmpty()) trailsGeoJson(listOf(trail)) { trailColor }
        else coloredLinesGeoJson(listOf(trail.geometry to trailColor) + gaps.filter { it.size >= 2 }.map { it to MISSING_DATA_COLOR })
    }
    PreviewMap(
        linesJson = json,
        bounds = trail.bounds,
        markers = listOfNotNull(trail.start to START_COLOR, cursor?.let { it to MapStyle.ROUTE_COLOR }).map { (p, c) -> PreviewMarker(p, c) },
        layers = layers,
        modifier = modifier,
    )
}

/**
 * A still map of a long-distance route, framed on [focus] (a stage, or the whole route), with that
 * stage's start and end marked and [cursor] from the profile.
 */
@Composable
fun RoutePreviewMap(
    line: List<GeoPoint>,
    focus: BoundingBox,
    focusEnds: Pair<GeoPoint, GeoPoint>?,
    cursor: GeoPoint?,
    layers: LayerSelection?,
    modifier: Modifier = Modifier,
    /** Alternates and other lines drawn over the route in their own colours (Session 17C). */
    extraLines: List<Pair<List<GeoPoint>, String>> = emptyList(),
    /** Points in their own colours (resupply towns). */
    extraMarkers: List<Pair<GeoPoint, String>> = emptyList(),
) {
    val json = remember(line, extraLines) {
        if (extraLines.isEmpty()) lineGeoJson(line, ROUTE_LINE_COLOR) else coloredLinesGeoJson(listOf(line to ROUTE_LINE_COLOR) + extraLines.filter { it.first.size >= 2 })
    }
    PreviewMap(
        linesJson = json,
        bounds = focus,
        markers = (extraMarkers + listOfNotNull(
            focusEnds?.first?.let { it to START_COLOR },
            focusEnds?.second?.let { it to ROUTE_LINE_COLOR },
            cursor?.let { it to MapStyle.ROUTE_COLOR },
        )).map { (p, c) -> PreviewMarker(p, c) },
        layers = layers,
        modifier = modifier,
    )
}

/**
 * A still map of a file's or a saved route's lines and waypoints (import preview, route pages),
 * framed on all of them.
 */
@Composable
fun LinesPreviewMap(
    lines: List<List<GeoPoint>>,
    points: List<GeoPoint>,
    layers: LayerSelection?,
    modifier: Modifier = Modifier,
    cursor: GeoPoint? = null,
    /** Stretches drawn in their own colours in place of [lines] (the steepness view, Session 16). */
    colored: List<Pair<List<GeoPoint>, String>>? = null,
    /** Where difficult sections start (Session 16B), marked in red. */
    warnings: List<GeoPoint> = emptyList(),
    /** Labelled pins (a recording's field markers, Session 18B), in purple with their text. */
    labelled: List<Pair<GeoPoint, String>> = emptyList(),
    /** Stretches missing a download (Session 20B's readiness check), in amber over the line. */
    gaps: List<List<GeoPoint>> = emptyList(),
    /** Where a hike's photos were taken (Session 23G), numbered as on the page. */
    photos: List<Pair<GeoPoint, String>> = emptyList(),
    /** A meeting point (a group hike's regroup point, Session X4), in orange with its text. */
    meeting: Pair<GeoPoint, String>? = null,
) {
    // Labelled pins and the meeting point are framed too, so a group member off the route stays in view.
    val all = lines.flatten() + points + labelled.map { it.first } + listOfNotNull(meeting?.first)
    val bounds = remember(lines, points, labelled, meeting) { BoundingBox.of(all) ?: BoundingBox(24.5, -125.0, 49.5, -66.9) }
    val json = remember(lines, colored, gaps) {
        val shownGaps = gaps.filter { it.size >= 2 }.map { it to MISSING_DATA_COLOR }
        when {
            colored != null -> coloredLinesGeoJson(colored.filter { (l, _) -> l.size >= 2 } + shownGaps)
            shownGaps.isNotEmpty() -> coloredLinesGeoJson(lines.filter { it.size >= 2 }.map { it to ROUTE_LINE_COLOR } + shownGaps)
            else -> multiLineGeoJson(lines.filter { it.size >= 2 }, ROUTE_LINE_COLOR)
        }
    }
    PreviewMap(
        linesJson = json,
        bounds = bounds,
        markers = warnings.map { PreviewMarker(it, WARNING_COLOR) } + points.map { PreviewMarker(it, START_COLOR) } +
            labelled.map { (p, label) -> PreviewMarker(p, FIELD_MARKER_COLOR, label) } +
            photos.map { (p, label) -> PreviewMarker(p, PHOTO_COLOR, label) } +
            listOfNotNull(meeting?.let { (p, label) -> PreviewMarker(p, MEETING_COLOR, label) }) +
            listOfNotNull(cursor?.let { PreviewMarker(it, MapStyle.ROUTE_COLOR) }),
        layers = layers,
        modifier = modifier,
    )
}

/**
 * A still map of a historic journey (Session 23C): its line in sepia, solid, dashed or dotted by how sure
 * it is, each placed stop numbered as on the page, and [highlight] (a stop picked on the page) in blue.
 * Framed on [focus], a section or the whole journey.
 */
@Composable
fun HistoricMap(
    segments: List<Pair<List<GeoPoint>, String>>,
    stops: List<Pair<GeoPoint, String>>,
    focus: BoundingBox,
    layers: LayerSelection?,
    modifier: Modifier = Modifier,
    highlight: GeoPoint? = null,
) {
    val json = remember(segments) { tieredLinesGeoJson(segments) }
    PreviewMap(
        linesJson = EMPTY_COLLECTION,
        bounds = focus,
        markers = stops.map { (p, label) -> PreviewMarker(p, MapStyle.HISTORIC_COLOR, label) } +
            listOfNotNull(highlight?.let { PreviewMarker(it, MapStyle.ROUTE_COLOR) }),
        layers = layers,
        modifier = modifier,
        historicJson = json,
    )
}

/**
 * A journey's live map (Session 23G): pan and zoom along the historic line, and with [compare] on, the
 * old topo maps left of a divider and today's map right of it (the same compare as the Explore map).
 */
@Composable
fun HistoricJourneyMap(
    segments: List<Pair<List<GeoPoint>, String>>,
    stops: List<Pair<GeoPoint, String>>,
    focus: BoundingBox,
    layers: LayerSelection?,
    compare: Boolean,
    sheets: List<HistoricSheet>,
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
        historic = true,
    )
    val json = remember(segments) { tieredLinesGeoJson(segments) }
    val markers = remember(stops) { markersGeoJson(stops.map { (p, label) -> PreviewMarker(p, MapStyle.HISTORIC_COLOR, label) }) }
    val initialCamera = remember { CameraSnapshot(focus.center.latitude, focus.center.longitude, 10.0) }

    LaunchedEffect(layers, style) {
        val selection = layers ?: return@LaunchedEffect
        if (style != null) controller.applyLayers(selection.copy(overlayIds = selection.overlayIds - MapLayers.HISTORIC.id))
    }
    LaunchedEffect(style) {
        if (style != null) controller.showBounds(focus, with(density) { 48.dp.roundToPx() })
    }
    LaunchedEffect(json, style) { if (style != null) controller.setHistoricGeoJson(json) }
    LaunchedEffect(markers, style) { if (style != null) controller.setMarkersGeoJson(markers) }

    Box(modifier) {
        TrailMap(
            controller = controller,
            styleJson = styleJson,
            initialCamera = initialCamera,
            onCameraIdle = {},
            modifier = Modifier.fillMaxSize(),
        )
        if (compare && style != null) HistoricCompare(main = controller, sheets = sheets, modifier = Modifier.fillMaxSize())
    }
}

private const val EMPTY_COLLECTION = """{"type":"FeatureCollection","features":[]}"""

/** A hike's photo pins (Session 23G). */
const val PHOTO_COLOR = "#00838F"

/** A group hike's regroup point (Session X4). */
const val MEETING_COLOR = "#E65100"

/** Lines with a `tier` each, for the historic layers. */
internal fun tieredLinesGeoJson(lines: List<Pair<List<GeoPoint>, String>>): String = buildString {
    append("""{"type":"FeatureCollection","features":[""")
    lines.filter { it.first.size >= 2 }.forEachIndexed { i, (line, tier) ->
        if (i > 0) append(',')
        append("""{"type":"Feature","properties":{"tier":""").append(jsonString(tier))
        append("""},"geometry":{"type":"LineString","coordinates":[""")
        line.forEachIndexed { j, p ->
            if (j > 0) append(',')
            append('[').append(p.longitude).append(',').append(p.latitude).append(']')
        }
        append("]}}")
    }
    append("]}")
}

private fun coloredLinesGeoJson(lines: List<Pair<List<GeoPoint>, String>>): String = buildString {
    append("""{"type":"FeatureCollection","features":[""")
    lines.forEachIndexed { i, (line, color) ->
        if (i > 0) append(',')
        append("""{"type":"Feature","properties":{"halo":"#FFFFFF","color":""").append(jsonString(color))
        append("""},"geometry":{"type":"LineString","coordinates":[""")
        line.forEachIndexed { j, p ->
            if (j > 0) append(',')
            append('[').append(p.longitude).append(',').append(p.latitude).append(']')
        }
        append("]}}")
    }
    append("]}")
}

private fun multiLineGeoJson(lines: List<List<GeoPoint>>, color: String): String = buildString {
    append("""{"type":"FeatureCollection","features":[{"type":"Feature","properties":{"color":""").append(jsonString(color))
    append("""},"geometry":{"type":"MultiLineString","coordinates":[""")
    lines.forEachIndexed { i, line ->
        if (i > 0) append(',')
        append('[')
        line.forEachIndexed { j, p ->
            if (j > 0) append(',')
            append('[').append(p.longitude).append(',').append(p.latitude).append(']')
        }
        append(']')
    }
    append("]}}]}")
}

@Composable
private fun PreviewMap(
    linesJson: String,
    bounds: BoundingBox,
    markers: List<PreviewMarker>,
    layers: LayerSelection?,
    modifier: Modifier,
    /** A historic journey's tiered line (Session 23C), drawn by its own layers. */
    historicJson: String? = null,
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
        historic = historicJson != null,
    )
    val initialCamera = remember { CameraSnapshot(bounds.center.latitude, bounds.center.longitude, 12.0) }

    LaunchedEffect(layers, style) {
        val selection = layers ?: return@LaunchedEffect
        // The historic overlay needs its compare divider, which a still map hasn't got.
        if (style != null) controller.applyLayers(selection.copy(overlayIds = selection.overlayIds - MapLayers.HISTORIC.id))
    }
    LaunchedEffect(linesJson, style) {
        if (style != null) controller.setSelectedGeoJson(linesJson)
    }
    LaunchedEffect(bounds, style) {
        if (style != null) controller.showBounds(bounds, with(density) { 32.dp.roundToPx() })
    }
    LaunchedEffect(historicJson, style) {
        if (style != null && historicJson != null) controller.setHistoricGeoJson(historicJson)
    }
    LaunchedEffect(markers, style) {
        if (style != null) controller.setMarkersGeoJson(markersGeoJson(markers))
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

private fun lineGeoJson(line: List<GeoPoint>, color: String): String = buildString {
    append("""{"type":"FeatureCollection","features":[{"type":"Feature","properties":{"color":""").append(jsonString(color))
    append("""},"geometry":{"type":"LineString","coordinates":[""")
    line.forEachIndexed { i, p ->
        if (i > 0) append(',')
        append('[').append(p.longitude).append(',').append(p.latitude).append(']')
    }
    append("]}}]}")
}

private data class PreviewMarker(val point: GeoPoint, val color: String, val label: String? = null)

private fun markersGeoJson(points: List<PreviewMarker>): String = buildString {
    append("""{"type":"FeatureCollection","features":[""")
    points.forEachIndexed { i, (p, color, label) ->
        if (i > 0) append(',')
        append("""{"type":"Feature","properties":{"color":""").append(jsonString(color))
        label?.let { append(""","label":""").append(jsonString(it)) }
        append("""},"geometry":{"type":"Point","coordinates":[""").append(p.longitude).append(',').append(p.latitude).append("]}}")
    }
    append("]}")
}

private fun Color.toHex(): String = "#%06X".format(0xFFFFFF and toArgb())
