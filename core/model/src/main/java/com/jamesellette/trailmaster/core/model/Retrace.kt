/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

/**
 * A stretch of a retraced track with nothing recorded (Session 23H): a pause the hiker walked on from, or
 * lost GPS. It runs from point [index] to point [index] + 1 of the retraced line, [fromMeters] to
 * [toMeters] along it. The line crosses it straight, so it's drawn dashed and named, never trusted.
 */
data class TrackGap(val index: Int, val fromMeters: Double, val toMeters: Double) {
    val meters: Double get() = toMeters - fromMeters
}

/** Today's track walked backwards: the line from its last point to its first, and its gaps. */
data class RetraceLine(val points: List<GeoPoint>, val gaps: List<TrackGap>)

/** What to tell the hiker about the gaps where they are along the line. */
sealed interface GapNote {
    val gap: TrackGap

    /** In a gap: [leftMeters] until the recorded track picks up again. */
    data class Inside(override val gap: TrackGap, val leftMeters: Double) : GapNote

    /** A gap starts [inMeters] ahead. */
    data class Ahead(override val gap: TrackGap, val inMeters: Double) : GapNote
}

/** "Follow my track back" (Session 23H): the recording reversed, with the gaps in it found and placed. */
object Retrace {
    /** A shorter jump between segments (a pause where the hiker stood still) isn't worth a note. */
    const val MIN_GAP_METERS = 30.0

    /** A gap ahead is mentioned from this far before it. */
    const val NEAR_GAP_METERS = 400.0

    /** Off the line this close to a gap's ends still counts as in it: the straight line there is a guess. */
    const val GAP_MARGIN_METERS = 25.0

    /** The recording's points, newest first, with a gap wherever a new segment began [MIN_GAP_METERS] or more away. */
    fun of(track: List<TrackPoint>): RetraceLine {
        val backwards = track.sortedBy { it.timestamp }.asReversed()
        val points = ArrayList<GeoPoint>(backwards.size)
        val gaps = mutableListOf<TrackGap>()
        var along = 0.0
        var segment: Int? = null
        for (p in backwards) {
            val previous = points.lastOrNull()
            // Repeated points (standing still) make zero-length steps; the segment still moves on.
            if (previous == p.point) {
                segment = p.segment
                continue
            }
            val step = previous?.let { distanceMeters(it, p.point) } ?: 0.0
            if (previous != null && segment != null && p.segment != segment && step >= MIN_GAP_METERS) {
                gaps += TrackGap(points.lastIndex, along, along + step)
            }
            along += step
            points += p.point
            segment = p.segment
        }
        return RetraceLine(points, gaps)
    }

    /** The gap the hiker is in at [alongMeters], or the next one within [NEAR_GAP_METERS]; null if neither. */
    fun noteAt(gaps: List<TrackGap>, alongMeters: Double): GapNote? {
        gaps.firstOrNull { alongMeters >= it.fromMeters - GAP_MARGIN_METERS && alongMeters <= it.toMeters }?.let { g ->
            return GapNote.Inside(g, (g.toMeters - alongMeters).coerceAtLeast(0.0))
        }
        val next = gaps.firstOrNull { it.fromMeters > alongMeters } ?: return null
        val inMeters = next.fromMeters - alongMeters
        return if (inMeters <= NEAR_GAP_METERS) GapNote.Ahead(next, inMeters) else null
    }

    /** Whether [alongMeters] is in a gap (with its margin at both ends), where off-route alerts mean little. */
    fun inGap(gaps: List<TrackGap>, alongMeters: Double): Boolean =
        gaps.any { alongMeters >= it.fromMeters - GAP_MARGIN_METERS && alongMeters <= it.toMeters + GAP_MARGIN_METERS }

    /** [line] split where the gaps are: the recorded stretches, then the gaps as two-point lines. */
    fun split(line: List<GeoPoint>, gaps: List<TrackGap>): Pair<List<List<GeoPoint>>, List<List<GeoPoint>>> {
        val valid = gaps.filter { it.index >= 0 && it.index + 1 < line.size }.sortedBy { it.index }
        if (valid.isEmpty()) return listOf(line) to emptyList()
        val pieces = mutableListOf<List<GeoPoint>>()
        var start = 0
        for (g in valid) {
            if (g.index - start >= 1) pieces += line.subList(start, g.index + 1)
            start = g.index + 1
        }
        if (line.lastIndex - start >= 1) pieces += line.subList(start, line.size)
        return pieces to valid.map { listOf(line[it.index], line[it.index + 1]) }
    }
}
