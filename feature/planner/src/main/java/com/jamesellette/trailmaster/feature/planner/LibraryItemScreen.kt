/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.planner

import com.jamesellette.trailmaster.core.ui.component.CoordinateText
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.remember
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.RouteStats
import com.jamesellette.trailmaster.feature.map.ProfileState
import com.jamesellette.trailmaster.feature.map.RouteStatsSection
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
const val LIBRARY_MORE_TAG = "library:more"

/** The picked day on the route page's map, and the rest of the route under it. */
private const val DAY_COLOR = "#FF6D00"
private const val DAY_OTHER_COLOR = "#90A4AE"
const val LIBRARY_RENAME_TAG = "library:rename"
const val LIBRARY_DUPLICATE_TAG = "library:duplicate"
const val LIBRARY_REVERSE_TAG = "library:reverse"
const val LIBRARY_COLLECT_TAG = "library:collect"
const val LIBRARY_SHARE_TAG = "library:share"
const val LIBRARY_AS_ROUTE_TAG = "library:as-route"

@Composable
fun LibraryItemScreen(
    onBack: () -> Unit,
    onDownload: () -> Unit,
    modifier: Modifier = Modifier,
    onEdit: (Long) -> Unit = {},
    /** Opens another route's page (a duplicate just made). */
    onOpenRoute: (Long) -> Unit = {},
    /** Start hike (Session 20A): this is being followed; open the Record tab to start recording. */
    onStartHike: () -> Unit = {},
    /** An expedition on this route (Session E02). */
    onOpenExpedition: (Long) -> Unit = {},
    viewModel: LibraryItemViewModel = hiltViewModel(),
) {
    val profile by viewModel.profile.collectAsStateWithLifecycle()
    val pace by viewModel.pace.collectAsStateWithLifecycle()
    val steepnessOn by viewModel.steepnessOn.collectAsStateWithLifecycle()
    val warnings by viewModel.warnings.collectAsStateWithLifecycle()
    val days by viewModel.days.collectAsStateWithLifecycle()
    var sharingDay by rememberSaveable { mutableStateOf<Int?>(null) }
    var cursor by remember { mutableStateOf<GeoPoint?>(null) }
    var gaps by remember { mutableStateOf<List<List<GeoPoint>>>(emptyList()) }
    var menu by remember { mutableStateOf(false) }
    var renaming by rememberSaveable { mutableStateOf(false) }
    val copySuffix = stringResource(R.string.library_copy_name)
    val item by viewModel.item.collectAsStateWithLifecycle()
    val sends by viewModel.sends.collectAsStateWithLifecycle()
    val missing by viewModel.missing.collectAsStateWithLifecycle()
    val layers by viewModel.layers.collectAsStateWithLifecycle()
    var exporting by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var collecting by rememberSaveable { mutableStateOf(false) }
    var savingRoute by rememberSaveable { mutableStateOf(false) }
    var openHazard by remember { mutableStateOf<String?>(null) }
    openHazard?.let { id -> com.jamesellette.trailmaster.feature.map.HazardSheet(id, onDismiss = { openHazard = null }) }
    val shareContext = androidx.compose.ui.platform.LocalContext.current
    val units = TrailTheme.units
    // Session 23G: a hike's photos and timeline (nothing for a route).
    val storyModel: HikeStoryViewModel = hiltViewModel()
    val story by storyModel.state.collectAsStateWithLifecycle()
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
                        Box {
                            IconButton(onClick = { menu = true }, modifier = Modifier.testTag(LIBRARY_MORE_TAG)) {
                                Icon(painterResource(R.drawable.ic_more), contentDescription = stringResource(R.string.library_more))
                            }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(text = { Text(stringResource(R.string.library_rename)) }, onClick = { menu = false; renaming = true }, modifier = Modifier.testTag(LIBRARY_RENAME_TAG))
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.library_duplicate)) },
                                    onClick = {
                                        menu = false
                                        viewModel.duplicate(String.format(copySuffix, item?.name.orEmpty()), onOpenRoute)
                                    },
                                    modifier = Modifier.testTag(LIBRARY_DUPLICATE_TAG),
                                )
                                DropdownMenuItem(text = { Text(stringResource(R.string.library_reverse)) }, onClick = { menu = false; viewModel.reverse() }, modifier = Modifier.testTag(LIBRARY_REVERSE_TAG))
                            }
                        }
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
                    // A picked day (Session 17A): its own profile, stats and line.
                    val day = days?.selected?.let { i -> days?.days?.getOrNull(i) }
                    val shownProfile: ProfileState = day?.let { d -> d.profile?.let { ProfileState.Loaded(it) } ?: ProfileState.Unavailable } ?: profile
                    val runs = (shownProfile as? ProfileState.Loaded)?.takeIf { steepnessOn }?.let { p -> RouteStats.steepness(p.profile) }
                    LinesPreviewMap(
                        lines = it.lines,
                        points = if (it.kind == LibraryKind.RECORDING) emptyList() else it.waypoints.map { w -> w.second },
                        // A recording's waypoints are its field markers (Session 18B): labelled pins.
                        labelled = if (it.kind == LibraryKind.RECORDING) it.waypoints.map { w -> w.second to w.first.orEmpty() } else emptyList(),
                        layers = layers,
                        cursor = cursor,
                        colored = runs?.map { r -> r.points to r.steepness.color }
                            ?: day?.let { d -> it.lines.map { l -> l to DAY_OTHER_COLOR } + listOf(d.day.line to DAY_COLOR) },
                        warnings = warnings.orEmpty().map { w -> w.at },
                        gaps = gaps,
                        photos = story.photos.mapIndexedNotNull { i, p -> p.point?.let { pt -> pt to "${i + 1}" } },
                        modifier = Modifier.fillMaxWidth().height(260.dp),
                    )
                    Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                        Text(it.name, style = MaterialTheme.typography.headlineSmall)
                        val line = remember(it.lines) { it.lines.flatten() }
                        if (line.size < 2) {
                            // A recording with almost no GPS points (Session 23C1: a short test indoors): there's
                            // no line to follow, so no Start hike or readiness check, which can't run without one.
                            Text(
                                stringResource(if (it.kind == LibraryKind.RECORDING) R.string.library_too_few_points else R.string.library_no_line),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            com.jamesellette.trailmaster.feature.map.StartHikeButton(
                                target = viewModel.followTarget(it.name),
                                line = line,
                                startHike = viewModel.startHike,
                                onStarted = onStartHike,
                            )
                            // Session 20B: whether it all works with no signal, again after every edit.
                            com.jamesellette.trailmaster.feature.map.ReadinessCard(
                                name = it.name,
                                line = line,
                                readiness = viewModel.startHike.readiness,
                                onGaps = { g -> gaps = g },
                            )
                        }
                        // Session 23F: hazards, water, snow, fire and alerts in one card.
                        if (line.size >= 2) {
                            com.jamesellette.trailmaster.feature.map.ConditionsSummaryCard(
                                line = line,
                                onDetail = { d ->
                                    if (d is com.jamesellette.trailmaster.feature.map.SummaryDetail.Hazard) openHazard = d.id
                                },
                            )
                        }
                        if (it.kind == LibraryKind.ROUTE && line.size >= 2) {
                            val waterRoute = remember(line, it.distanceMeters) {
                                com.jamesellette.trailmaster.core.model.WaterRoute.of(line, it.distanceMeters)
                            }
                            val waterStages = remember(days) {
                                days?.days.orEmpty().map { d ->
                                    com.jamesellette.trailmaster.core.model.WaterStage(d.day.stage.name, d.day.fromMeters, d.day.toMeters)
                                }
                            }
                            com.jamesellette.trailmaster.feature.map.WaterIntelligenceCard(
                                route = waterRoute,
                                profile = (profile as? ProfileState.Loaded)?.profile,
                                stages = waterStages,
                            )
                        }
                        // Session 21A: the forecast, alerts, sun and UV along it.
                        com.jamesellette.trailmaster.feature.map.WeatherCard(
                            line = it.lines.flatten(),
                            countyLines = it.lines,
                            weather = viewModel.startHike.weather,
                        )
                        // Session D01: tide-limited sections on it, for the trip's day when it has one.
                        val tideLine = remember(it.lines) { it.lines.flatten() }
                        com.jamesellette.trailmaster.feature.map.TideCard(
                            line = tideLine,
                            date = it.start?.atZone(java.time.ZoneId.systemDefault())?.toLocalDate()?.takeIf { d -> !d.isBefore(java.time.LocalDate.now()) },
                        )
                        // Session 21B: fires, avalanche forecast, snow and streams along it.
                        val conditionsLine = remember(it.lines) { it.lines.flatten() }
                        com.jamesellette.trailmaster.feature.map.ConditionsCard(
                            line = conditionsLine,
                            hazards = viewModel.startHike.hazards,
                        )
                        it.start?.let { start ->
                            Text(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withZone(ZoneId.systemDefault()).format(start), style = MaterialTheme.typography.bodyMedium)
                        }
                        if (it.kind == LibraryKind.ROUTE) {
                            RouteStatsSection(
                                lengthMeters = day?.day?.lengthMeters ?: it.distanceMeters,
                                profile = shownProfile,
                                pace = pace,
                                onPace = viewModel::setPace,
                                steepnessOn = steepnessOn,
                                onSteepness = { on -> viewModel.steepnessOn.value = on },
                                onCursor = { p -> cursor = p?.point },
                                onRetry = viewModel::measureProfile,
                                warnings = warnings.takeIf { day == null },
                                onWarning = { w -> cursor = w.at },
                            )
                            days?.let { d ->
                                RouteDaysSection(
                                    state = d,
                                    pace = pace,
                                    onSplit = viewModel::splitEvenly,
                                    onEndAt = viewModel::endDayAt,
                                    onJoin = viewModel::joinWithNext,
                                    onClear = viewModel::clearDays,
                                    onSelect = { i -> cursor = null; viewModel.selectDay(i) },
                                    onShareDay = { i -> sharingDay = i },
                                )
                            }
                            // Session E02: the route's days as one expedition.
                            viewModel.editableRouteId?.let { rid ->
                                ExpeditionEntryCard(routeId = rid, dayCount = days?.days?.size ?: 0, onOpen = onOpenExpedition)
                            }
                        } else FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                            StatTile(stringResource(R.string.library_stat_distance), units.distance(it.distanceMeters))
                            StatTile(stringResource(R.string.library_stat_ascent), units.elevation(it.ascentMeters))
                            StatTile(stringResource(R.string.library_stat_descent), units.elevation(it.descentMeters))
                            it.moving?.let { m -> StatTile(stringResource(R.string.library_stat_moving), com.jamesellette.trailmaster.core.model.Measurement(units.duration(m.seconds), "")) }
                            // Session 19A: from a watch through Health Connect, or estimated from body weight.
                            it.averageHeartRate?.let { hr -> StatTile(stringResource(R.string.library_stat_heart), com.jamesellette.trailmaster.core.model.Measurement("$hr", "bpm")) }
                            it.maxHeartRate?.let { hr -> StatTile(stringResource(R.string.library_stat_heart_max), com.jamesellette.trailmaster.core.model.Measurement("$hr", "bpm")) }
                            it.steps?.let { s -> StatTile(stringResource(R.string.library_stat_steps), com.jamesellette.trailmaster.core.model.Measurement(java.text.NumberFormat.getIntegerInstance().format(s), "")) }
                            it.caloriesKcal?.let { k -> StatTile(stringResource(R.string.library_stat_calories), com.jamesellette.trailmaster.core.model.Measurement(java.text.NumberFormat.getIntegerInstance().format(Math.round(k)), "kcal")) }
                        }
                        // Session 23G: photos on the track, the hike's timeline, the trip report.
                        if (it.kind == LibraryKind.RECORDING) HikeStorySection(onShow = { p -> cursor = p }, viewModel = storyModel)
                        // Session 23F: Water dry markers by a mapped spring, offered once as water reports.
                        viewModel.recordingId?.let { rid -> com.jamesellette.trailmaster.feature.map.MarkerWaterOffers(rid) }
                        // Session 19B: Strava (and any other app hikes are sent to).
                        sends.forEach { send -> HikeSendRow(send, onSend = { viewModel.sendTo(send.provider.id) }) }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                            FilledTonalButton(onClick = { exporting = true }, modifier = Modifier.testTag(LIBRARY_EXPORT_TAG)) { Text(stringResource(R.string.library_export)) }
                            OutlinedButton(onClick = { if (viewModel.prepareDownload()) onDownload() }) { Text(stringResource(R.string.library_download)) }
                            // Session 23D: collections, and a hike kept as a route to follow or edit.
                            OutlinedButton(onClick = { collecting = true }, modifier = Modifier.testTag(LIBRARY_COLLECT_TAG)) { Text(stringResource(R.string.plan_add_to_collection)) }
                            // Session 23F: a link that opens the route in the app, or a web page with its map.
                            if (it.kind == LibraryKind.ROUTE && line.size >= 2) {
                                OutlinedButton(onClick = { viewModel.shareLink { link -> shareText(shareContext, it.name, link) } }, modifier = Modifier.testTag(LIBRARY_SHARE_TAG)) {
                                    Text(stringResource(R.string.library_share_link))
                                }
                            }
                            if (it.kind == LibraryKind.RECORDING && line.size >= 2) {
                                OutlinedButton(onClick = { savingRoute = true }, modifier = Modifier.testTag(LIBRARY_AS_ROUTE_TAG)) { Text(stringResource(R.string.library_save_as_route)) }
                            }
                            OutlinedButton(onClick = { confirmDelete = true }) { Text(stringResource(R.string.library_delete)) }
                        }
                        val named = it.waypoints.filter { w -> !w.first.isNullOrBlank() }
                        if (named.isNotEmpty()) {
                            Text(
                                stringResource(if (it.kind == LibraryKind.RECORDING) R.string.library_markers else R.string.library_waypoints),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            named.forEach { w ->
                                Column {
                                    Text(w.first.orEmpty(), style = MaterialTheme.typography.bodyLarge)
                                    CoordinateText(w.second, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    val current = item
    if (exporting && current != null) {
        ExportSheet(title = current.name, onDismiss = { exporting = false }, activity = current.kind == LibraryKind.RECORDING) { format -> viewModel.export(format) }
    }
    sharingDay?.let { i ->
        ExportSheet(title = stringResource(R.string.day_heading, i + 1), onDismiss = { sharingDay = null }) { format -> viewModel.exportDay(i, format) }
    }
    if (renaming && current != null) {
        var name by rememberSaveable { mutableStateOf(current.name) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text(stringResource(R.string.library_rename)) },
            text = { OutlinedTextField(value = name, onValueChange = { v -> name = v.take(80) }, singleLine = true) },
            confirmButton = { TextButton(onClick = { renaming = false; viewModel.rename(name) }, enabled = name.isNotBlank()) { Text(stringResource(R.string.library_rename_save)) } },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text(stringResource(R.string.library_cancel)) } },
        )
    }
    if (collecting) {
        com.jamesellette.trailmaster.feature.map.CollectionPickerSheet(listOf(viewModel.ref), onDismiss = { collecting = false })
    }
    if (savingRoute && current != null) {
        NameDialog(
            title = stringResource(R.string.library_save_as_route),
            initial = current.name,
            onDismiss = { savingRoute = false },
            onSave = { name -> savingRoute = false; viewModel.saveAsRoute(name, onOpenRoute) },
        )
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

/** Shares [link] with its name through the share sheet (Session 23F). */
internal fun shareText(context: android.content.Context, name: String, link: String) {
    val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
        .putExtra(android.content.Intent.EXTRA_SUBJECT, name)
        .putExtra(android.content.Intent.EXTRA_TEXT, "$name\n$link")
    context.startActivity(android.content.Intent.createChooser(send, null).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
}
