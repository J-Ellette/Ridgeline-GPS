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
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import com.jamesellette.trailmaster.core.data.R
import com.jamesellette.trailmaster.core.data.recording.RecordingService
import com.jamesellette.trailmaster.core.model.Announcement
import com.jamesellette.trailmaster.core.model.Compass
import com.jamesellette.trailmaster.core.model.FollowKind
import com.jamesellette.trailmaster.core.model.Guidance
import com.jamesellette.trailmaster.core.model.OffRouteSettings
import com.jamesellette.trailmaster.core.model.RouteHazard
import com.jamesellette.trailmaster.core.model.RouteWarning
import com.jamesellette.trailmaster.core.model.Turn
import com.jamesellette.trailmaster.core.model.UnitFormatter
import com.jamesellette.trailmaster.core.model.UnitSystem
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** One navigation alert or cue, as worded on the phone (Session 24: the watch buzzes for it too). */
data class NavigationSignal(
    val kind: Kind,
    val title: String,
    val text: String,
    /** A junction's arrow: 0 ahead, negative to the left. */
    val turnDegrees: Float?,
    val vibrate: Boolean,
) {
    enum class Kind { OFF_ROUTE, BACK_ON_ROUTE, JUNCTION, SECTION, WAYPOINT }
}

/**
 * The off-route and back-on-route alerts (Session 20A): a heads-up notification, with its own sound and
 * vibration so they follow the user's settings rather than the channel's. They work with the screen off,
 * as the recording service keeps running. Sound respects Do Not Disturb.
 */
@Singleton
class NavigationAlerts @Inject constructor(@ApplicationContext private val context: Context) {
    private val _signals = MutableSharedFlow<NavigationSignal>(extraBufferCapacity = 16)

    /** Each alert and cue as it's given, for the watch (Session 24). */
    val signals: SharedFlow<NavigationSignal> = _signals.asSharedFlow()

    /** The watch app is showing these itself: don't have Android copy the notifications to it as well. */
    @Volatile var onWatch: Boolean = false

    private val notifications get() = context.getSystemService(NotificationManager::class.java)

    fun offRoute(g: Guidance, settings: OffRouteSettings, units: UnitSystem) {
        val formatter = UnitFormatter(units)
        val off = formatter.distance(g.offMeters).toString()
        val bearing = g.bearingDegrees
        val text = if (bearing != null) {
            context.getString(R.string.nav_off_route_body, off, lineName(g), "${bearing.roundToInt() % 360}° ${Compass.point(bearing)}")
        } else {
            context.getString(R.string.nav_off_route_body_plain, off, lineName(g))
        }
        post(context.getString(R.string.nav_off_route_title), text, timeoutMillis = null)
        _signals.tryEmit(NavigationSignal(NavigationSignal.Kind.OFF_ROUTE, context.getString(R.string.nav_off_route_title), text, null, settings.vibrate))
        signal(settings, OFF_ROUTE_PATTERN)
    }

    fun backOnRoute(g: Guidance, settings: OffRouteSettings) {
        val title = context.getString(R.string.nav_back_on_route_title)
        val text = context.getString(R.string.nav_back_on_route_body, lineName(g))
        post(title, text, timeoutMillis = BACK_ON_SHOWN_MILLIS)
        _signals.tryEmit(NavigationSignal(NavigationSignal.Kind.BACK_ON_ROUTE, title, text, null, settings.vibrate))
        signal(settings, BACK_ON_PATTERN)
    }

    /** Going back, the target is named for where it ends ("the start"), but it's the track the hiker has left. */
    private fun lineName(g: Guidance): String =
        if (g.target.kind == FollowKind.RETURN) context.getString(R.string.nav_your_track) else g.target.name

    fun clear() {
        notifications?.cancel(NOTIFICATION_ID)
        notifications?.cancel(CUE_NOTIFICATION_ID)
    }

    /**
     * A junction cue or a difficult section ahead (Session 20B): a quiet notification (seen on the lock screen
     * when the battery-saving screen wakes it) and, if vibration is on, a short double tap.
     */
    fun cue(a: Announcement, units: UnitSystem, settings: OffRouteSettings) {
        val title = when (a) {
            is Announcement.Junction -> context.getString(if (a.cue.turn.fork) R.string.nav_cue_title_fork else R.string.nav_cue_title_junction)
            is Announcement.Section -> context.getString(R.string.nav_section_title)
            is Announcement.Waypoint -> context.getString(R.string.nav_waypoint_title)
        }
        val text = words(a, UnitFormatter(units), spoken = false)
        val kind = when (a) {
            is Announcement.Junction -> NavigationSignal.Kind.JUNCTION
            is Announcement.Section -> NavigationSignal.Kind.SECTION
            is Announcement.Waypoint -> NavigationSignal.Kind.WAYPOINT
        }
        _signals.tryEmit(NavigationSignal(kind, title, text, (a as? Announcement.Junction)?.cue?.turn?.degrees, settings.vibrate))
        val nm = notifications ?: return
        if (nm.getNotificationChannel(CUE_CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CUE_CHANNEL, context.getString(R.string.nav_cue_channel), NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = context.getString(R.string.nav_cue_channel_description)
                    setSound(null, null)
                    enableVibration(false)
                },
            )
        }
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(RecordingService.EXTRA_OPEN_RECORD, true)
        }
        val tap = PendingIntent.getActivity(context, 2, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val builder = NotificationCompat.Builder(context, CUE_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_directions)
            .setContentTitle(title)
            .setContentText(text)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(tap)
            .setAutoCancel(true)
            .setLocalOnly(onWatch)
            .setTimeoutAfter(CUE_SHOWN_MILLIS)
        runCatching { nm.notify(CUE_NOTIFICATION_ID, builder.build()) }
        if (settings.vibrate) vibrate(CUE_PATTERN)
    }

    /** "Fork in 200 ft, keep left." for the screen, or with "feet" for the voice. */
    fun words(a: Announcement, units: UnitFormatter, spoken: Boolean): String {
        fun distance(m: Double) = (if (spoken) units.spokenDistance(m) else units.distance(m)).toString()
        return when (a) {
            is Announcement.Junction -> {
                val turn = turnText(a.cue.turn)
                if (a.soon) {
                    context.getString(if (a.cue.turn.fork) R.string.nav_cue_fork_soon else R.string.nav_cue_junction_soon, distance(a.meters), turn)
                } else {
                    context.getString(R.string.nav_cue_now, turn.replaceFirstChar { it.titlecase() })
                }
            }
            is Announcement.Section -> context.getString(R.string.nav_section_soon, hazardName(a.warning), distance(a.meters))
            // A historic stop's name is "Sept. 2, 1867 · Cumberland Mountains": said as two sentences.
            is Announcement.Waypoint -> if (spoken && a.point.name.contains(" · ")) {
                a.point.name.split(" · ").joinToString(". ", postfix = ".")
            } else {
                context.getString(R.string.nav_waypoint_reached, a.point.name)
            }
        }
    }

    /** What's said when the off-route alert sounds. */
    fun saidOffRoute(g: Guidance, units: UnitSystem): String {
        val bearing = g.bearingDegrees ?: return context.getString(R.string.nav_said_off_route_plain)
        return context.getString(R.string.nav_said_off_route, UnitFormatter(units).spokenDistance(g.offMeters).toString(), context.getString(directionWord(Compass.point(bearing))))
    }

    fun saidBackOnRoute(): String = context.getString(R.string.nav_said_back_on_route)

    /** Do Not Disturb is on: no sounds, and no voice. */
    fun quiet(): Boolean = notifications?.currentInterruptionFilter?.let { it != NotificationManager.INTERRUPTION_FILTER_ALL && it != NotificationManager.INTERRUPTION_FILTER_UNKNOWN } ?: false

    fun hazardName(w: RouteWarning): String = when (w.hazard) {
        RouteHazard.SCRAMBLE -> w.grade?.let { context.getString(R.string.nav_hazard_scramble_grade, it) } ?: context.getString(R.string.nav_hazard_scramble)
        RouteHazard.VIA_FERRATA -> context.getString(R.string.nav_hazard_via_ferrata)
        RouteHazard.FAINT_PATH -> context.getString(R.string.nav_hazard_faint)
        RouteHazard.FORD -> context.getString(R.string.nav_hazard_ford)
        RouteHazard.STEEP -> context.getString(R.string.nav_hazard_steep)
        RouteHazard.STREAM_CROSSING -> context.getString(R.string.nav_hazard_crossing)
        RouteHazard.AVALANCHE_TERRAIN -> context.getString(R.string.nav_hazard_avalanche_terrain)
        RouteHazard.TIDE_LIMITED -> context.getString(R.string.nav_hazard_tide)
    }

    /** "keep left", "turn right". */
    fun turnText(t: Turn): String = context.getString(turnPhrase(t))

    private fun turnPhrase(t: Turn): Int = when (t) {
        Turn.STRAIGHT -> R.string.nav_turn_straight
        Turn.SLIGHT_LEFT -> R.string.nav_turn_slight_left
        Turn.LEFT -> R.string.nav_turn_left
        Turn.SHARP_LEFT -> R.string.nav_turn_sharp_left
        Turn.SLIGHT_RIGHT -> R.string.nav_turn_slight_right
        Turn.RIGHT -> R.string.nav_turn_right
        Turn.SHARP_RIGHT -> R.string.nav_turn_sharp_right
        Turn.KEEP_LEFT -> R.string.nav_turn_keep_left
        Turn.KEEP_RIGHT -> R.string.nav_turn_keep_right
        Turn.U_TURN -> R.string.nav_turn_u_turn
    }

    private fun directionWord(point: String): Int = when (point) {
        "NE" -> R.string.nav_dir_ne
        "E" -> R.string.nav_dir_e
        "SE" -> R.string.nav_dir_se
        "S" -> R.string.nav_dir_s
        "SW" -> R.string.nav_dir_sw
        "W" -> R.string.nav_dir_w
        "NW" -> R.string.nav_dir_nw
        else -> R.string.nav_dir_n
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
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(RecordingService.EXTRA_OPEN_RECORD, true)
        }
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
            .setLocalOnly(onWatch)
        timeoutMillis?.let { builder.setTimeoutAfter(it) }
        runCatching { nm.notify(NOTIFICATION_ID, builder.build()) }
    }

    private fun signal(settings: OffRouteSettings, pattern: LongArray) {
        if (settings.vibrate) vibrate(pattern)
        if (settings.sound && !quiet()) {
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

        const val CUE_CHANNEL = "navigation-cues"
        const val CUE_NOTIFICATION_ID = 4301
        const val CUE_SHOWN_MILLIS = 60_000L

        /** A short double tap: a cue, not an alarm. */
        val CUE_PATTERN = longArrayOf(0, 120, 120, 120)
    }
}
