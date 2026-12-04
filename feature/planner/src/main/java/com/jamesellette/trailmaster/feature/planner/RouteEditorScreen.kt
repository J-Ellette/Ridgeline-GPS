/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.planner

import android.text.format.Formatter
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.RoutingMode
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import com.jamesellette.trailmaster.feature.map.RouteEditorMap
import com.jamesellette.trailmaster.feature.map.RouteStatsSection
import com.jamesellette.trailmaster.feature.map.ProfileState
import com.jamesellette.trailmaster.core.model.HikingPace
import com.jamesellette.trailmaster.core.model.ProfilePoint
import com.jamesellette.trailmaster.core.model.RouteStats
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.jamesellette.trailmaster.feature.planner.RouteEditorViewModel.Companion.waiting
import com.jamesellette.trailmaster.feature.map.R as MapR

const val ROUTE_EDITOR_TAG = "screen:route-editor"
fun routeModeTag(mode: RoutingMode) = "route-mode:${mode.name}"
const val ROUTE_SAVE_TAG = "route-editor:save"
const val ROUTE_UNDO_TAG = "route-editor:undo"
const val ROUTE_REDO_TAG = "route-editor:redo"
const val ROUTE_DOWNLOAD_TAG = "route-editor:download"
const val ROUTE_DRAW_TAG = "route-editor:draw"
const val ROUTE_PROFILE_TOGGLE_TAG = "route-editor:profile"

/** Plan → New route, or Edit on a route's page (Session 15). */
@Composable
fun RouteEditorScreen(
    onBack: () -> Unit,
    onSaved: (Long) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: RouteEditorViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val layers by viewModel.layers.collectAsStateWithLifecycle()
    val pace by viewModel.pace.collectAsStateWithLifecycle()
    val density = LocalDensity.current

    LaunchedEffect(state.saved) { state.saved?.let(onSaved) }

    Box(modifier.fillMaxSize().testTag(ROUTE_EDITOR_TAG)) {
        if (state.loaded) {
            // Fit an existing route once; a new one starts where the user is.
            val initialBounds = remember(state.loaded) { BoundingBox.of(state.draft.line) }
            RouteEditorMap(
                draft = state.draft,
                selected = state.selected,
                layers = layers,
                onAdd = viewModel::add,
                onMove = viewModel::move,
                onDelete = viewModel::delete,
                onSelect = viewModel::select,
                drawing = state.drawing,
                onSketch = viewModel::sketch,
                steepness = (state.profile as? ProfileState.Loaded)?.takeIf { state.steepnessOn }?.let { RouteStats.steepness(it.profile) },
                cursor = state.cursor,
                warnings = state.warnings.orEmpty().map { it.at },
                initialBounds = initialBounds,
                topPaddingPx = with(density) { 160.dp.roundToPx() },
                bottomPaddingPx = with(density) { 240.dp.roundToPx() },
                modifier = Modifier.fillMaxSize(),
            )
        }
        TopPanel(
            name = state.name,
            mode = state.mode,
            drawing = state.drawing,
            onDrawing = viewModel::setDrawing,
            canSave = state.draft.points.size >= 2,
            onName = viewModel::setName,
            onMode = viewModel::setMode,
            onBack = onBack,
            onSave = viewModel::save,
            modifier = Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.statusBars),
        )
        BottomPanel(
            state = state,
            pace = pace,
            onPace = viewModel::setPace,
            onSteepness = viewModel::setSteepness,
            onCursor = { viewModel.setCursor(it?.point) },
            onRetryProfile = viewModel::retryProfile,
            onUndo = viewModel::undo,
            onRedo = viewModel::redo,
            onReverse = viewModel::reverse,
            onDownload = viewModel::downloadMissing,
            modifier = Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.navigationBars),
        )
    }
}

@Composable
private fun TopPanel(
    name: String,
    mode: RoutingMode,
    drawing: Boolean,
    onDrawing: (Boolean) -> Unit,
    canSave: Boolean,
    onName: (String) -> Unit,
    onMode: (RoutingMode) -> Unit,
    onBack: () -> Unit,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(modifier.fillMaxWidth().padding(Spacing.s), shape = MaterialTheme.shapes.large, tonalElevation = 3.dp, shadowElevation = 3.dp) {
        Column(Modifier.padding(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(painterResource(MapR.drawable.ic_arrow_back), contentDescription = stringResource(R.string.library_back))
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = onName,
                    placeholder = { Text(stringResource(R.string.editor_default_name)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                FilledIconToggleButton(checked = drawing, onCheckedChange = onDrawing, modifier = Modifier.testTag(ROUTE_DRAW_TAG)) {
                    Icon(painterResource(R.drawable.ic_draw), contentDescription = stringResource(R.string.editor_draw))
                }
                TextButton(onClick = onSave, enabled = canSave, modifier = Modifier.testTag(ROUTE_SAVE_TAG)) {
                    Text(stringResource(R.string.editor_save))
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                listOf(
                    RoutingMode.SNAP_TO_TRAILS to R.string.editor_mode_trails,
                    RoutingMode.SNAP_TO_ROADS to R.string.editor_mode_roads,
                    RoutingMode.STRAIGHT_LINE to R.string.editor_mode_straight,
                ).forEach { (m, label) ->
                    FilterChip(
                        selected = m == mode,
                        onClick = { onMode(m) },
                        label = { Text(stringResource(label)) },
                        modifier = Modifier.testTag(routeModeTag(m)),
                    )
                }
            }
        }
    }
}

@Composable
private fun BottomPanel(
    state: RouteEditorState,
    pace: HikingPace,
    onPace: (HikingPace) -> Unit,
    onSteepness: (Boolean) -> Unit,
    onCursor: (ProfilePoint?) -> Unit,
    onRetryProfile: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onReverse: () -> Unit,
    onDownload: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val units = TrailTheme.units
    val context = LocalContext.current
    var expanded by rememberSaveable { mutableStateOf(false) }
    val profile = (state.profile as? ProfileState.Loaded)?.profile
    val time = profile?.let { RouteStats.movingTime(it, pace) } ?: RouteStats.movingTime(state.lengthMeters, pace)
    Surface(modifier.fillMaxWidth().padding(Spacing.s), shape = MaterialTheme.shapes.large, tonalElevation = 3.dp, shadowElevation = 3.dp) {
        Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    if (state.drawing) {
                        if (state.draft.points.size >= 2) {
                            Text(
                                stringResource(R.string.editor_stats_time, units.distance(state.lengthMeters).toString(), units.elevation(state.climb.first).toString(), units.duration(time.seconds)),
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                        Text(stringResource(R.string.editor_hint_draw), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else if (state.draft.points.size < 2) {
                        Text(stringResource(R.string.editor_hint), style = MaterialTheme.typography.bodyMedium)
                    } else {
                        val (up, _) = state.climb
                        Text(
                            stringResource(R.string.editor_stats_time, units.distance(state.lengthMeters).toString(), units.elevation(up).toString(), units.duration(time.seconds)),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        if (!expanded) Text(
                            stringResource(R.string.editor_hint_short),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButton(onClick = onReverse, enabled = state.draft.points.size >= 2) {
                    Icon(painterResource(R.drawable.ic_swap), contentDescription = stringResource(R.string.editor_reverse))
                }
                IconButton(onClick = onUndo, enabled = state.canUndo, modifier = Modifier.testTag(ROUTE_UNDO_TAG)) {
                    Icon(painterResource(R.drawable.ic_undo), contentDescription = stringResource(R.string.editor_undo))
                }
                IconButton(onClick = onRedo, enabled = state.canRedo, modifier = Modifier.testTag(ROUTE_REDO_TAG)) {
                    Icon(painterResource(R.drawable.ic_redo), contentDescription = stringResource(R.string.editor_redo))
                }
            }
            val warningCount = state.warnings?.size ?: 0
            if (!expanded && warningCount > 0) {
                Text(
                    pluralStringResource(R.plurals.editor_warnings, warningCount, warningCount),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (state.draft.points.size >= 2) {
                TextButton(onClick = { expanded = !expanded }, modifier = Modifier.testTag(ROUTE_PROFILE_TOGGLE_TAG)) {
                    Text(stringResource(if (expanded) R.string.editor_profile_hide else R.string.editor_profile_show))
                }
                if (expanded) {
                    // Capped and scrolling, so the map stays in view above it.
                    RouteStatsSection(
                        modifier = Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState()),
                        lengthMeters = state.lengthMeters,
                        profile = state.profile ?: ProfileState.Loading,
                        pace = pace,
                        onPace = onPace,
                        steepnessOn = state.steepnessOn,
                        onSteepness = onSteepness,
                        onCursor = onCursor,
                        onRetry = onRetryProfile,
                        chartHeight = 96.dp,
                        warnings = state.warnings,
                        onWarning = { onCursor(ProfilePoint(it.fromMeters, it.at, 0.0)) },
                    )
                }
            }
            if (state.routing > 0) LinearProgressIndicator(Modifier.fillMaxWidth())
            val missing = state.missing
            when {
                missing != null && missing.progress != null -> {
                    val total = missing.bytes ?: 0L
                    Text(
                        stringResource(R.string.editor_downloading, Formatter.formatShortFileSize(context, total)),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (total > 0) {
                        LinearProgressIndicator(progress = { (missing.progress.toFloat() / total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                    }
                }
                missing != null -> {
                    Text(
                        if (missing.offline) {
                            stringResource(R.string.editor_missing_offline)
                        } else if (missing.failed) {
                            stringResource(R.string.editor_missing_failed)
                        } else {
                            stringResource(R.string.editor_missing)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    if (!missing.offline) {
                        Button(onClick = onDownload, modifier = Modifier.testTag(ROUTE_DOWNLOAD_TAG)) {
                            Text(
                                missing.bytes?.let { stringResource(R.string.editor_download_size, Formatter.formatShortFileSize(context, it)) }
                                    ?: stringResource(R.string.editor_download),
                            )
                        }
                    }
                }
                state.noPath > 0 -> Text(
                    stringResource(R.string.editor_no_path),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                state.waiting() > 0 && state.routing == 0 && state.mode != RoutingMode.STRAIGHT_LINE -> Unit
            }
            Text(
                stringResource(MapR.string.route_editor_credit),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
