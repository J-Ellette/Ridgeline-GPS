/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.ZoneId

/** What the hiker's finished hikes add up to (Session 23C4's Profile page). */
data class HikeTotals(
    val hikes: Int = 0,
    val distanceMeters: Double = 0.0,
    val climbMeters: Double = 0.0,
    val movingMillis: Long = 0,
) {
    companion object {
        /** Finished hikes only; with [year], only those started that year where the hiker is ([zone]). */
        fun of(recordings: List<Recording>, year: Int? = null, zone: ZoneId = ZoneId.systemDefault()): HikeTotals {
            val counted = recordings.filter { r ->
                r.status == RecordingStatus.FINISHED && (year == null || r.startedAt.atZone(zone).year == year)
            }
            return HikeTotals(
                hikes = counted.size,
                distanceMeters = counted.sumOf { it.distanceMeters },
                climbMeters = counted.sumOf { it.ascentMeters },
                movingMillis = counted.sumOf { it.movingTimeMillis },
            )
        }
    }
}
