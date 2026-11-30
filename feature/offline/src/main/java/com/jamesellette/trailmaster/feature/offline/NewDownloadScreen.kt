/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.offline

import android.Manifest
import android.os.Build
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jamesellette.trailmaster.core.model.OfflineArea
import com.jamesellette.trailmaster.core.model.OfflinePlan
import com.jamesellette.trailmaster.core.model.OfflineRegionSpec
import com.jamesellette.trailmaster.core.model.sizeMeters
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import kotlin.math.roundToInt

const val NEW_DOWNLOAD_SCREEN_TAG = "screen:offline:new"
const val NEW_DOWNLOAD_START_TAG = "offline:new:start"
const val NEW_DOWNLOAD_ESTIMATE_TAG = "offline:new:estimate"
fun downloadLayerTag(id: String) = "offline:new:layer:$id"
const val DOWNLOAD_ELEVATION_TAG = "offline:new:elevation"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewDownloadScreen(
    onDone: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: NewDownloadViewModel = hiltViewModel(),
) {
    val choices by viewModel.choices.collectAsStateWithLifecycle()
    val plan by viewModel.plan.collectAsStateWithLifecycle()
    val draft = viewModel.draft
    // Android 13+: the download's progress notification needs permission; the download runs either way.
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        viewModel.start(onDone)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag(NEW_DOWNLOAD_SCREEN_TAG)
            .verticalScroll(rememberScrollState())
            .padding(Spacing.l),
        verticalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        Text(stringResource(R.string.offline_new_title), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
        if (draft == null) {
            Text(stringResource(R.string.offline_new_missing), style = MaterialTheme.typography.bodyLarge)
            TextButton(onClick = onCancel) { Text(stringResource(R.string.offline_cancel)) }
            return@Column
        }
        Text(areaText(draft.area), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

        OutlinedTextField(
            value = choices.name,
            onValueChange = viewModel::setName,
            label = { Text(stringResource(R.string.offline_new_name)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        Text(stringResource(R.string.offline_new_layers), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        viewModel.offerable.forEach { layer ->
            CheckRow(
                label = layerName(layer.id),
                checked = layer.id in choices.layerIds,
                onToggle = { viewModel.toggleLayer(layer.id) },
                modifier = Modifier.testTag(downloadLayerTag(layer.id)),
            )
        }
        CheckRow(
            label = stringResource(R.string.offline_layer_elevation_long),
            checked = choices.includeElevation,
            onToggle = { viewModel.setElevation(!choices.includeElevation) },
            modifier = Modifier.testTag(DOWNLOAD_ELEVATION_TAG),
        )

        Text(stringResource(R.string.offline_new_zoom, choices.minZoom, choices.maxZoom), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.offline_new_zoom_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        RangeSlider(
            value = choices.minZoom.toFloat()..choices.maxZoom.toFloat(),
            onValueChange = { viewModel.setZooms(it.start.roundToInt(), it.endInclusive.roundToInt()) },
            valueRange = NewDownloadViewModel.LOWEST_ZOOM.toFloat()..OfflineRegionSpec.MAX_OFFLINE_ZOOM.toFloat(),
            steps = OfflineRegionSpec.MAX_OFFLINE_ZOOM - NewDownloadViewModel.LOWEST_ZOOM - 1,
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(value = choices.wifiOnly, role = Role.Switch, onValueChange = viewModel::setWifiOnly),
        ) {
            Text(stringResource(R.string.offline_new_wifi_only), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Switch(checked = choices.wifiOnly, onCheckedChange = null)
        }

        Estimate(plan)

        val canStart = plan?.let { !it.isTooLarge && it.tileCount > 0 } == true
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Button(
                onClick = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        viewModel.start(onDone)
                    }
                },
                enabled = canStart,
                modifier = Modifier.testTag(NEW_DOWNLOAD_START_TAG),
            ) { Text(stringResource(R.string.offline_new_start)) }
            TextButton(onClick = onCancel) { Text(stringResource(R.string.offline_cancel)) }
        }
    }
}

@Composable
private fun Estimate(plan: OfflinePlan?) {
    val context = LocalContext.current
    val text = when {
        plan == null -> ""
        plan.tileCount == 0L -> stringResource(R.string.offline_new_nothing)
        plan.isTooLarge -> pluralStringResource(
            R.plurals.offline_new_too_large,
            plan.tileCount.toQuantity(),
            plan.tileCount,
            OfflinePlan.MAX_TILES,
        )
        else -> pluralStringResource(
            R.plurals.offline_new_estimate,
            plan.tileCount.toQuantity(),
            Formatter.formatShortFileSize(context, plan.estimatedBytes),
            plan.tileCount,
        )
    }
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        color = if (plan?.isTooLarge == true) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.testTag(NEW_DOWNLOAD_ESTIMATE_TAG),
    )
}

@Composable
private fun CheckRow(label: String, checked: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = { onToggle() }),
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = Spacing.s))
    }
}

@Composable
private fun areaText(area: OfflineArea): String {
    val units = TrailTheme.units
    return when (area) {
        is OfflineArea.Rectangle -> {
            val (width, height) = area.bounds.sizeMeters()
            stringResource(R.string.offline_area_rectangle, units.distance(width).toString(), units.distance(height).toString())
        }
        is OfflineArea.Corridor -> stringResource(R.string.offline_area_corridor, units.distance(area.bufferMeters).toString())
    }
}

/** Plural rules take an Int; tile counts are capped far below Int.MAX_VALUE. */
private fun Long.toQuantity(): Int = coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
