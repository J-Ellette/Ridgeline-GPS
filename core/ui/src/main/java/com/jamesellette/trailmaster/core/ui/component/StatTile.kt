/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.jamesellette.trailmaster.core.model.Measurement
import com.jamesellette.trailmaster.core.ui.R
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme

enum class StatTileSize { MEDIUM, LARGE }

/** A labelled live number, e.g. Distance 4.2 mi. */
@Composable
fun StatTile(
    label: String,
    value: Measurement,
    modifier: Modifier = Modifier,
    size: StatTileSize = StatTileSize.MEDIUM,
) {
    val description = stringResource(R.string.stat_description, label, value.toString())
    Surface(
        modifier = modifier
            .widthIn(min = 96.dp)
            .clearAndSetSemantics { contentDescription = description },
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(Modifier.padding(horizontal = Spacing.m, vertical = Spacing.s)) {
            Text(
                text = label.uppercase(),
                style = TrailTheme.stats.label,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text(
                    text = value.value,
                    style = if (size == StatTileSize.LARGE) TrailTheme.stats.valueLarge else TrailTheme.stats.valueMedium,
                    modifier = Modifier.alignByBaseline(),
                )
                if (value.unit.isNotEmpty()) {
                    Text(text = value.unit, style = TrailTheme.stats.unit, modifier = Modifier.alignByBaseline())
                }
            }
        }
    }
}
