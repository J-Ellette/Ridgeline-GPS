/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.planner

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jamesellette.trailmaster.core.data.library.LikelyDuplicate
import com.jamesellette.trailmaster.core.data.library.TracksAs
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import com.jamesellette.trailmaster.feature.map.LinesPreviewMap
import com.jamesellette.trailmaster.feature.map.R as MapR

const val IMPORT_SCREEN_TAG = "screen:import"
const val IMPORT_SAVE_TAG = "import:save"

/** A file from another app: what's in it, on a map, then saved in one go (or not at all). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportScreen(
    onBack: () -> Unit,
    onSaved: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ImportViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val layers by viewModel.layers.collectAsStateWithLifecycle()
    val tracksAs by viewModel.tracksAs.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val units = TrailTheme.units

    LaunchedEffect(state) {
        (state as? ImportState.Saved)?.let { saved ->
            val c = saved.counts
            val parts = listOfNotNull(
                c.routes.takeIf { it > 0 }?.let { resources.getQuantityString(R.plurals.import_routes, it, it) },
                c.recordings.takeIf { it > 0 }?.let { resources.getQuantityString(R.plurals.import_tracks, it, it) },
                c.places.takeIf { it > 0 }?.let { resources.getQuantityString(R.plurals.import_waypoints, it, it) },
            )
            Toast.makeText(context, resources.getString(R.string.import_saved, parts.joinToString(", ")), Toast.LENGTH_LONG).show()
            onSaved()
        }
        (state as? ImportState.MapAdded)?.let { added ->
            Toast.makeText(context, resources.getString(R.string.import_map_added, added.name), Toast.LENGTH_LONG).show()
            onSaved()
        }
    }

    Scaffold(
        modifier = modifier.testTag(IMPORT_SCREEN_TAG),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.import_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(painterResource(MapR.drawable.ic_arrow_back), contentDescription = stringResource(R.string.library_back)) }
                },
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (val s = state) {
                ImportState.Reading, is ImportState.Saved, is ImportState.MapAdded -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    Text(stringResource(R.string.import_reading), modifier = Modifier.padding(Spacing.m))
                }
                is ImportState.Failed -> Text(
                    when (s.reason) {
                        ImportState.Failed.Reason.UNREADABLE -> stringResource(R.string.import_unreadable)
                        ImportState.Failed.Reason.NOT_GPS -> stringResource(R.string.import_not_gps)
                        ImportState.Failed.Reason.BAD_FILE -> stringResource(R.string.import_error, s.detail.orEmpty())
                        ImportState.Failed.Reason.BAD_MAP -> stringResource(R.string.import_map_error, s.detail.orEmpty())
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.align(Alignment.Center).padding(Spacing.xl),
                )
                is ImportState.Ready -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    val file = s.file
                    LinesPreviewMap(
                        lines = file.routes.map { it.points } + file.tracks.flatMap { t -> t.segments.map { seg -> seg.map { it.point } } },
                        points = file.waypoints.map { it.point },
                        layers = layers,
                        modifier = Modifier.fillMaxWidth().height(260.dp),
                    )
                    Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        Text(file.name ?: stringResource(R.string.import_format, s.format.name), style = MaterialTheme.typography.headlineSmall)
                        Text(
                            listOfNotNull(
                                stringResource(R.string.import_format, s.format.name),
                                file.tracks.size.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.import_tracks, it, it) },
                                file.routes.size.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.import_routes, it, it) },
                                file.waypoints.size.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.import_waypoints, it, it) },
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        (file.tracks.map { (it.name ?: "") to it.lengthMeters } + file.routes.map { (it.name ?: "") to it.lengthMeters }).forEach { (name, length) ->
                            Text("${name.ifBlank { "—" }}: ${units.distance(length)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        s.duplicates.forEach { d ->
                            Text(
                                when (d.reason) {
                                    LikelyDuplicate.Reason.SAME_START_TIME -> stringResource(R.string.import_duplicate_time, d.name)
                                    LikelyDuplicate.Reason.SAME_ROUTE -> stringResource(R.string.import_duplicate_route, d.name)
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        if (file.tracks.any { it.hasTimes }) {
                            Text(stringResource(R.string.import_tracks_as), style = MaterialTheme.typography.titleSmall)
                            listOf(TracksAs.RECORDINGS to R.string.import_as_recordings, TracksAs.ROUTES to R.string.import_as_routes).forEach { (option, label) ->
                                Row(
                                    Modifier.fillMaxWidth().selectable(selected = tracksAs == option, onClick = { viewModel.tracksAs.value = option }, role = Role.RadioButton),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    RadioButton(selected = tracksAs == option, onClick = null)
                                    Text(stringResource(label), modifier = Modifier.padding(start = Spacing.s))
                                }
                            }
                        }
                        Button(onClick = viewModel::save, modifier = Modifier.fillMaxWidth().testTag(IMPORT_SAVE_TAG)) { Text(stringResource(R.string.import_save)) }
                    }
                }
            }
        }
    }
}
