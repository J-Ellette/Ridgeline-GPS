/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration.watch

import com.jamesellette.trailmaster.core.data.navigation.NavigationSignal
import com.jamesellette.trailmaster.core.data.recording.RecorderState
import com.jamesellette.trailmaster.core.model.Coordinates
import com.jamesellette.trailmaster.core.model.FixQuality
import com.jamesellette.trailmaster.core.model.FollowKind
import com.jamesellette.trailmaster.core.model.Follower
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.Guidance
import com.jamesellette.trailmaster.core.model.NorthReference
import com.jamesellette.trailmaster.core.model.StatsAccumulator
import com.jamesellette.trailmaster.core.model.Turn
import com.jamesellette.trailmaster.core.model.UserPreferences
import com.jamesellette.trailmaster.core.watch.WatchAlert
import com.jamesellette.trailmaster.core.watch.WatchAlertKind
import com.jamesellette.trailmaster.core.watch.WatchGps
import com.jamesellette.trailmaster.core.watch.WatchGuidance
import com.jamesellette.trailmaster.core.watch.WatchHike
import com.jamesellette.trailmaster.core.watch.WatchState

/** The recorder's and follower's state as the watch gets it (Session 24). */
internal object WatchStates {
    fun of(
        recorder: RecorderState,
        guidance: Guidance?,
        preferences: UserPreferences,
        now: Long,
        declination: (GeoPoint) -> Double?,
        turnText: (Turn) -> String,
        /** What the line's last point is called. */
        endName: String,
        /** "Back to the start", for following one's own track back to a place. */
        returning: (String) -> String,
        /** The phone's Location setting: off, there's no GPS whatever the permission. */
        locationOn: Boolean = true,
        /** Which watch map goes with this (Session 24C). */
        mapKey: String? = null,
    ): WatchState {
        val active = recorder as? RecorderState.Active
            ?: return WatchState(sentAt = now, units = preferences.unitSystem)
        val s = active.stats
        return WatchState(
            hike = if (active.paused) WatchHike.PAUSED else WatchHike.RECORDING,
            sentAt = now,
            units = preferences.unitSystem,
            distanceMeters = s.distanceMeters,
            movingMillis = s.movingMillis,
            ascentMeters = s.ascentMeters,
            descentMeters = s.descentMeters,
            altitudeMeters = s.altitudeMeters,
            gps = if (!locationOn) WatchGps.OFF else when (active.quality) {
                FixQuality.GOOD -> WatchGps.GOOD
                FixQuality.POOR -> WatchGps.POOR
                FixQuality.NONE -> WatchGps.NONE
            },
            coordinates = s.position?.let { Coordinates.format(it, preferences.coordinateFormat) },
            declination = s.position?.let(declination),
            magneticNorth = preferences.northReference == NorthReference.MAGNETIC,
            following = guidance?.let { guidance(it, s.position, turnText, endName, returning) },
            latitude = s.position?.latitude,
            longitude = s.position?.longitude,
            mapKey = mapKey,
            mapPicture = preferences.watchMapPicture,
        )
    }

    private fun guidance(g: Guidance, position: GeoPoint?, turnText: (Turn) -> String, endName: String, returning: (String) -> String): WatchGuidance {
        val next = g.next
        val back = g.target.kind == FollowKind.RETURN
        return WatchGuidance(
            name = if (back) returning(g.target.name) else g.target.name,
            remainingMeters = g.remainingMeters,
            remainingSeconds = g.remainingTime?.seconds,
            offRoute = g.offRoute,
            offMeters = g.offMeters,
            arrived = g.arrived,
            bearing = when {
                g.offRoute || g.target.kind == FollowKind.POINT -> g.bearingDegrees
                position != null && next != null -> StatsAccumulator.bearing(position, next.point)
                else -> null
            },
            nextName = next?.name?.let { if (it == Follower.FINISH) (if (back) g.target.name.replaceFirstChar(Char::titlecase) else endName) else it },
            nextMeters = g.nextMeters?.takeIf { next != null },
            turn = g.cue?.let { turnText(it.turn) },
            turnDegrees = g.cue?.turn?.degrees,
            turnMeters = g.cueMeters?.coerceAtLeast(0.0),
            alongMeters = g.alongMeters.takeIf { g.target.kind != FollowKind.POINT },
        )
    }

    fun of(signal: NavigationSignal, now: Long) = WatchAlert(
        kind = when (signal.kind) {
            NavigationSignal.Kind.OFF_ROUTE -> WatchAlertKind.OFF_ROUTE
            NavigationSignal.Kind.BACK_ON_ROUTE -> WatchAlertKind.BACK_ON_ROUTE
            NavigationSignal.Kind.JUNCTION -> WatchAlertKind.JUNCTION
            NavigationSignal.Kind.SECTION -> WatchAlertKind.SECTION
            NavigationSignal.Kind.WAYPOINT -> WatchAlertKind.WAYPOINT
        },
        title = signal.title,
        text = signal.text,
        turnDegrees = signal.turnDegrees,
        vibrate = signal.vibrate,
        sentAt = now,
    )
}
