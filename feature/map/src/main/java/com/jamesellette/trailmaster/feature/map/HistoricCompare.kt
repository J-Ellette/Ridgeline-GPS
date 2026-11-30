/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import android.annotation.SuppressLint
import android.graphics.PointF
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.HistoricSheet
import com.jamesellette.trailmaster.core.model.LayerSelection
import com.jamesellette.trailmaster.core.model.MapLayers
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import java.text.NumberFormat
import kotlin.math.roundToInt
import org.maplibre.android.maps.MapLibreMap

const val HISTORIC_COMPARE_TAG = "map:historic:compare"
const val HISTORIC_DIVIDER_TAG = "map:historic:divider"
const val HISTORIC_SHEET_TAG = "map:historic:sheet"

/** The style for the compare map: the historic overlay alone, over a see-through background. */
internal val HistoricCompareStyle: String by lazy {
    MapStyle.json(
        backgroundColor = "rgba(0,0,0,0)",
        casingColor = "#FFFFFF",
        layers = listOf(MapLayers.HISTORIC),
        selection = LayerSelection(MapLayers.DEFAULT_SELECTION.baseId, setOf(MapLayers.HISTORIC.id)),
    )
}

/**
 * Historic maps left of a draggable divider, today's map right of it. A second map, showing only
 * the historic layer, sits over [main], copies its camera on every move and hands it every touch, so
 * panning and zooming feel like one map. It's clipped at the divider (TextureView, so it can be).
 */
@SuppressLint("ClickableViewAccessibility")
@Composable
internal fun HistoricCompare(
    main: TrailMapController,
    sheets: List<HistoricSheet>,
    modifier: Modifier = Modifier,
) {
    val top = rememberTrailMapController()
    var fraction by rememberSaveable { mutableFloatStateOf(0.5f) }
    var sheet by remember { mutableStateOf<HistoricSheet?>(null) }

    BoxWithConstraints(modifier.testTag(HISTORIC_COMPARE_TAG)) {
        val density = LocalDensity.current
        val widthPx = constraints.maxWidth.toFloat()
        val heightPx = constraints.maxHeight.toFloat()
        val dividerPx = widthPx * fraction

        // What's under the middle of the historic side.
        fun updateSheet(map: MapLibreMap) {
            val point = map.projection.fromScreenLocation(PointF(dividerPx / 2, heightPx / 2))
            sheet = HistoricSheet.shownAt(sheets, GeoPoint(point.latitude.coerceIn(-90.0, 90.0), point.longitude.coerceIn(-180.0, 180.0)))
        }

        Box(
            Modifier
                .fillMaxHeight()
                .width(with(density) { dividerPx.toDp() })
                .clipToBounds(),
        ) {
            TrailMap(
                controller = top,
                styleJson = HistoricCompareStyle,
                initialCamera = main.snapshot(),
                onCameraIdle = {},
                overlay = true,
                modifier = Modifier
                    .fillMaxHeight()
                    .wrapContentWidth(Alignment.Start, unbounded = true)
                    .requiredWidth(this@BoxWithConstraints.maxWidth),
            )
        }

        // Keep the historic map on the main map's camera, and pass it every touch.
        val mainMap = main.map
        val topMap = top.map
        DisposableEffect(mainMap, topMap, main.view, top.view) {
            val mainView = main.view
            top.view?.setOnTouchListener { _, event -> mainView?.dispatchTouchEvent(event); true }
            if (mainMap == null || topMap == null) return@DisposableEffect onDispose { }
            val sync = MapLibreMap.OnCameraMoveListener { topMap.cameraPosition = mainMap.cameraPosition }
            val idle = MapLibreMap.OnCameraIdleListener { updateSheet(mainMap) }
            topMap.cameraPosition = mainMap.cameraPosition
            mainMap.addOnCameraMoveListener(sync)
            mainMap.addOnCameraIdleListener(idle)
            updateSheet(mainMap)
            onDispose {
                mainMap.removeOnCameraMoveListener(sync)
                mainMap.removeOnCameraIdleListener(idle)
                top.view?.setOnTouchListener(null)
            }
        }
        LaunchedEffect(fraction, sheets) { main.map?.let { updateSheet(it) } }

        // The divider: a line with a handle to drag.
        val handle = 44.dp
        Box(
            Modifier
                .offset { IntOffset((dividerPx - with(density) { 1.dp.toPx() }).roundToInt(), 0) }
                .width(2.dp)
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.primary),
        )
        val dragLabel = stringResource(R.string.map_historic_divider)
        Box(
            Modifier
                .offset { IntOffset((dividerPx - with(density) { handle.toPx() } / 2).roundToInt(), (heightPx / 2).roundToInt()) }
                .size(handle)
                .shadow(4.dp, CircleShape)
                .background(MaterialTheme.colorScheme.primary, CircleShape)
                .pointerInput(widthPx) {
                    detectHorizontalDragGestures { change, dragAmount ->
                        change.consume()
                        fraction = ((fraction * widthPx + dragAmount) / widthPx).coerceIn(0.03f, 0.97f)
                    }
                }
                .semantics { contentDescription = dragLabel }
                .testTag(HISTORIC_DIVIDER_TAG),
        ) {
            Text(
                "◀▶",
                color = MaterialTheme.colorScheme.onPrimary,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.Center),
            )
        }

        // Which sheet you're looking at, and from when (once the sheet list has loaded).
        if (sheets.isNotEmpty()) Card(
            modifier = Modifier
                .align(Alignment.TopStart)
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(Spacing.m)
                .testTag(HISTORIC_SHEET_TAG),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        ) {
            val s = sheet
            Text(
                if (s == null) {
                    stringResource(R.string.map_historic_none)
                } else {
                    stringResource(R.string.map_historic_sheet, s.name, s.year, NumberFormat.getIntegerInstance().format(s.scale))
                },
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(horizontal = Spacing.m, vertical = Spacing.s),
            )
        }
    }
}
