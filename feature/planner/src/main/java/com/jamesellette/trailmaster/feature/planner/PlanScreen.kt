/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.planner

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jamesellette.trailmaster.core.data.library.MapContents
import com.jamesellette.trailmaster.core.model.ItemKind
import com.jamesellette.trailmaster.core.model.ItemRef
import com.jamesellette.trailmaster.core.model.LibraryEntry
import com.jamesellette.trailmaster.core.model.LibrarySearch
import com.jamesellette.trailmaster.core.model.LibrarySort
import com.jamesellette.trailmaster.core.model.Place
import com.jamesellette.trailmaster.core.model.Recording
import com.jamesellette.trailmaster.core.model.SavedList
import com.jamesellette.trailmaster.core.model.UnitFormatter
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TouchTarget
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import com.jamesellette.trailmaster.feature.map.CollectionPickerSheet
import com.jamesellette.trailmaster.feature.map.ExportSheet
import com.jamesellette.trailmaster.feature.map.LinesPreviewMap
import com.jamesellette.trailmaster.feature.map.LocationSheet
import com.jamesellette.trailmaster.feature.map.Spot
import com.jamesellette.trailmaster.feature.map.shareFile
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.launch
import com.jamesellette.trailmaster.feature.map.R as MapR

const val PLAN_SCREEN_TAG = "screen:plan"
const val PLAN_IMPORT_TAG = "plan:import"
const val PLAN_GENERATE_TAG = "plan:generate"
const val PLAN_AI_TAG = "plan:ai"
const val PLAN_NEW_ROUTE_TAG = "plan:new-route"
const val PLAN_SEARCH_TAG = "plan:search"
const val PLAN_SORT_TAG = "plan:sort"
const val PLAN_SELECTION_TAG = "plan:selection"
const val PLAN_ADD_SELECTED_TAG = "plan:selection:add"
const val PLAN_NEW_COLLECTION_TAG = "plan:new-collection"
const val PLAN_TRAILS_MAP_TAG = "plan:trails:map"
const val PLAN_COMPARE_TAG = "plan:selection:compare"
const val PLAN_GOOD_TODAY_TAG = "plan:trails:good-today"
fun libraryRowTag(kind: String, id: Long) = "plan:$kind:$id"
fun libraryRowTag(ref: ItemRef) = "plan:${ref.kind.name.lowercase()}:${ref.id}"
fun collectionRowTag(id: Long) = "plan:collection:$id"

/** The Plan tab's lists, in order. */
const val PLAN_TAB_ROUTES = 0
const val PLAN_TAB_RECORDINGS = 1
const val PLAN_TAB_PLACES = 2
const val PLAN_TAB_TRAILS = 3
const val PLAN_TAB_COLLECTIONS = 4

private val aiRouteSearchEnabled = false

/** Which saved trails the Trails tab shows. */
private enum class TrailsShown { ALL, WISHLIST, DONE }

/**
 * The Plan tab: your routes, recordings, places, saved trails and collections (Session 23D), one search
 * across all of them, and importing files from other apps. Press and hold a row to pick several and put
 * them in a collection.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PlanScreen(
    onImport: (Uri) -> Unit,
    onOpenRoute: (Long) -> Unit,
    onOpenRecording: (Long) -> Unit,
    onSwitchingGuide: () -> Unit,
    modifier: Modifier = Modifier,
    onNewRoute: () -> Unit = {},
    onGenerateHike: () -> Unit = {},
    onAiDraft: (String, String) -> Unit = { _, _ -> },
    onAiAccount: () -> Unit = {},
    onOpenTrail: (String) -> Unit = {},
    onOpenCollection: (Long) -> Unit = {},
    /** Compare 2 to 4 picked routes and trails (Session 23H). */
    onCompare: (List<ItemRef>) -> Unit = {},
    /** Good today for saved and nearby trails (Session 23H). */
    onGoodToday: () -> Unit = {},
    /** A list to show (Profile's shortcuts), once; [onTabShown] clears it. */
    requestedTab: Int? = null,
    onTabShown: () -> Unit = {},
    viewModel: PlanViewModel = hiltViewModel(),
) {
    val routes by viewModel.routes.collectAsStateWithLifecycle()
    val recordings by viewModel.recordings.collectAsStateWithLifecycle()
    val places by viewModel.places.collectAsStateWithLifecycle()
    val entries by viewModel.entries.collectAsStateWithLifecycle()
    val collections by viewModel.collectionList.collectAsStateWithLifecycle()
    val layers by viewModel.layers.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(PLAN_TAB_ROUTES) }
    var query by rememberSaveable { mutableStateOf("") }
    var sortName by rememberSaveable { mutableStateOf(LibrarySort.RECENT.name) }
    val sort = LibrarySort.parse(sortName)
    var trailsShown by rememberSaveable { mutableStateOf(TrailsShown.ALL) }
    var trailsMap by rememberSaveable { mutableStateOf(false) }
    var selected by remember { mutableStateOf(emptySet<ItemRef>()) }
    var picking by remember { mutableStateOf(false) }
    var naming by rememberSaveable { mutableStateOf(false) }
    var exportPlaces by rememberSaveable { mutableStateOf(false) }
    var placeShown by remember { mutableStateOf<Place?>(null) }
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val units = TrailTheme.units
    // Any file: providers label GPX, FIT and KMZ files with all sorts of types, so the importer checks the content.
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) onImport(uri) }

    LaunchedEffect(requestedTab) {
        requestedTab?.let {
            tab = it
            query = ""
            onTabShown()
        }
    }

    val recordingsById = remember(recordings) { recordings.associateBy { it.id.toString() } }
    val placesById = remember(places) { places.associateBy { it.id.toString() } }

    fun open(entry: LibraryEntry) {
        val id = entry.ref.id
        when (entry.ref.kind) {
            ItemKind.ROUTE -> id.toLongOrNull()?.let(onOpenRoute)
            ItemKind.RECORDING -> id.toLongOrNull()?.let(onOpenRecording)
            ItemKind.TRAIL -> onOpenTrail(id)
            ItemKind.PLACE -> placeShown = placesById[id]
            ItemKind.COLLECTION -> id.toLongOrNull()?.let(onOpenCollection)
        }
    }

    fun tap(entry: LibraryEntry) {
        if (selected.isEmpty()) open(entry)
        else selected = if (entry.ref in selected) selected - entry.ref else selected + entry.ref
    }

    Column(modifier.fillMaxSize().testTag(PLAN_SCREEN_TAG).windowInsetsPadding(WindowInsets.statusBars)) {
        if (selected.isNotEmpty()) {
            // Picking several (Session 23D): what to do with them.
            Row(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer).padding(horizontal = Spacing.s, vertical = Spacing.s).testTag(PLAN_SELECTION_TAG),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { selected = emptySet() }) {
                    Icon(painterResource(MapR.drawable.ic_close), contentDescription = stringResource(R.string.plan_selection_clear))
                }
                Text(pluralStringResource(R.plurals.plan_selected, selected.size, selected.size), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (CompareRefs.canCompare(selected)) {
                    TextButton(onClick = { onCompare(selected.toList()); selected = emptySet() }, modifier = Modifier.testTag(PLAN_COMPARE_TAG)) {
                        Text(stringResource(R.string.plan_compare))
                    }
                }
                FilledTonalButton(onClick = { picking = true }, modifier = Modifier.testTag(PLAN_ADD_SELECTED_TAG)) { Text(stringResource(R.string.plan_add_to_collection)) }
            }
        } else {
            Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.m), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Text(stringResource(R.string.plan_title), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                Button(onClick = onNewRoute, modifier = Modifier.testTag(PLAN_NEW_ROUTE_TAG)) {
                    Text(stringResource(R.string.editor_new_route))
                }
                FilledTonalButton(onClick = { pick.launch(arrayOf("*/*")) }, modifier = Modifier.testTag(PLAN_IMPORT_TAG)) {
                    Text(stringResource(R.string.library_import))
                }
            }
            if (aiRouteSearchEnabled) AiRouteSearch(open = onAiDraft, signIn = onAiAccount, openTrail = onOpenTrail)
            FilledTonalButton(
                onClick = onGenerateHike,
                modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.l).testTag(PLAN_GENERATE_TAG),
            ) {
                Text(stringResource(R.string.generate_open))
            }
            TextButton(onClick = onSwitchingGuide, modifier = Modifier.padding(horizontal = Spacing.s)) { Text(stringResource(R.string.library_switching)) }
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it.take(100) },
            placeholder = { Text(stringResource(R.string.plan_search_hint)) },
            leadingIcon = { Icon(painterResource(MapR.drawable.ic_search), contentDescription = null) },
            trailingIcon = {
                if (query.isNotEmpty()) IconButton(onClick = { query = "" }) {
                    Icon(painterResource(MapR.drawable.ic_close), contentDescription = stringResource(R.string.plan_search_clear))
                }
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.xs).testTag(PLAN_SEARCH_TAG),
        )

        if (query.isNotBlank()) {
            // One search across everything (Session 23D), then collections by name.
            val found = remember(query, entries, sort) { LibrarySearch.find(query, entries, sort) }
            val foundCollections = remember(query, collections) {
                collections.filter { c -> LibrarySearch.matches(query, LibraryEntry(ItemRef(ItemKind.ROUTE, ""), c.name, c.updatedAt)) }
            }
            LazyColumn(Modifier.fillMaxSize()) {
                if (found.isEmpty() && foundCollections.isEmpty()) item { Empty(stringResource(R.string.plan_search_none, query.trim())) }
                items(foundCollections, key = { "c" + it.id }) { c ->
                    LibraryRow(
                        name = c.name,
                        detail = stringResource(R.string.plan_kind_collection) + " · " + pluralStringResource(MapR.plurals.collections_items, c.itemCount, c.itemCount),
                        tag = collectionRowTag(c.id),
                        selected = false,
                        onClick = { onOpenCollection(c.id) },
                    )
                }
                items(found, key = { it.ref.kind.name + it.ref.id }) { e ->
                    LibraryRow(
                        name = e.name,
                        detail = stringResource(kindLabel(e.ref.kind)) + " · " + detailOf(e, recordingsById, placesById, units),
                        tag = libraryRowTag(e.ref),
                        selected = e.ref in selected,
                        onClick = { tap(e) },
                        onLongClick = { selected = selected + e.ref },
                    )
                }
            }
        } else {
            PrimaryScrollableTabRow(selectedTabIndex = tab, edgePadding = Spacing.s) {
                val trailCount = entries.count { it.ref.kind == ItemKind.TRAIL }
                listOf(
                    R.string.library_routes to routes.size,
                    R.string.library_recordings to recordings.size,
                    R.string.library_places to places.size,
                    R.string.library_trails to trailCount,
                    R.string.library_collections to collections.size,
                ).forEachIndexed { i, (label, count) ->
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text(stringResource(label) + if (count > 0) " ($count)" else "") })
                }
            }
            val kind = when (tab) {
                PLAN_TAB_ROUTES -> ItemKind.ROUTE
                PLAN_TAB_RECORDINGS -> ItemKind.RECORDING
                PLAN_TAB_PLACES -> ItemKind.PLACE
                PLAN_TAB_TRAILS -> ItemKind.TRAIL
                else -> null
            }
            if (kind == null) {
                CollectionsList(collections, onOpen = onOpenCollection, onNew = { naming = true })
            } else {
                val shown = remember(entries, kind, sort, trailsShown) {
                    sort.apply(
                        entries.filter { e ->
                            e.ref.kind == kind && when (trailsShown) {
                                TrailsShown.ALL -> true
                                TrailsShown.WISHLIST -> SavedList.WISHLIST in e.lists
                                TrailsShown.DONE -> SavedList.DONE in e.lists
                            }.let { ok -> ok || kind != ItemKind.TRAIL }
                        },
                    )
                }
                LazyColumn(Modifier.fillMaxSize()) {
                    item {
                        Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.s), verticalAlignment = Alignment.CenterVertically) {
                            SortButton(sort, distance = kind != ItemKind.PLACE, onSort = { sortName = it.name })
                            Box(Modifier.weight(1f))
                            when (kind) {
                                ItemKind.RECORDING -> if (recordings.isNotEmpty()) TextButton(onClick = {
                                    scope.launch { shareFile(context, viewModel.statsCsv(), "text/csv") }
                                }) { Text(stringResource(R.string.library_export_stats)) }
                                ItemKind.PLACE -> if (places.isNotEmpty()) TextButton(onClick = { exportPlaces = true }) { Text(stringResource(R.string.library_export_places)) }
                                ItemKind.TRAIL -> Row {
                                    TextButton(onClick = onGoodToday, modifier = Modifier.testTag(PLAN_GOOD_TODAY_TAG)) { Text(stringResource(R.string.plan_good_today)) }
                                    if (shown.isNotEmpty()) TextButton(onClick = { trailsMap = !trailsMap }, modifier = Modifier.testTag(PLAN_TRAILS_MAP_TAG)) {
                                        Text(stringResource(if (trailsMap) R.string.plan_trails_hide_map else R.string.plan_trails_show_map))
                                    }
                                }
                                else -> Unit
                            }
                        }
                    }
                    if (kind == ItemKind.TRAIL) {
                        item {
                            Row(Modifier.padding(horizontal = Spacing.l), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                                TrailsShown.entries.forEach { s ->
                                    FilterChip(
                                        selected = trailsShown == s,
                                        onClick = { trailsShown = s },
                                        label = {
                                            Text(stringResource(when (s) { TrailsShown.ALL -> R.string.plan_trails_all; TrailsShown.WISHLIST -> R.string.plan_trails_wishlist; TrailsShown.DONE -> R.string.plan_trails_done }))
                                        },
                                    )
                                }
                            }
                        }
                        if (trailsMap && shown.isNotEmpty()) item {
                            val refs = remember(shown) { shown.map { it.ref } }
                            val contents by produceState<MapContents?>(null, refs) { value = viewModel.mapOf(refs) }
                            contents?.let { c ->
                                LinesPreviewMap(lines = c.lines, points = c.points, layers = layers, modifier = Modifier.fillMaxWidth().height(260.dp).padding(vertical = Spacing.s))
                            }
                        }
                    }
                    if (shown.isEmpty()) item { Empty(stringResource(emptyText(kind))) }
                    items(shown, key = { it.ref.kind.name + it.ref.id }) { e ->
                        LibraryRow(
                            name = e.name,
                            detail = detailOf(e, recordingsById, placesById, units),
                            tag = libraryRowTag(e.ref),
                            selected = e.ref in selected,
                            onClick = { tap(e) },
                            onLongClick = { selected = selected + e.ref },
                        )
                    }
                }
            }
        }
    }
    if (exportPlaces) {
        ExportSheet(title = stringResource(R.string.library_places), onDismiss = { exportPlaces = false }) { format -> viewModel.placesFile(format) }
    }
    if (picking) {
        val refs = selected.toList()
        CollectionPickerSheet(refs, onDismiss = { picking = false }, onAdded = { name ->
            selected = emptySet()
            android.widget.Toast.makeText(context, resources.getString(MapR.string.collections_added, name), android.widget.Toast.LENGTH_SHORT).show()
        })
    }
    placeShown?.let { p ->
        LocationSheet(Spot(p.point), onDismiss = { placeShown = null })
    }
    if (naming) {
        NameDialog(
            title = stringResource(R.string.plan_new_collection),
            initial = "",
            onDismiss = { naming = false },
            onSave = { name -> naming = false; viewModel.createCollection(name, onOpenCollection) },
        )
    }
}

@Composable
private fun CollectionsList(collections: List<com.jamesellette.trailmaster.core.model.ItemCollection>, onOpen: (Long) -> Unit, onNew: () -> Unit) {
    val dates = remember { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withZone(ZoneId.systemDefault()) }
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            FilledTonalButton(onClick = onNew, modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s).testTag(PLAN_NEW_COLLECTION_TAG)) {
                Text(stringResource(R.string.plan_new_collection))
            }
        }
        if (collections.isEmpty()) item { Empty(stringResource(R.string.library_empty_collections)) }
        items(collections, key = { it.id }) { c ->
            LibraryRow(
                name = c.name,
                detail = pluralStringResource(MapR.plurals.collections_items, c.itemCount, c.itemCount) + " · " + stringResource(R.string.plan_collection_updated, dates.format(c.updatedAt)),
                tag = collectionRowTag(c.id),
                selected = false,
                onClick = { onOpen(c.id) },
            )
        }
    }
}

/** Newest, A to Z, or longest first. */
@Composable
internal fun SortButton(sort: LibrarySort, distance: Boolean, onSort: (LibrarySort) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }, modifier = Modifier.testTag(PLAN_SORT_TAG)) {
            Text(stringResource(R.string.plan_sort, stringResource(sortLabel(sort))))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            LibrarySort.entries.filter { distance || it != LibrarySort.DISTANCE }.forEach { s ->
                DropdownMenuItem(text = { Text(stringResource(sortLabel(s))) }, onClick = { open = false; onSort(s) })
            }
        }
    }
}

private fun sortLabel(sort: LibrarySort) = when (sort) {
    LibrarySort.RECENT -> R.string.plan_sort_recent
    LibrarySort.NAME -> R.string.plan_sort_name
    LibrarySort.DISTANCE -> R.string.plan_sort_distance
}

internal fun kindLabel(kind: ItemKind) = when (kind) {
    ItemKind.ROUTE -> R.string.plan_kind_route
    ItemKind.RECORDING -> R.string.plan_kind_recording
    ItemKind.PLACE -> R.string.plan_kind_place
    ItemKind.TRAIL -> R.string.plan_kind_trail
    ItemKind.COLLECTION -> R.string.plan_kind_collection
}

private fun emptyText(kind: ItemKind) = when (kind) {
    ItemKind.ROUTE -> R.string.library_empty_routes
    ItemKind.RECORDING -> R.string.library_empty_recordings
    ItemKind.PLACE -> R.string.library_empty_places
    ItemKind.TRAIL -> R.string.library_empty_trails
    ItemKind.COLLECTION -> R.string.library_empty_collections
}

/** The line under a row's name: the numbers that matter for its kind. */
@Composable
internal fun detailOf(e: LibraryEntry, recordings: Map<String, Recording>, places: Map<String, Place>, units: UnitFormatter): String {
    val dates = remember { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withZone(ZoneId.systemDefault()) }
    return when (e.ref.kind) {
        ItemKind.ROUTE -> stringResource(R.string.library_route_row, units.distance(e.distanceMeters ?: 0.0).toString(), units.elevation(e.ascentMeters ?: 0.0).toString())
        ItemKind.RECORDING -> {
            val r = recordings[e.ref.id]
            stringResource(R.string.library_recording_row, dates.format(r?.startedAt ?: e.time), units.distance(e.distanceMeters ?: 0.0).toString(), units.duration((r?.movingTimeMillis ?: 0) / 1000))
        }
        ItemKind.PLACE -> {
            val p = places[e.ref.id]
            val point = p?.point ?: e.point
            listOfNotNull(point?.let { TrailTheme.coordinates(it) }, point?.elevationMeters?.let { units.elevation(it).toString() }, p?.description).joinToString(" · ")
        }
        ItemKind.TRAIL -> {
            val lists = listOfNotNull(
                stringResource(R.string.plan_trails_wishlist).takeIf { SavedList.WISHLIST in e.lists },
                stringResource(R.string.plan_trails_done).takeIf { SavedList.DONE in e.lists },
            )
            (listOf(stringResource(R.string.library_route_row, units.distance(e.distanceMeters ?: 0.0).toString(), units.elevation(e.ascentMeters ?: 0.0).toString())) + lists).joinToString(" · ")
        }
        ItemKind.COLLECTION -> ""
    }
}

/** A name to type: a new collection, or a new name for one. */
@Composable
internal fun NameDialog(title: String, initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(value = name, onValueChange = { name = it.take(80) }, singleLine = true, label = { Text(stringResource(R.string.plan_collection_name)) }) },
        confirmButton = { TextButton(onClick = { onSave(name.trim()) }, enabled = name.isNotBlank()) { Text(stringResource(R.string.library_rename_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.library_cancel)) } },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LibraryRow(name: String, detail: String, tag: String, selected: Boolean, onClick: () -> Unit, onLongClick: (() -> Unit)? = null) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = TouchTarget.min)
            .then(if (selected) Modifier.background(MaterialTheme.colorScheme.secondaryContainer) else Modifier)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = onLongClick?.let { stringResource(R.string.plan_select) })
            .padding(horizontal = Spacing.l, vertical = Spacing.s)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (selected) Icon(painterResource(MapR.drawable.ic_check), contentDescription = stringResource(R.string.plan_selected_one), tint = MaterialTheme.colorScheme.primary)
    }
    HorizontalDivider()
}

@Composable
internal fun Empty(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(Spacing.l))
}
