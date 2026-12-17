/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.recording

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import com.jamesellette.trailmaster.core.data.R
import com.jamesellette.trailmaster.core.model.UnitFormatter
import com.jamesellette.trailmaster.core.model.UnitSystem
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Recording from outside the app (Session 18B): the home-screen widget and the quick-settings tile.
 *
 * Starting a recording always goes through the app (the Record tab presses Start), so the location
 * and notification permissions are asked for in the open and "while in use" location applies. Pause,
 * resume and stop go straight to the running service, as the notification's buttons do.
 */
object RecordingControls {
    /** On the launch intent from the widget or the tile: open the Record tab and start recording. */
    const val EXTRA_START_RECORDING = "startRecording"

    /** "Recording · 1.2 mi · 0:42" or "Paused · …", in the user's units. */
    fun summary(context: Context, active: RecorderState.Active, units: UnitSystem): String {
        val distance = UnitFormatter(units).distance(active.stats.distanceMeters)
        val minutes = (active.stats.movingMillis / 60_000).toInt()
        val time = "%d:%02d".format(minutes / 60, minutes % 60)
        val state = context.getString(if (active.paused) R.string.recording_paused else R.string.recording_recording)
        return context.getString(R.string.recording_summary, state, distance.toString(), time)
    }

    /** Opens the app on the Record tab and starts recording there. */
    fun startIntent(context: Context): PendingIntent {
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            ?.putExtra(EXTRA_START_RECORDING, true)
        return PendingIntent.getActivity(context, START_CODE, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /** Opens the app on the Record tab. */
    fun openIntent(context: Context): PendingIntent {
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            ?.putExtra(RecordingService.EXTRA_OPEN_RECORD, true)
        return PendingIntent.getActivity(context, OPEN_CODE, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /** One of the service's actions (pause, resume, stop), for a button. */
    fun serviceAction(context: Context, action: String, code: Int): PendingIntent =
        PendingIntent.getService(context, code, Intent(context, RecordingService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE)

    /** Redraws the widgets and asks the tile to refresh, after the recorder's state changes. */
    fun refresh(context: Context, state: RecorderState, units: UnitSystem) {
        RecordingWidget.update(context, state, units)
        runCatching { TileService.requestListeningState(context, ComponentName(context, RecordingTileService::class.java)) }
    }

    private const val START_CODE = 10
    private const val OPEN_CODE = 11
}

/** The home-screen widget: Start, or the live summary with Pause/Resume and Stop. */
@AndroidEntryPoint
class RecordingWidget : AppWidgetProvider() {
    @Inject lateinit var recorder: Recorder

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        // Units only show while recording, when the service has set them.
        update(context, recorder.state.value, lastUnits)
    }

    companion object {
        /** The user's units, set by the recording service, so a redraw from Android keeps them. */
        @Volatile internal var lastUnits: UnitSystem = UnitSystem.IMPERIAL

        fun update(context: Context, state: RecorderState, units: UnitSystem) {
            lastUnits = units
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, RecordingWidget::class.java))
            if (ids.isEmpty()) return
            manager.updateAppWidget(ids, views(context, state, units))
        }

        private fun views(context: Context, state: RecorderState, units: UnitSystem): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_recording)
            views.setOnClickPendingIntent(R.id.widget_root, RecordingControls.openIntent(context))
            when (state) {
                RecorderState.Idle -> {
                    views.setTextViewText(R.id.widget_status, context.getString(R.string.widget_idle))
                    views.setViewVisibility(R.id.widget_start, View.VISIBLE)
                    views.setViewVisibility(R.id.widget_pause, View.GONE)
                    views.setViewVisibility(R.id.widget_stop, View.GONE)
                    views.setOnClickPendingIntent(R.id.widget_start, RecordingControls.startIntent(context))
                }
                is RecorderState.Active -> {
                    views.setTextViewText(R.id.widget_status, RecordingControls.summary(context, state, units))
                    views.setViewVisibility(R.id.widget_start, View.GONE)
                    views.setViewVisibility(R.id.widget_pause, View.VISIBLE)
                    views.setViewVisibility(R.id.widget_stop, View.VISIBLE)
                    views.setTextViewText(R.id.widget_pause, context.getString(if (state.paused) R.string.recording_resume else R.string.recording_pause))
                    views.setOnClickPendingIntent(
                        R.id.widget_pause,
                        RecordingControls.serviceAction(context, if (state.paused) RecordingService.ACTION_RESUME else RecordingService.ACTION_PAUSE, 21),
                    )
                    views.setOnClickPendingIntent(R.id.widget_stop, RecordingControls.serviceAction(context, RecordingService.ACTION_STOP, 22))
                }
            }
            return views
        }
    }
}

/**
 * The quick-settings tile: tap to start recording (through the app), then tap to pause or resume.
 * Stop is on the notification, the widget and the Record tab, so a stray tap can't end a hike.
 */
@AndroidEntryPoint
class RecordingTileService : TileService() {
    @Inject lateinit var recorder: Recorder

    override fun onStartListening() {
        super.onStartListening()
        val tile = qsTile ?: return
        when (val state = recorder.state.value) {
            RecorderState.Idle -> {
                tile.state = Tile.STATE_INACTIVE
                tile.label = getString(R.string.tile_label)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) tile.subtitle = getString(R.string.tile_idle)
            }
            is RecorderState.Active -> {
                tile.state = if (state.paused) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
                tile.label = getString(if (state.paused) R.string.recording_paused else R.string.recording_recording)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = UnitFormatter(RecordingWidget.lastUnits).distance(state.stats.distanceMeters).toString()
                }
            }
        }
        tile.icon = Icon.createWithResource(this, R.drawable.ic_tile_record)
        tile.updateTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        super.onClick()
        when (val state = recorder.state.value) {
            RecorderState.Idle -> {
                val start = RecordingControls.startIntent(this)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    startActivityAndCollapse(start)
                } else {
                    @Suppress("DEPRECATION")
                    startActivityAndCollapse(
                        packageManager.getLaunchIntentForPackage(packageName)!!
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                            .putExtra(RecordingControls.EXTRA_START_RECORDING, true),
                    )
                }
            }
            is RecorderState.Active -> {
                val action = if (state.paused) RecordingService.ACTION_RESUME else RecordingService.ACTION_PAUSE
                ContextCompat.startForegroundService(this, Intent(this, RecordingService::class.java).setAction(action))
            }
        }
    }
}
