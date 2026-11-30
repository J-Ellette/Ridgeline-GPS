/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.jamesellette.trailmaster.core.model.Difficulty
import com.jamesellette.trailmaster.core.ui.R
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme

/** Difficulty as colour, label and 1–4 filled pips, so it reads without colour vision. */
@Composable
fun DifficultyBadge(difficulty: Difficulty, modifier: Modifier = Modifier) {
    val label = stringResource(difficulty.labelRes)
    val description = stringResource(R.string.difficulty_description, label, difficulty.level, difficultyLevels)
    val onColor = TrailTheme.colors.onDifficulty
    Row(
        modifier = modifier
            .clearAndSetSemantics { contentDescription = description }
            .background(difficulty.color, MaterialTheme.shapes.small)
            .padding(horizontal = Spacing.s, vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = onColor)
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            repeat(difficultyLevels) { index ->
                val filled = index < difficulty.level
                Box(
                    Modifier
                        .size(8.dp)
                        .then(
                            if (filled) {
                                Modifier.background(onColor, CircleShape)
                            } else {
                                Modifier.border(1.5.dp, onColor, CircleShape)
                            },
                        ),
                )
            }
        }
    }
}

/** Elevation gain (▲) and, when given, loss (▼) in the user's units. */
@Composable
fun ElevationChip(gainMeters: Double, modifier: Modifier = Modifier, lossMeters: Double? = null) {
    val units = TrailTheme.units
    val gain = units.elevation(gainMeters).toString()
    val loss = lossMeters?.let { units.elevation(it).toString() }
    val description = if (loss != null) {
        stringResource(R.string.elevation_gain_loss_description, gain, loss)
    } else {
        stringResource(R.string.elevation_gain_description, gain)
    }
    Row(
        modifier = modifier
            .clearAndSetSemantics { contentDescription = description }
            .background(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.shapes.small)
            .padding(horizontal = Spacing.s, vertical = Spacing.xs),
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("▲ $gain", style = MaterialTheme.typography.labelLarge, color = TrailTheme.colors.elevationGain)
        if (loss != null) {
            Text("▼ $loss", style = MaterialTheme.typography.labelLarge, color = TrailTheme.colors.elevationLoss)
        }
    }
}
