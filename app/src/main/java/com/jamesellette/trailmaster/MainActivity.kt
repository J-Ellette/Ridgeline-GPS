/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster

import com.jamesellette.trailmaster.navigation.WelcomeScreen
import com.jamesellette.trailmaster.feature.account.FirstSignInScreen
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.core.content.IntentCompat
import android.net.Uri
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository
import com.jamesellette.trailmaster.core.model.ThemeMode
import com.jamesellette.trailmaster.core.model.UserPreferences
import com.jamesellette.trailmaster.core.ui.theme.TrailMasterTheme
import com.jamesellette.trailmaster.navigation.TrailMasterApp
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
class MainActivityViewModel @Inject constructor(
    val cloudSync: com.jamesellette.trailmaster.core.integration.sync.CloudSync,
    private val preferencesRepository: UserPreferencesRepository,
) : ViewModel() {
    private val repository get() = preferencesRepository
    /** Null until the saved preferences have loaded (a few ms), so the theme never flickers. */
    val preferences: StateFlow<UserPreferences?> = preferencesRepository.preferences
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** A GPS file opened with or shared to the app, waiting to be shown in the importer. */
    val incomingFile = MutableStateFlow<String?>(null)

    /** The recording notification was tapped: show the Record tab (Session 18A). */
    val openRecord = MutableStateFlow(false)

    /** A Guardian notification was tapped: show Settings → Guardian (Session D03). */
    val openGuardian = MutableStateFlow(false)
    val openGroup = MutableStateFlow(false)

    /** Start was tapped on the widget or the quick-settings tile: start recording on the Record tab (Session 18B). */
    val startRecord = MutableStateFlow(false)

    /** A trail or route share link opened with the app (Session 23F). */
    val sharedLink = MutableStateFlow<String?>(null)

    /** A hazard notice for a Wishlist trail was tapped (Session 23F). */
    val openTrail = MutableStateFlow<String?>(null)

    fun finishOnboarding() {
        viewModelScope.launch { repository.setOnboardingDone() }
    }
}

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val viewModel: MainActivityViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) receive(intent)
        setContent {
            val preferences by viewModel.preferences.collectAsStateWithLifecycle()
            // Until preferences load, the day/night window background shows.
            val prefs = preferences ?: return@setContent
            val dark = when (prefs.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            // Status and navigation bar icons follow the app's theme, not just the system's.
            DisposableEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                    navigationBarStyle = SystemBarStyle.auto(LIGHT_SCRIM, DARK_SCRIM) { dark },
                )
                onDispose {}
            }
            val incoming by viewModel.incomingFile.collectAsStateWithLifecycle()
            val openRecord by viewModel.openRecord.collectAsStateWithLifecycle()
            val startRecord by viewModel.startRecord.collectAsStateWithLifecycle()
            val sharedLink by viewModel.sharedLink.collectAsStateWithLifecycle()
            val openTrail by viewModel.openTrail.collectAsStateWithLifecycle()
            val openGuardian by viewModel.openGuardian.collectAsStateWithLifecycle()
            val openGroup by viewModel.openGroup.collectAsStateWithLifecycle()
            TrailMasterTheme(prefs) {
                val notice = androidx.compose.runtime.remember(viewModel) { viewModel.cloudSync.limitNotice }
                val limit by notice.collectAsStateWithLifecycle(initialValue = null)
                if (prefs.onboardingDone) limit?.let { SyncLimitDialog(it, viewModel.cloudSync::dismissLimitNotice) }
                if (!prefs.onboardingDone) {
                    // First run (Session 18A): a welcome before anything else; permissions are asked later, where they're needed.
                    // Then (Session 22B) sign-in is offered, with "Continue without an account".
                    var welcomed by rememberSaveable { mutableStateOf(false) }
                    if (!welcomed) {
                        WelcomeScreen(onStart = { welcomed = true })
                    } else {
                        FirstSignInScreen(onDone = viewModel::finishOnboarding)
                    }
                } else {
                    TrailMasterApp(
                        incomingFile = incoming,
                        onIncomingFileHandled = { viewModel.incomingFile.value = null },
                        openRecord = openRecord,
                        onOpenRecordHandled = { viewModel.openRecord.value = false },
                        startRecord = startRecord,
                        onStartRecordHandled = { viewModel.startRecord.value = false },
                        sharedLink = sharedLink,
                        onSharedLinkHandled = { viewModel.sharedLink.value = null },
                        openTrail = openTrail,
                        onOpenTrailHandled = { viewModel.openTrail.value = null },
                        openGuardian = openGuardian,
                        onOpenGuardianHandled = { viewModel.openGuardian.value = false },
                        openGroup = openGroup,
                        onOpenGroupHandled = { viewModel.openGroup.value = false },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    /** "Open with" (VIEW) or "Share" (SEND) of a GPS file: hand its address to the importer. */
    private fun receive(intent: Intent) {
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            else -> null
        }
        // Session 23F: share.ridgelinegps.com/t/… and /r links are trails and routes, not files (and X4: /g/… group invites).
        if (uri != null && uri.scheme == "https" && uri.host == com.jamesellette.trailmaster.core.model.ShareLinks.HOST) {
            viewModel.sharedLink.value = uri.toString()
        } else if (uri != null) {
            viewModel.incomingFile.value = uri.toString()
        }
        intent.getStringExtra(com.jamesellette.trailmaster.core.integration.locator.HazardNotices.EXTRA_OPEN_TRAIL)?.let { viewModel.openTrail.value = it }
        if (intent.getBooleanExtra(com.jamesellette.trailmaster.core.data.recording.RecordingService.EXTRA_OPEN_RECORD, false)) viewModel.openRecord.value = true
        if (intent.getBooleanExtra(com.jamesellette.trailmaster.core.guardian.GuardianNotifications.EXTRA_OPEN_GUARDIAN, false)) {
            with(com.jamesellette.trailmaster.core.guardian.GuardianNotifications) {
                selectedItem.value = intent.getStringExtra(EXTRA_ITEM)
            }
            viewModel.openGuardian.value = true
        }
        if (intent.getBooleanExtra(com.jamesellette.trailmaster.core.integration.locator.GroupNotifications.EXTRA_OPEN_GROUP, false)) viewModel.openGroup.value = true
        if (intent.getBooleanExtra(com.jamesellette.trailmaster.core.data.recording.RecordingControls.EXTRA_START_RECORDING, false)) {
            viewModel.openRecord.value = true
            viewModel.startRecord.value = true
        }
    }

    private companion object {
        // The default scrims used by enableEdgeToEdge for 3-button navigation.
        val LIGHT_SCRIM = Color.argb(0xe6, 0xFF, 0xFF, 0xFF)
        val DARK_SCRIM = Color.argb(0x80, 0x1b, 0x1b, 0x1b)
    }
}

@androidx.compose.runtime.Composable
private fun SyncLimitDialog(limit: Int, dismiss: () -> Unit) {
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    androidx.compose.material3.AlertDialog(
        onDismissRequest = dismiss,
        title = { androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(R.string.sync_limit_title)) },
        text = { androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(R.string.sync_limit_detail, limit)) },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = {
                dismiss()
                uri.openUri("https://ridgelinegps.com/account")
            }) { androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(R.string.sync_limit_account)) }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = dismiss) {
                androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(R.string.sync_limit_later))
            }
        },
    )
}
