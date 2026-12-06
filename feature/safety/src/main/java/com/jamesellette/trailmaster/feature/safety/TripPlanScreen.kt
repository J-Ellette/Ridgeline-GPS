/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.safety

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.jamesellette.trailmaster.core.integration.locator.LocatorException
import com.jamesellette.trailmaster.core.model.TripPlan
import com.jamesellette.trailmaster.core.model.TripPlanProblem
import com.jamesellette.trailmaster.core.model.TripPlanStatus
import com.jamesellette.trailmaster.core.model.TripPlans
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.launch

const val TRIP_PLAN_SCREEN_TAG = "screen:trip-plan"

/**
 * Trip plan and check-in (Session 22): sign in, make a plan, share it with a trusted contact, and say
 * "I'm back". The contact is emailed if the hiker doesn't check in. The live track (Pro) is sent while a
 * recording runs.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TripPlanScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: TripPlanViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val share by viewModel.share.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(share) {
        val request = share ?: return@LaunchedEffect
        sharePlan(context, request.plan)
        viewModel.shared()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }

    Scaffold(
        modifier = modifier.testTag(TRIP_PLAN_SCREEN_TAG),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.trip_plan_title)) },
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
            state.error?.let { ErrorCard(it, onDismiss = viewModel::dismissError) }
            when {
                !state.available -> Text(stringResource(R.string.trip_plan_unavailable), style = MaterialTheme.typography.bodyMedium)
                state.account == null -> SignIn(state, viewModel)
                state.plan != null -> OpenPlan(state.plan!!, state.canGoLive, state.busy, viewModel, context)
                else -> NewPlan(state, viewModel)
            }
            if (state.account != null) AccountSection(state, viewModel)
            Text(
                stringResource(R.string.trip_plan_not_rescue),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// --- Sign-in --------------------------------------------------------------------------------------------

@Composable
private fun SignIn(state: TripPlanUiState, viewModel: TripPlanViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var email by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }
    var googleError by remember { mutableStateOf<String?>(null) }
    Text(stringResource(R.string.trip_plan_intro), style = MaterialTheme.typography.bodyMedium)
    Text(stringResource(R.string.sign_in_why), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val sentTo = state.codeSentTo
    if (sentTo == null) {
        OutlinedTextField(
            value = email,
            onValueChange = { email = it.trim() },
            label = { Text(stringResource(R.string.sign_in_email)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = { viewModel.sendCode(email) },
            enabled = !state.busy && email.contains('@') && email.contains('.'),
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.sign_in_send_code)) }
        if (GoogleSignIn.available) {
            OutlinedButton(
                onClick = {
                    scope.launch {
                        try {
                            val (token, nonce) = GoogleSignIn.idToken(context)
                            viewModel.signInWithGoogle(token, nonce)
                        } catch (_: GetCredentialCancellationException) {
                            // They closed Google's sheet.
                        } catch (e: Exception) {
                            // Google's reason (e.g. "[28444] Developer console is not set up correctly") goes to the
                            // log, and on debug builds into the dialog too, so a setup problem can be found. (A toast
                            // would cut it off: Android 12 and later show only two lines.)
                            android.util.Log.w("RidgelineSignIn", "Google sign-in failed", e)
                            googleError = if (BuildConfig.DEBUG) "${e.javaClass.simpleName}: ${e.message}" else ""
                        }
                    }
                },
                enabled = !state.busy,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.sign_in_google)) }
        }
        googleError?.let { detail ->
            AlertDialog(
                onDismissRequest = { googleError = null },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        Text(stringResource(R.string.sign_in_google_failed))
                        if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall)
                    }
                },
                confirmButton = { TextButton(onClick = { googleError = null }) { Text(stringResource(R.string.trip_plan_ok)) } },
            )
        }
    } else {
        Text(stringResource(R.string.sign_in_code_sent, sentTo), style = MaterialTheme.typography.bodyMedium)
        OutlinedTextField(
            value = code,
            onValueChange = { code = it.filter(Char::isDigit).take(10) },
            label = { Text(stringResource(R.string.sign_in_code)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            modifier = Modifier.fillMaxWidth(),
        )
        Button(onClick = { viewModel.verifyCode(code) }, enabled = !state.busy && code.length >= 6, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.sign_in_verify))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            TextButton(onClick = { viewModel.sendCode(sentTo) }, enabled = !state.busy) { Text(stringResource(R.string.sign_in_resend)) }
            TextButton(onClick = { code = ""; viewModel.changeEmail() }) { Text(stringResource(R.string.sign_in_other_email)) }
        }
    }
}

// --- A new plan -----------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun NewPlan(state: TripPlanUiState, viewModel: TripPlanViewModel) {
    val f = state.form
    val problems = state.problems
    var pickingReturn by remember { mutableStateOf(false) }
    Text(stringResource(R.string.trip_plan_new_intro), style = MaterialTheme.typography.bodyMedium)

    if (state.routes.isNotEmpty()) {
        var open by remember { mutableStateOf(false) }
        val chosen = state.routes.firstOrNull { it.id == f.routeId }
        ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
            OutlinedTextField(
                value = chosen?.name ?: stringResource(R.string.trip_plan_no_route),
                onValueChange = {},
                readOnly = true,
                label = { Text(stringResource(R.string.trip_plan_route)) },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) },
                modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
            )
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.trip_plan_no_route)) }, onClick = { viewModel.edit { it.copy(routeId = null) }; open = false })
                state.routes.forEach { route ->
                    DropdownMenuItem(
                        text = { Text(route.name) },
                        onClick = {
                            viewModel.edit { it.copy(routeId = route.id, title = it.title.ifBlank { route.name }) }
                            open = false
                        },
                    )
                }
            }
        }
    }
    Text(
        stringResource(if (f.routeId != null) R.string.trip_plan_trailhead_route else R.string.trip_plan_trailhead_here),
        style = MaterialTheme.typography.bodySmall,
        color = if (state.noTrailhead) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (state.noTrailhead) Text(stringResource(R.string.trip_plan_no_trailhead), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)

    Field(f.title, { v -> viewModel.edit { it.copy(title = v) } }, R.string.trip_plan_field_title, problems.problemFor(TripPlanProblem.TITLE_MISSING, TripPlanProblem.TITLE_TOO_LONG))
    Field(f.trailheadName, { v -> viewModel.edit { it.copy(trailheadName = v) } }, R.string.trip_plan_field_trailhead, null)
    Field(f.hikerName, { v -> viewModel.edit { it.copy(hikerName = v) } }, R.string.trip_plan_field_name, problems.problemFor(TripPlanProblem.NAME_MISSING, TripPlanProblem.NAME_TOO_LONG))

    // When they'll be back.
    Text(stringResource(R.string.trip_plan_back_by), style = MaterialTheme.typography.titleSmall)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        Text(when_(f.returnBy), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        TextButton(onClick = { pickingReturn = true }) { Text(stringResource(R.string.trip_plan_change)) }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        listOf(2L, 4L, 6L, 8L).forEach { hours ->
            FilterChip(
                selected = f.returnBy == f.startsAt.plusSeconds(hours * 3600),
                onClick = { viewModel.edit { it.copy(returnBy = it.startsAt.plusSeconds(hours * 3600)) } },
                label = { Text(stringResource(R.string.trip_plan_in_hours, hours.toInt())) },
            )
        }
    }
    problems.problemFor(TripPlanProblem.RETURN_BEFORE_START, TripPlanProblem.RETURN_PASSED, TripPlanProblem.TOO_LONG)?.let {
        Text(stringResource(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    }

    // Who's told, and when.
    Text(stringResource(R.string.trip_plan_contact), style = MaterialTheme.typography.titleSmall)
    Field(f.contactName, { v -> viewModel.edit { it.copy(contactName = v) } }, R.string.trip_plan_field_contact, problems.problemFor(TripPlanProblem.CONTACT_MISSING, TripPlanProblem.CONTACT_TOO_LONG))
    Field(
        f.contactEmail, { v -> viewModel.edit { it.copy(contactEmail = v.trim()) } }, R.string.trip_plan_field_email,
        problems.problemFor(TripPlanProblem.EMAIL_INVALID), keyboard = KeyboardType.Email, help = R.string.trip_plan_email_help,
    )
    Text(stringResource(R.string.trip_plan_grace), style = MaterialTheme.typography.bodyMedium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        TripPlans.GRACE_CHOICES.forEach { minutes ->
            FilterChip(
                selected = f.graceMinutes == minutes,
                onClick = { viewModel.edit { it.copy(graceMinutes = minutes) } },
                label = { Text(graceLabel(minutes)) },
            )
        }
    }
    OutlinedTextField(
        value = f.instructions,
        onValueChange = { v -> viewModel.edit { it.copy(instructions = v.take(TripPlans.MAX_INSTRUCTIONS)) } },
        label = { Text(stringResource(R.string.trip_plan_field_instructions)) },
        supportingText = { Text(stringResource(R.string.trip_plan_instructions_help)) },
        minLines = 3,
        modifier = Modifier.fillMaxWidth(),
    )

    // Live track (Pro).
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.trip_plan_live), style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(if (state.canGoLive) R.string.trip_plan_live_help else R.string.trip_plan_live_pro),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = f.live && state.canGoLive, onCheckedChange = { on -> viewModel.edit { it.copy(live = on) } }, enabled = state.canGoLive)
    }

    Button(onClick = viewModel::create, enabled = !state.busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Text(stringResource(R.string.trip_plan_create))
    }

    if (pickingReturn) {
        ReturnPicker(f.returnBy, onPick = { at -> viewModel.edit { it.copy(returnBy = at) } }, onDismiss = { pickingReturn = false })
    }
}

@Composable
private fun Field(
    value: String,
    onChange: (String) -> Unit,
    label: Int,
    problem: Int?,
    keyboard: KeyboardType = KeyboardType.Text,
    help: Int? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(stringResource(label)) },
        singleLine = true,
        isError = problem != null,
        supportingText = (problem ?: help)?.let { id -> { Text(stringResource(id)) } },
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        modifier = Modifier.fillMaxWidth(),
    )
}

/** Date, then time, for the return. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReturnPicker(current: Instant, onPick: (Instant) -> Unit, onDismiss: () -> Unit) {
    val zone = ZoneId.systemDefault()
    val local = current.atZone(zone)
    var date by remember { mutableStateOf<LocalDate?>(null) }
    if (date == null) {
        val dateState = rememberDatePickerState(initialSelectedDateMillis = local.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = onDismiss,
            confirmButton = {
                TextButton(onClick = {
                    date = dateState.selectedDateMillis?.let { Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() } ?: local.toLocalDate()
                }) { Text(stringResource(R.string.trip_plan_next)) }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.trip_plan_cancel_dialog)) } },
        ) { DatePicker(state = dateState) }
    } else {
        val context = LocalContext.current
        val timeState = rememberTimePickerState(local.hour, local.minute, android.text.format.DateFormat.is24HourFormat(context))
        AlertDialog(
            onDismissRequest = onDismiss,
            confirmButton = {
                TextButton(onClick = {
                    onPick(date!!.atTime(LocalTime.of(timeState.hour, timeState.minute)).atZone(zone).toInstant())
                    onDismiss()
                }) { Text(stringResource(R.string.trip_plan_done)) }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.trip_plan_cancel_dialog)) } },
            text = { TimePicker(state = timeState) },
        )
    }
}

// --- An open plan ---------------------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OpenPlan(plan: TripPlan, canGoLive: Boolean, busy: Boolean, viewModel: TripPlanViewModel, context: Context) {
    var confirmCancel by remember { mutableStateOf(false) }
    val now = Instant.now()
    val d = plan.draft
    val back = plan.status == TripPlanStatus.BACK
    val overdue = !back && now.isAfter(d.returnBy)
    Card(
        colors = CardDefaults.cardColors(
            containerColor = when {
                back -> MaterialTheme.colorScheme.secondaryContainer
                overdue -> MaterialTheme.colorScheme.errorContainer
                else -> MaterialTheme.colorScheme.surfaceVariant
            },
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text(d.title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            Text(
                when {
                    back -> stringResource(R.string.trip_plan_status_back, when_(plan.backAt ?: now))
                    plan.alertQueuedAt != null -> stringResource(R.string.trip_plan_status_alerted, d.contactName)
                    overdue -> stringResource(R.string.trip_plan_status_late, when_(plan.alertAt), d.contactName)
                    else -> stringResource(R.string.trip_plan_status_out, when_(d.returnBy))
                },
                style = MaterialTheme.typography.bodyLarge,
            )
            if (!back && d.contactEmail == null) {
                Text(stringResource(R.string.trip_plan_no_email_note), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    if (back) {
        Button(onClick = viewModel::newPlan, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.trip_plan_another)) }
        return
    }
    Button(
        onClick = viewModel::checkIn,
        enabled = !busy,
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
    ) { Text(stringResource(R.string.trip_plan_im_back), style = MaterialTheme.typography.titleMedium) }

    Text(stringResource(R.string.trip_plan_extend), style = MaterialTheme.typography.titleSmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        listOf(30L, 60L, 120L).forEach { minutes ->
            OutlinedButton(onClick = { viewModel.extendBy(minutes) }, enabled = !busy) { Text("+" + graceLabel(minutes.toInt())) }
        }
    }

    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Text(stringResource(R.string.trip_plan_link), style = MaterialTheme.typography.titleSmall)
            Text(TripPlans.shareUrl(plan.linkToken), style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Button(onClick = viewModel::shareAgain) { Text(stringResource(R.string.trip_plan_share)) }
                OutlinedButton(onClick = {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(TripPlans.shareUrl(plan.linkToken)))) }
                }) { Text(stringResource(R.string.trip_plan_open_page)) }
            }
        }
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.trip_plan_live), style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(if (canGoLive) R.string.trip_plan_live_help else R.string.trip_plan_live_pro),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = plan.live, onCheckedChange = viewModel::setLive, enabled = !busy && (canGoLive || plan.live))
    }

    TextButton(onClick = { confirmCancel = true }, enabled = !busy) {
        Text(stringResource(R.string.trip_plan_cancel_plan), color = MaterialTheme.colorScheme.error)
    }
    if (confirmCancel) {
        AlertDialog(
            onDismissRequest = { confirmCancel = false },
            title = { Text(stringResource(R.string.trip_plan_cancel_title)) },
            text = { Text(stringResource(R.string.trip_plan_cancel_text)) },
            confirmButton = { TextButton(onClick = { confirmCancel = false; viewModel.cancel() }) { Text(stringResource(R.string.trip_plan_cancel_confirm)) } },
            dismissButton = { TextButton(onClick = { confirmCancel = false }) { Text(stringResource(R.string.trip_plan_keep)) } },
        )
    }
}

// --- Account --------------------------------------------------------------------------------------------

@Composable
private fun AccountSection(state: TripPlanUiState, viewModel: TripPlanViewModel) {
    var confirmSignOut by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    HorizontalDivider()
    Text(
        stringResource(R.string.account_signed_in, state.account?.email ?: stringResource(R.string.account_google)),
        style = MaterialTheme.typography.bodyMedium,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        TextButton(onClick = { confirmSignOut = true }, enabled = !state.busy) { Text(stringResource(R.string.account_sign_out)) }
        TextButton(onClick = { confirmDelete = true }, enabled = !state.busy) {
            Text(stringResource(R.string.account_delete), color = MaterialTheme.colorScheme.error)
        }
    }
    val openPlan = state.plan?.status == TripPlanStatus.PLANNED
    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            title = { Text(stringResource(R.string.account_sign_out)) },
            text = { Text(stringResource(if (openPlan) R.string.account_sign_out_open_plan else R.string.account_sign_out_text)) },
            confirmButton = { TextButton(onClick = { confirmSignOut = false; viewModel.signOut() }) { Text(stringResource(R.string.account_sign_out)) } },
            dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text(stringResource(R.string.trip_plan_cancel_dialog)) } },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.account_delete_title)) },
            text = { Text(stringResource(R.string.account_delete_text)) },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; viewModel.deleteAccount() }) {
                    Text(stringResource(R.string.account_delete_confirm), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.trip_plan_cancel_dialog)) } },
        )
    }
}

@Composable
private fun ErrorCard(reason: LocatorException.Reason, onDismiss: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(Spacing.m), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(
                    when (reason) {
                        LocatorException.Reason.OFFLINE -> R.string.error_offline
                        LocatorException.Reason.SIGNED_OUT -> R.string.error_signed_out
                        LocatorException.Reason.BAD_CODE -> R.string.error_bad_code
                        LocatorException.Reason.RATE_LIMITED -> R.string.error_rate_limited
                        LocatorException.Reason.REFUSED -> R.string.error_refused
                        LocatorException.Reason.SERVER -> R.string.error_server
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.trip_plan_ok)) }
        }
    }
}

// --- Helpers --------------------------------------------------------------------------------------------

private fun List<TripPlanProblem>.problemFor(vararg kinds: TripPlanProblem): Int? = firstOrNull { it in kinds }?.let {
    when (it) {
        TripPlanProblem.NAME_MISSING -> R.string.problem_name_missing
        TripPlanProblem.NAME_TOO_LONG, TripPlanProblem.CONTACT_TOO_LONG, TripPlanProblem.TITLE_TOO_LONG -> R.string.problem_too_long
        TripPlanProblem.TITLE_MISSING -> R.string.problem_title_missing
        TripPlanProblem.RETURN_BEFORE_START -> R.string.problem_return_before_start
        TripPlanProblem.RETURN_PASSED -> R.string.problem_return_passed
        TripPlanProblem.TOO_LONG -> R.string.problem_trip_too_long
        TripPlanProblem.CONTACT_MISSING -> R.string.problem_contact_missing
        TripPlanProblem.EMAIL_INVALID -> R.string.problem_email_invalid
        TripPlanProblem.INSTRUCTIONS_TOO_LONG -> R.string.problem_too_long
        TripPlanProblem.ROUTE_TOO_LONG -> R.string.problem_too_long
    }
}

@Composable
private fun graceLabel(minutes: Int): String = when {
    minutes == 0 -> stringResource(R.string.trip_plan_grace_none)
    minutes % 60 == 0 -> stringResource(R.string.trip_plan_hours, minutes / 60)
    else -> stringResource(R.string.trip_plan_minutes, minutes)
}

private val WHEN = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)

/** "Dec 6, 2026, 6:30 PM", on this phone's clock. */
private fun when_(at: Instant): String = WHEN.withZone(ZoneId.systemDefault()).format(at)


private fun sharePlan(context: Context, plan: TripPlan) {
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.trip_plan_share_subject, plan.draft.title))
        .putExtra(Intent.EXTRA_TEXT, TripPlans.shareMessage(plan))
    runCatching { context.startActivity(Intent.createChooser(send, context.getString(R.string.trip_plan_share_with))) }
}
