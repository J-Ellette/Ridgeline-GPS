/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import androidx.compose.ui.platform.LocalView
import android.view.ViewConfiguration
import android.view.HapticFeedbackConstants
import android.os.Looper
import android.os.Handler
import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.PointF
import android.location.LocationManager
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.LayerSelection
import com.jamesellette.trailmaster.core.model.MapLayers
import com.jamesellette.trailmaster.core.model.RouteDraft
import com.jamesellette.trailmaster.core.model.SteepRun
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import kotlin.math.hypot

/**
 * The route editor's map (Session 15): the draft's legs (routed solid; straight or waiting dashed) and
 * numbered waypoints. Tap the map to add a waypoint, drag one to move it, long-press one to delete it.
 */
@Composable
fun RouteEditorMap(
    draft: RouteDraft,
    selected: Int?,
    layers: LayerSelection?,
    onAdd: (GeoPoint) -> Unit,
    onMove: (Int, GeoPoint) -> Unit,
    onDelete: (Int) -> Unit,
    onSelect: (Int?) -> Unit,
    modifier: Modifier = Modifier,
    /** Draw mode (Session 15B): one finger sketches a line, handed to [onSketch] when it lifts. */
    drawing: Boolean = false,
    onSketch: (List<GeoPoint>) -> Unit = {},
    /** The route coloured by steepness in place of its legs (Session 16); null shows the legs. */
    steepness: List<SteepRun>? = null,
    /** A point picked on the elevation profile, marked on the line. */
    cursor: GeoPoint? = null,
    /** Where the difficult sections start (Session 16B), marked in red. */
    warnings: List<GeoPoint> = emptyList(),
    /** Bounds to show first (an existing route); null starts at the user's last known position. */
    initialBounds: BoundingBox? = null,
    /** Space at the top and bottom of the screen that overlays cover, so a fitted route isn't hidden. */
    topPaddingPx: Int = 0,
    bottomPaddingPx: Int = 0,
) {
    val controller = rememberTrailMapController()
    val style = controller.style
    val context = LocalContext.current
    val density = LocalDensity.current
    val appearance = TrailTheme.appearance
    val registeredUserMaps by MapLayers.userMaps.collectAsStateWithLifecycle()
    val styleJson = MapStyle.json(
        backgroundColor = MaterialTheme.colorScheme.surfaceContainer.toHex(),
        casingColor = "#FFFFFF",
        layers = remember(registeredUserMaps) { MapLayers.all },
        units = TrailTheme.units.unitSystem,
        palette = OutdoorsPalette.of(appearance.dark, appearance.highContrast),
        editor = true,
    )
    val initialCamera = remember {
        initialBounds?.let { CameraSnapshot(it.center.latitude, it.center.longitude, 12.0) }
            ?: lastKnown(context)?.let { CameraSnapshot(it.latitude, it.longitude, 13.0) }
    }
    // While a waypoint is being dragged, it's drawn where the finger is; the edit happens on release.
    var dragging by remember { mutableStateOf<Pair<Int, GeoPoint>?>(null) }
    val shown = dragging?.let { (i, p) -> if (i in draft.points.indices) draft.move(i, p) else draft } ?: draft
    val currentDraft by rememberUpdatedState(draft)
    val isDrawing by rememberUpdatedState(drawing)
    // The line being drawn, while the finger is down.
    var sketch by remember { mutableStateOf<List<GeoPoint>>(emptyList()) }
    val slopPx = with(density) { 28.dp.toPx() }

    LaunchedEffect(layers, style) {
        val selection = layers ?: return@LaunchedEffect
        if (style != null) controller.applyLayers(selection.copy(overlayIds = selection.overlayIds - MapLayers.HISTORIC.id))
    }
    LaunchedEffect(shown, selected, sketch, steepness, cursor, warnings, style) {
        if (style != null) {
            // While a waypoint is dragged the steepness no longer fits the line: show the legs.
            val runs = steepness.takeIf { dragging == null && sketch.isEmpty() }
            controller.setEditorGeoJson(legsGeoJson(shown, sketch, runs), pointsGeoJson(shown, selected, cursor, warnings))
        }
    }
    LaunchedEffect(initialBounds, style) {
        if (style != null && initialBounds != null) {
            controller.showBounds(initialBounds, with(density) { 48.dp.roundToPx() }, bottomPaddingPx, topPx = topPaddingPx)
        }
    }

    /** The waypoint under screen pixel [p], if one is within reach of a finger. */
    fun waypointAt(p: PointF): Int? = currentDraft.points.indices
        .mapNotNull { i -> controller.screenPoint(currentDraft.points[i])?.let { i to hypot((it.x - p.x).toDouble(), (it.y - p.y).toDouble()) } }
        .filter { it.second <= slopPx }
        .minByOrNull { it.second }?.first

    val view = LocalView.current
    val drag = remember {
        object : MapDragHandler {
            private val main = Handler(Looper.getMainLooper())
            private var downAt: PointF? = null
            private var moved = false
            private var sketching = false
            private var lastAt: PointF? = null

            // A finger held still on a waypoint deletes it (the map never sees this touch, so it can't).
            private val longPress = Runnable {
                val (i, _) = dragging ?: return@Runnable
                if (moved) return@Runnable
                dragging = null
                onSelect(null)
                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                onDelete(i)
            }

            override fun start(at: PointF): Boolean {
                if (isDrawing) {
                    val p = controller.geoPoint(at) ?: return false
                    sketching = true
                    lastAt = at
                    sketch = listOf(p)
                    return true
                }
                val i = waypointAt(at) ?: return false
                controller.geoPoint(at) ?: return false
                dragging = i to currentDraft.points[i]
                downAt = at
                moved = false
                onSelect(i)
                main.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                return true
            }

            override fun move(to: PointF) {
                if (sketching) {
                    val last = lastAt
                    // A point every few pixels is plenty; the line is simplified afterwards.
                    if (last == null || hypot((to.x - last.x).toDouble(), (to.y - last.y).toDouble()) >= SKETCH_STEP_PX) {
                        controller.geoPoint(to)?.let { sketch = sketch + it }
                        lastAt = to
                    }
                    return
                }
                val i = dragging?.first ?: return
                val down = downAt
                if (!moved && down != null && hypot((to.x - down.x).toDouble(), (to.y - down.y).toDouble()) > slopPx / 3) {
                    moved = true
                    main.removeCallbacks(longPress)
                }
                if (moved) controller.geoPoint(to)?.let { dragging = i to it }
            }

            override fun end(at: PointF) {
                if (sketching) {
                    sketching = false
                    val line = sketch + listOfNotNull(controller.geoPoint(at))
                    sketch = emptyList()
                    onSketch(line)
                    return
                }
                main.removeCallbacks(longPress)
                val (i, p) = dragging ?: return
                dragging = null
                onSelect(null)
                // A touch that didn't really move is a tap on the waypoint: leave it where it was.
                val start = controller.screenPoint(currentDraft.points.getOrNull(i) ?: return) ?: return
                if (hypot((start.x - at.x).toDouble(), (start.y - at.y).toDouble()) > slopPx / 3) onMove(i, p)
            }

            override fun cancel() {
                if (sketching) {
                    sketching = false
                    sketch = emptyList()
                    return
                }
                main.removeCallbacks(longPress)
                dragging = null
                onSelect(null)
            }
        }
    }

    TrailMap(
        controller = controller,
        styleJson = styleJson,
        initialCamera = initialCamera,
        onCameraIdle = {},
        modifier = modifier,
        onTap = { p ->
            if (waypointAt(p) == null) controller.geoPoint(p)?.let(onAdd)
            true
        },
        onLongPress = { p ->
            val i = waypointAt(p)
            if (i != null) onDelete(i)
            i != null
        },
        drag = drag,
    )
}

/** The legs as GeoJSON lines, each with its `source` (ROUTED, STRAIGHT or PLACEHOLDER), and any line being drawn (SKETCH). */
internal fun legsGeoJson(draft: RouteDraft, sketch: List<GeoPoint> = emptyList(), steepness: List<SteepRun>? = null): String = buildString {
    append("""{"type":"FeatureCollection","features":[""")
    if (steepness != null) {
        steepness.filter { it.points.size >= 2 }.forEachIndexed { i, run ->
            if (i > 0) append(',')
            append("""{"type":"Feature","properties":{"source":"STEEP","color":"""").append(run.steepness.color)
            append("""","leg":-1},"geometry":{"type":"LineString","coordinates":[""")
            run.points.forEachIndexed { j, p ->
                if (j > 0) append(',')
                append('[').append(p.longitude).append(',').append(p.latitude).append(']')
            }
            append("]}}")
        }
        append("]}")
        return@buildString
    }
    if (sketch.size >= 2) {
        append("""{"type":"Feature","properties":{"source":"SKETCH","leg":-1},"geometry":{"type":"LineString","coordinates":[""")
        sketch.forEachIndexed { j, p ->
            if (j > 0) append(',')
            append('[').append(p.longitude).append(',').append(p.latitude).append(']')
        }
        append("]}}")
        if (draft.legs.isNotEmpty()) append(',')
    }
    draft.legs.forEachIndexed { i, leg ->
        if (i > 0) append(',')
        append("""{"type":"Feature","properties":{"source":"""").append(leg.source.name)
        append("""","leg":""").append(i).append("""},"geometry":{"type":"LineString","coordinates":[""")
        leg.points.forEachIndexed { j, p ->
            if (j > 0) append(',')
            append('[').append(p.longitude).append(',').append(p.latitude).append(']')
        }
        append("]}}")
    }
    append("]}")
}

/**
 * The waypoints as GeoJSON points: `n` is the label (S for the start, its number otherwise), `end` marks
 * start and finish, `selected` the one being dragged (or the profile cursor), `warn` a difficult section.
 */
internal fun pointsGeoJson(draft: RouteDraft, selected: Int?, cursor: GeoPoint? = null, warnings: List<GeoPoint> = emptyList()): String {
    fun feature(p: GeoPoint, label: String, end: Boolean, isSelected: Boolean, warn: Boolean) =
        """{"type":"Feature","properties":{"n":"$label","end":$end,"selected":$isSelected,"warn":$warn},""" +
            """"geometry":{"type":"Point","coordinates":[${p.longitude},${p.latitude}]}}"""
    val features = buildList {
        // Warnings first, so the waypoints draw over them.
        warnings.forEach { add(feature(it, "!", end = false, isSelected = false, warn = true)) }
        cursor?.let { add(feature(it, "", end = false, isSelected = true, warn = false)) }
        draft.points.forEachIndexed { i, p ->
            val end = i == 0 || (i == draft.points.lastIndex && draft.points.size > 1)
            val label = when {
                i == 0 -> "S"
                i == draft.points.lastIndex -> "F"
                else -> i.toString()
            }
            add(feature(p, label, end, i == selected, warn = false))
        }
    }
    return """{"type":"FeatureCollection","features":[${features.joinToString(",")}]}"""
}

@SuppressLint("MissingPermission")
private fun lastKnown(context: Context): GeoPoint? {
    val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    if (!granted) return null
    val lm = context.getSystemService(LocationManager::class.java) ?: return null
    return lm.getProviders(true).mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
        .maxByOrNull { it.time }?.let { GeoPoint(it.latitude, it.longitude) }
}

private const val SKETCH_STEP_PX = 6.0

private fun Color.toHex(): String = "#%06X".format(0xFFFFFF and toArgb())
