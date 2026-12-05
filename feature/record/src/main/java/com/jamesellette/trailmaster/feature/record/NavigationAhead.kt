/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.record

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jamesellette.trailmaster.core.model.CueState
import com.jamesellette.trailmaster.core.model.ElevationProfile
import com.jamesellette.trailmaster.core.model.Guidance
import com.jamesellette.trailmaster.core.model.Turn
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import kotlin.math.max

const val FOLLOW_CUE_TAG = "record:cue"
const val FOLLOW_CUE_STATUS_TAG = "record:cue-status"
const val FOLLOW_SECTION_TAG = "record:section"
const val FOLLOW_PROFILE_TAG = "record:profile-ahead"

/** How far ahead the profile reaches, and how much behind it shows. */
private const val AHEAD_METERS = 5_000.0
private const val BEHIND_METERS = 300.0

/** The smallest height range drawn, so flat ground doesn't look steep. */
private const val MIN_SPAN_METERS = 40.0

/** The next junction (Session 20B): an arrow the way to go, and "Fork in 200 ft, keep left." */
@Composable
internal fun CueRow(g: Guidance, viewModel: RecordViewModel) {
    val units = TrailTheme.units
    val cue = g.cue
    val words = viewModel.cueWords(g, units)
    if (cue != null && words != null) {
        Row(
            Modifier.fillMaxWidth().testTag(FOLLOW_CUE_TAG),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.m),
        ) {
            TurnArrow(cue.turn)
            Text(words, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
        return
    }
    // No cue: say why, unless cues are simply off.
    val status = when (g.cues) {
        CueState.OFF, CueState.ON -> null
        CueState.NO_DATA -> stringResource(R.string.follow_cues_no_data)
        CueState.WORKING -> stringResource(R.string.follow_cues_working)
        CueState.UNMATCHED -> g.cuesResumeMeters?.let { stringResource(R.string.follow_cues_resume, units.distance(it).toString()) }
            ?: stringResource(R.string.follow_cues_unmatched)
    } ?: return
    Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag(FOLLOW_CUE_STATUS_TAG))
}

/** The next difficult section (Session 16B's warnings, repeated while navigating). */
@Composable
internal fun SectionRow(g: Guidance, viewModel: RecordViewModel) {
    val inIt = (g.sectionMeters ?: 0.0) <= 0.0
    val words = (if (inIt) viewModel.sectionName(g) else viewModel.sectionWords(g, TrailTheme.units)) ?: return
    Row(Modifier.fillMaxWidth().testTag(FOLLOW_SECTION_TAG), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        Text("⚠", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.titleMedium)
        Text(
            if (inIt) stringResource(R.string.follow_section_in, words) else words,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun TurnArrow(turn: Turn) {
    val color = MaterialTheme.colorScheme.primary
    val faint = MaterialTheme.colorScheme.outlineVariant
    Canvas(Modifier.size(40.dp)) {
        val w = size.width
        val h = size.height
        // The way in, from the bottom; then the arrow turned the way to go from the junction.
        drawLine(faint, Offset(w / 2, h), Offset(w / 2, h * 0.55f), strokeWidth = w * 0.12f)
        rotate(turn.degrees, pivot = Offset(w / 2, h * 0.55f)) {
            drawLine(color, Offset(w / 2, h * 0.55f), Offset(w / 2, h * 0.18f), strokeWidth = w * 0.12f)
            val head = Path().apply {
                moveTo(w / 2, 0f)
                lineTo(w * 0.72f, h * 0.24f)
                lineTo(w * 0.28f, h * 0.24f)
                close()
            }
            drawPath(head, color)
        }
    }
}

/**
 * The elevation ahead (Session 20B), shown by default while following a line: the next 5 km with the
 * hiker's position marked, so the next climb is in view.
 */
@Composable
internal fun ProfileAhead(profile: ElevationProfile, alongMeters: Double) {
    val units = TrailTheme.units
    val from = max(0.0, alongMeters - BEHIND_METERS)
    val to = (alongMeters + AHEAD_METERS).coerceAtMost(profile.lengthMeters)
    // Re-sliced every 50 m of progress, not on every fix.
    val step = (alongMeters / 50).toInt()
    val ahead = remember(profile, step) { profile.slice(from, to) }
    if (ahead.points.size < 2 || to - from < 100) return
    val here = profile.at(alongMeters)
    val upAhead = remember(profile, step) { profile.slice(alongMeters.coerceAtMost(to), to).ascentMeters }
    val description = stringResource(R.string.follow_profile_description, units.distance(to - alongMeters).toString(), units.elevation(upAhead).toString())
    val line = MaterialTheme.colorScheme.primary
    val fill = line.copy(alpha = 0.18f)
    val marker = MaterialTheme.colorScheme.tertiary
    Column(Modifier.testTag(FOLLOW_PROFILE_TAG), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Text(
            stringResource(R.string.follow_profile_title, units.distance(to - alongMeters).toString(), units.elevation(upAhead).toString()),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Canvas(Modifier.fillMaxWidth().height(72.dp).semantics { contentDescription = description }) {
            val span = max(ahead.maxElevation - ahead.minElevation, MIN_SPAN_METERS)
            val bottom = ahead.minElevation - span * 0.1
            val top = bottom + span * 1.2
            val length = ahead.lengthMeters.coerceAtLeast(1.0)
            fun x(d: Double) = (d / length * size.width).toFloat()
            fun y(e: Double) = ((top - e) / (top - bottom) * size.height).toFloat()
            val path = Path()
            ahead.points.forEachIndexed { i, p -> if (i == 0) path.moveTo(x(p.distanceMeters), y(p.elevationMeters)) else path.lineTo(x(p.distanceMeters), y(p.elevationMeters)) }
            val area = Path().apply {
                addPath(path)
                lineTo(x(ahead.points.last().distanceMeters), size.height)
                lineTo(x(ahead.points.first().distanceMeters), size.height)
                close()
            }
            drawPath(area, fill)
            drawPath(path, line, style = Stroke(width = 2.dp.toPx()))
            if (here != null) {
                val hx = x(alongMeters - from)
                val hy = y(here.elevationMeters)
                drawLine(marker.copy(alpha = 0.5f), Offset(hx, 0f), Offset(hx, size.height), strokeWidth = 1.dp.toPx())
                drawCircle(marker, radius = 5.dp.toPx(), center = Offset(hx, hy))
            }
        }
    }
}
