/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.navigation

import com.jamesellette.trailmaster.core.model.FollowTarget
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.alongLine
import com.jamesellette.trailmaster.core.model.distanceMeters
import javax.inject.Inject
import javax.inject.Singleton

/**
 * "Start hike" on trail and route pages (Session 20A): where the hiker is relative to the line, so the
 * page can offer to start from the nearest point, walk it from the other end or drive to the start; and
 * (Session 20B) whether everything the line needs is downloaded.
 */
@Singleton
class StartHike @Inject constructor(
    private val lastPosition: LastPosition,
    private val follower: RouteFollower,
    /** The offline readiness check before setting off (Session 20B). */
    val readiness: OfflineReadiness,
) {
    /** Where the hiker is: [awayMeters] from the start, [offMeters] from the line, nearest it [alongMeters] along. */
    data class Where(
        val awayMeters: Double,
        val offMeters: Double,
        val alongMeters: Double,
        val lengthMeters: Double,
        /** The line ends where it starts (a loop): there's no other end to start from. */
        val loop: Boolean,
    ) {
        /** Near enough the start to just go. */
        val atStart: Boolean get() = awayMeters <= AT_START_METERS

        /** Near the line, though not its start: offer to join it here. */
        val onLine: Boolean get() = !atStart && offMeters <= ON_LINE_METERS

        /** Nearer the far end than the start, on a line that isn't a loop: offer to walk it backwards. */
        val nearEnd: Boolean get() = onLine && !loop && alongMeters > lengthMeters / 2
    }

    /** Where the hiker is relative to [line], or null with no position (then just start). */
    suspend fun where(line: List<GeoPoint>): Where? {
        if (line.size < 2) return null
        val here = lastPosition.latest()?.point ?: return null
        val along = alongLine(line, here) ?: return null
        val length = line.zipWithNext { a, b -> distanceMeters(a, b) }.sum()
        return Where(
            awayMeters = distanceMeters(here, line.first()),
            offMeters = along.offMeters,
            alongMeters = along.alongMeters,
            lengthMeters = length,
            loop = distanceMeters(line.first(), line.last()) <= LOOP_METERS,
        )
    }

    /** Follows [target]; the Record tab then starts the recording. */
    suspend fun begin(target: FollowTarget) = follower.follow(target)

    companion object {
        const val AT_START_METERS = 300.0
        const val ON_LINE_METERS = 300.0
        const val LOOP_METERS = 200.0
    }
}
