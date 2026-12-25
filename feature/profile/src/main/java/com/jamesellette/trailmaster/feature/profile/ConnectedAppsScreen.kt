/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.profile

import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.jamesellette.trailmaster.core.integration.strava.StravaProvider
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jamesellette.trailmaster.core.integration.IntegrationManager
import com.jamesellette.trailmaster.core.integration.IntegrationStatus
import com.jamesellette.trailmaster.core.integration.health.HealthConnect
import com.jamesellette.trailmaster.core.integration.health.HealthConnectAvailability
import com.jamesellette.trailmaster.core.ui.theme.Spacing

const val CONNECTED_APPS_SCREEN_TAG = "screen:connected-apps"
fun connectedAppTag(id: String) = "connected-app:$id"

/** Profile → Connected apps (Session 14B): every app is off until the user switches it on. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectedAppsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ConnectedAppsViewModel = hiltViewModel(),
) {
    val statuses by viewModel.statuses.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val failed by viewModel.failed.collectAsStateWithLifecycle()
    val online by viewModel.online.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var consentFor by remember { mutableStateOf<IntegrationStatus?>(null) }
    var disconnectFor by remember { mutableStateOf<IntegrationStatus?>(null) }
    var installHealth by remember { mutableStateOf(false) }
    val healthRoutes by viewModel.healthRoutes.collectAsStateWithLifecycle()
    // Health Connect (Session 19A): after the consent dialog, Android asks for each kind of data.
    val healthPermissions = rememberHealthPermissions { granted ->
        if (granted.containsAll(HealthConnect.REQUIRED)) viewModel.connect(HealthConnect.PROVIDER_ID)
        else Toast.makeText(context, R.string.health_denied, Toast.LENGTH_LONG).show()
    }
    fun startConnect(status: IntegrationStatus) {
        if (status.provider.id != HealthConnect.PROVIDER_ID) {
            consentFor = status
            return
        }
        when (viewModel.health.availability()) {
            HealthConnectAvailability.AVAILABLE -> consentFor = status
            HealthConnectAvailability.NEEDS_INSTALL -> installHealth = true
            HealthConnectAvailability.UNAVAILABLE -> Toast.makeText(context, R.string.health_unavailable, Toast.LENGTH_LONG).show()
        }
    }

    // Session 19B: a provider's sign-in page (Strava's, or the Strava app's own screen). Its answer comes
    // back through SignInRedirectActivity; coming back without one means they backed out.
    val signIn by viewModel.signIn.collectAsStateWithLifecycle()
    var openedSignIn by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(signIn) {
        val request = signIn ?: return@LaunchedEffect
        if (openedSignIn == request.state) return@LaunchedEffect
        openedSignIn = request.state
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(request.url))) }.onFailure { viewModel.cancelSignIn() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (viewModel.signInWaiting) scope.launch {
            delay(SIGN_IN_GRACE_MS)
            if (viewModel.signInWaiting) viewModel.cancelSignIn()
        }
    }

    LaunchedEffect(failed) {
        if (failed != null) {
            Toast.makeText(context, R.string.connected_apps_connect_failed, Toast.LENGTH_LONG).show()
            viewModel.consumeFailure()
        }
    }

    Scaffold(
        modifier = modifier.testTag(CONNECTED_APPS_SCREEN_TAG),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.connected_apps_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.connected_apps_back))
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
            Text(stringResource(R.string.connected_apps_intro), style = MaterialTheme.typography.bodyMedium)
            val list = statuses
            if (list != null && list.isEmpty()) {
                Text(
                    stringResource(R.string.connected_apps_none),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // Session 19B: a Bluetooth heart-rate strap, before the apps.
            StrapCard()
            EnvironmentalCard()
            list.orEmpty().forEach { status ->
                ProviderCard(
                    status = status,
                    busy = status.provider.id in busy,
                    online = online,
                    onToggle = { on -> if (on) startConnect(status) else disconnectFor = status },
                    onSyncNow = { viewModel.syncNow(status.provider.id) },
                    extra = if (status.provider.id == HealthConnect.PROVIDER_ID) {
                        {
                            if (status.connected) {
                                HealthConnectExtras(
                                    shareRoutes = healthRoutes,
                                    onShareRoutes = viewModel::setHealthRoutes,
                                    onManage = { runCatching { context.startActivity(viewModel.health.manageIntent()) } },
                                )
                            }
                            HealthCompatibilityTable()
                        }
                    } else {
                        null
                    },
                )
            }
        }
    }

    consentFor?.let { status ->
        AlertDialog(
            onDismissRequest = { consentFor = null },
            title = { Text(stringResource(R.string.connected_apps_consent_title, stringResource(status.provider.name))) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    Text(stringResource(status.provider.consentText))
                    // Health Connect has no sign-in to keep.
                    if (status.provider.id != HealthConnect.PROVIDER_ID) {
                        Text(stringResource(R.string.connected_apps_consent_footer), style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                if (status.provider.id == StravaProvider.ID) {
                    // Strava's brand guidelines: the button says "Connect with Strava", in Strava orange.
                    // TODO(before release): swap in Strava's own button artwork (developers.strava.com/guidelines).
                    Button(
                        onClick = {
                            viewModel.connect(status.provider.id)
                            consentFor = null
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = STRAVA_ORANGE, contentColor = Color.White),
                    ) { Text(stringResource(R.string.strava_connect), fontWeight = FontWeight.Bold) }
                } else {
                    TextButton(onClick = {
                        if (status.provider.id == HealthConnect.PROVIDER_ID) healthPermissions.launch(HealthConnect.PERMISSIONS)
                        else viewModel.connect(status.provider.id)
                        consentFor = null
                    }) { Text(stringResource(R.string.connected_apps_connect)) }
                }
            },
            dismissButton = { TextButton(onClick = { consentFor = null }) { Text(stringResource(R.string.connected_apps_cancel)) } },
        )
    }
    if (installHealth) {
        AlertDialog(
            onDismissRequest = { installHealth = false },
            title = { Text(stringResource(R.string.health_install_title)) },
            text = { Text(stringResource(R.string.health_install_body)) },
            confirmButton = {
                TextButton(onClick = {
                    installHealth = false
                    runCatching { context.startActivity(viewModel.health.installIntent()) }
                }) { Text(stringResource(R.string.health_install)) }
            },
            dismissButton = { TextButton(onClick = { installHealth = false }) { Text(stringResource(R.string.connected_apps_cancel)) } },
        )
    }
    disconnectFor?.let { status ->
        AlertDialog(
            onDismissRequest = { disconnectFor = null },
            title = { Text(stringResource(R.string.connected_apps_disconnect_title, stringResource(status.provider.name))) },
            text = { Text(stringResource(R.string.connected_apps_disconnect_body)) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.disconnect(status.provider.id)
                    disconnectFor = null
                }) { Text(stringResource(R.string.connected_apps_disconnect)) }
            },
            dismissButton = { TextButton(onClick = { disconnectFor = null }) { Text(stringResource(R.string.connected_apps_cancel)) } },
        )
    }
}

@Composable
private fun ProviderCard(
    status: IntegrationStatus,
    busy: Boolean,
    online: Boolean,
    onToggle: (Boolean) -> Unit,
    onSyncNow: () -> Unit,
    extra: (@Composable () -> Unit)? = null,
) {
    OutlinedCard(Modifier.fillMaxWidth().testTag(connectedAppTag(status.provider.id))) {
        Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(status.provider.name), style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(status.provider.description),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = status.connected, enabled = !busy, onCheckedChange = onToggle)
            }
            if (status.connected) {
                Text(statusLine(status, online), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = onSyncNow, enabled = !busy && status.pendingSyncs == 0) {
                    Text(stringResource(R.string.connected_apps_sync_now))
                }
            }
            extra?.invoke()
        }
    }
}

/** Strava's orange (brand guidelines). */
internal val STRAVA_ORANGE = Color(0xFFFC5200)
private const val SIGN_IN_GRACE_MS = 2_000L

@Composable
private fun statusLine(status: IntegrationStatus, online: Boolean): String {
    val synced = status.lastSyncedAt?.let {
        DateUtils.getRelativeTimeSpanString(it.toEpochMilli(), System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
    }
    return when {
        status.lastError == IntegrationManager.SIGN_IN_AGAIN -> stringResource(R.string.connected_apps_sign_in_again)
        status.pendingSyncs > 0 && (!online || status.lastError == IntegrationManager.NO_CONNECTION) -> stringResource(R.string.connected_apps_waiting)
        status.pendingSends > 0 && !online -> pluralStringResource(R.plurals.connected_apps_sends_waiting, status.pendingSends, status.pendingSends)
        status.pendingSyncs > 0 && status.pendingSends > 0 -> pluralStringResource(R.plurals.connected_apps_sending, status.pendingSends, status.pendingSends)
        status.pendingSyncs > 0 -> stringResource(R.string.connected_apps_syncing)
        synced != null -> stringResource(R.string.connected_apps_synced, synced)
        else -> stringResource(R.string.connected_apps_connected)
    }
}
