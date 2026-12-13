/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.wear

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import com.jamesellette.trailmaster.core.model.Compass
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.PolylineCodec
import com.jamesellette.trailmaster.core.model.UnitFormatter
import com.jamesellette.trailmaster.core.watch.WatchGps
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt

/** How far it is from the middle to the edge, at each zoom. */
private val RADII = listOf(100.0, 250.0, 500.0, 1_000.0, 2_500.0, 5_000.0, 10_000.0)
private const val START_ZOOM = 2

/** Bezel turns this far (pixels of scroll) make one zoom step. */
private const val ROTARY_STEP = 60f

private val LineColor = Color(0xFFFFB74D)
private val TrackColor = Color(0xFF9AD4A1)
private val PlaceColor = Color(0xFFE2E3DD)

/**
 * The map (Session 24C): the line being followed, the track walked and the places on the way, drawn round
 * the phone's position. North up, or tap for the way the watch faces up. Turn the bezel or tap − and + to zoom.
 * The shapes come from the phone, and stay while it's out of reach. Under them, the Outdoors map drawn on the
 * phone (Session 24F), asked for only while this page is on screen, unless it's turned off in the phone's settings.
 */
@Composable
internal fun MapPage(view: HikeView, on: Boolean) {
    val state = view.state
    val map = view.map
    val units = remember(state.units) { UnitFormatter(state.units) }
    val line = remember(map?.key) { map?.line?.let(PolylineCodec::decodeParts).orEmpty() }
    val track = remember(map?.key) { map?.track?.let(PolylineCodec::decodeParts).orEmpty() }
    val here = view.trail.lastOrNull() ?: state.latitude?.let { lat -> state.longitude?.let { GeoPoint(lat, it) } }
    val centre = here ?: line.firstOrNull()?.firstOrNull() ?: track.lastOrNull()?.lastOrNull()

    var zoom by rememberSaveable { mutableIntStateOf(START_ZOOM) }
    var headingUp by rememberSaveable { mutableStateOf(false) }
    var turned by remember { mutableFloatStateOf(0f) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(on) { if (on) runCatching { focus.requestFocus() } }

    val magnetic = rememberMagneticHeading(LocalContext.current, on)
    val heading = magnetic?.let { Compass.magneticToTrue(it, state.declination ?: 0.0) }
    val rotation = if (headingUp && heading != null) -heading.toFloat() else 0f
    val radius = RADII[zoom]
    val measurer = rememberTextMeasurer()
    val placeStyle = TextStyle(color = PlaceColor, fontSize = 11.sp)
    val northColor = MaterialTheme.colorScheme.error
    val described = stringResource(R.string.map_described, units.distance(radius).toString())
    val picture = view.picture
    val link = LocalContext.current.wearApp.phone
    val screen = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current.density
    LaunchedEffect(on, centre, radius, state.mapPicture) {
        if (on && centre != null) link.wantPicture(centre, radius, maxOf(screen.width, screen.height), density)
    }

    ScreenScaffold(timeText = {}) {
        Box(
            Modifier.fillMaxSize()
                .onRotaryScrollEvent {
                    turned += it.verticalScrollPixels
                    if (abs(turned) >= ROTARY_STEP) {
                        zoom = (zoom + if (turned > 0) 1 else -1).coerceIn(0, RADII.lastIndex)
                        turned = 0f
                    }
                    true
                }
                .focusRequester(focus)
                .focusable()
                .clickable { headingUp = !headingUp },
        ) {
            if (centre == null) {
                Text(
                    stringResource(R.string.map_waiting),
                    Modifier.align(Alignment.Center).padding(24.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                )
            } else {
                Canvas(Modifier.fillMaxSize().semantics { contentDescription = described }) {
                    val project = Projection(centre, radius, size.minDimension / 2f, center)
                    rotate(rotation) {
                        if (picture != null) {
                            val corner = project(GeoPoint(picture.header.north, picture.header.west))
                            val far = project(GeoPoint(picture.header.south, picture.header.east))
                            drawImage(
                                picture.image,
                                dstOffset = IntOffset(corner.x.roundToInt(), corner.y.roundToInt()),
                                dstSize = IntSize((far.x - corner.x).roundToInt(), (far.y - corner.y).roundToInt()),
                                filterQuality = FilterQuality.Low,
                            )
                        }
                        // The track under the line, wider, so the way to go shows on top even where it was walked.
                        for (part in track) drawLine(part, project, TrackColor, 6.dp.toPx())
                        drawLine(view.trail, project, TrackColor, 6.dp.toPx())
                        // Over the map, outlined so it stands out from the trails.
                        for (part in line) drawLine(part, project, LineColor, 3.dp.toPx(), outlined = picture != null)
                        var labels = 0
                        for (place in map?.places.orEmpty()) {
                            val at = project(GeoPoint(place.latitude, place.longitude))
                            if (hypot(at.x - center.x, at.y - center.y) > size.minDimension / 2f) continue
                            drawCircle(Color.Black, 5.dp.toPx(), at)
                            drawCircle(PlaceColor, 3.5.dp.toPx(), at)
                            if (labels < MAX_LABELS && place.name.isNotBlank()) {
                                labels++
                                // Labels stay upright when the map turns.
                                rotate(-rotation, at) {
                                    drawText(measurer, place.name.take(LABEL_CHARACTERS), Offset(at.x + 6.dp.toPx(), at.y - 7.dp.toPx()), placeStyle)
                                }
                            }
                        }
                        // North, at the edge.
                        val northAt = Offset(center.x, center.y - size.minDimension / 2f + 10.dp.toPx())
                        rotate(-rotation, northAt) {
                            drawText(measurer, "N", Offset(northAt.x - 4.dp.toPx(), northAt.y - 8.dp.toPx()), TextStyle(color = northColor, fontSize = 13.sp))
                        }
                    }
                    if (here != null) you(project(here), if (headingUp) 0f else heading?.toFloat())
                }
            }
            // How far to the edge (and the map's credit), and zoom buttons for watches without a bezel.
            Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    stringResource(R.string.map_to_edge, units.distance(radius).toString()),
                    Modifier.background(Color(0xAA000000)).padding(horizontal = 4.dp),
                    style = MaterialTheme.typography.labelSmall,
                )
                if (picture != null) {
                    Text(stringResource(R.string.map_credit), color = PlaceColor, fontSize = 8.sp)
                }
            }
            Zoom("−", Modifier.align(Alignment.CenterStart).padding(start = 4.dp)) { zoom = (zoom + 1).coerceAtMost(RADII.lastIndex) }
            Zoom("+", Modifier.align(Alignment.CenterEnd).padding(end = 4.dp)) { zoom = (zoom - 1).coerceAtLeast(0) }
            val warning = when {
                map == null && centre != null -> R.string.map_loading
                state.gps == WatchGps.OFF -> R.string.gps_off
                state.gps == WatchGps.NONE -> R.string.gps_none
                picture == null && view.pictureMissing -> R.string.map_not_downloaded
                else -> null
            }
            if (warning != null) {
                Text(
                    stringResource(warning),
                    Modifier.align(Alignment.TopCenter).padding(top = 22.dp, start = 36.dp, end = 36.dp).background(Color(0xAA000000)).padding(horizontal = 4.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun Zoom(label: String, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.size(30.dp).clip(CircleShape).background(Color(0xCC262D26)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(label, style = MaterialTheme.typography.titleMedium) }
}

/** Metres east and north of [centre], scaled so [radius] metres reach [pixels] from [middle]. Flat is fine at these sizes. */
private class Projection(private val centre: GeoPoint, radius: Double, pixels: Float, private val middle: Offset) {
    private val perMeter = pixels / radius
    private val metersPerLon = 111_320.0 * cos(Math.toRadians(centre.latitude))

    operator fun invoke(p: GeoPoint) = Offset(
        middle.x + ((p.longitude - centre.longitude) * metersPerLon * perMeter).toFloat(),
        middle.y - ((p.latitude - centre.latitude) * 110_574.0 * perMeter).toFloat(),
    )
}

private fun DrawScope.drawLine(points: List<GeoPoint>, project: Projection, color: Color, width: Float, outlined: Boolean = true) {
    if (points.size < 2) return
    val path = Path()
    points.forEachIndexed { i, p ->
        val at = project(p)
        if (i == 0) path.moveTo(at.x, at.y) else path.lineTo(at.x, at.y)
    }
    if (outlined) drawPath(path, Color.Black, style = Stroke(width + 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(path, color, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** Where you are; with [facing] (degrees on screen), a point the way the watch faces. */
private fun DrawScope.you(at: Offset, facing: Float?) {
    if (facing != null) {
        rotate(facing, at) {
            val path = Path().apply {
                moveTo(at.x, at.y - 15.dp.toPx())
                lineTo(at.x + 7.dp.toPx(), at.y - 3.dp.toPx())
                lineTo(at.x - 7.dp.toPx(), at.y - 3.dp.toPx())
                close()
            }
            drawPath(path, Color.White)
        }
    }
    drawCircle(Color.White, 8.dp.toPx(), at)
    drawCircle(Color(0xFF1E88E5), 6.dp.toPx(), at)
}

private const val MAX_LABELS = 4
private const val LABEL_CHARACTERS = 16
