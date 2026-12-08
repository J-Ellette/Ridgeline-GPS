/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jamesellette.trailmaster.core.integration.locator.HazardFlag
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.Hazard
import com.jamesellette.trailmaster.core.model.HazardDraft
import com.jamesellette.trailmaster.core.model.HazardNear
import com.jamesellette.trailmaster.core.model.HazardProblem
import com.jamesellette.trailmaster.core.model.HazardReports
import com.jamesellette.trailmaster.core.model.HazardType
import com.jamesellette.trailmaster.core.model.HazardVote
import com.jamesellette.trailmaster.core.ui.component.BottomSheetBody
import com.jamesellette.trailmaster.core.ui.component.TrailMasterBottomSheet
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import com.jamesellette.trailmaster.feature.account.AccountErrorCard
import com.jamesellette.trailmaster.feature.account.SignInPanel
import java.time.Duration
import java.time.Instant

const val HERE_SHEET_TAG = "map:here"
const val HERE_REPORT_TAG = "map:here-report"
const val HERE_COORDINATES_TAG = "map:here-coordinates"
const val HERE_ROUTE_TAG = "map:here-route"
const val HERE_SAVE_TAG = "map:here-save"
const val HAZARD_FORM_TAG = "hazard:form"
const val HAZARD_SEND_TAG = "hazard:send"
const val HAZARD_SHEET_TAG = "hazard:sheet"

/** Reported hazards as GeoJSON points for the map; a report not yet sent is `waiting`. */
internal fun hazardsGeoJson(hazards: List<Hazard>): String = buildString {
    append("""{"type":"FeatureCollection","features":[""")
    hazards.forEachIndexed { i, h ->
        if (i > 0) append(',')
        append("""{"type":"Feature","properties":{"id":""").append(jsonString(h.id))
        append(""","waiting":""").append(!h.synced)
        append("""},"geometry":{"type":"Point","coordinates":[""").append(h.point.longitude).append(',').append(h.point.latitude).append("]}}")
    }
    append("]}")
}

fun hazardLabel(type: HazardType): Int = when (type) {
    HazardType.WASHOUT -> R.string.hazard_washout
    HazardType.CLOSURE -> R.string.hazard_closure
    HazardType.BLOWDOWN -> R.string.hazard_blowdown
    HazardType.SNOW -> R.string.hazard_snow
    HazardType.BEAR_ACTIVITY -> R.string.hazard_bear
    HazardType.WILDFIRE -> R.string.hazard_fire
    HazardType.OTHER -> R.string.hazard_other
}

@Composable
private fun lastsLabel(d: Duration): String = when (val days = d.toDays()) {
    7L -> stringResource(R.string.hazard_lasts_week)
    14L -> stringResource(R.string.hazard_lasts_two_weeks)
    30L -> stringResource(R.string.hazard_lasts_month)
    1L -> stringResource(R.string.hazard_lasts_day)
    else -> stringResource(R.string.hazard_lasts_days, days)
}

/** A long-press on the map (Session 23): plan a hike from the spot, route to it or save it (23D), report a hazard there, or (23C4) see its coordinates. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HereSheet(
    onDismiss: () -> Unit,
    onGenerateHike: () -> Unit,
    onReportHazard: () -> Unit,
    onCoordinates: () -> Unit = {},
    /** Session 23D: the route editor from your position to the spot, and keeping the spot as a place. */
    onRouteHere: () -> Unit = {},
    onSavePlace: () -> Unit = {},
) {
    TrailMasterBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        BottomSheetBody(title = stringResource(R.string.here_title), modifier = Modifier.testTag(HERE_SHEET_TAG)) {
            FilledTonalButton(onClick = onGenerateHike, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.basemap_path_hike)) }
            OutlinedButton(onClick = onRouteHere, modifier = Modifier.fillMaxWidth().testTag(HERE_ROUTE_TAG)) { Text(stringResource(R.string.here_route)) }
            OutlinedButton(onClick = onSavePlace, modifier = Modifier.fillMaxWidth().testTag(HERE_SAVE_TAG)) { Text(stringResource(R.string.here_save_place)) }
            OutlinedButton(onClick = onReportHazard, modifier = Modifier.fillMaxWidth().testTag(HERE_REPORT_TAG)) {
                Text(stringResource(R.string.hazard_report_here))
            }
            OutlinedButton(onClick = onCoordinates, modifier = Modifier.fillMaxWidth().testTag(HERE_COORDINATES_TAG)) {
                Text(stringResource(R.string.here_coordinates))
            }
        }
    }
}

/** The report form: what it is, how long it'll last, a note and a photo. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun HazardReportSheet(point: GeoPoint, onDismiss: () -> Unit, viewModel: HazardsViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val close = {
        viewModel.formClosed()
        onDismiss()
    }
    TrailMasterBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.l)
                .padding(bottom = Spacing.xl)
                .testTag(HAZARD_FORM_TAG),
            verticalArrangement = Arrangement.spacedBy(Spacing.m),
        ) {
            if (state.sent) {
                Text(stringResource(R.string.hazard_sent_title), style = MaterialTheme.typography.titleLarge)
                Text(
                    stringResource(if (state.waiting) R.string.hazard_sent_waiting else R.string.hazard_sent),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Button(onClick = close) { Text(stringResource(R.string.hazard_done)) }
                return@Column
            }
            Text(stringResource(R.string.hazard_report_title), style = MaterialTheme.typography.titleLarge)
            if (!state.available) {
                Text(stringResource(R.string.hazard_unavailable), style = MaterialTheme.typography.bodyMedium)
                return@Column
            }
            if (!state.signedIn) {
                Text(stringResource(R.string.hazard_sign_in), style = MaterialTheme.typography.bodyMedium)
                SignInPanel()
                return@Column
            }

            var type by rememberSaveable { mutableStateOf<HazardType?>(null) }
            var lastsDays by rememberSaveable { mutableStateOf<Long?>(null) }
            var note by rememberSaveable { mutableStateOf("") }
            var photo by rememberSaveable { mutableStateOf<Uri?>(null) }
            val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
                if (uri != null) {
                    photo = uri
                    viewModel.edited()
                }
            }
            val lasts = lastsDays?.let(Duration::ofDays) ?: type?.let(HazardReports::defaultLasts) ?: Duration.ofDays(7)

            Text(stringResource(R.string.hazard_what), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                HazardType.entries.forEach { t ->
                    FilterChip(
                        selected = type == t,
                        onClick = {
                            type = t
                            viewModel.edited()
                        },
                        label = { Text(stringResource(hazardLabel(t))) },
                    )
                }
            }
            if (HazardProblem.NO_TYPE in state.problems) ProblemText(R.string.hazard_problem_type)

            Text(stringResource(R.string.hazard_lasts), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                HazardReports.LASTS_CHOICES.forEach { d ->
                    FilterChip(selected = lasts == d, onClick = { lastsDays = d.toDays() }, label = { Text(lastsLabel(d)) })
                }
            }

            OutlinedTextField(
                value = note,
                onValueChange = {
                    note = it.take(HazardReports.MAX_NOTE)
                    viewModel.edited()
                },
                label = { Text(stringResource(if (type == HazardType.OTHER) R.string.hazard_note_needed else R.string.hazard_note)) },
                minLines = 2,
                isError = HazardProblem.NOTE_NEEDED in state.problems,
                supportingText = if (HazardProblem.NOTE_NEEDED in state.problems) {
                    { Text(stringResource(R.string.hazard_problem_note)) }
                } else {
                    null
                },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth(),
            )

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                if (photo == null) {
                    OutlinedButton(onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                        Text(stringResource(R.string.hazard_photo_add))
                    }
                } else {
                    Text(stringResource(R.string.hazard_photo_added), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { photo = null }) { Text(stringResource(R.string.hazard_photo_remove)) }
                }
            }
            if (state.photoFailed) ProblemText(R.string.hazard_photo_failed)
            state.error?.let { AccountErrorCard(it, onDismiss = viewModel::dismissError) }

            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.CenterVertically) {
                Button(
                    enabled = !state.busy,
                    onClick = { viewModel.report(HazardDraft(type, point, note, lasts), photo) },
                    modifier = Modifier.testTag(HAZARD_SEND_TAG),
                ) { Text(stringResource(R.string.hazard_send)) }
                TextButton(onClick = close) { Text(stringResource(R.string.hazard_cancel)) }
                if (state.busy) CircularProgressIndicator(Modifier.size(24.dp))
            }
            Text(
                stringResource(R.string.hazard_public),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ProblemText(text: Int) {
    Text(stringResource(text), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
}

/** A tapped report: what, when, the photo, and "still there", "it's cleared", flag or take down. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HazardSheet(hazardId: String, onDismiss: () -> Unit, viewModel: HazardsViewModel = hiltViewModel()) {
    androidx.compose.runtime.LaunchedEffect(hazardId) { viewModel.select(hazardId) }
    val hazard by viewModel.selected.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val photo by viewModel.photo.collectAsStateWithLifecycle()
    val now = rememberNow()
    val close = {
        viewModel.select(null)
        onDismiss()
    }
    var flagging by remember { mutableStateOf(false) }
    var takingDown by remember { mutableStateOf(false) }
    TrailMasterBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        val h = hazard ?: run {
            BottomSheetBody(title = stringResource(R.string.hazard_gone)) {}
            return@TrailMasterBottomSheet
        }
        BottomSheetBody(
            title = stringResource(hazardLabel(h.type)),
            modifier = Modifier.verticalScroll(rememberScrollState()).testTag(HAZARD_SHEET_TAG),
        ) {
            Text(
                stringResource(R.string.hazard_reported, ago(h.reportedAt, now)) + " · " + untilText(h.expiresAt, now),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (h.description.isNotBlank()) Text(h.description, style = MaterialTheme.typography.bodyLarge)
            photo?.let {
                Image(
                    it,
                    contentDescription = stringResource(R.string.hazard_photo),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp).clip(RoundedCornerShape(8.dp)),
                )
            }
            Text(
                stringResource(R.string.hazard_votes, h.confirmations, h.clears),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (!h.synced) {
                Text(stringResource(R.string.hazard_waiting), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            state.error?.let { AccountErrorCard(it, onDismiss = viewModel::dismissError) }
            when {
                h.mine -> OutlinedButton(enabled = !state.busy, onClick = { takingDown = true }) { Text(stringResource(R.string.hazard_take_down)) }
                !state.signedIn -> Text(stringResource(R.string.hazard_sign_in_to_vote), style = MaterialTheme.typography.bodySmall)
                else -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        VoteButton(R.string.hazard_still_there, h.myVote == HazardVote.CONFIRM, !state.busy) { viewModel.vote(h.id, HazardVote.CONFIRM) }
                        VoteButton(R.string.hazard_cleared, h.myVote == HazardVote.CLEAR, !state.busy) { viewModel.vote(h.id, HazardVote.CLEAR) }
                    }
                    TextButton(onClick = { flagging = true }) { Text(stringResource(R.string.hazard_flag)) }
                }
            }
            Text(
                stringResource(R.string.hazard_disclaimer),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (flagging) FlagDialog(onDismiss = { flagging = false }) { reason ->
            flagging = false
            viewModel.flag(h.id, reason)
            onDismiss()
        }
        if (takingDown) {
            AlertDialog(
                onDismissRequest = { takingDown = false },
                title = { Text(stringResource(R.string.hazard_take_down_title)) },
                text = { Text(stringResource(R.string.hazard_take_down_body)) },
                confirmButton = {
                    TextButton(onClick = {
                        takingDown = false
                        viewModel.takeDown(h.id)
                        onDismiss()
                    }) { Text(stringResource(R.string.hazard_take_down)) }
                },
                dismissButton = { TextButton(onClick = { takingDown = false }) { Text(stringResource(R.string.hazard_cancel)) } },
            )
        }
    }
}

@Composable
private fun VoteButton(label: Int, chosen: Boolean, enabled: Boolean, onClick: () -> Unit) {
    if (chosen) {
        FilledTonalButton(onClick = onClick, enabled = enabled) { Text(stringResource(label)) }
    } else {
        OutlinedButton(onClick = onClick, enabled = enabled) { Text(stringResource(label)) }
    }
}

@Composable
private fun untilText(end: Instant, now: Instant): String {
    val hours = Duration.between(now, end).toHours().coerceAtLeast(0)
    return if (hours < 48) stringResource(R.string.hazard_until_hours, hours.coerceAtLeast(1)) else stringResource(R.string.hazard_until_days, hours / 24)
}

@Composable
private fun FlagDialog(onDismiss: () -> Unit, onFlag: (HazardFlag) -> Unit) {
    var reason by remember { mutableStateOf<HazardFlag?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.hazard_flag_title)) },
        text = {
            Column {
                HazardFlag.entries.forEach { f ->
                    Row(
                        Modifier.fillMaxWidth().clickable { reason = f }.padding(vertical = Spacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = reason == f, onClick = { reason = f })
                        Text(stringResource(flagLabel(f)))
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = reason != null, onClick = { reason?.let(onFlag) }) { Text(stringResource(R.string.hazard_flag_send)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.hazard_cancel)) } },
    )
}

private fun flagLabel(f: HazardFlag) = when (f) {
    HazardFlag.WRONG -> R.string.hazard_flag_wrong
    HazardFlag.OFFENSIVE -> R.string.hazard_flag_offensive
    HazardFlag.SPAM -> R.string.hazard_flag_spam
    HazardFlag.PRIVATE -> R.string.hazard_flag_private
}

/** Hazards along a trail (Session 23), for its page: each with how far along it is. */
@Composable
fun HazardsAlong(items: List<HazardNear>, onOpen: (String) -> Unit) {
    val units = TrailTheme.units
    val now = rememberNow()
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        items.forEach { near ->
            val h = near.hazard
            Row(
                Modifier.fillMaxWidth().clickable { onOpen(h.id) }.padding(vertical = Spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                Box(
                    Modifier.size(24.dp).clip(CircleShape).background(Color(0xFFF9A825)),
                    contentAlignment = Alignment.Center,
                ) { Text("!", fontWeight = FontWeight.Bold, color = Color(0xFF212121)) }
                Column(Modifier.weight(1f)) {
                    Text(stringResource(hazardLabel(h.type)), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(R.string.hazard_along, units.distance(near.alongMeters).toString(), ago(h.reportedAt, now)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
