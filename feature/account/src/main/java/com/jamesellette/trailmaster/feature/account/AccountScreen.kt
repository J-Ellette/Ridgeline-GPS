/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.account

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jamesellette.trailmaster.core.integration.locator.Plan
import com.jamesellette.trailmaster.core.integration.locator.PlanLevel
import com.jamesellette.trailmaster.core.integration.locator.ProfileRepository
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TouchTarget
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

const val ACCOUNT_SCREEN_TAG = "screen:account"
const val PROFILE_HEADER_TAG = "profile:account-header"
const val FIRST_SIGN_IN_TAG = "screen:first-sign-in"
const val FIRST_SIGN_IN_SKIP_TAG = "first-sign-in:skip"
const val BODY_SYNC_TAG = "account:body-sync"

// --- The Profile tab's header ----------------------------------------------------------------------------

/** Picture, name and plan at the top of the Profile tab; or, signed out, an invitation to sign in. */
@Composable
fun ProfileHeader(onOpen: () -> Unit, modifier: Modifier = Modifier, viewModel: AccountViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    if (!state.available) return
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }
    val profile = state.profile
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = TouchTarget.large)
            .clickable(onClick = onOpen)
            .testTag(PROFILE_HEADER_TAG)
            .padding(horizontal = Spacing.l, vertical = Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        if (state.account == null) {
            ProfilePicture(null, 0, "", size = 48.dp)
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.account_header_signed_out), style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(R.string.account_header_signed_out_detail),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            val name = profile?.displayName.orEmpty()
            ProfilePicture(profile?.picture, profile?.pictureVersion ?: 0, name.ifEmpty { state.account?.email.orEmpty() }, size = 56.dp)
            Column(Modifier.weight(1f)) {
                Text(name.ifEmpty { stringResource(R.string.account_header_no_name) }, style = MaterialTheme.typography.titleMedium)
                Text(planText(profile?.plan ?: Plan()), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

// --- The Account screen ----------------------------------------------------------------------------------

/** Account and profile (Session 22B): sign in, or edit the profile, see the plan, sync body stats, sign out or delete. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountScreen(onBack: () -> Unit, modifier: Modifier = Modifier, viewModel: AccountViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }
    Scaffold(
        modifier = modifier.testTag(ACCOUNT_SCREEN_TAG),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.account_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.back)) }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(Spacing.l),
            verticalArrangement = Arrangement.spacedBy(Spacing.m),
        ) {
            if (state.account == null) {
                Text(stringResource(R.string.first_sign_in_intro), style = MaterialTheme.typography.bodyMedium)
                SignInPanel()
                return@Column
            }
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            state.error?.let { AccountErrorCard(it, onDismiss = viewModel::dismissError) }
            ProfileEditor(state, viewModel)
            HorizontalDivider()
            Text(stringResource(R.string.plan_title), style = MaterialTheme.typography.titleSmall)
            Text(planText(state.profile?.plan ?: Plan()), style = MaterialTheme.typography.bodyLarge)
            HorizontalDivider()
            BodySyncRow(state.bodyStatsSync, enabled = !state.busy, onChange = viewModel::setBodyStatsSync)
            HorizontalDivider()
            AccountControls(state, viewModel)
        }
    }
}

/** Picture, display name and bio, with Save. */
@Composable
fun ProfileEditor(state: AccountUiState, viewModel: AccountViewModel, saveLabel: Int = R.string.account_save, onSaved: () -> Unit = {}) {
    val profile = state.profile
    var name by rememberSaveable(profile?.displayName) { mutableStateOf(profile?.displayName.orEmpty()) }
    var bio by rememberSaveable(profile?.bio) { mutableStateOf(profile?.bio.orEmpty()) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let(viewModel::setPicture) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
        ProfilePicture(profile?.picture, profile?.pictureVersion ?: 0, name.ifEmpty { state.account?.email.orEmpty() }, size = 72.dp)
        Column {
            TextButton(
                onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                enabled = !state.busy,
            ) { Text(stringResource(if (profile?.picture != null) R.string.account_picture_change else R.string.account_picture_add)) }
            if (profile?.picture != null) {
                TextButton(onClick = viewModel::removePicture, enabled = !state.busy) { Text(stringResource(R.string.account_picture_remove)) }
            }
        }
    }
    if (state.pictureFailed) Text(stringResource(R.string.account_picture_failed), color = MaterialTheme.colorScheme.error)
    OutlinedTextField(
        value = name,
        onValueChange = { name = it.take(ProfileRepository.MAX_NAME); viewModel.edited() },
        label = { Text(stringResource(R.string.account_name)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = bio,
        onValueChange = { bio = it.take(ProfileRepository.MAX_BIO); viewModel.edited() },
        label = { Text(stringResource(R.string.account_bio)) },
        minLines = 2,
        maxLines = 5,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        modifier = Modifier.fillMaxWidth(),
    )
    Text(stringResource(R.string.account_profile_private), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val changed = name.trim() != profile?.displayName.orEmpty() || bio.trim() != profile?.bio.orEmpty()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
        Button(onClick = { viewModel.save(name, bio) }, enabled = !state.busy && (changed || saveLabel != R.string.account_save)) {
            Text(stringResource(saveLabel))
        }
        if (state.saved && !changed) Text(stringResource(R.string.account_saved), color = MaterialTheme.colorScheme.primary)
    }
    LaunchedEffect(state.saved) { if (state.saved) onSaved() }
}

@Composable
private fun BodySyncRow(on: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(value = on, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .testTag(BODY_SYNC_TAG),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.body_sync_title), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.body_sync_detail), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = on, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
private fun AccountControls(state: AccountUiState, viewModel: AccountViewModel) {
    var confirmSignOut by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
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
    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            title = { Text(stringResource(R.string.account_sign_out)) },
            text = { Text(stringResource(R.string.account_sign_out_text)) },
            confirmButton = { TextButton(onClick = { confirmSignOut = false; viewModel.signOut() }) { Text(stringResource(R.string.account_sign_out)) } },
            dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text(stringResource(R.string.cancel)) } },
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
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

// --- First launch ----------------------------------------------------------------------------------------

/**
 * After the welcome (Session 22B): sign in, or continue without an account. Signed in, a short profile
 * step follows (name and picture, both optional). [onDone] finishes first launch either way.
 */
@Composable
fun FirstSignInScreen(onDone: () -> Unit, viewModel: AccountViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    Surface(Modifier.fillMaxSize().testTag(FIRST_SIGN_IN_TAG)) {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(Spacing.xl),
            verticalArrangement = Arrangement.spacedBy(Spacing.l),
        ) {
            Spacer(Modifier.size(24.dp))
            if (!state.available) {
                // A build without accounts: nothing to offer.
                LaunchedEffect(Unit) { onDone() }
                return@Column
            }
            if (state.account == null) {
                Text(stringResource(R.string.first_sign_in_title), style = MaterialTheme.typography.headlineMedium)
                Text(stringResource(R.string.first_sign_in_intro), style = MaterialTheme.typography.bodyLarge)
                SignInPanel()
                Text(stringResource(R.string.first_sign_in_privacy), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = onDone, modifier = Modifier.fillMaxWidth().testTag(FIRST_SIGN_IN_SKIP_TAG)) {
                    Text(stringResource(R.string.first_sign_in_skip))
                }
            } else {
                Text(stringResource(R.string.first_profile_title), style = MaterialTheme.typography.headlineMedium)
                Text(stringResource(R.string.first_profile_intro), style = MaterialTheme.typography.bodyLarge)
                if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                state.error?.let { AccountErrorCard(it, onDismiss = viewModel::dismissError) }
                ProfileEditor(state, viewModel, saveLabel = R.string.first_profile_done, onSaved = onDone)
                TextButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.first_profile_skip)) }
            }
        }
    }
}

@Composable
fun planText(plan: Plan): String = when (plan.level) {
    PlanLevel.FREE -> stringResource(R.string.plan_free)
    PlanLevel.LIFETIME -> stringResource(R.string.plan_lifetime)
    PlanLevel.PRO -> plan.until?.let {
        stringResource(R.string.plan_pro_until, DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withZone(ZoneId.systemDefault()).format(it))
    } ?: stringResource(R.string.plan_pro)
}
