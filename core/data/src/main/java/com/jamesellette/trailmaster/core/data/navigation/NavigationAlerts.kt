/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.navigation

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import com.jamesellette.trailmaster.core.data.R
import com.jamesellette.trailmaster.core.data.recording.RecordingService
import com.jamesellette.trailmaster.core.model.Compass
import com.jamesellette.trailmaster.core.model.Guidance
import com.jamesellette.trailmaster.core.model.OffRouteSettings
import com.jamesellette.trailmaster.core.model.UnitFormatter
import com.jamesellette.trailmaster.core.model.UnitSystem
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

/**
 * The off-route and back-on-route alerts (Session 20A): a heads-up notification, with its own sound and
 * vibration so they follow the user's settings rather than the channel's. They work with the screen off,
 * as the recording service keeps running. Sound respects Do Not Disturb.
 */
@Singleton
class NavigationAlerts @Inject constructor(@ApplicationContext private val context: Context) {
    private val notifications get() = context.getSystemService(NotificationManager::class.java)

    fun offRoute(g: Guidance, settings: OffRouteSettings, units: UnitSystem) {
        val formatter = UnitFormatter(units)
        val off = formatter.distance(g.offMeters).toString()
        val bearing = g.bearingDegrees
        val text = if (bearing != null) {
            context.getString(R.string.nav_off_route_body, off, g.target.name, "${bearing.roundToInt() % 360}° ${Compass.point(bearing)}")
        } else {
            context.getString(R.string.nav_off_route_body_plain, off, g.target.name)
        }
        post(context.getString(R.string.nav_off_route_title), text, timeoutMillis = null)
        signal(settings, OFF_ROUTE_PATTERN)
    }

    fun backOnRoute(g: Guidance, settings: OffRouteSettings) {
        post(context.getString(R.string.nav_back_on_route_title), context.getString(R.string.nav_back_on_route_body, g.target.name), timeoutMillis = BACK_ON_SHOWN_MILLIS)
        signal(settings, BACK_ON_PATTERN)
    }

    fun clear() {
        notifications?.cancel(NOTIFICATION_ID)
    }

    private fun post(title: String, text: String, timeoutMillis: Long?) {
        val nm = notifications ?: return
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.nav_channel), NotificationManager.IMPORTANCE_HIGH).apply {
                    description = context.getString(R.string.nav_channel_description)
                    // Sound and vibration are played below, as the user set them in the app.
                    setSound(null, null)
                    enableVibration(false)
                },
            )
        }
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply { putExtra(RecordingService.EXTRA_OPEN_RECORD, true) }
        val tap = PendingIntent.getActivity(context, 1, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val builder = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setContentIntent(tap)
            .setAutoCancel(true)
        timeoutMillis?.let { builder.setTimeoutAfter(it) }
        runCatching { nm.notify(NOTIFICATION_ID, builder.build()) }
    }

    private fun signal(settings: OffRouteSettings, pattern: LongArray) {
        if (settings.vibrate) vibrate(pattern)
        val quiet = notifications?.currentInterruptionFilter?.let { it != NotificationManager.INTERRUPTION_FILTER_ALL && it != NotificationManager.INTERRUPTION_FILTER_UNKNOWN } ?: false
        if (settings.sound && !quiet) {
            runCatching {
                RingtoneManager.getRingtone(context, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))?.apply {
                    audioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
                    play()
                }
            }
        }
    }

    private fun vibrate(pattern: LongArray) {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Vibrator::class.java)
        }
        runCatching { vibrator?.takeIf { it.hasVibrator() }?.vibrate(VibrationEffect.createWaveform(pattern, -1)) }
    }

    companion object {
        const val CHANNEL = "navigation"
        const val NOTIFICATION_ID = 4300

        /** Three long buzzes: unmistakable in a pocket. */
        val OFF_ROUTE_PATTERN = longArrayOf(0, 600, 250, 600, 250, 600)

        /** Two short ones. */
        val BACK_ON_PATTERN = longArrayOf(0, 150, 150, 150)
        const val BACK_ON_SHOWN_MILLIS = 20_000L
    }
}
