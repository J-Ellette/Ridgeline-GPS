/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.trails

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.jamesellette.trailmaster.core.model.NameSource
import com.jamesellette.trailmaster.core.model.NameSuggestion
import com.jamesellette.trailmaster.core.model.NameSuggestionDraft
import com.jamesellette.trailmaster.core.model.NameSuggestionProblem
import com.jamesellette.trailmaster.core.model.NameSuggestionStatus
import com.jamesellette.trailmaster.core.model.Trail
import com.jamesellette.trailmaster.core.model.TrailNames
import com.jamesellette.trailmaster.core.model.isUnnamed
import com.jamesellette.trailmaster.core.model.openStreetMapEditUrl
import com.jamesellette.trailmaster.core.ui.component.TrailMasterBottomSheet
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.feature.account.AccountErrorCard
import com.jamesellette.trailmaster.feature.account.SignInPanel

const val TRAIL_NAME_BUTTON_TAG = "trail:suggest-name"
const val TRAIL_NAME_FIELD_TAG = "trail-name:name"
const val TRAIL_NAME_SEND_TAG = "trail-name:send"

/**
 * Under the trail's name (Session 22C): "Suggest a name" on an unnamed trail, "Suggest a name change" on a
 * named one, and the newest suggestion this hiker sent for it.
 */
@Composable
internal fun SuggestNameRow(trail: Trail, state: TrailNameUiState, onOpen: () -> Unit) {
    if (!state.available) return
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        state.mine.firstOrNull()?.let { MineLine(it) }
        if (trail.isUnnamed) {
            OutlinedButton(onClick = onOpen, modifier = Modifier.testTag(TRAIL_NAME_BUTTON_TAG)) {
                Text(stringResource(R.string.trail_name_suggest))
            }
        } else {
            TextButton(onClick = onOpen, modifier = Modifier.testTag(TRAIL_NAME_BUTTON_TAG)) {
                Text(stringResource(R.string.trail_name_suggest_change))
            }
        }
    }
}

@Composable
private fun MineLine(s: NameSuggestion) {
    val text = when (s.status) {
        NameSuggestionStatus.PENDING -> R.string.trail_name_mine_pending
        NameSuggestionStatus.ACCEPTED -> R.string.trail_name_mine_accepted
        NameSuggestionStatus.DECLINED -> R.string.trail_name_mine_declined
    }
    Text(
        stringResource(text, s.name),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** The form: the name, where it comes from, an optional link, note and photo of the sign. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun TrailNameSheet(trail: Trail, state: TrailNameUiState, viewModel: TrailNameViewModel, onDismiss: () -> Unit) {
    val close = {
        viewModel.closed()
        onDismiss()
    }
    TrailMasterBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.l)
                .padding(bottom = Spacing.l)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(Spacing.m),
        ) {
            if (state.sent) {
                Sent(trail, onDone = close)
                return@Column
            }
            Text(
                stringResource(if (trail.isUnnamed) R.string.trail_name_title_unnamed else R.string.trail_name_title_named),
                style = MaterialTheme.typography.titleLarge,
            )
            Text(stringResource(R.string.trail_name_intro), style = MaterialTheme.typography.bodyMedium)
            if (!trail.isUnnamed) {
                Text(
                    stringResource(R.string.trail_name_now, trail.name),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!state.signedIn) {
                Text(stringResource(R.string.trail_name_sign_in), style = MaterialTheme.typography.bodyMedium)
                SignInPanel()
                return@Column
            }

            var name by rememberSaveable { mutableStateOf("") }
            var source by rememberSaveable { mutableStateOf<String?>(null) }
            var link by rememberSaveable { mutableStateOf("") }
            var note by rememberSaveable { mutableStateOf("") }
            var photo by rememberSaveable { mutableStateOf<Uri?>(null) }
            val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
                if (uri != null) {
                    photo = uri
                    viewModel.edited()
                }
            }
            val problems = state.problems

            OutlinedTextField(
                value = name,
                onValueChange = {
                    name = it.take(TrailNames.MAX_NAME)
                    viewModel.edited()
                },
                label = { Text(stringResource(R.string.trail_name_field)) },
                singleLine = true,
                isError = problems.any { it in NAME_PROBLEMS },
                supportingText = problems.firstOrNull { it in NAME_PROBLEMS }?.let { p -> { Text(stringResource(problemText(p))) } },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(TRAIL_NAME_FIELD_TAG),
            )

            Text(stringResource(R.string.trail_name_source), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                NameSource.entries.forEach { s ->
                    FilterChip(
                        selected = source == s.code,
                        onClick = {
                            source = s.code
                            viewModel.edited()
                        },
                        label = { Text(stringResource(sourceText(s))) },
                    )
                }
            }
            if (NameSuggestionProblem.NO_SOURCE in problems) {
                Text(stringResource(problemText(NameSuggestionProblem.NO_SOURCE)), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            Text(
                stringResource(R.string.trail_name_not_google),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            OutlinedTextField(
                value = link,
                onValueChange = {
                    link = it.take(TrailNames.MAX_LINK)
                    viewModel.edited()
                },
                label = { Text(stringResource(R.string.trail_name_link)) },
                singleLine = true,
                isError = NameSuggestionProblem.BAD_LINK in problems,
                supportingText = if (NameSuggestionProblem.BAD_LINK in problems) {
                    { Text(stringResource(problemText(NameSuggestionProblem.BAD_LINK))) }
                } else {
                    null
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = note,
                onValueChange = {
                    note = it.take(TrailNames.MAX_NOTE)
                    viewModel.edited()
                },
                label = { Text(stringResource(R.string.trail_name_note)) },
                minLines = 2,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth(),
            )

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                if (photo == null) {
                    OutlinedButton(onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                        Text(stringResource(R.string.trail_name_photo_add))
                    }
                } else {
                    Text(stringResource(R.string.trail_name_photo_added), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { photo = null }) { Text(stringResource(R.string.trail_name_photo_remove)) }
                }
            }
            if (state.photoFailed) {
                Text(stringResource(R.string.trail_name_photo_failed), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            state.error?.let { AccountErrorCard(it, onDismiss = viewModel::dismissError) }

            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.CenterVertically) {
                Button(
                    enabled = !state.busy,
                    onClick = {
                        viewModel.submit(
                            NameSuggestionDraft(trail.id, trail.name, name, NameSource.of(source), link, note),
                            photo,
                        )
                    },
                    modifier = Modifier.testTag(TRAIL_NAME_SEND_TAG),
                ) { Text(stringResource(R.string.trail_name_send)) }
                TextButton(onClick = close) { Text(stringResource(R.string.trail_name_cancel)) }
                if (state.busy) CircularProgressIndicator(Modifier.padding(start = Spacing.s).size(24.dp))
            }
            Text(
                stringResource(R.string.trail_name_privacy),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Thanks, what happens next, and the same name on OpenStreetMap for those who map. */
@Composable
private fun Sent(trail: Trail, onDone: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    Text(stringResource(R.string.trail_name_sent_title), style = MaterialTheme.typography.titleLarge)
    Text(stringResource(R.string.trail_name_sent), style = MaterialTheme.typography.bodyMedium)
    trail.openStreetMapEditUrl?.let { url ->
        Text(
            stringResource(R.string.trail_name_osm_why),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(onClick = { uriHandler.openUri(url) }) { Text(stringResource(R.string.trail_name_osm)) }
    }
    Button(onClick = onDone) { Text(stringResource(R.string.trail_name_done)) }
}

private val NAME_PROBLEMS = setOf(NameSuggestionProblem.NO_NAME, NameSuggestionProblem.NAME_TOO_LONG, NameSuggestionProblem.SAME_NAME)

private fun problemText(p: NameSuggestionProblem) = when (p) {
    NameSuggestionProblem.NO_NAME -> R.string.trail_name_problem_none
    NameSuggestionProblem.NAME_TOO_LONG -> R.string.trail_name_problem_long
    NameSuggestionProblem.SAME_NAME -> R.string.trail_name_problem_same
    NameSuggestionProblem.NO_SOURCE -> R.string.trail_name_problem_source
    NameSuggestionProblem.BAD_LINK -> R.string.trail_name_problem_link
    NameSuggestionProblem.NOTE_TOO_LONG -> R.string.trail_name_problem_note
}

private fun sourceText(s: NameSource) = when (s) {
    NameSource.SIGN -> R.string.trail_name_source_sign
    NameSource.PARK_MAP -> R.string.trail_name_source_map
    NameSource.WEBSITE -> R.string.trail_name_source_website
    NameSource.LOCAL_USE -> R.string.trail_name_source_local
    NameSource.OTHER -> R.string.trail_name_source_other
}
