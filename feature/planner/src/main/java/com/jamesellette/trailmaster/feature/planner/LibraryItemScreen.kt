/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.planner

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jamesellette.trailmaster.core.ui.component.StatTile
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import com.jamesellette.trailmaster.feature.map.ExportSheet
import com.jamesellette.trailmaster.feature.map.LinesPreviewMap
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import com.jamesellette.trailmaster.feature.map.R as MapR

const val LIBRARY_ITEM_TAG = "screen:libraryItem"
const val LIBRARY_EXPORT_TAG = "library:export"

/** A saved route or recording: its line on a map, its numbers, and export, download and delete. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
const val LIBRARY_EDIT_TAG = "library:edit"

@Composable
fun LibraryItemScreen(
    onBack: () -> Unit,
    onDownload: () -> Unit,
    modifier: Modifier = Modifier,
    onEdit: (Long) -> Unit = {},
    viewModel: LibraryItemViewModel = hiltViewModel(),
) {
    val item by viewModel.item.collectAsStateWithLifecycle()
    val missing by viewModel.missing.collectAsStateWithLifecycle()
    val layers by viewModel.layers.collectAsStateWithLifecycle()
    var exporting by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val units = TrailTheme.units
    Scaffold(
        modifier = modifier.testTag(LIBRARY_ITEM_TAG),
        topBar = {
            TopAppBar(
                title = { Text(item?.name.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(painterResource(MapR.drawable.ic_arrow_back), contentDescription = stringResource(R.string.library_back)) }
                },
                actions = {
                    viewModel.editableRouteId?.let { id ->
                        TextButton(onClick = { onEdit(id) }, modifier = Modifier.testTag(LIBRARY_EDIT_TAG)) { Text(stringResource(R.string.editor_edit)) }
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            val it = item
            when {
                missing -> Text(stringResource(R.string.library_missing), modifier = Modifier.align(Alignment.Center))
                it == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    LinesPreviewMap(lines = it.lines, points = it.waypoints.map { w -> w.second }, layers = layers, modifier = Modifier.fillMaxWidth().height(260.dp))
                    Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                        Text(it.name, style = MaterialTheme.typography.headlineSmall)
                        it.start?.let { start ->
                            Text(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withZone(ZoneId.systemDefault()).format(start), style = MaterialTheme.typography.bodyMedium)
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                            StatTile(stringResource(R.string.library_stat_distance), units.distance(it.distanceMeters))
                            StatTile(stringResource(R.string.library_stat_ascent), units.elevation(it.ascentMeters))
                            StatTile(stringResource(R.string.library_stat_descent), units.elevation(it.descentMeters))
                            it.moving?.let { m -> StatTile(stringResource(R.string.library_stat_moving), com.jamesellette.trailmaster.core.model.Measurement(units.duration(m.seconds), "")) }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                            FilledTonalButton(onClick = { exporting = true }, modifier = Modifier.testTag(LIBRARY_EXPORT_TAG)) { Text(stringResource(R.string.library_export)) }
                            OutlinedButton(onClick = { if (viewModel.prepareDownload()) onDownload() }) { Text(stringResource(R.string.library_download)) }
                            OutlinedButton(onClick = { confirmDelete = true }) { Text(stringResource(R.string.library_delete)) }
                        }
                        val named = it.waypoints.filter { w -> !w.first.isNullOrBlank() }
                        if (named.isNotEmpty()) {
                            Text(stringResource(R.string.library_waypoints), style = MaterialTheme.typography.titleMedium)
                            named.forEach { w -> Text(w.first.orEmpty(), style = MaterialTheme.typography.bodyMedium) }
                        }
                    }
                }
            }
        }
    }
    val current = item
    if (exporting && current != null) {
        ExportSheet(title = current.name, onDismiss = { exporting = false }) { format -> viewModel.export(format) }
    }
    if (confirmDelete && current != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.library_delete_title, current.name)) },
            text = { Text(stringResource(R.string.library_delete_body)) },
            confirmButton = { TextButton(onClick = { confirmDelete = false; viewModel.delete(onBack) }) { Text(stringResource(R.string.library_delete)) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.library_cancel)) } },
        )
    }
}
