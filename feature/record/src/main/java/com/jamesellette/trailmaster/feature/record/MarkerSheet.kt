/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.record

import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.jamesellette.trailmaster.core.model.MarkerKind
import com.jamesellette.trailmaster.core.ui.component.BottomSheetBody
import com.jamesellette.trailmaster.core.ui.component.TrailMasterBottomSheet

const val MARKER_NOTE_TAG = "record:marker:note"

@get:StringRes
internal val MarkerKind.labelRes: Int
    get() = when (this) {
        MarkerKind.WATER_DRY -> R.string.marker_water_dry
        MarkerKind.CAR_PARKED -> R.string.marker_car_parked
        MarkerKind.CHECK_ON_RETURN -> R.string.marker_check_on_return
        MarkerKind.NOTE -> R.string.marker_note
    }

/**
 * Drop a field marker where you are (Session 18B): one tap on a preset, or type a note. It's
 * saved at once, stays private, and goes out as a GPX waypoint when the recording is exported.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun MarkerSheet(onDrop: (MarkerKind, String) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var note by rememberSaveable { mutableStateOf("") }
    val dropped = stringResource(R.string.marker_dropped)
    fun drop(kind: MarkerKind, label: String) {
        onDrop(kind, label)
        Toast.makeText(context, String.format(dropped, label), Toast.LENGTH_SHORT).show()
        onDismiss()
    }
    // Fully open, so typing a note lifts the whole sheet above the keyboard.
    TrailMasterBottomSheet(onDismissRequest = onDismiss, sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        // imePadding: the note's Drop button stays above the keyboard.
        BottomSheetBody(title = stringResource(R.string.marker_title), modifier = Modifier.imePadding()) {
            Text(stringResource(R.string.marker_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            listOf(MarkerKind.WATER_DRY, MarkerKind.CAR_PARKED, MarkerKind.CHECK_ON_RETURN).forEach { kind ->
                val label = stringResource(kind.labelRes)
                FilledTonalButton(
                    onClick = { drop(kind, label) },
                    modifier = Modifier.fillMaxWidth().height(56.dp).testTag(markerKindTag(kind)),
                ) { Text(label, style = MaterialTheme.typography.titleMedium) }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it.take(120) },
                    label = { Text(stringResource(R.string.marker_note)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (note.isNotBlank()) drop(MarkerKind.NOTE, note.trim()) }),
                    modifier = Modifier.weight(1f).testTag(MARKER_NOTE_TAG),
                )
                Button(onClick = { drop(MarkerKind.NOTE, note.trim()) }, enabled = note.isNotBlank()) { Text(stringResource(R.string.marker_drop)) }
            }
        }
    }
}
