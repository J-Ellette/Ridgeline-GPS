/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.jamesellette.trailmaster.core.data.repository.PoiRepository
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.PoiCategory
import com.jamesellette.trailmaster.core.model.RouteHazard
import com.jamesellette.trailmaster.core.model.RouteWarning
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first

const val ROUTE_WARNINGS_TAG = "route:warnings"
fun routeWarningTag(index: Int) = "route:warning:$index"

/** Closer than this to the start reads as "at the start". */
private const val START_METERS = 30.0

/** Colour of the warning marks on the map. */
const val WARNING_COLOR = "#C62828"

/** Stream crossings (from the downloaded POIs) in the box around [line], for the warnings (Session 16B). */
suspend fun streamCrossingsNear(pois: PoiRepository, line: List<GeoPoint>): List<GeoPoint> {
    val box = BoundingBox.of(line) ?: return emptyList()
    val pad = 0.001
    val grown = BoundingBox(box.south - pad, box.west - pad, box.north + pad, box.east + pad)
    return runCatching { pois.poisInArea(grown, setOf(PoiCategory.STREAM_CROSSING)).first().map { it.point } }.getOrDefault(emptyList())
}

/**
 * "Difficult sections": each hazard with where it starts and how long it is; tapping one marks it on the
 * map. The data is OpenStreetMap's and the elevation model's, so the note says to check conditions.
 */
@Composable
fun RouteWarningsList(warnings: List<RouteWarning>, onWarning: (RouteWarning) -> Unit, modifier: Modifier = Modifier) {
    val units = TrailTheme.units
    Column(modifier.testTag(ROUTE_WARNINGS_TAG), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Text(stringResource(R.string.warnings_title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        if (warnings.isEmpty()) {
            Text(stringResource(R.string.warnings_none), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        warnings.forEachIndexed { i, w ->
            val atStart = w.fromMeters < START_METERS
            val where = units.distance(w.fromMeters).toString()
            val length = w.toMeters - w.fromMeters
            Row(
                Modifier.fillMaxWidth().clickable { onWarning(w) }.padding(vertical = Spacing.xs).testTag(routeWarningTag(i)),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.s),
            ) {
                Text("⚠", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.titleMedium)
                Column(Modifier.weight(1f)) {
                    Text(label(w), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        when {
                            atStart && length >= 20 -> stringResource(R.string.warnings_start_long, units.distance(length).toString())
                            atStart -> stringResource(R.string.warnings_start)
                            length >= 20 -> stringResource(R.string.warnings_where_long, where, units.distance(length).toString())
                            else -> stringResource(R.string.warnings_where, where)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (warnings.isNotEmpty()) {
            Text(stringResource(R.string.warnings_caveat), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun label(w: RouteWarning): String = when (w.hazard) {
    RouteHazard.SCRAMBLE -> stringResource(if ((w.grade ?: 3) >= 4) R.string.warning_alpine else R.string.warning_scramble, w.grade ?: 3)
    RouteHazard.VIA_FERRATA -> stringResource(R.string.warning_via_ferrata)
    RouteHazard.FAINT_PATH -> stringResource(R.string.warning_faint)
    RouteHazard.FORD -> stringResource(R.string.warning_ford)
    RouteHazard.STEEP -> stringResource(R.string.warning_steep, (w.steepestPercent ?: 30.0).roundToInt())
    RouteHazard.STREAM_CROSSING -> stringResource(R.string.warning_crossing)
    RouteHazard.AVALANCHE_TERRAIN -> stringResource(R.string.warning_avalanche_terrain, (w.steepestDegrees ?: 30.0).roundToInt())
    RouteHazard.TIDE_LIMITED -> {
        val section = w.tide?.section
        val height = heightText(section?.belowFeet ?: 0.0, TrailTheme.units.unitSystem)
        val first = stringResource(R.string.warning_tide, height, section?.name.orEmpty())
        val today = w.tideToday
        when {
            today == null -> first
            today.usable.isEmpty() -> "$first ${stringResource(R.string.warning_tide_none_today)}"
            else -> "$first ${stringResource(R.string.warning_tide_today, today.usable.joinToString(", ") { windowText(it, today.zone) })}"
        }
    }
}
