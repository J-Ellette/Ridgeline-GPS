/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.wear

import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DeviceParametersBuilders.DeviceParameters
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.protolayout.material.ChipColors
import androidx.wear.protolayout.material.Colors
import androidx.wear.protolayout.material.CompactChip
import androidx.wear.protolayout.material.Text
import androidx.wear.protolayout.material.Typography
import androidx.wear.protolayout.material.layouts.PrimaryLayout
import androidx.wear.tiles.EventBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture
import com.jamesellette.trailmaster.core.model.UnitFormatter
import com.jamesellette.trailmaster.core.watch.WatchGps
import com.jamesellette.trailmaster.core.watch.WatchHike
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.guava.future

/**
 * The tile (Session 24C): during a hike its distance (or what's left of the route), time and heart rate,
 * and a button into the app; otherwise a Start button that opens the app and starts a hike.
 */
class HikeTileService : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> = scope.future {
        val view = Glances.latest(this@HikeTileService)
        TileBuilders.Tile.Builder()
            .setResourcesVersion(RESOURCES)
            // During a hike the system asks again now and then; otherwise only when told.
            .setFreshnessIntervalMillis(if (view.hiking) FRESH_MILLIS else 0)
            .setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(layout(view, requestParams.deviceConfiguration)))
            .build()
    }

    override fun onTileResourcesRequest(requestParams: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> =
        scope.future { ResourceBuilders.Resources.Builder().setVersion(RESOURCES).build() }

    override fun onTileAddEvent(requestParams: EventBuilders.TileAddEvent) = wearApp.glances.tile(true)

    override fun onTileRemoveEvent(requestParams: EventBuilders.TileRemoveEvent) = wearApp.glances.tile(false)

    private fun layout(view: HikeView, device: DeviceParameters): LayoutElementBuilders.LayoutElement {
        val state = view.state
        val units = UnitFormatter(state.units)
        val hiking = view.hiking
        val label = getString(
            when {
                !hiking -> R.string.app_name
                state.hike == WatchHike.PAUSED -> R.string.paused
                else -> R.string.recording
            },
        )
        val content = LayoutElementBuilders.Column.Builder()
        val secondary: String
        if (hiking) {
            val (headline, left) = Glances.headline(state, units)
            content.addContent(text(headline, Typography.TYPOGRAPHY_DISPLAY3, PRIMARY))
            content.addContent(text(getString(if (left) R.string.tile_left else R.string.tile_walked), Typography.TYPOGRAPHY_CAPTION1, ON_SURFACE))
            val time = units.clock(state.movingMillis / 1000)
            secondary = when {
                Glances.stale(view) -> getString(R.string.stale)
                state.gps == WatchGps.OFF -> getString(R.string.gps_off)
                view.heartRate != null -> getString(R.string.tile_time_heart, time, view.heartRate)
                else -> time
            }
        } else {
            content.addContent(text(getString(R.string.tile_ready), Typography.TYPOGRAPHY_BODY2, ON_SURFACE, lines = 2))
            secondary = ""
        }
        val chip = CompactChip.Builder(
            this,
            getString(if (hiking) R.string.tile_open else R.string.start),
            clickable(start = !hiking),
            device,
        ).setChipColors(ChipColors.primaryChipColors(COLORS)).build()
        val layout = PrimaryLayout.Builder(device)
            .setResponsiveContentInsetEnabled(true)
            .setPrimaryLabelTextContent(text(label, Typography.TYPOGRAPHY_CAPTION1, PRIMARY))
            .setContent(content.build())
            .setPrimaryChipContent(chip)
        if (secondary.isNotEmpty()) layout.setSecondaryLabelTextContent(text(secondary, Typography.TYPOGRAPHY_CAPTION2, ON_SURFACE))
        return layout.build()
    }

    private fun text(value: String, typography: Int, color: Int, lines: Int = 1) =
        Text.Builder(this, value).setTypography(typography).setColor(argb(color)).setMaxLines(lines).build()

    private fun clickable(start: Boolean): ModifiersBuilders.Clickable {
        val activity = ActionBuilders.AndroidActivity.Builder()
            .setPackageName(packageName)
            .setClassName(MainActivity::class.java.name)
        if (start) activity.addKeyToExtraMapping(MainActivity.EXTRA_START, ActionBuilders.AndroidBooleanExtra.Builder().setValue(true).build())
        return ModifiersBuilders.Clickable.Builder()
            .setId(if (start) "start" else "open")
            .setOnClick(ActionBuilders.LaunchAction.Builder().setAndroidActivity(activity.build()).build())
            .build()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private companion object {
        const val RESOURCES = "1"
        const val FRESH_MILLIS = 60_000L
        const val PRIMARY = 0xFF9AD4A1.toInt()
        const val ON_SURFACE = 0xFFE2E3DD.toInt()
        val COLORS = Colors(PRIMARY, 0xFF00391B.toInt(), 0xFF262D26.toInt(), ON_SURFACE)
    }
}
