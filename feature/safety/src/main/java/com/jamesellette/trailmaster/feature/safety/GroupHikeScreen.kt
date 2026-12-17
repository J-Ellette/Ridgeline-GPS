/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.safety

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jamesellette.trailmaster.core.integration.locator.GroupProblem
import com.jamesellette.trailmaster.core.model.GroupHike
import com.jamesellette.trailmaster.core.model.GroupHikes
import com.jamesellette.trailmaster.core.model.GroupStanding
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import com.jamesellette.trailmaster.feature.account.SignInPanel
import com.jamesellette.trailmaster.feature.map.LinesPreviewMap
import java.time.Duration
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

const val GROUP_HIKE_SCREEN_TAG = "screen:group-hike"

/**
 * Group hiking (Session X4): start a group hike from a route or trail (Pro) or join one with its code
 * (free), then see everyone on the map and in a list, how far ahead or behind they are along the line,
 * and how old each position is. The leader can drop a regroup point, take someone out and end it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupHikeScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: GroupHikeViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.resumed() }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { viewModel.paused() }

    Scaffold(
        modifier = modifier.testTag(GROUP_HIKE_SCREEN_TAG),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.group_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.trip_plan_back))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(Spacing.l),
            verticalArrangement = Arrangement.spacedBy(Spacing.m),
        ) {
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            state.problem?.let { ProblemCard(it, viewModel::dismissProblem) }
            val group = state.group
            when {
                !state.available -> Text(stringResource(R.string.trip_plan_unavailable), style = MaterialTheme.typography.bodyMedium)
                group != null -> InGroup(state, group, viewModel, context)
                state.account == null -> {
                    Text(stringResource(R.string.group_intro), style = MaterialTheme.typography.bodyMedium)
                    Text(stringResource(R.string.group_sign_in), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    SignInPanel()
                    if (BuildConfig.DEBUG) PretendButton(state, viewModel)
                }
                else -> NoGroup(state, viewModel)
            }
            Text(
                stringResource(R.string.group_privacy),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    when (state.confirm) {
        GroupConfirm.START, GroupConfirm.JOIN -> AlertDialog(
            onDismissRequest = { viewModel.ask(null) },
            title = { Text(stringResource(R.string.group_share_title)) },
            text = { Text(stringResource(R.string.group_share_text, GroupHikes.MAX_MEMBERS)) },
            confirmButton = {
                TextButton(onClick = { if (state.confirm == GroupConfirm.START) viewModel.start() else viewModel.join() }) {
                    Text(stringResource(if (state.confirm == GroupConfirm.START) R.string.group_share_start else R.string.group_share_join))
                }
            },
            dismissButton = { TextButton(onClick = { viewModel.ask(null) }) { Text(stringResource(R.string.group_cancel)) } },
        )
        GroupConfirm.END -> AlertDialog(
            onDismissRequest = { viewModel.ask(null) },
            title = { Text(stringResource(R.string.group_end_title)) },
            text = { Text(stringResource(R.string.group_end_text)) },
            confirmButton = { TextButton(onClick = viewModel::end) { Text(stringResource(R.string.group_end)) } },
            dismissButton = { TextButton(onClick = { viewModel.ask(null) }) { Text(stringResource(R.string.group_cancel)) } },
        )
        GroupConfirm.LEAVE -> AlertDialog(
            onDismissRequest = { viewModel.ask(null) },
            title = { Text(stringResource(R.string.group_leave_title)) },
            text = { Text(stringResource(R.string.group_leave_text)) },
            confirmButton = { TextButton(onClick = viewModel::leave) { Text(stringResource(R.string.group_leave)) } },
            dismissButton = { TextButton(onClick = { viewModel.ask(null) }) { Text(stringResource(R.string.group_cancel)) } },
        )
        null -> Unit
    }
}

@Composable
private fun ProblemCard(problem: GroupProblem, onDismiss: () -> Unit) {
    val text = when (problem) {
        GroupProblem.PRO -> R.string.group_problem_pro
        GroupProblem.BUSY -> R.string.group_problem_busy
        GroupProblem.GONE -> R.string.group_problem_gone
        GroupProblem.FULL -> R.string.group_problem_full
        GroupProblem.REMOVED -> R.string.group_problem_removed
        GroupProblem.INVALID -> R.string.group_problem_invalid
        GroupProblem.OFFLINE -> R.string.group_problem_offline
        GroupProblem.SIGNED_OUT -> R.string.group_problem_signed_out
        GroupProblem.OTHER -> R.string.group_problem_other
    }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(Spacing.m), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(text), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.group_ok)) }
        }
    }
}

// --- Not in a group: join or start ----------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun NoGroup(state: GroupHikeUiState, viewModel: GroupHikeViewModel) {
    val f = state.form
    Text(stringResource(R.string.group_intro), style = MaterialTheme.typography.bodyMedium)
    OutlinedTextField(
        value = f.name,
        onValueChange = { v -> viewModel.edit { it.copy(name = v.take(50)) } },
        label = { Text(stringResource(R.string.group_your_name)) },
        supportingText = { Text(stringResource(R.string.group_your_name_help)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )

    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Text(stringResource(R.string.group_join_heading), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.group_join_help), style = MaterialTheme.typography.bodyMedium)
            OutlinedTextField(
                value = f.code,
                onValueChange = { v -> viewModel.edit { it.copy(code = v.take(60)) } },
                label = { Text(stringResource(R.string.group_code)) },
                placeholder = { Text("ABCD-EFGH") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                modifier = Modifier.fillMaxWidth().testTag(GROUP_CODE_TAG),
            )
            Button(
                onClick = { viewModel.ask(GroupConfirm.JOIN) },
                enabled = state.codeValid && f.name.isNotBlank() && !state.busy,
                modifier = Modifier.fillMaxWidth().testTag(GROUP_JOIN_TAG),
            ) { Text(stringResource(R.string.group_join)) }
        }
    }

    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Text(stringResource(R.string.group_start_heading), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            when {
                !state.canStart -> Text(stringResource(R.string.group_start_pro), style = MaterialTheme.typography.bodyMedium)
                state.lines.isEmpty() -> Text(stringResource(R.string.group_start_no_lines), style = MaterialTheme.typography.bodyMedium)
                else -> {
                    var open by remember { mutableStateOf(false) }
                    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
                        OutlinedTextField(
                            value = state.chosen?.name.orEmpty(),
                            onValueChange = {},
                            readOnly = true,
                            label = { Text(stringResource(R.string.group_line)) },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) },
                            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                        )
                        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                            state.lines.forEach { line ->
                                DropdownMenuItem(
                                    text = { Text(if (line.trailId != null) stringResource(R.string.group_line_trail, line.name) else line.name) },
                                    onClick = {
                                        viewModel.chooseLine(line)
                                        open = false
                                    },
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = f.title,
                        onValueChange = { v -> viewModel.edit { it.copy(title = v.take(120)) } },
                        label = { Text(stringResource(R.string.group_hike_title)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(stringResource(R.string.group_length), style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        GroupHikes.LENGTHS.forEach { h ->
                            FilterChip(
                                selected = f.hours == h,
                                onClick = { viewModel.edit { it.copy(hours = h) } },
                                label = { Text(pluralStringResource(R.plurals.group_hours, h, h)) },
                            )
                        }
                    }
                    Text(stringResource(R.string.group_length_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(
                        onClick = { viewModel.ask(GroupConfirm.START) },
                        enabled = state.chosen != null && f.name.isNotBlank() && !state.busy,
                        modifier = Modifier.fillMaxWidth().testTag(GROUP_START_TAG),
                    ) { Text(stringResource(R.string.group_start)) }
                }
            }
        }
    }
    if (BuildConfig.DEBUG) PretendButton(state, viewModel)
}

@Composable
private fun PretendButton(state: GroupHikeUiState, viewModel: GroupHikeViewModel) {
    val chosen = state.chosen ?: return
    OutlinedButton(onClick = viewModel::pretend, modifier = Modifier.fillMaxWidth().testTag(GROUP_PRETEND_TAG)) {
        Text(stringResource(R.string.group_pretend, chosen.name))
    }
    // Signed out there's no line picker, so step through the saved lines here.
    if (state.lines.size > 1) {
        TextButton(onClick = { viewModel.chooseLine(state.lines[(state.lines.indexOf(chosen) + 1) % state.lines.size]) }) {
            Text(stringResource(R.string.group_pretend_next))
        }
    }
}

// --- In a group ----------------------------------------------------------------------------------------

@Composable
private fun InGroup(state: GroupHikeUiState, group: GroupHike, viewModel: GroupHikeViewModel, context: Context) {
    val zone = ZoneId.systemDefault()
    val time = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
    Text(group.title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
    val leader = group.member(group.leaderId)?.name
    Text(
        when {
            group.ended -> stringResource(R.string.group_ended_line)
            group.iLead -> stringResource(R.string.group_you_lead, time.format(group.endsAt.atZone(zone)))
            else -> stringResource(R.string.group_led_by, leader ?: "—", time.format(group.endsAt.atZone(zone)))
        },
        style = MaterialTheme.typography.bodyMedium,
    )
    if (state.pretending) {
        Text(stringResource(R.string.group_pretend_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
    }

    if (group.ended) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Text(stringResource(R.string.group_ended_text), style = MaterialTheme.typography.bodyMedium)
                Button(onClick = viewModel::dismiss, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.group_done)) }
            }
        }
        return
    }

    if (!state.recording) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer), modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.group_not_recording), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(Spacing.m))
        }
    }

    val pins = state.standings.mapNotNull { s ->
        val p = s.member.position ?: return@mapNotNull null
        p.point to (if (s.isMe) stringResource(R.string.group_you) else s.member.name) + if (s.stale) " (${age(s.age!!)})" else ""
    }
    LinesPreviewMap(
        lines = listOf(group.route),
        points = emptyList(),
        layers = state.layers,
        labelled = pins,
        meeting = group.regroup?.let { it.point to (it.name ?: stringResource(R.string.group_regroup_pin)) },
        modifier = Modifier.fillMaxWidth().height(300.dp),
    )

    Text(stringResource(R.string.group_people, group.members.size), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
    state.standings.sortedByDescending { it.alongMeters ?: Double.MIN_VALUE }.forEach { s ->
        MemberRow(s, canRemove = group.iLead && !s.isMe && !state.busy, onRemove = { viewModel.remove(s.member.id) })
        HorizontalDivider()
    }

    group.regroup?.let { r ->
        Text(
            r.name?.let { stringResource(R.string.group_regroup_set, it, time.format(r.at.atZone(zone))) }
                ?: stringResource(R.string.group_regroup_set_here, time.format(r.at.atZone(zone))),
            style = MaterialTheme.typography.bodyMedium,
        )
    }

    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Text(stringResource(R.string.group_invite_heading), style = MaterialTheme.typography.titleSmall)
            Text(GroupHikes.display(group.inviteCode), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, modifier = Modifier.testTag(GROUP_INVITE_CODE_TAG))
            Text(stringResource(R.string.group_invite_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(onClick = { shareInvite(context, group) }, enabled = !state.pretending, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.group_invite_share))
            }
        }
    }

    if (group.iLead) {
        Button(onClick = viewModel::regroupHere, enabled = !state.busy, modifier = Modifier.fillMaxWidth().testTag(GROUP_REGROUP_TAG)) {
            Text(stringResource(R.string.group_regroup_here))
        }
        if (group.regroup != null) {
            OutlinedButton(onClick = viewModel::clearRegroup, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.group_regroup_clear))
            }
        }
        OutlinedButton(
            onClick = { viewModel.ask(GroupConfirm.END) },
            enabled = !state.busy,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.group_end)) }
    } else {
        OutlinedButton(onClick = { viewModel.ask(GroupConfirm.LEAVE) }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.group_leave))
        }
    }
}

@Composable
private fun MemberRow(s: GroupStanding, canRemove: Boolean, onRemove: () -> Unit) {
    val units = TrailTheme.units
    Row(Modifier.fillMaxWidth().padding(vertical = Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            val name = if (s.isMe) stringResource(R.string.group_you_named, s.member.name) else s.member.name
            Text(
                if (s.isLeader) stringResource(R.string.group_leader_named, name) else name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (s.isMe) FontWeight.Bold else FontWeight.Normal,
            )
            val fromMe = s.fromMeMeters
            val where = when {
                s.member.position == null -> stringResource(R.string.group_no_position)
                s.offRoute -> stringResource(R.string.group_off_route, units.distance(s.offRouteMeters!!).toString())
                s.isMe || fromMe == null -> stringResource(R.string.group_on_route)
                fromMe >= 0 -> stringResource(R.string.group_ahead, units.distance(fromMe).toString())
                else -> stringResource(R.string.group_behind, units.distance(-fromMe).toString())
            }
            val age = s.age?.let { a ->
                if (s.stale) stringResource(R.string.group_last_seen, age(a)) else stringResource(R.string.group_live, age(a))
            }
            Text(
                listOfNotNull(where, age).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                color = if (s.stale) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (canRemove) TextButton(onClick = onRemove) { Text(stringResource(R.string.group_remove)) }
    }
}

@Composable
private fun age(d: Duration): String = when {
    d.toMinutes() < 1 -> stringResource(R.string.group_age_now)
    d.toMinutes() < 60 -> pluralStringResource(R.plurals.group_age_minutes, d.toMinutes().toInt(), d.toMinutes().toInt())
    else -> pluralStringResource(R.plurals.group_age_hours, d.toHours().toInt(), d.toHours().toInt())
}

private fun shareInvite(context: Context, group: GroupHike) {
    val text = context.getString(R.string.group_invite_message, group.title, GroupHikes.display(group.inviteCode), GroupHikes.link(group.inviteCode))
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.group_invite_subject, group.title))
        .putExtra(Intent.EXTRA_TEXT, text)
    runCatching { context.startActivity(Intent.createChooser(send, context.getString(R.string.group_invite_share))) }
}

const val GROUP_CODE_TAG = "group:code"
const val GROUP_JOIN_TAG = "group:join"
const val GROUP_START_TAG = "group:start"
const val GROUP_PRETEND_TAG = "group:pretend"
const val GROUP_REGROUP_TAG = "group:regroup"
const val GROUP_INVITE_CODE_TAG = "group:invite-code"
