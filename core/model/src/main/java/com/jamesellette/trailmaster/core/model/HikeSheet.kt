/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import kotlin.math.abs

/** How much of the hiking screen the stats sheet covers (Session 23C2). */
enum class SheetHeight { MAP_ONLY, PEEK, FULL }

/** A stat the hiker can pick for the sheet's Peek height (Session 23C2). */
enum class HikeStat {
    ELAPSED, MOVING, DISTANCE, PACE, CLIMB, DESCENT, ALTITUDE, GRADE;

    companion object {
        /** Time, distance, climb and pace, until the hiker picks others. */
        val DEFAULT_PEEK = listOf(ELAPSED, DISTANCE, CLIMB, PACE)
        const val MAX_PEEK = 4

        /** Saved as names in order; unknown names (from a later version) are dropped. */
        fun parse(saved: String?): List<HikeStat> {
            if (saved == null) return DEFAULT_PEEK
            val picked = saved.split(',').mapNotNull { n -> entries.firstOrNull { it.name == n.trim() } }.distinct().take(MAX_PEEK)
            return picked.ifEmpty { DEFAULT_PEEK }
        }

        fun format(stats: List<HikeStat>): String = stats.distinct().take(MAX_PEEK).joinToString(",") { it.name }

        /** Ticks [stat] on or off, keeping the order picked and at most [MAX_PEEK]; never leaves none. */
        fun toggle(current: List<HikeStat>, stat: HikeStat): List<HikeStat> = when {
            stat in current -> (current - stat).ifEmpty { current }
            current.size >= MAX_PEEK -> current
            else -> current + stat
        }
    }
}

object HikeSheet {
    /**
     * Where the sheet settles when the hiker lets go at [height] (px from the bottom), moving up at
     * [velocityUp] px/s (negative is down). A flick goes to the next height in its direction; a slow
     * release goes to the nearest.
     */
    fun settle(height: Float, velocityUp: Float, anchors: Map<SheetHeight, Float>, flingVelocity: Float): SheetHeight {
        val ordered = anchors.entries.sortedBy { it.value }
        if (abs(velocityUp) >= flingVelocity) {
            return if (velocityUp > 0) ordered.firstOrNull { it.value > height + 1f }?.key ?: ordered.last().key
            else ordered.lastOrNull { it.value < height - 1f }?.key ?: ordered.first().key
        }
        return ordered.minBy { abs(it.value - height) }.key
    }

    /** A tap on the handle: up one height, and from the top back to Peek. */
    fun tapped(current: SheetHeight): SheetHeight = when (current) {
        SheetHeight.MAP_ONLY -> SheetHeight.PEEK
        SheetHeight.PEEK -> SheetHeight.FULL
        SheetHeight.FULL -> SheetHeight.PEEK
    }
}
