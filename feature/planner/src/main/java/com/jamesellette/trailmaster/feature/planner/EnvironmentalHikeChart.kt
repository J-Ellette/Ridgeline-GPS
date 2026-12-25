/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.planner

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.jamesellette.trailmaster.core.model.TrackPoint
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme

@Composable
internal fun EnvironmentalHikeChart(points: List<TrackPoint>) {
    val units = TrailTheme.units
    Column(Modifier.testTag("hike:environment"), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        Text(stringResource(R.string.hike_environment_title), style = MaterialTheme.typography.titleMedium)
        if (points.isEmpty()) {
            Text(stringResource(R.string.hike_environment_empty), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Column
        }
        Metric(points, R.string.hike_environment_temperature, { it.temperatureC }, { units.temperaturePrecise(it) })
        Metric(points, R.string.hike_environment_humidity, { it.humidityPercent }, { stringResource(R.string.hike_environment_humidity_value, it) })
        Metric(points, R.string.hike_environment_pressure, { it.pressureHpa }, { units.pressurePrecise(it).toString() })
    }
}

@Composable
private fun Metric(points: List<TrackPoint>, title: Int, value: (TrackPoint) -> Double?, format: @Composable (Double) -> String) {
    val values = points.mapNotNull(value)
    if (values.isEmpty()) return
    val min = values.min()
    val max = values.max()
    val label = stringResource(title)
    val range = stringResource(R.string.hike_environment_range, format(min), format(max))
    val description = stringResource(R.string.hike_environment_chart, label, values.size, format(min), format(max))
    Text(label, style = MaterialTheme.typography.titleSmall)
    Text(range, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val color = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxWidth().height(64.dp).semantics { contentDescription = description }) {
        val start = points.first().timestamp.toEpochMilli()
        val end = points.last().timestamp.toEpochMilli()
        val span = (end - start).coerceAtLeast(1)
        val low = min - if (max == min) 1.0 else 0.0
        val high = max + if (max == min) 1.0 else 0.0
        fun point(p: TrackPoint, v: Double) = Offset(
            ((p.timestamp.toEpochMilli() - start).toFloat() / span) * size.width,
            size.height - ((v - low) / (high - low)).toFloat() * size.height,
        )
        points.zipWithNext().forEach { (a, b) ->
            val av = value(a)
            val bv = value(b)
            if (av != null && bv != null) drawLine(color, point(a, av), point(b, bv), 3f)
        }
        points.forEach { p -> value(p)?.let { drawCircle(color, 3f, point(p, it)) } }
    }
}
