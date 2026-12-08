/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.library.CollectionsRepository
import com.jamesellette.trailmaster.core.data.library.LibraryRepository
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.ItemCollection
import com.jamesellette.trailmaster.core.model.ItemRef
import com.jamesellette.trailmaster.core.ui.component.BottomSheetBody
import com.jamesellette.trailmaster.core.ui.component.TrailMasterBottomSheet
import com.jamesellette.trailmaster.core.ui.theme.TouchTarget
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

const val COLLECTION_PICKER_TAG = "library:collections"
const val COLLECTION_PICKER_NEW_TAG = "library:collections:new"
fun collectionPickerRowTag(id: Long) = "library:collections:$id"
const val SAVE_PLACE_TAG = "library:save-place"

/** Saving places and putting things in collections (Session 23D), from any screen. */
@HiltViewModel
class LibraryActionsViewModel @Inject constructor(
    private val collections: CollectionsRepository,
    private val library: LibraryRepository,
) : ViewModel() {
    val all: StateFlow<List<ItemCollection>> = collections.observeCollections()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun membership(ref: ItemRef): Flow<Set<Long>> = collections.observeMembership(ref)

    fun setIn(ref: ItemRef, collectionId: Long, inIt: Boolean) {
        viewModelScope.launch {
            if (inIt) collections.add(collectionId, listOf(ref)) else collections.remove(collectionId, listOf(ref))
        }
    }

    fun addAll(collectionId: Long, refs: List<ItemRef>) {
        viewModelScope.launch { collections.add(collectionId, refs) }
    }

    fun create(name: String, refs: List<ItemRef>) {
        viewModelScope.launch { collections.create(name, refs) }
    }

    fun savePlace(name: String, point: GeoPoint, note: String?) {
        viewModelScope.launch { library.savePlace(name, point, note) }
    }
}

/**
 * Which collections [refs] are in. With one thing, each box adds it or takes it out at once; with several
 * (picked in a list), tapping a collection adds them all to it and closes the sheet. A new collection
 * starts with them in it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CollectionPickerSheet(
    refs: List<ItemRef>,
    onDismiss: () -> Unit,
    /** After several things were added: the collection's name. */
    onAdded: (String) -> Unit = {},
    viewModel: LibraryActionsViewModel = hiltViewModel(),
) {
    val all by viewModel.all.collectAsStateWithLifecycle()
    val single = refs.singleOrNull()
    val membership by remember(single) { single?.let(viewModel::membership) ?: kotlinx.coroutines.flow.flowOf(emptySet()) }.collectAsState(emptySet())
    var newName by rememberSaveable { mutableStateOf("") }
    TrailMasterBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        BottomSheetBody(
            title = if (single != null) stringResource(R.string.collections_add_one) else pluralStringResource(R.plurals.collections_add_many, refs.size, refs.size),
            modifier = Modifier.testTag(COLLECTION_PICKER_TAG),
        ) {
            if (all.isEmpty()) {
                Text(stringResource(R.string.collections_none_yet), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            all.forEach { c ->
                val checked = c.id in membership
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = TouchTarget.min)
                        .clickable {
                            if (single != null) viewModel.setIn(single, c.id, !checked)
                            else {
                                viewModel.addAll(c.id, refs)
                                onAdded(c.name)
                                onDismiss()
                            }
                        }
                        .testTag(collectionPickerRowTag(c.id)),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (single != null) Checkbox(checked = checked, onCheckedChange = null, modifier = Modifier.padding(end = com.jamesellette.trailmaster.core.ui.theme.Spacing.s))
                    Text(c.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Text(
                        pluralStringResource(R.plurals.collections_items, c.itemCount, c.itemCount),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(com.jamesellette.trailmaster.core.ui.theme.Spacing.s), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it.take(80) },
                    label = { Text(stringResource(R.string.collections_new_name)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f).testTag(COLLECTION_PICKER_NEW_TAG),
                )
                FilledTonalButton(
                    onClick = {
                        viewModel.create(newName, refs)
                        if (single == null) {
                            onAdded(newName.trim())
                            onDismiss()
                        }
                        newName = ""
                    },
                    enabled = newName.isNotBlank(),
                ) { Text(stringResource(R.string.collections_create)) }
            }
        }
    }
}

/** Save a place (Session 23D): a name and an optional note for a spot on the map. */
@Composable
fun SavePlaceDialog(point: GeoPoint, onDismiss: () -> Unit, onSaved: (String) -> Unit = {}, viewModel: LibraryActionsViewModel = hiltViewModel()) {
    var name by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(SAVE_PLACE_TAG),
        title = { Text(stringResource(R.string.save_place_title)) },
        text = {
            androidx.compose.foundation.layout.Column(verticalArrangement = Arrangement.spacedBy(com.jamesellette.trailmaster.core.ui.theme.Spacing.s)) {
                com.jamesellette.trailmaster.core.ui.component.CoordinateText(point, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(value = name, onValueChange = { name = it.take(80) }, label = { Text(stringResource(R.string.save_place_name)) }, singleLine = true)
                OutlinedTextField(value = note, onValueChange = { note = it.take(500) }, label = { Text(stringResource(R.string.save_place_note)) })
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    viewModel.savePlace(name, point, note)
                    onSaved(name.trim())
                    onDismiss()
                },
                enabled = name.isNotBlank(),
            ) { Text(stringResource(R.string.save_place_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.save_place_cancel)) } },
    )
}
