/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.offline

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Switch
import androidx.compose.ui.Alignment
import com.jamesellette.trailmaster.core.model.TrailRegion
import com.jamesellette.trailmaster.core.model.TrailRegionState
import com.jamesellette.trailmaster.core.model.isLongDistance
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import java.text.NumberFormat

const val TRAILS_ADD_TAG = "offline:trails:add"
const val TRAILS_AUTO_TAG = "offline:trails:auto"
fun trailRegionTag(code: String) = "offline:trails:$code"
fun trailRegionStateTag(code: String) = "offline:trails:$code:state"
fun trailPickTag(code: String) = "offline:trails:pick:$code"

/** The Offline tab's trail section: states on the phone or downloading, and a way to add one. */
internal fun LazyListScope.trailRegionsSection(
    regions: List<TrailRegion>,
    onAdd: () -> Unit,
    onDownload: (String) -> Unit,
    onDelete: (TrailRegion) -> Unit,
    autoDownload: Boolean,
    onAutoDownload: (Boolean) -> Unit,
) {
    item {
        Column(Modifier.padding(top = Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text(stringResource(R.string.trails_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.trails_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    item {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = Spacing.m)) {
                Text(stringResource(R.string.trails_auto), style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(R.string.trails_auto_body), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = autoDownload, onCheckedChange = onAutoDownload, modifier = Modifier.testTag(TRAILS_AUTO_TAG))
        }
    }
    items(regions.filter { it.isInstalled || it.state != TrailRegionState.AVAILABLE }, key = { "trails-${it.code}" }) { region ->
        TrailRegionCard(region, onDownload = { onDownload(region.code) }, onDelete = { onDelete(region) })
    }
    item {
        OutlinedButton(onClick = onAdd, modifier = Modifier.testTag(TRAILS_ADD_TAG)) { Text(stringResource(R.string.trails_add)) }
    }
    item {
        Text(stringResource(R.string.trails_licence), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun TrailRegionCard(region: TrailRegion, onDownload: () -> Unit, onDelete: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().testTag(trailRegionTag(region.code)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text(region.name, style = MaterialTheme.typography.titleMedium)
            Text(
                stateText(region),
                style = MaterialTheme.typography.bodyMedium,
                color = if (region.state == TrailRegionState.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.testTag(trailRegionStateTag(region.code)),
            )
            if (region.state == TrailRegionState.DOWNLOADING || region.state == TrailRegionState.QUEUED) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.xs))
            }
            Text(sizeText(region), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                when {
                    region.state == TrailRegionState.FAILED ->
                        TextButton(onClick = onDownload) { Text(stringResource(R.string.trails_retry)) }
                    region.updateAvailable && region.state == TrailRegionState.INSTALLED ->
                        TextButton(onClick = onDownload) { Text(stringResource(R.string.trails_update)) }
                }
                if (region.isInstalled || region.state == TrailRegionState.FAILED) {
                    TextButton(onClick = onDelete) { Text(stringResource(R.string.offline_delete)) }
                }
            }
        }
    }
}

@Composable
private fun stateText(region: TrailRegion): String = when (region.state) {
    TrailRegionState.QUEUED -> stringResource(R.string.trails_state_queued)
    TrailRegionState.DOWNLOADING -> stringResource(R.string.trails_state_downloading)
    TrailRegionState.FAILED -> region.error?.let { stringResource(R.string.trails_state_failed, it) }
        ?: stringResource(R.string.trails_state_failed_unknown)
    TrailRegionState.INSTALLED, TrailRegionState.AVAILABLE ->
        stringResource(if (region.updateAvailable) R.string.trails_state_update else R.string.trails_state_installed)
}

@Composable
private fun sizeText(region: TrailRegion): String =
    stringResource(
        if (region.isLongDistance) R.string.trails_size_routes else R.string.trails_size,
        NumberFormat.getIntegerInstance().format(region.trailCount),
        Formatter.formatShortFileSize(LocalContext.current, region.sizeBytes),
    )

/** Every state on the host; picking one starts its download. */
@Composable
internal fun TrailRegionPicker(
    regions: List<TrailRegion>,
    onPick: (String) -> Unit,
    onRetryList: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.trails_pick_title)) },
        text = {
            if (regions.none { it.latestVersion != null }) {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    Text(stringResource(R.string.trails_list_unavailable))
                    TextButton(onClick = onRetryList) { Text(stringResource(R.string.trails_retry)) }
                }
            } else {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(regions.filter { it.latestVersion != null }, key = { it.code }) { region ->
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clickable { onPick(region.code) }
                                .padding(vertical = Spacing.s)
                                .testTag(trailPickTag(region.code)),
                        ) {
                            Text(
                                region.name + if (region.isInstalled) " " + stringResource(R.string.trails_installed_suffix) else "",
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Text(sizeText(region), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.trails_close)) } },
    )
}
