/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.offline

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jamesellette.trailmaster.core.model.isLongDistance
import com.jamesellette.trailmaster.core.model.DownloadStatus
import com.jamesellette.trailmaster.core.model.MapLayers
import com.jamesellette.trailmaster.core.model.OfflineRegion
import com.jamesellette.trailmaster.core.model.TrailRegion
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

const val OFFLINE_SCREEN_TAG = "screen:offline"
const val OFFLINE_NEW_TAG = "offline:new"
const val OFFLINE_NEW_AREA_TAG = "offline:new:area"
const val OFFLINE_NEW_GPX_TAG = "offline:new:gpx"
fun offlineRegionTag(id: Long) = "offline:region:$id"
fun offlineRegionStatusTag(id: Long) = "offline:region:$id:status"
fun offlineRegionUpdateTag(id: Long) = "offline:region:$id:update"

private val GPX_TYPES = arrayOf("application/gpx+xml", "application/xml", "text/xml", "application/octet-stream")

@Composable
fun OfflineScreen(
    onPickArea: () -> Unit,
    onNewFromDraft: () -> Unit,
    onShowOnMap: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: OfflineViewModel = hiltViewModel(),
) {
    val regions by viewModel.regions.collectAsStateWithLifecycle()
    val gpxError by viewModel.gpxError.collectAsStateWithLifecycle()
    val latestMapVersion by viewModel.latestMapVersion.collectAsStateWithLifecycle()
    var menuOpen by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<OfflineRegion?>(null) }
    val trailRegions by viewModel.trailRegions.collectAsStateWithLifecycle()
    val autoTrails by viewModel.autoTrailsOn.collectAsStateWithLifecycle()
    var pickTrails by remember { mutableStateOf(false) }
    var confirmTrailDelete by remember { mutableStateOf<TrailRegion?>(null) }
    var confirmRoutingDelete by remember { mutableStateOf(false) }
    val routingTiles by viewModel.routingTiles.collectAsStateWithLifecycle()
    val openGpx = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.corridorFromGpx(uri, onNewFromDraft)
    }

    Box(modifier.fillMaxSize().testTag(OFFLINE_SCREEN_TAG)) {
        LazyColumn(
            contentPadding = PaddingValues(start = Spacing.l, end = Spacing.l, top = Spacing.xl, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.m),
            modifier = Modifier.fillMaxSize(),
        ) {
            item {
                Text(
                    stringResource(R.string.offline_title),
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.semantics { heading() },
                )
            }
            if (gpxError) {
                item {
                    Text(stringResource(R.string.offline_gpx_error), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                }
            }
            val list = regions
            if (list != null && list.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.offline_empty),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(list.orEmpty(), key = { it.id }) { region ->
                RegionCard(
                    region = region,
                    updateAvailable = region.status == DownloadStatus.COMPLETE && region.mapVersion != null &&
                        latestMapVersion != null && region.mapVersion != latestMapVersion,
                    onPause = { viewModel.pause(region.id) },
                    onResume = { viewModel.resume(region.id) },
                    onRefresh = { viewModel.refresh(region.id) },
                    onDelete = { confirmDelete = region },
                    onShowOnMap = {
                        viewModel.showOnMap(region)
                        onShowOnMap()
                    },
                )
            }
            trailRegionsSection(
                regions = trailRegions,
                onAdd = {
                    viewModel.refreshTrailList()
                    pickTrails = true
                },
                onDownload = viewModel::downloadTrails,
                onDelete = { confirmTrailDelete = it },
                autoDownload = autoTrails,
                onAutoDownload = viewModel::setAutoTrails,
            )
            routingSection(routingTiles, onDelete = { confirmRoutingDelete = true })
        }

        Box(Modifier.align(Alignment.BottomEnd).padding(Spacing.l)) {
            ExtendedFloatingActionButton(
                onClick = { menuOpen = true },
                modifier = Modifier.testTag(OFFLINE_NEW_TAG),
            ) { Text(stringResource(R.string.offline_new)) }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.offline_new_area)) },
                    onClick = {
                        menuOpen = false
                        viewModel.pickAreaOnMap()
                        onPickArea()
                    },
                    modifier = Modifier.testTag(OFFLINE_NEW_AREA_TAG),
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.offline_new_gpx)) },
                    onClick = {
                        menuOpen = false
                        viewModel.dismissGpxError()
                        openGpx.launch(GPX_TYPES)
                    },
                    modifier = Modifier.testTag(OFFLINE_NEW_GPX_TAG),
                )
            }
        }
    }

    if (pickTrails) {
        TrailRegionPicker(
            regions = trailRegions,
            onPick = {
                viewModel.downloadTrails(it)
                pickTrails = false
            },
            onRetryList = viewModel::refreshTrailList,
            onDismiss = { pickTrails = false },
        )
    }

    if (confirmRoutingDelete) {
        AlertDialog(
            onDismissRequest = { confirmRoutingDelete = false },
            title = { Text(stringResource(R.string.routing_delete_title)) },
            text = { Text(stringResource(R.string.routing_delete_body)) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteRoutingData()
                    confirmRoutingDelete = false
                }) { Text(stringResource(R.string.routing_delete_confirm)) }
            },
            dismissButton = { TextButton(onClick = { confirmRoutingDelete = false }) { Text(stringResource(R.string.routing_delete_cancel)) } },
        )
    }
    confirmTrailDelete?.let { region ->
        AlertDialog(
            onDismissRequest = { confirmTrailDelete = null },
            title = { Text(if (region.isLongDistance) stringResource(R.string.trails_delete_routes_title) else stringResource(R.string.trails_delete_title, region.name)) },
            text = { Text(stringResource(if (region.isLongDistance) R.string.trails_delete_routes_body else R.string.trails_delete_body)) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteTrails(region.code)
                    confirmTrailDelete = null
                }) { Text(stringResource(R.string.offline_delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmTrailDelete = null }) { Text(stringResource(R.string.offline_cancel)) } },
        )
    }

    confirmDelete?.let { region ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(stringResource(R.string.offline_delete_title, region.name)) },
            text = { Text(stringResource(R.string.offline_delete_body)) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.delete(region.id)
                    confirmDelete = null
                }) { Text(stringResource(R.string.offline_delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text(stringResource(R.string.offline_cancel)) } },
        )
    }
}

@Composable
private fun RegionCard(
    region: OfflineRegion,
    updateAvailable: Boolean,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRefresh: () -> Unit,
    onDelete: () -> Unit,
    onShowOnMap: () -> Unit,
) {
    val context = LocalContext.current
    Card(
        modifier = Modifier.fillMaxWidth().testTag(offlineRegionTag(region.id)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text(region.name, style = MaterialTheme.typography.titleMedium)
            Text(statusText(region), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag(offlineRegionStatusTag(region.id)))
            if (region.status == DownloadStatus.DOWNLOADING || region.status == DownloadStatus.QUEUED || region.status == DownloadStatus.PAUSED) {
                LinearProgressIndicator(progress = { region.progress }, modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.xs))
            }
            Text(
                contentsText(region) + " · " + Formatter.formatShortFileSize(context, maxOf(region.downloadedBytes, 0)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (updateAvailable) {
                Text(
                    stringResource(R.string.offline_map_update),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag(offlineRegionUpdateTag(region.id)),
                )
            }
            region.lastError?.takeIf { region.status != DownloadStatus.COMPLETE }?.let {
                Text(stringResource(R.string.offline_last_error, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                TextButton(onClick = onShowOnMap) { Text(stringResource(R.string.offline_show_on_map)) }
                when (region.status) {
                    DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED ->
                        TextButton(onClick = onPause) { Text(stringResource(R.string.offline_pause)) }
                    DownloadStatus.PAUSED ->
                        TextButton(onClick = onResume) { Text(stringResource(R.string.offline_resume)) }
                    DownloadStatus.FAILED ->
                        TextButton(onClick = onResume) { Text(stringResource(R.string.offline_retry)) }
                    DownloadStatus.COMPLETE ->
                        TextButton(onClick = onRefresh) { Text(stringResource(R.string.offline_update)) }
                }
                TextButton(onClick = onDelete) { Text(stringResource(R.string.offline_delete)) }
            }
        }
    }
}

@Composable
private fun statusText(region: OfflineRegion): String {
    val locale = LocalConfiguration.current.locales[0]
    val percent = (region.progress * 100).toInt()
    return when (region.status) {
        DownloadStatus.QUEUED -> stringResource(if (region.wifiOnly) R.string.offline_status_waiting_wifi else R.string.offline_status_waiting)
        DownloadStatus.DOWNLOADING -> stringResource(R.string.offline_status_downloading, percent)
        DownloadStatus.PAUSED -> stringResource(R.string.offline_status_paused, percent)
        DownloadStatus.FAILED -> stringResource(R.string.offline_status_failed, percent)
        DownloadStatus.COMPLETE -> stringResource(
            R.string.offline_status_ready,
            region.updatedAt.atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)),
        )
    }
}

@Composable
private fun contentsText(region: OfflineRegion): String {
    val names = buildList {
        region.layerIds.mapNotNull { MapLayers.byId(it) }.sortedBy { MapLayers.all.indexOf(it) }.forEach { add(layerName(it.id)) }
        if (region.includeElevation) add(stringResource(R.string.offline_layer_elevation))
    }
    return stringResource(R.string.offline_contents, names.joinToString(", "), region.minZoom, region.maxZoom)
}

@Composable
internal fun layerName(id: String): String = stringResource(
    when (id) {
        MapLayers.OUTDOORS.id, MapLayers.WINTER.id -> R.string.offline_layer_outdoors
        MapLayers.TOPO.id -> R.string.offline_layer_topo
        MapLayers.AERIAL.id -> R.string.offline_layer_aerial
        MapLayers.HISTORIC.id -> R.string.offline_layer_historic
        MapLayers.HILLSHADE.id -> R.string.offline_layer_hillshade
        MapLayers.SLOPE.id -> R.string.offline_layer_slope
        MapLayers.PUBLIC_LANDS.id -> R.string.offline_layer_public_lands
        MapLayers.BURNS.id -> R.string.offline_layer_burns
        MapLayers.COVERAGE.id -> R.string.offline_layer_coverage
        MapLayers.EASEMENTS.id -> R.string.offline_layer_easements
        MapLayers.FS_ROADS.id -> R.string.offline_layer_fs_roads
        else -> R.string.offline_layer_other
    },
)
