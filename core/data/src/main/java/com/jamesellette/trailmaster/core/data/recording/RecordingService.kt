/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.recording

import com.jamesellette.trailmaster.core.data.R
import com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository
import com.jamesellette.trailmaster.core.data.sensors.HeartRateStrap
import com.jamesellette.trailmaster.core.data.sensors.EnvironmentalSensor
import com.jamesellette.trailmaster.core.model.EnvironmentalCodec
import com.jamesellette.trailmaster.core.model.EnvironmentalReading
import com.jamesellette.trailmaster.core.data.sensors.EnvironmentalSensorState
import com.jamesellette.trailmaster.core.data.sensors.WatchHeart
import com.jamesellette.trailmaster.core.data.navigation.RouteFollower
import com.jamesellette.trailmaster.core.model.Announcer
import com.jamesellette.trailmaster.core.model.UnitFormatter
import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.first
import com.jamesellette.trailmaster.core.model.UnitSystem
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.jamesellette.trailmaster.core.model.Fix
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.RecordingMode
import dagger.hilt.android.AndroidEntryPoint
import java.time.Instant
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * The recording's foreground service (type location; Session 18A): GPS and barometer listeners, a
 * notification with live distance and time and Pause/Resume/Stop, and the fix-quality watchdog. It keeps
 * the process alive with the screen off. If Android restarts it after killing it (START_STICKY), it picks
 * the unfinished recording up again, with a gap.
 */
@AndroidEntryPoint
class RecordingService : Service() {
    @Inject lateinit var recorder: Recorder
    @Inject lateinit var preferences: UserPreferencesRepository
    @Inject lateinit var strap: HeartRateStrap
    @Inject lateinit var environmental: EnvironmentalSensor
    @Inject lateinit var watchHeart: WatchHeart
    @Inject lateinit var follower: RouteFollower
    @Inject lateinit var alerts: com.jamesellette.trailmaster.core.data.navigation.NavigationAlerts

    /** The user's units for the notification, the widget and the tile (Session 18B). */
    @Volatile private var units = UnitSystem.IMPERIAL

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var mode = RecordingMode.HIGH_ACCURACY
    private var listening = false
    private var watchdog: Job? = null
    private val locationManager by lazy { getSystemService(LocationManager::class.java) }
    private val sensorManager by lazy { getSystemService(SensorManager::class.java) }

    private val locationListener = LocationListener { location -> onLocation(location) }

    private val pressureListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            recorder.onPressure(SensorManager.getAltitude(SensorManager.PRESSURE_STANDARD_ATMOSPHERE, event.values[0]).toDouble(), event.values[0].toDouble())
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    /** The phone's step counter (Session 19B), when the user allowed physical activity. */
    private val stepListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val total = event.values[0].toLong()
            scope.launch { recorder.onSteps(total) }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // A foreground service must be in the foreground at once, before anything else. Started by
        // Android rather than the user (after the process was killed), "while in use" location may not
        // count: then say the recording was interrupted, with a tap to resume, and stop.
        try {
            goForeground(notification(getString(R_STARTING)))
        } catch (e: RuntimeException) {
            scope.launch {
                recorder.unfinished()?.let { RecordingBootReceiver.notifyInterrupted(this@RecordingService, it.name) }
                stopSelf()
            }
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_START -> {
                mode = intent.getStringExtra(EXTRA_MODE)?.let { m -> RecordingMode.entries.firstOrNull { it.name == m } } ?: RecordingMode.HIGH_ACCURACY
                val resumeId = intent.getLongExtra(EXTRA_RESUME_ID, 0L).takeIf { it != 0L }
                scope.launch {
                    recorder.begin(mode, resumeId)
                    startListening()
                }
            }
            ACTION_PAUSE -> scope.launch { pauseNow() }
            ACTION_RESUME -> scope.launch { resumeNow() }
            ACTION_STOP -> scope.launch { stopNow() }
            ACTION_SENSORS -> if (listening && mayCountSteps()) {
                // Physical activity was just allowed: count steps from now on.
                sensorManager?.unregisterListener(stepListener)
                sensorManager?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)?.let { sensorManager?.registerListener(stepListener, it, SensorManager.SENSOR_DELAY_NORMAL) }
            }
            null -> scope.launch {
                // Restarted by Android after the process was killed: carry on with the unfinished recording.
                val unfinished = recorder.unfinished()
                if (unfinished == null) {
                    stopSelf()
                } else {
                    recorder.begin(mode, unfinished.id)
                    startListening()
                }
            }
        }
        if (watchdog == null) watchdog = scope.launch { watch() }
        return START_STICKY
    }

    private suspend fun pauseNow() {
        recorder.pauseRecording()
        stopListening()
    }

    private suspend fun resumeNow() {
        recorder.resumeRecording()
        startListening()
    }

    private suspend fun stopNow() {
        stopListening()
        strap.release(STRAP_HOLDER)
        environmental.release(ENV_HOLDER)
        recorder.finish()
        RecordingControls.refresh(this, RecorderState.Idle, units)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    @SuppressLint("MissingPermission") // started only once location is granted (RecordScreen)
    private fun startListening() {
        if (listening) return
        val lm = locationManager ?: return
        runCatching {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, mode.intervalMillis, mode.minDistanceMeters, locationListener, Looper.getMainLooper())
        }
        sensorManager?.getDefaultSensor(Sensor.TYPE_PRESSURE)?.let { sensorManager?.registerListener(pressureListener, it, SensorManager.SENSOR_DELAY_NORMAL) }
        if (mayCountSteps()) {
            sensorManager?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)?.let { sensorManager?.registerListener(stepListener, it, SensorManager.SENSOR_DELAY_NORMAL) }
        }
        // The paired heart-rate strap (Session 19B), connected for as long as the recording runs.
        scope.launch { preferences.preferences.first().heartRateStrap?.let { strap.hold(STRAP_HOLDER, it) } }
        scope.launch {
            preferences.preferences.first().environmentalSensor?.let {
                environmental.hold(ENV_HOLDER, it)
                (environmental.state.value as? EnvironmentalSensorState.Connected)?.reading?.let { reading -> acceptEnvironmental(reading) }
            }
        }
        listening = true
    }

    private fun mayCountSteps() = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED

    private fun stopListening() {
        if (!listening) return
        runCatching { locationManager?.removeUpdates(locationListener) }
        sensorManager?.unregisterListener(pressureListener)
        sensorManager?.unregisterListener(stepListener)
        environmental.release(ENV_HOLDER)
        listening = false
    }

    private fun onLocation(location: Location) {
        val fix = Fix(
            time = Instant.ofEpochMilli(location.time),
            point = GeoPoint(location.latitude, location.longitude, if (location.hasAltitude()) location.altitude else null),
            accuracyMeters = if (location.hasAccuracy()) location.accuracy else null,
            speedMetersPerSecond = if (location.hasSpeed()) location.speed else null,
            bearingDegrees = if (location.hasBearing()) location.bearing else null,
        )
        val vertical = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && location.hasVerticalAccuracy()) location.verticalAccuracyMeters else null
        scope.launch { recorder.onFix(fix, vertical) }
    }

    /** Keeps the notification's numbers fresh and notices a lost fix. */
    private suspend fun watch() {
        scope.launch {
            preferences.preferences.collectLatest { units = it.unitSystem }
        }
        var strapAt = 0L
        scope.launch {
            strap.readings.collect {
                strapAt = SystemClock.elapsedRealtime()
                recorder.onHeartRate(it.bpm)
            }
        }
        scope.launch {
            environmental.readings.collect { reading -> acceptEnvironmental(reading) }
        }
        scope.launch {
            preferences.preferences.map { it.environmentalSensor }.distinctUntilChangedBy { it }.collect { paired ->
                if (listening) {
                    if (paired == null) environmental.release(ENV_HOLDER) else environmental.hold(ENV_HOLDER, paired)
                }
            }
        }
        // The watch's heart rate (Session 24). A strap is more accurate, so while one is sending it wins.
        scope.launch {
            watchHeart.readings.collect {
                if (strapAt == 0L || SystemClock.elapsedRealtime() - strapAt > STRAP_FIRST_MS) recorder.onHeartRate(it.bpm, Recorder.WATCH_HEART_RATE_FRESH)
            }
        }
        scope.launch {
            recorder.remoteCommands.collect { command ->
                when (command) {
                    RemoteCommand.PAUSE -> pauseNow()
                    RemoteCommand.RESUME -> resumeNow()
                    RemoteCommand.STOP -> stopNow()
                }
            }
        }
        // Follow mode (Session 20A): each position checks progress and off-route, with the screen off too.
        scope.launch { recorder.state.collect { state -> (state as? RecorderState.Active)?.let { follower.onRecorder(it) } } }
        scope.launch {
            // Redrawn only when what they show changes (the distance to a tenth, the minute, pause),
            // not on every fix. The widget and the tile follow along (Session 18B), Idle included.
            recorder.state
                .map { state -> state to ((state as? RecorderState.Active)?.let { "${summary(it)}|${it.paused}" } ?: "idle") }
                .distinctUntilChangedBy { it.second }
                .collect { (state, _) ->
                    RecordingControls.refresh(this@RecordingService, state, units)
                    val active = state as? RecorderState.Active ?: return@collect
                    getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, notification(summary(active), active.paused))
                }
        }
        while (scope.isActive) {
            delay(TICK_MS)
            recorder.tick()
            // Standing still off route sends no new state, but the off-route delay still runs out.
            (recorder.state.value as? RecorderState.Active)?.let { follower.onRecorder(it) }
        }
    }

    private suspend fun acceptEnvironmental(reading: EnvironmentalReading) {
        recorder.onEnvironmental(reading)
        if (sensorManager?.getDefaultSensor(Sensor.TYPE_PRESSURE) == null) {
            reading.fresh(System.currentTimeMillis()).pressureHpa?.let { recorder.onPressure(EnvironmentalCodec.pressureAltitude(it), it, external = true) }
        }
    }

    private fun summary(active: RecorderState.Active): String =
        RecordingControls.summary(this, active, units) + (active.stats.accuracyMeters?.let { " · ±${it.roundToInt()} m" } ?: "") + guidanceLine()

    /** Following a route (Session 20A): what's left, or how far off it, to a tenth. */
    private fun guidanceLine(): String {
        val g = follower.guidance.value ?: return ""
        val formatter = UnitFormatter(units)
        val main = if (g.offRoute) getString(R.string.nav_summary_off, formatter.distance(g.offMeters).toString())
        else getString(R.string.nav_summary_left, formatter.distance(g.remainingMeters).toString())
        // Session 20B: the next junction, once it's near: "Keep left in 200 ft".
        val cue = g.cue
        val cueMeters = g.cueMeters
        val cueText = if (cue != null && cueMeters != null && cueMeters <= CUE_SUMMARY_METERS) {
            val turn = alerts.turnText(cue.turn).replaceFirstChar { it.titlecase() }
            // At the junction itself: just "Keep left", not "Keep left in 0 ft".
            " · " + if (cueMeters <= Announcer.NOW_METERS) turn else getString(R.string.nav_summary_cue, turn, formatter.distance(cueMeters).toString())
        } else {
            ""
        }
        return "\n" + main + cueText
    }

    private fun goForeground(notification: Notification) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    private fun notification(text: String, paused: Boolean = false): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm?.getNotificationChannel(CHANNEL) == null) {
            nm?.createNotificationChannel(NotificationChannel(CHANNEL, "Recording", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shows while a hike is being recorded"
            })
        }
        val open = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(EXTRA_OPEN_RECORD, true)
        }
        val openPending = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        fun action(action: String, code: Int) = RecordingControls.serviceAction(this, action, code)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Ridgeline GPS")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPending)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, getString(if (paused) R.string.recording_resume else R.string.recording_pause), action(if (paused) ACTION_RESUME else ACTION_PAUSE, 1))
            .addAction(0, getString(R.string.recording_stop), action(ACTION_STOP, 2))
            .build()
    }

    override fun onDestroy() {
        stopListening()
        strap.release(STRAP_HOLDER)
        environmental.release(ENV_HOLDER)
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        /** The recording notification shows the next junction once it's this near (Session 20B). */
        private const val CUE_SUMMARY_METERS = 500.0
        const val ACTION_START = "com.jamesellette.trailmaster.record.START"
        const val ACTION_PAUSE = "com.jamesellette.trailmaster.record.PAUSE"
        const val ACTION_RESUME = "com.jamesellette.trailmaster.record.RESUME"
        const val ACTION_STOP = "com.jamesellette.trailmaster.record.STOP"
        const val ACTION_SENSORS = "com.jamesellette.trailmaster.record.SENSORS"
        const val EXTRA_MODE = "mode"
        const val EXTRA_RESUME_ID = "resumeId"

        /** On the launch intent from the notification: open the Record tab. */
        const val EXTRA_OPEN_RECORD = "openRecord"
        const val CHANNEL = "recording"
        const val NOTIFICATION_ID = 4200
        private const val TICK_MS = 5_000L

        /** The watch's heart rate is used once the strap has been silent this long. */
        private const val STRAP_FIRST_MS = 10_000L
        private const val STRAP_HOLDER = "recording"
        private const val ENV_HOLDER = "recording"
        private val R_STARTING = com.jamesellette.trailmaster.core.data.R.string.recording_starting
    }
}

/** Android restarted: if a recording was running, say so and offer to resume it (Session 18A). */
@AndroidEntryPoint
class RecordingBootReceiver : android.content.BroadcastReceiver() {
    @Inject lateinit var recorder: Recorder

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val unfinished = recorder.unfinished() ?: return@launch
                notifyInterrupted(context, unfinished.name)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        /** "Recording interrupted: tap to resume", opening the Record tab, which offers to resume or finish it. */
        fun notifyInterrupted(context: Context, name: String) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(RecordingService.CHANNEL) == null) {
                nm.createNotificationChannel(NotificationChannel(RecordingService.CHANNEL, "Recording", NotificationManager.IMPORTANCE_LOW))
            }
            val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(RecordingService.EXTRA_OPEN_RECORD, true)
            }
            val tap = PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            nm.notify(
                RecordingService.NOTIFICATION_ID + 1,
                NotificationCompat.Builder(context, RecordingService.CHANNEL)
                    .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                    .setContentTitle("Recording interrupted")
                    .setContentText("\"$name\" stopped. Tap to resume it or finish it.")
                    .setContentIntent(tap)
                    .setAutoCancel(true)
                    .build(),
            )
        }
    }
}
