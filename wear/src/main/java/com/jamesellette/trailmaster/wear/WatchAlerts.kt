/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.wear

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.os.Build
import android.os.PowerManager
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.app.NotificationCompat
import com.jamesellette.trailmaster.core.watch.WatchAlert
import com.jamesellette.trailmaster.core.watch.WatchAlertKind
import com.jamesellette.trailmaster.core.watch.WatchHike
import com.jamesellette.trailmaster.core.watch.WatchState
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Buzzes for off route, back on route, junctions, difficult sections and waypoints (Session 24), with the
 * words on screen: over the hike if the app is open, else as a notification.
 */
class WatchAlerts(private val context: Context) {
    private val _showing = MutableStateFlow<WatchAlert?>(null)

    /** The alert to show over the hike's pages. */
    val showing: StateFlow<WatchAlert?> = _showing.asStateFlow()

    /** Set by the activity. */
    @Volatile var appOpen = false

    private val notifications get() = context.getSystemService(NotificationManager::class.java)

    fun give(alert: WatchAlert) {
        // Held up on the way (the watch was out of range): a turn from minutes ago would mislead.
        if (abs(System.currentTimeMillis() - alert.sentAt) > LATE_MILLIS) return
        if (alert.kind == WatchAlertKind.HIKE_STARTED) {
            if (!appOpen) {
                buzz(alert.kind)
                notify(STARTED_ID, context.getString(R.string.hike_started_title), context.getString(R.string.hike_started_text), null)
            }
            return
        }
        if (alert.vibrate) buzz(alert.kind)
        if (appOpen) {
            wake()
            _showing.value = alert
        } else {
            notify(ALERT_ID, alert.title, alert.text, SHOWN_MILLIS.takeIf { alert.kind != WatchAlertKind.OFF_ROUTE })
        }
    }

    fun onState(state: WatchState) {
        if (state.hike == WatchHike.NONE) {
            dismiss()
            clearNotifications()
        }
    }

    fun dismiss() {
        _showing.value = null
    }

    /** The app was opened: its own screens take over. */
    fun clearNotifications() {
        notifications?.cancel(STARTED_ID)
        notifications?.cancel(ALERT_ID)
    }

    private fun buzz(kind: WatchAlertKind) {
        // Off route is the one that mustn't be missed: it buzzes with the watch on Do Not Disturb too.
        val quiet = notifications?.currentInterruptionFilter.let { it != null && it != NotificationManager.INTERRUPTION_FILTER_ALL && it != NotificationManager.INTERRUPTION_FILTER_UNKNOWN }
        if (quiet && kind != WatchAlertKind.OFF_ROUTE) return
        val vibrator = context.getSystemService(Vibrator::class.java) ?: return
        val effect = VibrationEffect.createWaveform(
            when (kind) {
                WatchAlertKind.OFF_ROUTE -> longArrayOf(0, 600, 250, 600, 250, 600)
                WatchAlertKind.BACK_ON_ROUTE, WatchAlertKind.HIKE_STARTED -> longArrayOf(0, 150, 150, 150)
                else -> longArrayOf(0, 200, 120, 200)
            },
            -1,
        )
        // All as alarms: Wear OS drops an app's own buzz when it's marked as a notification's.
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
            }
        }
    }

    /** Lights a dimmed screen long enough to read the alert. */
    private fun wake() {
        val power = context.getSystemService(PowerManager::class.java) ?: return
        @Suppress("DEPRECATION")
        val lock = power.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "Ridgeline:watch-alert")
        runCatching { lock.acquire(WAKE_MILLIS) }
    }

    private fun notify(id: Int, title: String, text: String, timeout: Long?) {
        val nm = notifications ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.channel_alerts), NotificationManager.IMPORTANCE_HIGH).apply {
                description = context.getString(R.string.channel_alerts_description)
                // Buzzed above, by what it is.
                setSound(null, null)
                enableVibration(false)
            },
        )
        val builder = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_hike)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(open(context))
            .setAutoCancel(true)
            .setLocalOnly(true)
        timeout?.let { builder.setTimeoutAfter(it) }
        runCatching { nm.notify(id, builder.build()) }
    }

    companion object {
        private const val CHANNEL = "alerts"
        private const val ALERT_ID = 2
        private const val STARTED_ID = 3
        private const val LATE_MILLIS = 60_000L
        private const val SHOWN_MILLIS = 60_000L
        private const val WAKE_MILLIS = 8_000L

        fun open(context: Context): PendingIntent = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
