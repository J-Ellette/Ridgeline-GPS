/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.planner

import android.widget.Toast
import android.text.format.Formatter
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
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
import com.jamesellette.trailmaster.core.data.usermaps.geopdf.GeoPdfException
import java.text.NumberFormat
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import com.jamesellette.trailmaster.feature.map.LinesPreviewMap
import com.jamesellette.trailmaster.feature.map.R as MapR

const val IMPORT_SCREEN_TAG = "screen:import"
const val IMPORT_SAVE_TAG = "import:save"
const val IMPORT_MAP_ADD_TAG = "import:map-add"
const val IMPORT_MAP_CANCEL_TAG = "import:map-cancel"

/** A file from another app: what's in it, on a map, then saved in one go (or not at all). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportScreen(
    onBack: () -> Unit,
    onSaved: () -> Unit,
    /** A GeoPDF was added (Session X2): go to the map, which moves to it. */
    onShowMap: () -> Unit = onSaved,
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
            if (added.showOnMap) onShowMap() else onSaved()
        }
    }
    // Drawing a big map takes a while: keep the screen on so it isn't stopped.
    val view = LocalView.current
    val importing = state is ImportState.MapImporting
    DisposableEffect(importing) {
        view.keepScreenOn = importing
        onDispose { view.keepScreenOn = false }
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
                ImportState.Reading, ImportState.ReadingBigMap, is ImportState.Saved, is ImportState.MapAdded -> Column(
                    Modifier.align(Alignment.Center).padding(Spacing.xl),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator()
                    Text(stringResource(R.string.import_reading), modifier = Modifier.padding(Spacing.m))
                    if (s == ImportState.ReadingBigMap) {
                        Text(
                            stringResource(R.string.import_pdf_big),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                    }
                }
                is ImportState.Failed -> Text(
                    when (s.reason) {
                        ImportState.Failed.Reason.UNREADABLE -> stringResource(R.string.import_unreadable)
                        ImportState.Failed.Reason.NOT_GPS -> stringResource(R.string.import_not_gps)
                        ImportState.Failed.Reason.BAD_FILE -> stringResource(R.string.import_error, s.detail.orEmpty())
                        ImportState.Failed.Reason.BAD_MAP -> stringResource(R.string.import_map_error, s.detail.orEmpty())
                        ImportState.Failed.Reason.BAD_PDF -> when (s.pdf) {
                            GeoPdfException.Reason.ENCRYPTED -> stringResource(R.string.import_pdf_locked)
                            GeoPdfException.Reason.NOT_GEOREFERENCED -> stringResource(R.string.import_pdf_not_map)
                            GeoPdfException.Reason.UNKNOWN_PROJECTION -> stringResource(R.string.import_pdf_projection, s.detail.orEmpty())
                            GeoPdfException.Reason.BAD_COORDINATES -> stringResource(R.string.import_pdf_bad_coordinates)
                            GeoPdfException.Reason.UNREADABLE, null -> stringResource(R.string.import_pdf_unreadable)
                        }
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.align(Alignment.Center).padding(Spacing.xl),
                )
                // One branch for both, so starting or cancelling keeps the scroll position and the map.
                is ImportState.MapPreview, is ImportState.MapImporting -> MapPdf(
                    preview = if (s is ImportState.MapImporting) s.preview else s as ImportState.MapPreview,
                    progress = (s as? ImportState.MapImporting)?.progress,
                    layers = layers,
                    onAdd = viewModel::importMap,
                    onCancel = viewModel::cancelMap,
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

/** A GeoPDF (Session X2): the page with the part that's kept outlined, where it is, and Add or Cancel. */
@Composable
private fun MapPdf(
    preview: ImportState.MapPreview,
    progress: Float?,
    layers: com.jamesellette.trailmaster.core.model.LayerSelection?,
    onAdd: () -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    val units = TrailTheme.units
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Image(
            bitmap = preview.page.asImageBitmap(),
            contentDescription = stringResource(R.string.import_pdf_page),
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp).padding(top = Spacing.s),
        )
        Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Text(preview.name, style = MaterialTheme.typography.headlineSmall)
            Text(
                stringResource(
                    R.string.import_pdf_details,
                    NumberFormat.getIntegerInstance().format(preview.scale),
                    units.distance(preview.widthMeters),
                    units.distance(preview.heightMeters),
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(stringResource(R.string.import_pdf_frame), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            LinesPreviewMap(lines = listOf(preview.frame), points = emptyList(), layers = layers, modifier = Modifier.fillMaxWidth().height(200.dp))
            Text(
                stringResource(
                    R.string.import_pdf_size,
                    preview.plan.minZoom,
                    preview.plan.maxZoom,
                    Formatter.formatShortFileSize(context, preview.plan.estimatedBytes),
                    preview.projection,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (progress == null) {
                Button(onClick = onAdd, modifier = Modifier.fillMaxWidth().testTag(IMPORT_MAP_ADD_TAG)) { Text(stringResource(R.string.import_pdf_add)) }
            } else {
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                Text(stringResource(R.string.import_pdf_drawing, (progress * 100).toInt()), style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth().testTag(IMPORT_MAP_CANCEL_TAG)) { Text(stringResource(R.string.import_pdf_cancel)) }
            }
        }
    }
}
