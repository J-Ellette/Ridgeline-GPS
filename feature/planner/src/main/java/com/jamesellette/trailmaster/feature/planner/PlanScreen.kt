/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.planner

import com.jamesellette.trailmaster.core.ui.component.copyCoordinates
import androidx.compose.material3.Button
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TouchTarget
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import com.jamesellette.trailmaster.feature.map.ExportSheet
import com.jamesellette.trailmaster.feature.map.shareFile
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.launch

const val PLAN_SCREEN_TAG = "screen:plan"
const val PLAN_IMPORT_TAG = "plan:import"
fun libraryRowTag(kind: String, id: Long) = "plan:$kind:$id"

/**
 * The Plan tab: your routes, recordings and places, with importing files from other apps. (The route
 * editor arrives in Session 15.)
 */
const val PLAN_GENERATE_TAG = "plan:generate"
const val PLAN_NEW_ROUTE_TAG = "plan:new-route"

@Composable
fun PlanScreen(
    onImport: (Uri) -> Unit,
    onOpenRoute: (Long) -> Unit,
    onOpenRecording: (Long) -> Unit,
    onSwitchingGuide: () -> Unit,
    modifier: Modifier = Modifier,
    onNewRoute: () -> Unit = {},
    onGenerateHike: () -> Unit = {},
    viewModel: PlanViewModel = hiltViewModel(),
) {
    val routes by viewModel.routes.collectAsStateWithLifecycle()
    val recordings by viewModel.recordings.collectAsStateWithLifecycle()
    val places by viewModel.places.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var exportPlaces by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val units = TrailTheme.units
    val dates = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withZone(ZoneId.systemDefault())
    // Any file: providers label GPX, FIT and KMZ files with all sorts of types, so the importer checks the content.
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) onImport(uri) }

    Column(modifier.fillMaxSize().testTag(PLAN_SCREEN_TAG).windowInsetsPadding(WindowInsets.statusBars)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.m), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Text(stringResource(R.string.plan_title), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            Button(onClick = onNewRoute, modifier = Modifier.testTag(PLAN_NEW_ROUTE_TAG)) {
                Text(stringResource(R.string.editor_new_route))
            }
            FilledTonalButton(onClick = { pick.launch(arrayOf("*/*")) }, modifier = Modifier.testTag(PLAN_IMPORT_TAG)) {
                Text(stringResource(R.string.library_import))
            }
        }
        FilledTonalButton(
            onClick = onGenerateHike,
            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.l).testTag(PLAN_GENERATE_TAG),
        ) {
            Text(stringResource(R.string.generate_open))
        }
        TextButton(onClick = onSwitchingGuide, modifier = Modifier.padding(horizontal = Spacing.s)) { Text(stringResource(R.string.library_switching)) }
        PrimaryTabRow(selectedTabIndex = tab) {
            listOf(R.string.library_routes to routes.size, R.string.library_recordings to recordings.size, R.string.library_places to places.size)
                .forEachIndexed { i, (label, count) ->
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text(stringResource(label) + if (count > 0) " ($count)" else "") })
                }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            when (tab) {
                0 -> {
                    if (routes.isEmpty()) item { Empty(stringResource(R.string.library_empty_routes)) }
                    items(routes, key = { it.id }) { r ->
                        LibraryRow(stringResource(R.string.library_route_row, units.distance(r.distanceMeters).toString(), units.elevation(r.ascentMeters).toString()), r.name, libraryRowTag("route", r.id)) { onOpenRoute(r.id) }
                    }
                }
                1 -> {
                    if (recordings.isEmpty()) item { Empty(stringResource(R.string.library_empty_recordings)) }
                    else item {
                        TextButton(onClick = {
                            scope.launch { shareFile(context, viewModel.statsCsv(), "text/csv") }
                        }, modifier = Modifier.padding(horizontal = Spacing.s)) { Text(stringResource(R.string.library_export_stats)) }
                    }
                    items(recordings, key = { it.id }) { r ->
                        LibraryRow(
                            stringResource(R.string.library_recording_row, dates.format(r.startedAt), units.distance(r.distanceMeters).toString(), units.duration(r.movingTimeMillis / 1000)),
                            r.name, libraryRowTag("recording", r.id),
                        ) { onOpenRecording(r.id) }
                    }
                }
                else -> {
                    if (places.isEmpty()) item { Empty(stringResource(R.string.library_empty_places)) }
                    else item {
                        TextButton(onClick = { exportPlaces = true }, modifier = Modifier.padding(horizontal = Spacing.s)) { Text(stringResource(R.string.library_export_places)) }
                    }
                    items(places, key = { it.id }) { p ->
                        // Tapping a place copies its coordinates in the chosen format (Session 18B).
                        val coordinates = TrailTheme.coordinates(p.point)
                        LibraryRow(
                            listOfNotNull(coordinates, p.point.elevationMeters?.let { units.elevation(it).toString() }, p.description).joinToString(" · "),
                            p.name, libraryRowTag("place", p.id),
                        ) {
                            copyCoordinates(context, coordinates)
                        }
                    }
                }
            }
        }
    }
    if (exportPlaces) {
        ExportSheet(title = stringResource(R.string.library_places), onDismiss = { exportPlaces = false }) { format -> viewModel.placesFile(format) }
    }
}

@Composable
private fun LibraryRow(detail: String, name: String, tag: String, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = TouchTarget.min)
            .clickable(onClick = onClick)
            .padding(horizontal = Spacing.l, vertical = Spacing.s)
            .testTag(tag),
    ) {
        Text(name, style = MaterialTheme.typography.titleMedium)
        if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    HorizontalDivider()
}

@Composable
private fun Empty(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(Spacing.l))
}
