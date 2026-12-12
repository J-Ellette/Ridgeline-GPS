/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.wear

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.wear.ambient.AmbientLifecycleObserver
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import com.jamesellette.trailmaster.core.watch.WatchAction
import com.jamesellette.trailmaster.core.watch.WatchAlertKind
import com.jamesellette.trailmaster.core.watch.WatchCommand
import com.jamesellette.trailmaster.core.watch.WatchFeed
import com.jamesellette.trailmaster.core.watch.WatchPacer
import com.jamesellette.trailmaster.core.watch.WatchResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The watch app's one screen (Session 24): Start, or the hike's pages. */
class MainActivity : ComponentActivity() {
    private var ambient by mutableStateOf(false)
    private var heartRateAllowed by mutableStateOf(true)

    /** What to tell the wearer after a tap: a string, and a count so the same one can show twice. */
    private var notice by mutableStateOf<Int?>(null)
    private var noticeCount by mutableIntStateOf(0)
    private var busy by mutableStateOf(false)

    private val askPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        heartRateAllowed = HeartRateSensor.allowed(this)
        if (wearApp.phone.view.value.hiking) HikeService.start(this)
    }

    private val ambientCallback = object : AmbientLifecycleObserver.AmbientLifecycleCallback {
        override fun onEnterAmbient(ambientDetails: AmbientLifecycleObserver.AmbientDetails) {
            ambient = true
        }

        override fun onExitAmbient() {
            ambient = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycle.addObserver(AmbientLifecycleObserver(this, ambientCallback))
        val link = wearApp.phone
        setContent {
            val view by link.view.collectAsStateWithLifecycle()
            val alert by wearApp.alerts.showing.collectAsStateWithLifecycle()
            val lifecycle = LocalLifecycleOwner.current.lifecycle

            // While this screen is up, the phone is asked to keep the numbers coming, and looked for if it's gone.
            LaunchedEffect(ambient) {
                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    while (true) {
                        val reply = link.refresh(if (ambient) WatchFeed.SLOW else WatchFeed.LIVE)
                        delay(if (reply == null) LOOK_AGAIN_MILLIS else WatchPacer.RENEW_MILLIS)
                    }
                }
            }
            // The heart rate's service starts with the hike, from this screen as Android requires.
            LaunchedEffect(view.hiking) {
                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    if (view.hiking) {
                        askForWhatsMissing()
                        HikeService.start(this@MainActivity)
                    }
                }
            }
            LaunchedEffect(noticeCount) {
                if (notice != null) {
                    delay(NOTICE_MILLIS)
                    notice = null
                }
            }
            LaunchedEffect(alert) {
                val shown = alert ?: return@LaunchedEffect
                delay(if (shown.kind == WatchAlertKind.OFF_ROUTE) OFF_ROUTE_MILLIS else ALERT_MILLIS)
                wearApp.alerts.dismiss()
            }
            var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
            LaunchedEffect(Unit) {
                while (true) {
                    delay(TICK_MILLIS)
                    now = SystemClock.elapsedRealtime()
                }
            }

            WatchScreen(
                view = view,
                alert = alert,
                stale = view.hiking && view.heardAt > 0 && now - view.heardAt > WatchPacer.STALE_MILLIS,
                ambient = ambient,
                busy = busy,
                notice = notice?.let { stringResource(it) },
                heartRateAllowed = heartRateAllowed,
                actions = WatchActions(
                    send = ::send,
                    lookAgain = { lifecycleScope.launch { busy(true); link.refresh(WatchFeed.LIVE); busy(false) } },
                    allowHeartRate = { askPermissions.launch(arrayOf(HeartRateSensor.PERMISSION)) },
                    dismissAlert = wearApp.alerts::dismiss,
                ),
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // Already open, Android may deliver this after onStart.
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) startIfAsked()
    }

    override fun onStart() {
        super.onStart()
        startIfAsked()
        heartRateAllowed = HeartRateSensor.allowed(this)
        wearApp.alerts.appOpen = true
        wearApp.alerts.clearNotifications()
    }

    override fun onStop() {
        wearApp.alerts.appOpen = false
        val link = wearApp.phone
        // No one is looking: the phone can stop sending, or send now and then for a tile or complication.
        // This outlives the screen.
        val feed = if (wearApp.glances.inUse) WatchFeed.SLOW else WatchFeed.OFF
        if (link.view.value.hiking) afterwards.launch { link.refresh(feed) }
        super.onStop()
    }

    /** Opened from the tile's Start button: start a hike, unless one is already going. */
    private fun startIfAsked() {
        if (!intent.getBooleanExtra(EXTRA_START, false)) return
        intent.removeExtra(EXTRA_START)
        lifecycleScope.launch {
            val reply = wearApp.phone.refresh(WatchFeed.LIVE)
            if (reply != null && !wearApp.phone.view.value.hiking) send(WatchCommand(WatchAction.START))
        }
    }

    private fun busy(on: Boolean) {
        busy = on
    }

    private fun send(command: WatchCommand) {
        if (busy) return
        busy = true
        lifecycleScope.launch {
            val reply = wearApp.phone.command(command)
            busy = false
            tell(
                when (reply?.result) {
                    null -> R.string.no_answer
                    WatchResult.OK -> when (command.action) {
                        WatchAction.MARKER -> R.string.marker_dropped
                        WatchAction.RETURN_TO_START -> R.string.returning
                        else -> null
                    }
                    WatchResult.OPEN_PHONE -> R.string.look_at_phone
                    WatchResult.NEEDS_LOCATION -> R.string.needs_location
                    WatchResult.LOCATION_OFF -> R.string.location_off
                    WatchResult.INTERRUPTED -> R.string.interrupted
                    WatchResult.NO_POSITION -> R.string.no_position
                    WatchResult.NOT_RECORDING -> R.string.not_recording
                    WatchResult.FAILED -> R.string.failed
                },
            )
        }
    }

    private fun tell(text: Int?) {
        notice = text
        noticeCount++
    }

    /** Heart rate and notifications, asked for once, when a hike first shows here. */
    private fun askForWhatsMissing() {
        val prefs = getSharedPreferences("asked", MODE_PRIVATE)
        if (prefs.getBoolean("permissions", false)) return
        prefs.edit { putBoolean("permissions", true) }
        askPermissions.launch(
            buildList {
                add(HeartRateSensor.PERMISSION)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
            }.toTypedArray(),
        )
    }

    companion object {
        /** From the tile: start a hike once open. */
        const val EXTRA_START = "start"

        private const val LOOK_AGAIN_MILLIS = 10_000L
        private const val NOTICE_MILLIS = 8_000L
        private const val ALERT_MILLIS = 10_000L
        private const val OFF_ROUTE_MILLIS = 20_000L
        private const val TICK_MILLIS = 5_000L
        private val afterwards = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }
}

/** Why heart rate is asked for: opened from Android's permission screens. */
class HeartRateRationaleActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            WatchTheme {
                ScreenScaffold { padding ->
                    TransformingLazyColumn(contentPadding = padding) {
                        item { Text(stringResource(R.string.rationale), Modifier.fillMaxWidth().padding(horizontal = 12.dp), textAlign = TextAlign.Center) }
                    }
                }
            }
        }
    }
}
