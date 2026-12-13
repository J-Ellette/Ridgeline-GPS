/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration.watch

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.GeomagneticField
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import androidx.annotation.VisibleForTesting
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.jamesellette.trailmaster.core.data.navigation.FollowLine
import com.jamesellette.trailmaster.core.data.navigation.NavigationAlerts
import com.jamesellette.trailmaster.core.data.navigation.RouteFollower
import com.jamesellette.trailmaster.core.data.recording.Recorder
import com.jamesellette.trailmaster.core.data.recording.RecorderState
import com.jamesellette.trailmaster.core.data.recording.RemoteCommand
import com.jamesellette.trailmaster.core.data.repository.RecordingRepository
import com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository
import com.jamesellette.trailmaster.core.data.sensors.WatchHeart
import com.jamesellette.trailmaster.core.integration.R
import com.jamesellette.trailmaster.core.model.FollowKind
import com.jamesellette.trailmaster.core.model.MarkerKind
import com.jamesellette.trailmaster.core.watch.WatchAction
import com.jamesellette.trailmaster.core.watch.WatchAlert
import com.jamesellette.trailmaster.core.watch.WatchAlertKind
import com.jamesellette.trailmaster.core.watch.WatchCommand
import com.jamesellette.trailmaster.core.watch.WatchHike
import com.jamesellette.trailmaster.core.watch.WatchJson
import com.jamesellette.trailmaster.core.watch.WatchMap
import com.jamesellette.trailmaster.core.watch.WatchMaps
import com.jamesellette.trailmaster.core.watch.WatchPacer
import com.jamesellette.trailmaster.core.watch.WatchPaths
import com.jamesellette.trailmaster.core.watch.WatchPicture
import com.jamesellette.trailmaster.core.watch.WatchPictureHeader
import com.jamesellette.trailmaster.core.watch.WatchPictureResult
import com.jamesellette.trailmaster.core.watch.WatchReply
import com.jamesellette.trailmaster.core.watch.WatchResult
import com.jamesellette.trailmaster.core.watch.WatchState
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The phone's side of the watch app (Session 24): sends the hike's numbers while a watch is showing them,
 * passes on off-route alerts and junction cues, and carries out what's tapped on the watch. The phone
 * records the same with or without a watch, and nothing is sent unless our app is on one nearby.
 */
@Singleton
class WatchLink @Inject constructor(
    @ApplicationContext private val context: Context,
    private val recorder: Recorder,
    private val follower: RouteFollower,
    private val alerts: NavigationAlerts,
    private val preferences: UserPreferencesRepository,
    private val heart: WatchHeart,
    private val recordings: RecordingRepository,
    private val painter: WatchMapPainter,
    dataLayer: DataLayerWire,
) {
    @VisibleForTesting
    @Volatile var wire: WatchWire = dataLayer

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val pacer = WatchPacer()
    private val sending = Mutex()

    /** One map picture drawn at a time. */
    private val painting = Mutex()

    /** Counts the watch's messages, to wake [stream]. */
    private val asked = MutableStateFlow(0)

    /** Our screens on show: only then will Android let GPS recording start straight away. */
    @Volatile private var visibleScreens = 0

    /** A start asked for on the watch, waiting for the phone's screen: the link's one-time token and when it lapses. */
    @Volatile private var pendingStart: Pair<String, Long>? = null

    /** At app start. */
    fun start(app: Application) {
        app.registerActivityLifecycleCallbacks(VisibleScreens())
        scope.launch {
            var before = WatchHike.NONE
            recorder.state.map { hike(it) }.distinctUntilChanged().collectLatest { hike ->
                val began = before == WatchHike.NONE && hike != WatchHike.NONE
                before = hike
                if (hike != WatchHike.NONE) {
                    cancelStart()
                    context.getSystemService(NotificationManager::class.java)?.cancel(LOCATION_OFF_NOTICE_ID)
                }
                stream(hike, began)
            }
        }
        scope.launch {
            alerts.signals.collect { signal -> tell(WatchPaths.ALERT, WatchJson.encode(WatchStates.of(signal, System.currentTimeMillis()))) }
        }
    }

    /** Tells the watches the hike started, paused, resumed or stopped, then its numbers for as long as one is looking. */
    private suspend fun stream(hike: WatchHike, began: Boolean) {
        sendIfDue()
        if (began) {
            alerts.onWatch = wire.watches().isNotEmpty()
            // Not opened on the watch yet: offer it there, which also starts the watch's heart rate.
            if (!watching()) tell(WatchPaths.ALERT, WatchJson.encode(WatchAlert(WatchAlertKind.HIKE_STARTED, sentAt = System.currentTimeMillis())))
        }
        if (hike == WatchHike.NONE) {
            alerts.onWatch = false
            return
        }
        while (true) {
            val seen = asked.value
            if (!watching()) asked.first { it != seen }
            delay(CHECK_MILLIS)
            sendIfDue()
        }
    }

    private suspend fun watching() = sending.withLock { pacer.watching(SystemClock.elapsedRealtime()) }

    private suspend fun sendIfDue() = sending.withLock {
        val state = now()
        val at = SystemClock.elapsedRealtime()
        if (!pacer.due(state, at)) return@withLock
        pacer.sent(state, at)
        tell(WatchPaths.STATE, WatchJson.encode(state))
    }

    private suspend fun tell(path: String, bytes: ByteArray) {
        for (watch in wire.watches()) wire.send(watch, path, bytes)
    }

    private suspend fun now(): WatchState = WatchStates.of(
        recorder = recorder.state.value,
        guidance = follower.guidance.value,
        preferences = preferences.preferences.first(),
        now = System.currentTimeMillis(),
        declination = { p ->
            GeomagneticField(p.latitude.toFloat(), p.longitude.toFloat(), (p.elevationMeters ?: 0.0).toFloat(), System.currentTimeMillis()).declination.toDouble()
                .let { Math.round(it * 10) / 10.0 }
        },
        turnText = alerts::turnText,
        endName = context.getString(R.string.watch_route_end),
        returning = { context.getString(R.string.watch_returning, it) },
        locationOn = locationOn(),
        mapKey = mapKey(),
    )

    /** The followed line's length, worked out once per line. */
    @Volatile private var measured: Pair<FollowLine, Double>? = null

    private fun lengthOf(line: FollowLine): Double =
        measured?.takeIf { it.first === line }?.second ?: WatchMaps.lengthOf(line.points).also { measured = line to it }

    private fun lineId(line: FollowLine?) = line?.takeIf { it.points.size >= 2 }?.target?.let { "${it.kind}:${it.id}" }

    /** Names the watch's map as it stands now; null with no hike. */
    private fun mapKey(): String? {
        val active = recorder.state.value as? RecorderState.Active ?: return null
        val line = follower.line.value?.takeIf { it.points.size >= 2 }
        val start = line?.let { WatchMaps.windowStart(lengthOf(it), follower.guidance.value?.alongMeters) } ?: 0.0
        return WatchMaps.key(lineId(line), start, active.stats.distanceMeters)
    }

    /** The watch's map (Session 24C): the followed line around the hiker, the track and the places on the way. */
    suspend fun map(): ByteArray {
        val active = recorder.state.value as? RecorderState.Active
        val key = mapKey()
        if (active == null || key == null) return WatchJson.encode(WatchMap())
        val line = follower.line.value?.takeIf { it.points.size >= 2 }
        val track = recordings.observeTrackPoints(active.recordingId).first().sortedBy { it.timestamp }.map { it.point }
        val name = line?.target?.let { if (it.kind == FollowKind.RETURN) context.getString(R.string.watch_returning, it.name) else it.name }
        return WatchJson.encode(
            WatchMaps.build(key, name, line?.points.orEmpty(), line?.waypoints.orEmpty(), follower.guidance.value?.alongMeters, track),
        )
    }

    /**
     * The Outdoors map under the watch's map (Session 24F), drawn on the phone from its downloads (or online),
     * only during a hike and with the setting on.
     */
    suspend fun picture(request: ByteArray): ByteArray {
        val ask = WatchJson.pictureAsk(request)
        val result = when {
            ask == null || ask.radiusMeters <= 0 || ask.pixels <= 0 -> WatchPictureResult.FAILED
            !preferences.preferences.first().watchMapPicture -> WatchPictureResult.OFF
            recorder.state.value !is RecorderState.Active -> WatchPictureResult.FAILED
            else -> null
        }
        if (result != null || ask == null) return WatchJson.encode(WatchPicture(WatchPictureHeader(result ?: WatchPictureResult.FAILED)))
        val units = preferences.preferences.first().unitSystem
        return WatchJson.encode(painting.withLock { painter.paint(ask, units) })
    }

    /** The watch's heart rate. */
    fun onHeartRate(bpm: Int) = heart.offer(bpm, System.currentTimeMillis())

    /** Something tapped on the watch, or the watch asking how things stand. */
    suspend fun handle(command: WatchCommand): WatchReply {
        alerts.onWatch = true
        var link: String? = null
        val result = when (command.action) {
            WatchAction.STATE -> WatchResult.OK
            WatchAction.START -> start().let { (result, url) -> link = url; result }
            WatchAction.PAUSE -> remotely(RemoteCommand.PAUSE)
            WatchAction.RESUME -> remotely(RemoteCommand.RESUME)
            WatchAction.STOP -> remotely(RemoteCommand.STOP)
            WatchAction.MARKER -> marker(command)
            WatchAction.RETURN_TO_START -> {
                val active = recorder.state.value as? RecorderState.Active
                if (active == null) WatchResult.NOT_RECORDING
                else if (active.stats.position == null) WatchResult.NO_POSITION
                else {
                    follower.returnToStart(active.recordingId, context.getString(R.string.watch_return_name))
                    // The line loads and is matched to the position at the recorder's next look.
                    withTimeoutOrNull(FOLLOW_WAIT_MILLIS) { follower.guidance.first { it?.target?.kind == FollowKind.RETURN } }
                    WatchResult.OK
                }
            }
            WatchAction.STOP_FOLLOWING -> {
                follower.stop()
                WatchResult.OK
            }
            WatchAction.UNKNOWN -> WatchResult.FAILED
        }
        return sending.withLock {
            val state = now()
            val at = SystemClock.elapsedRealtime()
            pacer.asked(command.feed, at)
            pacer.sent(state, at)
            asked.value++
            WatchReply(result, state, link)
        }
    }

    private suspend fun remotely(command: RemoteCommand): WatchResult = when {
        recorder.remotely(command) -> WatchResult.OK
        recorder.state.value is RecorderState.Active -> WatchResult.FAILED
        else -> WatchResult.NOT_RECORDING
    }

    private suspend fun marker(command: WatchCommand): WatchResult {
        val active = recorder.state.value as? RecorderState.Active ?: return WatchResult.NOT_RECORDING
        if (active.stats.position == null) return WatchResult.NO_POSITION
        val kind = MarkerKind.entries.firstOrNull { it.name == command.markerKind } ?: MarkerKind.NOTE
        val label = command.markerLabel?.takeIf { it.isNotBlank() } ?: context.getString(R.string.watch_marker_label)
        return if (recorder.dropMarker(kind, label)) WatchResult.OK else WatchResult.FAILED
    }

    private suspend fun start(): Pair<WatchResult, String?> {
        if (recorder.state.value is RecorderState.Active) return WatchResult.OK to null
        if (!mayUseLocation()) return WatchResult.NEEDS_LOCATION to null
        if (!locationOn()) {
            notifyLocationOff()
            return WatchResult.LOCATION_OFF to null
        }
        if (recorder.unfinished() != null) return WatchResult.INTERRUPTED to null
        if (visibleScreens > 0) return (if (begin()) WatchResult.OK else WatchResult.FAILED) to null
        // From the background the phone would record with no GPS, or not at all, so a screen of ours has to
        // open first: the watch opens this link on the phone, and the notice is there if that doesn't work.
        val token = UUID.randomUUID().toString()
        pendingStart = token to SystemClock.elapsedRealtime() + START_LAPSES_MILLIS
        val link = startLink(context, token)
        notifyStart(link)
        return WatchResult.OPEN_PHONE to link.toString()
    }

    /**
     * [WatchStartActivity] is on screen with [token]: starts recording if the watch asked for it just now.
     * The token keeps any other app or a web page from starting a recording with a link.
     */
    suspend fun startFromScreen(token: String?): Boolean {
        val (wanted, lapses) = pendingStart ?: return false
        if (token != wanted || SystemClock.elapsedRealtime() > lapses || !mayUseLocation()) return false
        cancelStart()
        return recorder.state.value is RecorderState.Active || begin()
    }

    private suspend fun begin(): Boolean {
        recorder.start(preferences.preferences.first().recordingMode)
        return withTimeoutOrNull(BEGIN_WAIT_MILLIS) { recorder.state.first { it is RecorderState.Active } } != null
    }

    private fun cancelStart() {
        pendingStart = null
        context.getSystemService(NotificationManager::class.java)?.cancel(START_NOTICE_ID)
    }

    private fun mayUseLocation() =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** The phone's Location setting (quick settings), which permission alone doesn't cover. */
    private fun locationOn(): Boolean =
        context.getSystemService(LocationManager::class.java)?.let(LocationManagerCompat::isLocationEnabled) ?: false

    private fun notices(): NotificationManager? = context.getSystemService(NotificationManager::class.java)?.apply {
        createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.watch_channel), NotificationManager.IMPORTANCE_HIGH).apply {
                description = context.getString(R.string.watch_channel_description)
            },
        )
    }

    /** Start was tapped on the watch with Location off: a tap here opens the setting. */
    private fun notifyLocationOff() {
        val nm = notices() ?: return
        val tap = PendingIntent.getActivity(
            context, LOCATION_OFF_NOTICE_ID,
            Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        runCatching {
            nm.notify(
                LOCATION_OFF_NOTICE_ID,
                NotificationCompat.Builder(context, CHANNEL)
                    .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                    .setContentTitle(context.getString(R.string.watch_location_off_title))
                    .setContentText(context.getString(R.string.watch_location_off_text))
                    .setStyle(NotificationCompat.BigTextStyle().bigText(context.getString(R.string.watch_location_off_text)))
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setContentIntent(tap)
                    .setAutoCancel(true)
                    .setLocalOnly(true)
                    .setTimeoutAfter(START_LAPSES_MILLIS)
                    .build(),
            )
        }
    }

    private fun notifyStart(link: Uri) {
        val nm = notices() ?: return
        val tap = PendingIntent.getActivity(
            context, START_NOTICE_ID, Intent(Intent.ACTION_VIEW, link, context, WatchStartActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        runCatching {
            nm.notify(
                START_NOTICE_ID,
                NotificationCompat.Builder(context, CHANNEL)
                    .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                    .setContentTitle(context.getString(R.string.watch_start_notice_title))
                    .setContentText(context.getString(R.string.watch_start_notice_text))
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setContentIntent(tap)
                    .setAutoCancel(true)
                    .setLocalOnly(true)
                    .setTimeoutAfter(START_LAPSES_MILLIS)
                    .build(),
            )
        }
    }

    private fun hike(state: RecorderState): WatchHike = when (state) {
        RecorderState.Idle -> WatchHike.NONE
        is RecorderState.Active -> if (state.paused) WatchHike.PAUSED else WatchHike.RECORDING
    }

    private inner class VisibleScreens : Application.ActivityLifecycleCallbacks {
        override fun onActivityStarted(activity: Activity) { visibleScreens++ }
        override fun onActivityStopped(activity: Activity) { visibleScreens-- }
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    companion object {
        const val TOKEN = "t"
        private const val CHANNEL = "watch"
        private const val START_NOTICE_ID = 4400
        private const val LOCATION_OFF_NOTICE_ID = 4401
        private const val CHECK_MILLIS = 1_000L
        private const val BEGIN_WAIT_MILLIS = 5_000L
        private const val FOLLOW_WAIT_MILLIS = 7_000L
        private const val START_LAPSES_MILLIS = 120_000L

        /** The app's own ID is the scheme, so a debug and a release app on one phone don't answer for each other. */
        internal fun startLink(context: Context, token: String): Uri =
            Uri.parse("${context.packageName}://watch/start").buildUpon().appendQueryParameter(TOKEN, token).build()
    }
}
