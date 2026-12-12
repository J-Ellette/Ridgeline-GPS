/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.wear

import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationText
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.NoDataComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import com.jamesellette.trailmaster.core.model.UnitFormatter
import com.jamesellette.trailmaster.core.watch.WatchGuidance
import com.jamesellette.trailmaster.core.watch.WatchHike
import com.jamesellette.trailmaster.core.watch.WatchState

/**
 * The watch face complication (Session 24C). Short: what's left of the route, or what's been walked. Long:
 * that, and the next place with how far and, at the pace so far, how long. Ranged: how far along the route.
 * With no hike it shows the hiker icon, and a tap opens the app.
 */
class HikeComplicationService : SuspendingComplicationDataSourceService() {
    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        val view = Glances.latest(this)
        return data(request.complicationType, view.state, Glances.stale(view))
    }

    override fun getPreviewData(type: ComplicationType): ComplicationData? = data(
        type,
        WatchState(
            hike = WatchHike.RECORDING,
            distanceMeters = 5_150.0,
            movingMillis = 5_400_000,
            following = WatchGuidance(name = "Mesa Trail", remainingMeters = 3_900.0, nextName = "Bear Lake", nextMeters = 1_300.0, alongMeters = 5_100.0),
        ),
        stale = false,
    )

    override fun onComplicationActivated(complicationInstanceId: Int, type: ComplicationType) =
        wearApp.glances.complication(complicationInstanceId, true)

    override fun onComplicationDeactivated(complicationInstanceId: Int) =
        wearApp.glances.complication(complicationInstanceId, false)

    private fun data(type: ComplicationType, state: WatchState, stale: Boolean): ComplicationData? {
        val units = UnitFormatter(state.units)
        val icon = MonochromaticImage.Builder(Icon.createWithResource(this, R.drawable.ic_hike)).build()
        val tap = Glances.open(this, start = false)
        if (state.hike == WatchHike.NONE) {
            val none = plain(getString(R.string.complication_no_hike))
            return when (type) {
                ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(plain("—"), none).setMonochromaticImage(icon).setTapAction(tap).build()
                ComplicationType.LONG_TEXT -> LongTextComplicationData.Builder(none, none).setMonochromaticImage(icon).setTapAction(tap).build()
                // An empty ring with the icon, so the slot still opens the app.
                ComplicationType.RANGED_VALUE -> RangedValueComplicationData.Builder(0f, 0f, 1f, none).setMonochromaticImage(icon).setTapAction(tap).build()
                else -> NoDataComplicationData()
            }
        }
        val (headline, left) = Glances.headline(state, units)
        val what = getString(if (left) R.string.tile_left else R.string.tile_walked)
        val described = plain(getString(R.string.complication_described, headline, what))
        val title = plain(if (stale) "?" else what)
        val g = state.following
        return when (type) {
            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(plain(headline), described).setTitle(title).setTapAction(tap).build()
            ComplicationType.LONG_TEXT -> LongTextComplicationData.Builder(plain(long(state, units) ?: "$headline $what"), described)
                .setTitle(plain(g?.name ?: getString(R.string.app_name)))
                .setMonochromaticImage(icon)
                .setTapAction(tap)
                .build()
            ComplicationType.RANGED_VALUE -> {
                // The ring is how far along the route; with no route it stays empty round the distance walked.
                val along = g?.alongMeters ?: 0.0
                val remaining = g?.remainingMeters
                val total = if (remaining == null) 1f else (along + remaining).coerceAtLeast(1.0).toFloat()
                RangedValueComplicationData.Builder(if (remaining == null) 0f else along.toFloat().coerceIn(0f, total), 0f, total, described)
                    .setText(plain(headline))
                    .setTitle(title)
                    .setTapAction(tap)
                    .build()
            }
            else -> NoDataComplicationData()
        }
    }

    /** "Bear Lake · 0.8 mi · 20 min": the next place, and the time at the pace walked so far. */
    private fun long(state: WatchState, units: UnitFormatter): String? {
        val g = state.following ?: return null
        val name = g.nextName ?: return null
        val meters = g.nextMeters ?: return null
        val distance = units.distance(meters).toString()
        val seconds = state.movingMillis / 1000.0
        // The pace needs some walking first.
        if (state.distanceMeters < PACE_AFTER_METERS || seconds <= 0) return getString(R.string.complication_next, name, distance)
        val eta = (meters / (state.distanceMeters / seconds)).toLong()
        return getString(R.string.complication_next_time, name, distance, units.duration(eta))
    }

    private fun plain(text: String): ComplicationText = PlainComplicationText.Builder(text).build()

    private companion object {
        const val PACE_AFTER_METERS = 500.0
    }
}
