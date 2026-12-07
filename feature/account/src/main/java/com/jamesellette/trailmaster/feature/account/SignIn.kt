/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.integration.locator.Account
import com.jamesellette.trailmaster.core.integration.locator.AccountActions
import com.jamesellette.trailmaster.core.integration.locator.AccountRepository
import com.jamesellette.trailmaster.core.integration.locator.LocatorException
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

const val SIGN_IN_PANEL_TAG = "account:sign-in"

data class SignInUiState(
    val available: Boolean,
    val account: Account?,
    val busy: Boolean = false,
    val error: LocatorException.Reason? = null,
    /** The email a sign-in code was sent to; null before one is asked for. */
    val codeSentTo: String? = null,
)

/** Signing in with an emailed code or Google (Session 22; shared by every screen that signs in since 22B). */
@HiltViewModel
class SignInViewModel @Inject constructor(
    private val accounts: AccountRepository,
    private val actions: AccountActions,
) : ViewModel() {
    private data class Transient(val busy: Boolean = false, val error: LocatorException.Reason? = null, val codeSentTo: String? = null)

    private val transient = MutableStateFlow(Transient())

    val state: StateFlow<SignInUiState> = combine(accounts.account, transient) { account, t ->
        SignInUiState(accounts.available, account, t.busy, t.error, t.codeSentTo)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SignInUiState(accounts.available, accounts.account.value))

    fun sendCode(email: String) = run {
        actions.sendEmailCode(email)
        transient.update { it.copy(codeSentTo = email.trim()) }
    }

    fun verifyCode(code: String) = run {
        val email = transient.value.codeSentTo ?: return@run
        actions.verifyEmailCode(email, code)
        transient.update { it.copy(codeSentTo = null) }
    }

    fun changeEmail() = transient.update { it.copy(codeSentTo = null, error = null) }

    fun signInWithGoogle(idToken: String, nonce: String) = run { actions.signInWithGoogle(idToken, nonce) }

    fun dismissError() = transient.update { it.copy(error = null) }

    private fun run(block: suspend () -> Unit) {
        viewModelScope.launch {
            transient.update { it.copy(busy = true, error = null) }
            try {
                block()
            } catch (e: LocatorException) {
                transient.update { it.copy(error = e.reason) }
            } finally {
                transient.update { it.copy(busy = false) }
            }
        }
    }
}

/**
 * Email code and "Sign in with Google", with their errors. Shows nothing once signed in; the caller
 * decides what comes next.
 */
@Composable
fun SignInPanel(modifier: Modifier = Modifier, viewModel: SignInViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    if (state.account != null) return
    Column(modifier.fillMaxWidth().testTag(SIGN_IN_PANEL_TAG), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
        if (!state.available) {
            Text(stringResource(R.string.sign_in_unavailable), style = MaterialTheme.typography.bodyMedium)
            return@Column
        }
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        state.error?.let { AccountErrorCard(it, onDismiss = viewModel::dismissError) }
        SignInFields(state, viewModel)
    }
}

@Composable
private fun SignInFields(state: SignInUiState, viewModel: SignInViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var email by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }
    var googleError by remember { mutableStateOf<String?>(null) }
    val sentTo = state.codeSentTo
    if (sentTo == null) {
        if (GoogleSignIn.available) {
            Button(
                onClick = {
                    scope.launch {
                        try {
                            val (token, nonce) = GoogleSignIn.idToken(context)
                            viewModel.signInWithGoogle(token, nonce)
                        } catch (_: GetCredentialCancellationException) {
                            // They closed Google's sheet.
                        } catch (e: Exception) {
                            // Google's reason (e.g. "[28444] Developer console is not set up correctly") goes to the
                            // log, and on debug builds into the dialog too, so a setup problem can be found.
                            android.util.Log.w("RidgelineSignIn", "Google sign-in failed", e)
                            googleError = if (BuildConfig.DEBUG) "${e.javaClass.simpleName}: ${e.message}" else ""
                        }
                    }
                },
                enabled = !state.busy,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.sign_in_google)) }
        }
        OutlinedTextField(
            value = email,
            onValueChange = { email = it.trim() },
            label = { Text(stringResource(R.string.sign_in_email)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedButton(
            onClick = { viewModel.sendCode(email) },
            enabled = !state.busy && email.contains('@') && email.contains('.'),
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.sign_in_send_code)) }
        googleError?.let { detail ->
            AlertDialog(
                onDismissRequest = { googleError = null },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        Text(stringResource(R.string.sign_in_google_failed))
                        if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall)
                    }
                },
                confirmButton = { TextButton(onClick = { googleError = null }) { Text(stringResource(R.string.ok)) } },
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

/** A failed account call, in words, with an OK button. */
@Composable
fun AccountErrorCard(reason: LocatorException.Reason, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer), modifier = modifier.fillMaxWidth()) {
        Row(Modifier.padding(Spacing.m), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(errorText(reason)), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.ok)) }
        }
    }
}

fun errorText(reason: LocatorException.Reason): Int = when (reason) {
    LocatorException.Reason.OFFLINE -> R.string.error_offline
    LocatorException.Reason.SIGNED_OUT -> R.string.error_signed_out
    LocatorException.Reason.BAD_CODE -> R.string.error_bad_code
    LocatorException.Reason.RATE_LIMITED -> R.string.error_rate_limited
    LocatorException.Reason.REFUSED -> R.string.error_refused
    LocatorException.Reason.SERVER -> R.string.error_server
}
