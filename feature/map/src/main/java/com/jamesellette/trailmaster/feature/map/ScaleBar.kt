/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.jamesellette.trailmaster.core.model.UnitFormatter
import com.jamesellette.trailmaster.core.model.UnitSystem
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/** A scale bar segment: its on-screen length and what it represents. */
data class ScaleBarSpec(val widthPx: Float, val value: Double, val unit: String) {
    val label: String
        get() = (if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()) + " " + unit
}

/**
 * Picks the longest "nice" distance (1, 2 or 5 × 10ⁿ) that fits in [maxWidthPx].
 * Imperial uses feet below a quarter mile, metric uses metres below 1 km.
 */
fun scaleBarFor(metersPerPixel: Double, maxWidthPx: Float, unitSystem: UnitSystem): ScaleBarSpec? {
    if (metersPerPixel <= 0.0 || maxWidthPx <= 0f) return null
    val maxMeters = metersPerPixel * maxWidthPx
    val (smallUnit, smallMeters, bigUnit, bigMeters, switchAtMeters) = when (unitSystem) {
        UnitSystem.IMPERIAL -> Units("ft", 1 / UnitFormatter.FEET_PER_METER, "mi", UnitFormatter.METERS_PER_MILE, UnitFormatter.METERS_PER_MILE / 4)
        UnitSystem.METRIC -> Units("m", 1.0, "km", 1000.0, 1000.0)
    }
    val (unit, unitMeters) = if (maxMeters >= switchAtMeters) bigUnit to bigMeters else smallUnit to smallMeters
    val value = niceFloor(maxMeters / unitMeters)
    if (value <= 0.0) return null
    return ScaleBarSpec(widthPx = (value * unitMeters / metersPerPixel).toFloat(), value = value, unit = unit)
}

private data class Units(val small: String, val smallMeters: Double, val big: String, val bigMeters: Double, val switchAt: Double)

/** Largest of 1, 2 or 5 × 10ⁿ that is ≤ [x]. */
internal fun niceFloor(x: Double): Double {
    if (x <= 0.0) return 0.0
    val magnitude = 10.0.pow(floor(log10(x)))
    val leading = x / magnitude
    val nice = when {
        leading >= 5 -> 5.0
        leading >= 2 -> 2.0
        else -> 1.0
    }
    return nice * magnitude
}

/** [metersPerDp]: MapLibre's metres per pixel, which are density-independent pixels, not the screen's. */
@Composable
fun ScaleBar(metersPerDp: Double, unitSystem: UnitSystem, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val maxWidthPx = with(density) { 120.dp.toPx() }
    val spec = scaleBarFor(metersPerDp / density.density, maxWidthPx, unitSystem) ?: return
    val widthDp = with(LocalDensity.current) { spec.widthPx.toDp() }
    val ink = MaterialTheme.colorScheme.onSurface
    val halo = MaterialTheme.colorScheme.surface
    val description = stringResource(R.string.map_scale_description, spec.label)
    Column(modifier.semantics { contentDescription = description }) {
        Text(spec.label, style = MaterialTheme.typography.labelMedium, color = ink)
        Canvas(Modifier.width(widthDp).height(8.dp)) {
            fun bar(color: Color, stroke: Float) {
                val y = size.height - stroke / 2
                drawLine(color, Offset(0f, y), Offset(size.width, y), stroke, StrokeCap.Square)
                drawLine(color, Offset(0f, 0f), Offset(0f, size.height), stroke, StrokeCap.Square)
                drawLine(color, Offset(size.width, 0f), Offset(size.width, size.height), stroke, StrokeCap.Square)
            }
            bar(halo, 5.dp.toPx())
            bar(ink, 2.dp.toPx())
        }
    }
}
