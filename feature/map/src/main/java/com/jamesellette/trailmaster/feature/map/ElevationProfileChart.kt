/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import com.jamesellette.trailmaster.core.model.ElevationProfile
import com.jamesellette.trailmaster.core.model.ProfilePoint
import com.jamesellette.trailmaster.core.model.SteepRun
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import kotlin.math.abs
import kotlin.math.max

const val PROFILE_CHART_TAG = "trail:profile"

/** Measuring a line's elevation: on its way, unavailable (no signal and not downloaded), or done. */
sealed interface ProfileState {
    data object Loading : ProfileState
    data object Unavailable : ProfileState
    data class Loaded(val profile: ElevationProfile) : ProfileState
}

/** The smallest height range drawn, so a flat trail doesn't look like a mountain. */
private const val MIN_SPAN_METERS = 60.0

@Composable
fun ElevationProfileCard(state: ProfileState, onCursor: (ProfilePoint?) -> Unit, onRetry: () -> Unit) {
    when (state) {
        ProfileState.Loading -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Text(stringResource(R.string.trail_profile_loading), style = MaterialTheme.typography.bodyMedium)
        }
        ProfileState.Unavailable -> Column {
            Text(
                stringResource(R.string.trail_profile_unavailable),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onRetry) { Text(stringResource(R.string.trail_profile_retry)) }
        }
        is ProfileState.Loaded -> LoadedProfile(state.profile, onCursor)
    }
}

@Composable
fun LoadedProfile(
    profile: ElevationProfile,
    onCursor: (ProfilePoint?) -> Unit,
    /** Climb, or [climb] (ascent, descent) when the caller has better figures; null shows only low and high. */
    climb: Pair<Double, Double>? = profile.ascentMeters to profile.descentMeters,
    /** Colours the line by steepness band (Session 16); null draws it in one colour. */
    steepness: List<SteepRun>? = null,
    /** False leaves out the climb and low/high line (the caller shows them itself). */
    showSummary: Boolean = true,
    chartHeight: Dp = 150.dp,
) {
    val units = TrailTheme.units
    var cursor by remember(profile) { mutableStateOf<ProfilePoint?>(null) }
    fun move(point: ProfilePoint?) {
        cursor = point
        onCursor(point)
    }
    val low = units.elevation(profile.minElevation).toString()
    val high = units.elevation(profile.maxElevation).toString()
    val description = stringResource(R.string.trail_profile_description, units.distance(profile.lengthMeters).toString(), low, high)
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        if (showSummary) Text(
            climb?.let { (up, down) ->
                stringResource(R.string.trail_profile_summary, units.elevation(up).toString(), units.elevation(down).toString(), low, high)
            } ?: stringResource(R.string.trail_profile_range, low, high),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            cursor?.let { stringResource(R.string.trail_profile_at, units.distance(it.distanceMeters).toString(), units.elevation(it.elevationMeters).toString()) }
                ?: stringResource(R.string.trail_profile_hint),
            style = MaterialTheme.typography.labelLarge,
            color = if (cursor != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val line = MaterialTheme.colorScheme.primary
        val fill = line.copy(alpha = 0.18f)
        val grid = MaterialTheme.colorScheme.outlineVariant
        val marker = MaterialTheme.colorScheme.tertiary
        val span = max(profile.maxElevation - profile.minElevation, MIN_SPAN_METERS)
        val bottom = profile.minElevation - span * 0.08
        val top = bottom + span * 1.16
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(chartHeight)
                .testTag(PROFILE_CHART_TAG)
                .semantics { contentDescription = description }
                .pointerInput(profile) {
                    fun at(x: Float) = profile.at((x / size.width).coerceIn(0f, 1f) * profile.lengthMeters)
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        move(at(down.position.x))
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull() ?: break
                            if (!change.pressed) break
                            val delta = change.positionChange()
                            // Sideways drags scrub the profile; the page still scrolls up and down.
                            if (abs(delta.x) >= abs(delta.y)) {
                                change.consume()
                                move(at(change.position.x))
                            }
                        }
                    }
                },
        ) {
            val length = profile.lengthMeters.takeIf { it > 0 } ?: return@Canvas
            fun x(d: Double) = (d / length * size.width).toFloat()
            fun y(e: Double) = ((top - e) / (top - bottom) * size.height).toFloat()
            listOf(0.0, 0.5, 1.0).forEach { f ->
                val gy = y(profile.minElevation + (profile.maxElevation - profile.minElevation) * f)
                drawLine(grid, Offset(0f, gy), Offset(size.width, gy), strokeWidth = 1.dp.toPx())
            }
            val path = Path().apply {
                // A 2,650-mile route has tens of thousands of samples: draw about two per pixel (keeping each
                // stretch's highest and lowest, so peaks survive).
                drawn(profile, size.width.toInt() * 2).forEachIndexed { i, p -> if (i == 0) moveTo(x(p.distanceMeters), y(p.elevationMeters)) else lineTo(x(p.distanceMeters), y(p.elevationMeters)) }
            }
            val area = Path().apply {
                addPath(path)
                lineTo(size.width, size.height)
                lineTo(0f, size.height)
                close()
            }
            drawPath(area, fill)
            if (steepness == null) {
                drawPath(path, line, style = Stroke(width = 2.dp.toPx()))
            } else {
                // Each band's stretch of the profile in its colour.
                steepness.forEach { run ->
                    val stretch = profile.points.filter { it.distanceMeters >= run.fromMeters && it.distanceMeters <= run.toMeters }
                    if (stretch.size < 2) return@forEach
                    val part = Path().apply {
                        stretch.forEachIndexed { i, p -> if (i == 0) moveTo(x(p.distanceMeters), y(p.elevationMeters)) else lineTo(x(p.distanceMeters), y(p.elevationMeters)) }
                    }
                    drawPath(part, run.steepness.composeColor, style = Stroke(width = 3.dp.toPx()))
                }
            }
            cursor?.let { c ->
                val cx = x(c.distanceMeters)
                drawLine(marker, Offset(cx, 0f), Offset(cx, size.height), strokeWidth = 1.5.dp.toPx())
                drawCircle(marker, radius = 5.dp.toPx(), center = Offset(cx, y(c.elevationMeters)))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("0", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(units.distance(profile.lengthMeters).toString(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** At most about [max] points of [profile] to draw: each stretch's lowest and highest, in order. */
internal fun drawn(profile: ElevationProfile, max: Int): List<ProfilePoint> {
    val points = profile.points
    if (points.size <= max || max < 4) return points
    val per = (points.size + max / 2 - 1) / (max / 2)
    return points.chunked(per).flatMap { chunk ->
        val low = chunk.minBy { it.elevationMeters }
        val high = chunk.maxBy { it.elevationMeters }
        if (low === high) listOf(low) else listOf(low, high).sortedBy { it.distanceMeters }
    }
}
