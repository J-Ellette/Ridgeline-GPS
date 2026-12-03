/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.offline

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.jamesellette.trailmaster.core.ui.theme.Spacing

const val ROUTING_DELETE_TAG = "offline:routing:delete"

/**
 * The Offline tab's routing data (Session 15): the areas the route planner can route in with no signal.
 * They come with map downloads, or when a route needs them; this shows how much space they take.
 */
internal fun LazyListScope.routingSection(tiles: Map<String, Long>, onDelete: () -> Unit) {
    item {
        val context = LocalContext.current
        Column(Modifier.padding(top = Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text(stringResource(R.string.routing_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.routing_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (tiles.isEmpty()) {
                        stringResource(R.string.routing_none)
                    } else {
                        pluralStringResource(R.plurals.routing_areas, tiles.size, tiles.size, Formatter.formatShortFileSize(context, tiles.values.sum()))
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f),
                )
                if (tiles.isNotEmpty()) {
                    TextButton(onClick = onDelete, modifier = Modifier.testTag(ROUTING_DELETE_TAG)) { Text(stringResource(R.string.routing_delete)) }
                }
            }
        }
    }
}
