/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

fun panelGripTag(tag: String) = "$tag:grip"
const val ZOOM_SLIDER_TAG = "map:zoom"
const val ZOOM_IN_TAG = "map:zoom:in"
const val ZOOM_OUT_TAG = "map:zoom:out"

/** See-through, so the map shows behind the Explore panels (Session 23C3). */
@Composable
internal fun panelColor() = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.72f)

private val GRIP_WIDTH = 22.dp
private val GRIP_HEIGHT = 48.dp
private val PANEL_FLING = 500.dp // per second

/**
 * A panel on the left of the Explore map that slides almost off the screen (Session 23C3), leaving a
 * grip with an arrow: tap the grip or drag it (or, with [dragBody], the panel itself) to slide it away or
 * back. [edgeInset] is how far the panel sits from the screen's left edge, so a hidden panel leaves only
 * the grip, a few dp in. The grip is kept out of Android's Back gesture, which also starts at the left edge.
 */
@Composable
internal fun SlideAwayPanel(
    hidden: Boolean,
    onHidden: (Boolean) -> Unit,
    showLabel: String,
    hideLabel: String,
    tag: String,
    edgeInset: Dp,
    modifier: Modifier = Modifier,
    dragBody: Boolean = true,
    /** On the right edge (the zoom slider): slides right, with the grip on its left. */
    fromRight: Boolean = false,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    var width by remember { mutableIntStateOf(0) }
    val sign = if (fromRight) 1f else -1f
    val hiddenOffset = with(density) { sign * (width + edgeInset.toPx() - 4.dp.toPx()) }
    val low = minOf(0f, hiddenOffset)
    val high = maxOf(0f, hiddenOffset)
    val offset = remember { Animatable(0f) }
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(hidden, width) {
        if (width == 0) return@LaunchedEffect
        val to = if (hidden) hiddenOffset else 0f
        // The saved position at launch is put straight there; a change after that slides.
        if (first) offset.snapTo(to) else offset.animateTo(to)
        first = false
    }
    val flingPx = with(density) { PANEL_FLING.toPx() }
    val drag = rememberDraggableState { d -> scope.launch { offset.snapTo((offset.value + d).coerceIn(low, high)) } }
    val dragModifier = Modifier.draggable(
        drag,
        Orientation.Horizontal,
        onDragStopped = { v ->
            val hide = if (abs(v) >= flingPx) v * sign > 0 else abs(offset.value) > abs(hiddenOffset) / 2
            if (hide != hidden) onHidden(hide) else offset.animateTo(if (hidden) hiddenOffset else 0f)
        },
    )
    // 0 shown, 1 hidden: the panel fades as it goes, so no sliver is left beside the grip.
    val gone = if (hiddenOffset != 0f) (offset.value / hiddenOffset).coerceIn(0f, 1f) else 0f
    Row(
        modifier.offset { IntOffset(offset.value.roundToInt(), 0) }.testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val grip: @Composable () -> Unit = {
            Surface(
                onClick = { onHidden(!hidden) },
                shape = if (fromRight) RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp) else RoundedCornerShape(topEnd = 12.dp, bottomEnd = 12.dp),
                color = panelColor(),
                shadowElevation = 2.dp,
                modifier = Modifier
                    .size(GRIP_WIDTH, GRIP_HEIGHT)
                    .systemGestureExclusion()
                    .then(dragModifier)
                    .testTag(panelGripTag(tag)),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        painterResource(if (hidden != fromRight) R.drawable.ic_chevron_right else R.drawable.ic_chevron_left),
                        contentDescription = if (hidden) showLabel else hideLabel,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
        if (fromRight) grip()
        Box(
            Modifier
                // A wide panel (the scrolling place chips) leaves room for its grip.
                .weight(1f, fill = false)
                .onSizeChanged { width = it.width }
                .alpha(1f - gone)
                .then(if (dragBody) dragModifier else Modifier),
        ) { content() }
        if (!fromRight) grip()
    }
}

/** The tools panel's see-through column (Session 23C3). */
@Composable
internal fun ToolsColumn(content: @Composable () -> Unit) {
    Surface(shape = RoundedCornerShape(24.dp), color = panelColor()) {
        Column(
            Modifier.padding(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing8),
        ) { content() }
    }
}

private val Spacing8 = 8.dp

/** How fast the zoom slider zooms at full stretch, in zoom levels a second. */
private const val MAX_ZOOM_RATE = 3.0

/**
 * The one-thumb zoom slider (Session 23C3, requested Dec 2) on the map's right edge. Push the thumb up to
 * zoom in and down to zoom out, faster the further it goes; let go and it springs back to the middle.
 * + and - zoom a level at a tap. TalkBack gets zoom in and out actions.
 */
@Composable
internal fun ZoomSlider(onZoom: (steps: Double, animate: Boolean) -> Unit, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val track = 140.dp
    val half = with(density) { (track / 2 - 14.dp).toPx() }
    val thumb = remember { Animatable(0f) }
    var dragging by remember { mutableStateOf(false) }
    val zoom by rememberUpdatedState(onZoom)
    var stretch by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(dragging) {
        if (!dragging) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (isActive) {
            val now = withFrameNanos { it }
            val seconds = (now - last) / 1e9
            last = now
            // Up is negative on screen, and zooms in.
            val rate = -stretch * MAX_ZOOM_RATE
            if (abs(rate) > 0.02) zoom(rate * seconds, false)
        }
    }
    val drag = rememberDraggableState { d ->
        scope.launch {
            thumb.snapTo((thumb.value + d).coerceIn(-half, half))
            stretch = thumb.value / half
        }
    }
    val zoomIn = stringResource(R.string.map_zoom_in)
    val zoomOut = stringResource(R.string.map_zoom_out)
    val described = stringResource(R.string.map_zoom_slider)
    Surface(shape = RoundedCornerShape(24.dp), color = panelColor(), shadowElevation = 2.dp, modifier = modifier.testTag(ZOOM_SLIDER_TAG)) {
        Column(Modifier.width(44.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            IconButton(onClick = { zoom(1.0, true) }, modifier = Modifier.testTag(ZOOM_IN_TAG)) {
                Icon(painterResource(R.drawable.ic_add), contentDescription = zoomIn)
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(track)
                    .draggable(
                        drag,
                        Orientation.Vertical,
                        onDragStarted = { dragging = true },
                        onDragStopped = {
                            dragging = false
                            stretch = 0f
                            thumb.animateTo(0f)
                        },
                    )
                    .semantics {
                        contentDescription = described
                        customActions = listOf(
                            CustomAccessibilityAction(zoomIn) { zoom(1.0, true); true },
                            CustomAccessibilityAction(zoomOut) { zoom(-1.0, true); true },
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                // The track, and the thumb on it.
                Surface(
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f),
                    shape = CircleShape,
                    modifier = Modifier.width(4.dp).height(track - 16.dp),
                ) {}
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    shadowElevation = 2.dp,
                    modifier = Modifier.offset { IntOffset(0, thumb.value.roundToInt()) }.size(28.dp),
                ) {}
            }
            IconButton(onClick = { zoom(-1.0, true) }, modifier = Modifier.testTag(ZOOM_OUT_TAG)) {
                Icon(painterResource(R.drawable.ic_remove), contentDescription = zoomOut)
            }
        }
    }
}
