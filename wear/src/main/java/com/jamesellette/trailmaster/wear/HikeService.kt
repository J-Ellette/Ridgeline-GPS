/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.wear

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.wear.ongoing.OngoingActivity
import androidx.wear.ongoing.Status
import com.jamesellette.trailmaster.core.watch.WatchFeed
import com.jamesellette.trailmaster.core.watch.WatchHike
import com.jamesellette.trailmaster.core.watch.WatchPacer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Runs on the watch while a hike is recording and the app has been opened (Session 24): keeps the heart rate
 * going with the screen off, and an icon on the watch face that leads back to the hike. Ends with the hike.
 */
class HikeService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var running = false

    /** The app starts the service again once heart rate is allowed. */
    private val allowed = MutableStateFlow(false)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH else 0
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), type)
        } catch (e: RuntimeException) {
            stopSelf()
            return START_NOT_STICKY
        }
        allowed.value = HeartRateSensor.allowed(this)
        if (!running) {
            running = true
            scope.launch { run() }
            scope.launch { keepInTouch() }
        }
        return START_NOT_STICKY
    }

    private suspend fun run() {
        val phone = wearApp.phone
        combine(phone.view.map { it.state.hike }.distinctUntilChanged(), allowed) { hike, allowed -> hike to allowed }.collectLatest { (hike, allowed) ->
            when {
                hike == WatchHike.NONE -> finish()
                // Paused: nothing is recorded, so the sensor rests too.
                hike == WatchHike.PAUSED || !allowed -> phone.heartRate(null)
                else -> heartRate()
            }
        }
    }

    private suspend fun heartRate(): Unit = coroutineScope {
        val phone = wearApp.phone
        var latest: Int? = null
        var readAt = 0L
        launch {
            while (true) {
                delay(SEND_MILLIS)
                val bpm = latest
                if (bpm != null && SystemClock.elapsedRealtime() - readAt <= FRESH_MILLIS) phone.sendHeartRate(bpm) else phone.heartRate(null)
            }
        }
        // The sensor can be taken by another app or fail to start: try again after a while.
        while (true) {
            try {
                HeartRateSensor(this@HikeService).readings().collect {
                    latest = it
                    readAt = SystemClock.elapsedRealtime()
                    phone.heartRate(it)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // No Health Services, or it's busy.
            }
            delay(RETRY_MILLIS)
        }
    }

    /**
     * With the app closed the phone says little: check now and then that the hike is still on. With a tile or
     * complication in use (Session 24C), keep the phone sending every half minute or so for them.
     */
    private suspend fun keepInTouch() {
        while (true) {
            val glances = wearApp.glances.inUse
            delay(if (glances) WatchPacer.RENEW_MILLIS else CHECK_MILLIS)
            // The app's screen asks for itself.
            if (wearApp.alerts.appOpen) continue
            val silent = SystemClock.elapsedRealtime() - wearApp.phone.view.value.heardAt
            if (!glances && silent < CHECK_MILLIS) continue
            if (wearApp.phone.refresh(if (glances) WatchFeed.SLOW else WatchFeed.OFF) == null && silent > GIVE_UP_MILLIS) finish()
        }
    }

    private fun finish() {
        wearApp.phone.heartRate(null)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.channel_hike), NotificationManager.IMPORTANCE_LOW).apply {
                description = getString(R.string.channel_hike_description)
            },
        )
        val tap = WatchAlerts.open(this)
        val builder = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_hike)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.recording))
            .setCategory(NotificationCompat.CATEGORY_WORKOUT)
            .setContentIntent(tap)
            .setOngoing(true)
            .setLocalOnly(true)
        OngoingActivity.Builder(applicationContext, NOTIFICATION_ID, builder)
            .setStaticIcon(R.drawable.ic_hike)
            .setTouchIntent(tap)
            .setStatus(Status.Builder().addTemplate(getString(R.string.recording)).build())
            .build()
            .apply(applicationContext)
        return builder.build()
    }

    override fun onDestroy() {
        wearApp.phone.heartRate(null)
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "hike"
        private const val NOTIFICATION_ID = 1

        /** Readings go to the phone this often; it keeps each for 15 seconds. */
        private const val SEND_MILLIS = 5_000L
        private const val FRESH_MILLIS = 12_000L
        private const val RETRY_MILLIS = 60_000L
        private const val CHECK_MILLIS = 5 * 60_000L

        /** No word from the phone for this long: it's off or left behind. */
        private const val GIVE_UP_MILLIS = 60 * 60_000L

        /** Call with the app on screen. */
        fun start(context: Context) {
            runCatching { ContextCompat.startForegroundService(context, Intent(context, HikeService::class.java)) }
        }
    }
}
