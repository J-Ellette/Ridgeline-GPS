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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jamesellette.trailmaster.core.model.FixQuality
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.LayerSelection
import com.jamesellette.trailmaster.core.model.MapLayers
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme

/**
 * The Record tab's map (Session 18A): the track so far, segment by segment, with a grey line across
 * each gap (a pause, lost signal, a restart), and the position coloured by how good the fix is: blue,
 * amber when it's poor, grey when it's gone, so a lost fix never looks like a confident position.
 */
@Composable
fun RecordingMap(
    segments: List<List<GeoPoint>>,
    position: GeoPoint?,
    quality: FixQuality,
    layers: LayerSelection?,
    follow: Boolean,
    modifier: Modifier = Modifier,
    /** Field markers dropped so far (Session 18B), as labelled pins. */
    markers: List<Pair<GeoPoint, String>> = emptyList(),
    /** The line being followed (Session 20A). */
    followLine: List<GeoPoint> = emptyList(),
    /** Gaps in a retraced track (Session 23H), drawn dashed across. */
    followGaps: List<com.jamesellette.trailmaster.core.model.TrackGap> = emptyList(),
    /** Off route or heading for a point: a dashed line from the position to where to go. */
    wayTo: GeoPoint? = null,
    /** A point being headed for, as a labelled pin. */
    target: Pair<GeoPoint, String>? = null,
) {
    val controller = rememberTrailMapController()
    val style = controller.style
    val appearance = TrailTheme.appearance
    val registeredUserMaps by MapLayers.userMaps.collectAsStateWithLifecycle()
    val styleJson = MapStyle.json(
        backgroundColor = "#%06X".format(0xFFFFFF and MaterialTheme.colorScheme.surfaceContainer.toArgb()),
        casingColor = "#FFFFFF",
        layers = remember(registeredUserMaps) { MapLayers.all },
        units = TrailTheme.units.unitSystem,
        palette = OutdoorsPalette.of(appearance.dark, appearance.highContrast),
        follow = true,
    )
    val initialCamera = remember { position?.let { CameraSnapshot(it.latitude, it.longitude, 15.0) } }

    LaunchedEffect(layers, style) {
        val selection = layers ?: return@LaunchedEffect
        if (style != null) controller.applyLayers(selection.copy(overlayIds = selection.overlayIds - MapLayers.HISTORIC.id))
    }
    LaunchedEffect(segments, style) {
        if (style != null) controller.setSelectedGeoJson(trackGeoJson(segments))
    }
    LaunchedEffect(followLine, followGaps, wayTo, position, style) {
        if (style != null) controller.setFollowGeoJson(followGeoJson(followLine, position?.let { p -> wayTo?.let { p to it } }, followGaps))
    }
    LaunchedEffect(position, quality, markers, target, style) {
        if (style == null) return@LaunchedEffect
        val color = when (quality) {
            FixQuality.GOOD -> GOOD_COLOR
            FixQuality.POOR -> POOR_COLOR
            FixQuality.NONE -> NONE_COLOR
        }
        controller.setMarkersGeoJson(recordingMarkersGeoJson(markers, position, color, target))
        if (follow && position != null) controller.showPoint(position, controller.snapshot()?.zoom?.coerceAtLeast(13.0) ?: 15.0)
    }

    TrailMap(controller = controller, styleJson = styleJson, initialCamera = initialCamera, onCameraIdle = {}, modifier = modifier)
}

private const val TRACK_COLOR = "#E65100"
private const val GAP_COLOR = "#9E9E9E"
private const val GOOD_COLOR = "#1565C0"
private const val POOR_COLOR = "#F9A825"
private const val NONE_COLOR = "#9E9E9E"

/** The segments in the track colour, and a grey line across each gap between them. */
internal fun trackGeoJson(segments: List<List<GeoPoint>>): String {
    fun line(points: List<GeoPoint>, color: String) =
        """{"type":"Feature","properties":{"color":"$color","halo":"#FFFFFF"},"geometry":{"type":"LineString","coordinates":[""" +
            points.joinToString(",") { "[${it.longitude},${it.latitude}]" } + "]}}"
    val features = buildList {
        segments.filter { it.isNotEmpty() }.zipWithNext { a, b -> add(line(listOf(a.last(), b.first()), GAP_COLOR)) }
        segments.filter { it.size >= 2 }.forEach { add(line(it, TRACK_COLOR)) }
    }
    return """{"type":"FeatureCollection","features":[${features.joinToString(",")}]}"""
}

/** Field markers in purple with their labels, then the position on top. */
internal fun recordingMarkersGeoJson(markers: List<Pair<GeoPoint, String>>, position: GeoPoint?, positionColor: String, target: Pair<GeoPoint, String>? = null): String {
    fun point(p: GeoPoint, properties: String) =
        """{"type":"Feature","properties":{$properties},"geometry":{"type":"Point","coordinates":[${p.longitude},${p.latitude}]}}"""
    val features = markers.map { (p, label) -> point(p, """"color":"$FIELD_MARKER_COLOR","label":${jsonString(label)}""") } +
        listOfNotNull(target?.let { (p, label) -> point(p, """"color":"${MapStyle.FOLLOW_COLOR}","label":${jsonString(label)}""") }) +
        listOfNotNull(position?.let { point(it, """"color":"$positionColor"""") })
    return """{"type":"FeatureCollection","features":[${features.joinToString(",")}]}"""
}

/** Field markers' colour (Session 18B), apart from the track and the position. */
const val FIELD_MARKER_COLOR = "#6A1B9A"

/**
 * The followed line, and a dashed line from the position to where to go ([way]: from, to). A retraced
 * track's [gaps] (Session 23H) are drawn as their own dashed stretches between the recorded pieces.
 */
internal fun followGeoJson(line: List<GeoPoint>, way: Pair<GeoPoint, GeoPoint>?, gaps: List<com.jamesellette.trailmaster.core.model.TrackGap> = emptyList()): String {
    fun coords(points: List<GeoPoint>) = points.joinToString(",") { "[${it.longitude},${it.latitude}]" }
    val (pieces, gapLines) = com.jamesellette.trailmaster.core.model.Retrace.split(line, gaps)
    val features = buildList {
        pieces.filter { it.size >= 2 }.forEach { add("""{"type":"Feature","properties":{},"geometry":{"type":"LineString","coordinates":[${coords(it)}]}}""") }
        gapLines.forEach { add("""{"type":"Feature","properties":{"gap":true},"geometry":{"type":"LineString","coordinates":[${coords(it)}]}}""") }
        way?.let { (a, b) -> add("""{"type":"Feature","properties":{"dash":true},"geometry":{"type":"LineString","coordinates":[${coords(listOf(a, b))}]}}""") }
    }
    return """{"type":"FeatureCollection","features":[${features.joinToString(",")}]}"""
}
