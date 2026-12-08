/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.record

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.jamesellette.trailmaster.core.model.HikeSheet
import com.jamesellette.trailmaster.core.model.SheetHeight
import kotlin.math.abs

const val HIKE_SHEET_TAG = "record:sheet"
const val HIKE_SHEET_HANDLE_TAG = "record:sheet:handle"

private val HANDLE_HEIGHT = 24.dp
private val MAP_ONLY_HEIGHT = 76.dp
private val PEEK_MIN = 260.dp
private val FLING = 600.dp // per second

/**
 * The hiking screen (Session 23C2): the map above a stats sheet that's dragged, flicked or tapped between
 * three heights, Map only, Peek and Full. [content] is given the height nearest the sheet's, so it
 * switches as the sheet passes halfway between two. The sheet's position is the hiker's choice, kept by
 * [onLevel]; TalkBack gets an action for each other height.
 */
@Composable
internal fun HikeSheetLayout(
    level: SheetHeight,
    onLevel: (SheetHeight) -> Unit,
    map: @Composable (Modifier) -> Unit,
    content: @Composable (shown: SheetHeight) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val total = constraints.maxHeight.toFloat()
        val anchors = remember(total, density) {
            with(density) {
                val full = total * 0.64f
                mapOf(
                    SheetHeight.MAP_ONLY to MAP_ONLY_HEIGHT.toPx(),
                    SheetHeight.PEEK to maxOf(PEEK_MIN.toPx(), total * 0.36f).coerceAtMost(full * 0.85f),
                    SheetHeight.FULL to full,
                )
            }
        }
        val target = anchors.getValue(level)
        var height by remember { mutableFloatStateOf(target) }
        var dragging by remember { mutableStateOf(false) }
        // Bumped on every release, so a drag let go at the same height still springs back to it.
        var released by remember { mutableIntStateOf(0) }
        LaunchedEffect(target, released) {
            if (!dragging) animate(height, target, animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) { v, _ -> height = v }
        }
        val low = anchors.values.min()
        val high = anchors.values.max()
        val dragState = rememberDraggableState { delta -> height = (height - delta).coerceIn(low, high) }
        val flingPx = with(density) { FLING.toPx() }
        val shown = anchors.minBy { abs(it.value - height) }.key

        Column(Modifier.fillMaxSize()) {
            map(Modifier.fillMaxWidth().weight(1f))
            Surface(
                Modifier.fillMaxWidth().height(with(density) { height.toDp() }).testTag(HIKE_SHEET_TAG),
                shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
                tonalElevation = 2.dp,
                shadowElevation = 8.dp,
            ) {
                // The whole sheet drags; at Full its scrolling content takes the drag, and the handle still moves it.
                Column(
                    Modifier.fillMaxSize().draggable(
                        dragState,
                        Orientation.Vertical,
                        onDragStarted = { dragging = true },
                        onDragStopped = { velocity ->
                            dragging = false
                            val next = HikeSheet.settle(height, -velocity, anchors, flingPx)
                            if (next != level) onLevel(next)
                            released++
                        },
                    ),
                ) {
                    Handle(level, onLevel)
                    Box(Modifier.fillMaxWidth().weight(1f).clipToBounds()) { content(shown) }
                }
            }
        }
    }
}

@Composable
private fun Handle(level: SheetHeight, onLevel: (SheetHeight) -> Unit) {
    val names = mapOf(
        SheetHeight.MAP_ONLY to stringResource(R.string.sheet_map_only),
        SheetHeight.PEEK to stringResource(R.string.sheet_peek),
        SheetHeight.FULL to stringResource(R.string.sheet_full),
    )
    val described = stringResource(R.string.sheet_handle, names.getValue(level))
    val actions = SheetHeight.entries.filter { it != level }.map { h ->
        CustomAccessibilityAction(stringResource(R.string.sheet_show, names.getValue(h))) { onLevel(h); true }
    }
    Box(
        Modifier
            .fillMaxWidth()
            .height(HANDLE_HEIGHT)
            .clickable { onLevel(HikeSheet.tapped(level)) }
            .semantics {
                contentDescription = described
                customActions = actions
            }
            .testTag(HIKE_SHEET_HANDLE_TAG),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(width = 40.dp, height = 4.dp)
                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f), RoundedCornerShape(2.dp)),
        )
    }
}
