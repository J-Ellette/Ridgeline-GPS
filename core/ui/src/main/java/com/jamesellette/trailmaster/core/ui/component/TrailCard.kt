/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jamesellette.trailmaster.core.model.HikeTime
import com.jamesellette.trailmaster.core.model.Trail
import com.jamesellette.trailmaster.core.model.VerificationStatus
import com.jamesellette.trailmaster.core.ui.R
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TouchTarget
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme

/**
 * A trail in a list: name, verified tick, land manager, distance, shape, hiking time, gain and
 * difficulty. [note] is an extra line under the land manager (e.g. how far away the trail starts).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TrailCard(trail: Trail, onClick: () -> Unit, modifier: Modifier = Modifier, note: String? = null) {
    val units = TrailTheme.units
    val verified = trail.verificationStatus == VerificationStatus.VERIFIED
    val verifiedLabel = stringResource(R.string.trail_verified)
    val landManager = stringResource(trail.landManager.labelRes)
    val distance = units.distance(trail.lengthMeters).toString()
    val shape = stringResource(trail.shape.labelRes)
    val gain = units.elevation(trail.ascentMeters).toString()
    val difficulty = stringResource(trail.difficulty.labelRes)
    val time = units.duration(HikeTime.minutes(trail.lengthMeters, trail.ascentMeters) * 60L)
    val timeLabel = stringResource(R.string.trail_hike_time, time)
    val name = if (verified) "${trail.name}, $verifiedLabel" else trail.name
    val description = stringResource(R.string.trail_card_description, name, landManager, distance, shape, gain, difficulty) +
        " " + timeLabel + "." + (note?.let { " $it." } ?: "")

    Card(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = TouchTarget.min)
            .clearAndSetSemantics {
                contentDescription = description
                onClick { onClick(); true }
            },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text(
                    trail.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (verified) {
                    Icon(
                        painterResource(R.drawable.ic_verified),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Text(landManager, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (note != null) {
                Text(note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Spacing.s),
                verticalArrangement = Arrangement.spacedBy(Spacing.s),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text("$distance · $shape · $timeLabel", style = MaterialTheme.typography.labelLarge)
                ElevationChip(gainMeters = trail.ascentMeters)
                DifficultyBadge(trail.difficulty)
            }
        }
    }
}
