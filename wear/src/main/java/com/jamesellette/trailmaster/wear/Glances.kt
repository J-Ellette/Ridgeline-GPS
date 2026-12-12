/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.wear

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.core.content.edit
import androidx.wear.tiles.TileService
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import com.jamesellette.trailmaster.core.model.UnitFormatter
import com.jamesellette.trailmaster.core.watch.WatchFeed
import com.jamesellette.trailmaster.core.watch.WatchHike
import com.jamesellette.trailmaster.core.watch.WatchPacer
import com.jamesellette.trailmaster.core.watch.WatchState
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The hike at a glance (Session 24C): the tile and the watch face complication. They're told when the phone
 * sends something new, at most every [EVERY_MILLIS] unless the hike started, paused or stopped. While either
 * is in use, [HikeService] keeps the phone sending now and then with the app closed.
 */
class Glances(private val context: Context) {
    private val prefs = context.getSharedPreferences("glances", Context.MODE_PRIVATE)
    @Volatile private var updatedAt = Long.MIN_VALUE / 2

    /** A tile or complication of ours is on the watch. */
    val inUse: Boolean get() = prefs.getBoolean(TILE, false) || prefs.getStringSet(COMPLICATIONS, emptySet()).orEmpty().isNotEmpty()

    fun tile(added: Boolean) = prefs.edit { putBoolean(TILE, added) }

    fun complication(id: Int, active: Boolean) {
        val ids = prefs.getStringSet(COMPLICATIONS, emptySet()).orEmpty().toMutableSet()
        if (active) ids += id.toString() else ids -= id.toString()
        prefs.edit { putStringSet(COMPLICATIONS, ids) }
    }

    fun changed(before: WatchState, after: WatchState) {
        val now = SystemClock.elapsedRealtime()
        val turned = before.hike != after.hike || before.following?.arrived != after.following?.arrived
        if (!turned && now - updatedAt < EVERY_MILLIS) return
        updatedAt = now
        runCatching { TileService.getUpdater(context).requestUpdate(HikeTileService::class.java) }
        runCatching { ComplicationDataSourceUpdateRequester.create(context, ComponentName(context, HikeComplicationService::class.java)).requestUpdateAll() }
    }

    companion object {
        private const val TILE = "tile"
        private const val COMPLICATIONS = "complications"
        private const val EVERY_MILLIS = 30_000L

        /** A state older than this is asked for again before it's shown. */
        private const val OLD_MILLIS = 60_000L

        /** How long a tile or complication waits for the phone. */
        private const val WAIT_MILLIS = 6_000L

        /** The hike as the phone last told it, asked for again if that was a while ago. */
        suspend fun latest(context: Context): HikeView {
            val phone = context.wearApp.phone
            val view = phone.view.value
            if (SystemClock.elapsedRealtime() - view.heardAt > OLD_MILLIS) withTimeoutOrNull(WAIT_MILLIS) { phone.refresh(WatchFeed.OFF) }
            return phone.view.value
        }

        /** True when the phone hasn't been heard from for a while during a hike. */
        fun stale(view: HikeView): Boolean =
            view.hiking && SystemClock.elapsedRealtime() - view.heardAt > WatchPacer.STALE_MILLIS

        /** Opens the app; with [start], it starts a hike once it's open. */
        fun open(context: Context, start: Boolean): PendingIntent = PendingIntent.getActivity(
            context,
            if (start) 2 else 1,
            Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_START, start),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        /** "2.4 mi", what's left on the line or, with none, what's been walked; and which it is. */
        fun headline(state: WatchState, units: UnitFormatter): Pair<String, Boolean> {
            val left = state.following?.remainingMeters?.takeIf { state.following?.arrived == false }
            return units.distance(left ?: state.distanceMeters).toString() to (left != null)
        }

        fun hiking(state: WatchState) = state.hike != WatchHike.NONE
    }
}
