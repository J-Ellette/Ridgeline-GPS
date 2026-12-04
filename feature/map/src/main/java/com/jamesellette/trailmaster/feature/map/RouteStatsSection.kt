/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import com.jamesellette.trailmaster.core.model.HikingPace
import com.jamesellette.trailmaster.core.model.ProfilePoint
import com.jamesellette.trailmaster.core.model.RouteStats
import com.jamesellette.trailmaster.core.model.RouteWarning
import com.jamesellette.trailmaster.core.model.Steepness
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme

const val ROUTE_STATS_TAG = "route:stats"
const val STEEPNESS_CHIP_TAG = "route:steepness"
fun paceChipTag(pace: HikingPace) = "route:pace:${pace.name}"

/**
 * A route's numbers and elevation profile (Session 16): distance, climb, descent, high and low points
 * and moving time at the user's pace, with the profile to scrub and an optional steepness colouring.
 * Without elevation (no signal, area not downloaded) it shows the distance and a flat-ground time.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RouteStatsSection(
    lengthMeters: Double,
    profile: ProfileState,
    pace: HikingPace,
    onPace: (HikingPace) -> Unit,
    steepnessOn: Boolean,
    onSteepness: (Boolean) -> Unit,
    onCursor: (ProfilePoint?) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    showChart: Boolean = true,
    chartHeight: Dp = 150.dp,
    /** Difficult sections (Session 16B); null while they're being worked out. */
    warnings: List<RouteWarning>? = null,
    onWarning: (RouteWarning) -> Unit = {},
) {
    val units = TrailTheme.units
    val loaded = (profile as? ProfileState.Loaded)?.profile
    val time = loaded?.let { RouteStats.movingTime(it, pace) } ?: RouteStats.movingTime(lengthMeters, pace)
    Column(modifier.testTag(ROUTE_STATS_TAG), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Stat(stringResource(R.string.route_stat_distance), units.distance(lengthMeters).toString())
            Stat(stringResource(R.string.route_stat_time), units.duration(time.seconds))
            if (loaded != null) {
                Stat(stringResource(R.string.route_stat_climb), units.elevation(loaded.ascentMeters).toString())
                Stat(stringResource(R.string.route_stat_descent), units.elevation(loaded.descentMeters).toString())
                Stat(stringResource(R.string.route_stat_high), units.elevation(loaded.maxElevation).toString())
                Stat(stringResource(R.string.route_stat_low), units.elevation(loaded.minElevation).toString())
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.CenterVertically) {
            if (loaded != null) {
                FilterChip(
                    selected = steepnessOn,
                    onClick = { onSteepness(!steepnessOn) },
                    label = { Text(stringResource(R.string.route_steepness)) },
                    modifier = Modifier.testTag(STEEPNESS_CHIP_TAG),
                )
            }
            listOf(
                HikingPace.RELAXED to R.string.route_pace_relaxed,
                HikingPace.AVERAGE to R.string.route_pace_average,
                HikingPace.BRISK to R.string.route_pace_brisk,
            ).forEach { (p, label) ->
                FilterChip(selected = p == pace, onClick = { onPace(p) }, label = { Text(stringResource(label)) }, modifier = Modifier.testTag(paceChipTag(p)))
            }
        }
        if (steepnessOn && loaded != null) SteepnessLegend()
        if (showChart) {
            if (loaded != null) {
                LoadedProfile(loaded, onCursor, climb = null, showSummary = false, chartHeight = chartHeight, steepness = if (steepnessOn) RouteStats.steepness(loaded) else null)
            } else {
                ElevationProfileCard(profile, onCursor, onRetry)
            }
        }
        if (warnings != null) RouteWarningsList(warnings, onWarning)
    }
}

@Composable
private fun Stat(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium)
    }
}

/** What the steepness colours mean. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SteepnessLegend(modifier: Modifier = Modifier) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
        listOf(
            Steepness.GENTLE to R.string.steepness_gentle,
            Steepness.MODERATE to R.string.steepness_moderate,
            Steepness.STEEP to R.string.steepness_steep,
            Steepness.VERY_STEEP to R.string.steepness_very_steep,
        ).forEach { (band, label) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Box(Modifier.size(10.dp).background(band.composeColor, CircleShape))
                Text(stringResource(label), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

val Steepness.composeColor: Color get() = Color(android.graphics.Color.parseColor(color))
