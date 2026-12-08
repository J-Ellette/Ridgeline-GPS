/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.planner

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.library.CollectionsRepository
import com.jamesellette.trailmaster.core.data.library.Exports
import com.jamesellette.trailmaster.core.data.library.LibraryRepository
import com.jamesellette.trailmaster.core.data.library.MapContents
import com.jamesellette.trailmaster.core.data.offline.OfflineDraft
import com.jamesellette.trailmaster.core.data.repository.EntitlementRepository
import com.jamesellette.trailmaster.core.data.repository.OfflineRegionRepository
import com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.ItemCollection
import com.jamesellette.trailmaster.core.model.ItemKind
import com.jamesellette.trailmaster.core.model.ItemRef
import com.jamesellette.trailmaster.core.model.LayerSelection
import com.jamesellette.trailmaster.core.model.LibraryEntry
import com.jamesellette.trailmaster.core.model.LibrarySort
import com.jamesellette.trailmaster.core.model.LibraryTotals
import com.jamesellette.trailmaster.core.model.OfflineArea
import com.jamesellette.trailmaster.core.model.Place
import com.jamesellette.trailmaster.core.model.Recording
import com.jamesellette.trailmaster.core.ui.component.StatTile
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import com.jamesellette.trailmaster.feature.map.LinesPreviewMap
import com.jamesellette.trailmaster.feature.map.LocationSheet
import com.jamesellette.trailmaster.feature.map.Spot
import com.jamesellette.trailmaster.feature.map.shareFile
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import com.jamesellette.trailmaster.feature.map.R as MapR

const val COLLECTION_SCREEN_TAG = "screen:collection"
const val COLLECTION_DOWNLOAD_TAG = "collection:download"
const val COLLECTION_EXPORT_TAG = "collection:export"
const val COLLECTION_REMOVE_TAG = "collection:remove"
const val COLLECTION_MORE_TAG = "collection:more"

/** A collection (Session 23D): what's in it, on a map and in a list, its totals, and download and export. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class CollectionViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val collections: CollectionsRepository,
    private val exports: Exports,
    private val offline: OfflineRegionRepository,
    library: LibraryRepository,
    preferences: UserPreferencesRepository,
    entitlements: EntitlementRepository,
) : ViewModel() {
    private val id = checkNotNull(savedState.get<Long>(ID_KEY))

    val collection: StateFlow<ItemCollection?> = collections.observeCollection(id)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Null until read. */
    val entries: StateFlow<List<LibraryEntry>?> = collections.observeEntries(id)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Everything on one map, worked out again when what's in the collection changes. */
    val map: StateFlow<MapContents?> = collections.observeEntries(id)
        .map { list -> list.map { it.ref } }
        .distinctUntilChanged()
        .mapLatest { collections.mapContents(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val recordings: StateFlow<Map<String, Recording>> = library.observeRecordings().map { l -> l.associateBy { it.id.toString() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())
    val places: StateFlow<Map<String, Place>> = library.observePlaces().map { l -> l.associateBy { it.id.toString() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val layers: StateFlow<LayerSelection?> = combine(preferences.preferences, entitlements.tier) { prefs, tier ->
        prefs.mapLayers.allowedFor(tier)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun rename(name: String) {
        viewModelScope.launch { collections.rename(id, name) }
    }

    /** Deletes the collection; what was in it stays. */
    fun delete(onDone: () -> Unit) {
        viewModelScope.launch {
            collections.delete(id)
            onDone()
        }
    }

    fun remove(refs: Collection<ItemRef>) {
        viewModelScope.launch { collections.remove(id, refs.toList()) }
    }

    /** Every route, hike, trail and place as its own GPX file, in one zip. */
    suspend fun exportZip(): File? {
        val list = entries.value ?: collections.observeEntries(id).first()
        if (list.isEmpty()) return null
        return exports.writeZip(collections.files(list.map { it.ref }), collection.value?.name ?: "Collection")
    }

    /**
     * Hands the download screen the area: a single line's corridor, or the box around everything (padded
     * about a kilometre); false when there's nothing with a position.
     */
    fun prepareDownload(): Boolean {
        val c = map.value ?: return false
        val name = collection.value?.name ?: "Collection"
        val area = if (c.lines.size == 1 && c.points.isEmpty()) {
            OfflineArea.Corridor(c.lines.single())
        } else {
            val box = BoundingBox.of(c.all) ?: return false
            OfflineArea.Rectangle(BoundingBox(box.south - PAD, box.west - PAD, box.north + PAD, box.east + PAD))
        }
        offline.setDraft(OfflineDraft(name, area))
        return true
    }

    companion object {
        const val ID_KEY = "id"
        /** About a kilometre of latitude. */
        private const val PAD = 0.009
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CollectionScreen(
    onBack: () -> Unit,
    onDownload: () -> Unit,
    onOpenRoute: (Long) -> Unit,
    onOpenRecording: (Long) -> Unit,
    onOpenTrail: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: CollectionViewModel = hiltViewModel(),
) {
    val collection by viewModel.collection.collectAsStateWithLifecycle()
    val entries by viewModel.entries.collectAsStateWithLifecycle()
    val map by viewModel.map.collectAsStateWithLifecycle()
    val recordings by viewModel.recordings.collectAsStateWithLifecycle()
    val places by viewModel.places.collectAsStateWithLifecycle()
    val layers by viewModel.layers.collectAsStateWithLifecycle()
    var sortName by rememberSaveable { mutableStateOf(LibrarySort.RECENT.name) }
    val sort = LibrarySort.parse(sortName)
    var kindName by rememberSaveable { mutableStateOf<String?>(null) }
    val kind = kindName?.let { ItemKind.valueOf(it) }
    var selected by remember { mutableStateOf(emptySet<ItemRef>()) }
    var menu by remember { mutableStateOf(false) }
    var renaming by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var placeShown by remember { mutableStateOf<Place?>(null) }
    var exporting by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val units = TrailTheme.units

    Scaffold(
        modifier = modifier.testTag(COLLECTION_SCREEN_TAG),
        topBar = {
            TopAppBar(
                title = { Text(collection?.name.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(painterResource(MapR.drawable.ic_arrow_back), contentDescription = stringResource(R.string.library_back)) }
                },
                actions = {
                    Box {
                        IconButton(onClick = { menu = true }, modifier = Modifier.testTag(COLLECTION_MORE_TAG)) {
                            Icon(painterResource(R.drawable.ic_more), contentDescription = stringResource(R.string.library_more))
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.library_rename)) }, onClick = { menu = false; renaming = true })
                            DropdownMenuItem(text = { Text(stringResource(R.string.collection_delete)) }, onClick = { menu = false; confirmDelete = true })
                        }
                    }
                },
            )
        },
    ) { padding ->
        val all = entries
        if (all == null) {
            Box(Modifier.padding(padding).fillMaxSize()) { CircularProgressIndicator(Modifier.align(Alignment.Center)) }
            return@Scaffold
        }
        val shown = remember(all, sort, kind) { sort.apply(all.filter { kind == null || it.ref.kind == kind }) }
        val totals = remember(all) { LibraryTotals.of(all) }
        LazyColumn(Modifier.padding(padding).fillMaxSize()) {
            map?.takeIf { it.all.isNotEmpty() }?.let { c ->
                item { LinesPreviewMap(lines = c.lines, points = c.points, layers = layers, modifier = Modifier.fillMaxWidth().height(260.dp)) }
            }
            item {
                Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        StatTile(stringResource(R.string.collection_things), com.jamesellette.trailmaster.core.model.Measurement("${totals.items}", ""))
                        if (totals.distanceMeters > 0) StatTile(stringResource(R.string.library_stat_distance), units.distance(totals.distanceMeters))
                        if (totals.ascentMeters > 0) StatTile(stringResource(R.string.library_stat_ascent), units.elevation(totals.ascentMeters))
                    }
                    if (totals.items > 0) {
                        Text(
                            ItemKind.entries.mapNotNull { k -> totals.counts[k]?.let { n -> pluralStringResource(kindCount(k), n, n) } }.joinToString(" · "),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                            FilledTonalButton(onClick = { if (viewModel.prepareDownload()) onDownload() }, enabled = map?.all?.isNotEmpty() == true, modifier = Modifier.testTag(COLLECTION_DOWNLOAD_TAG)) {
                                Text(stringResource(R.string.library_download))
                            }
                            OutlinedButton(
                                onClick = {
                                    exporting = true
                                    scope.launch {
                                        try {
                                            viewModel.exportZip()?.let { shareFile(context, it, "application/zip") }
                                        } finally {
                                            exporting = false
                                        }
                                    }
                                },
                                enabled = !exporting,
                                modifier = Modifier.testTag(COLLECTION_EXPORT_TAG),
                            ) { Text(stringResource(R.string.collection_export)) }
                        }
                    }
                }
            }
            if (all.isEmpty()) {
                item { Empty(stringResource(R.string.collection_empty)) }
            } else {
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = Spacing.l)) {
                        item { FilterChip(selected = kind == null, onClick = { kindName = null }, label = { Text(stringResource(R.string.plan_trails_all)) }) }
                        items(ItemKind.entries.filter { (totals.counts[it] ?: 0) > 0 }) { k ->
                            FilterChip(selected = kind == k, onClick = { kindName = k.name }, label = { Text(stringResource(kindLabel(k))) })
                        }
                    }
                }
                item {
                    if (selected.isNotEmpty()) {
                        Row(
                            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer).padding(horizontal = Spacing.s),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(onClick = { selected = emptySet() }) {
                                Icon(painterResource(MapR.drawable.ic_close), contentDescription = stringResource(R.string.plan_selection_clear))
                            }
                            Text(pluralStringResource(R.plurals.plan_selected, selected.size, selected.size), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            TextButton(onClick = { viewModel.remove(selected); selected = emptySet() }, modifier = Modifier.testTag(COLLECTION_REMOVE_TAG)) {
                                Text(stringResource(R.string.collection_remove))
                            }
                        }
                    } else {
                        Row(Modifier.padding(horizontal = Spacing.s), verticalAlignment = Alignment.CenterVertically) {
                            SortButton(sort, distance = true, onSort = { sortName = it.name })
                            Text(stringResource(R.string.collection_hold_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                items(shown, key = { it.ref.kind.name + it.ref.id }) { e ->
                    LibraryRow(
                        name = e.name,
                        detail = stringResource(kindLabel(e.ref.kind)) + " · " + detailOf(e, recordings, places, units),
                        tag = libraryRowTag(e.ref),
                        selected = e.ref in selected,
                        onClick = {
                            if (selected.isNotEmpty()) selected = if (e.ref in selected) selected - e.ref else selected + e.ref
                            else when (e.ref.kind) {
                                ItemKind.ROUTE -> e.ref.id.toLongOrNull()?.let(onOpenRoute)
                                ItemKind.RECORDING -> e.ref.id.toLongOrNull()?.let(onOpenRecording)
                                ItemKind.TRAIL -> onOpenTrail(e.ref.id)
                                ItemKind.PLACE -> placeShown = places[e.ref.id]
                                ItemKind.COLLECTION -> Unit
                            }
                        },
                        onLongClick = { selected = selected + e.ref },
                    )
                }
            }
        }
    }
    placeShown?.let { p -> LocationSheet(Spot(p.point), onDismiss = { placeShown = null }) }
    val current = collection
    if (renaming && current != null) {
        NameDialog(stringResource(R.string.library_rename), current.name, onDismiss = { renaming = false }, onSave = { renaming = false; viewModel.rename(it) })
    }
    if (confirmDelete && current != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.library_delete_title, current.name)) },
            text = { Text(stringResource(R.string.collection_delete_body)) },
            confirmButton = { TextButton(onClick = { confirmDelete = false; viewModel.delete(onBack) }) { Text(stringResource(R.string.library_delete)) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.library_cancel)) } },
        )
    }
}

private fun kindCount(kind: ItemKind) = when (kind) {
    ItemKind.ROUTE -> R.plurals.collection_routes
    ItemKind.RECORDING -> R.plurals.collection_recordings
    ItemKind.PLACE -> R.plurals.collection_places
    ItemKind.TRAIL -> R.plurals.collection_trails
    // A collection is never inside another.
    ItemKind.COLLECTION -> R.plurals.collection_routes
}
