/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import kotlin.math.abs

/** Which way to go at a junction (Session 20B). */
enum class Turn {
    STRAIGHT, SLIGHT_LEFT, LEFT, SHARP_LEFT, SLIGHT_RIGHT, RIGHT, SHARP_RIGHT, KEEP_LEFT, KEEP_RIGHT, U_TURN;

    /** A fork (bear one way) rather than a turn. */
    val fork: Boolean get() = this == KEEP_LEFT || this == KEEP_RIGHT || this == SLIGHT_LEFT || this == SLIGHT_RIGHT || this == STRAIGHT

    /** Degrees to draw the arrow at: 0 ahead, negative to the left. */
    val degrees: Float get() = when (this) {
        STRAIGHT -> 0f
        SLIGHT_LEFT, KEEP_LEFT -> -35f
        LEFT -> -90f
        SHARP_LEFT -> -135f
        SLIGHT_RIGHT, KEEP_RIGHT -> 35f
        RIGHT -> 90f
        SHARP_RIGHT -> 135f
        U_TURN -> 180f
    }
}

/** A junction on the followed line where the way isn't obvious, [alongMeters] along it. */
data class TurnCue(val alongMeters: Double, val turn: Turn, val point: GeoPoint)

/**
 * A junction as the router saw it on a matched stretch: its command (BRouter's VoiceHint codes), the
 * tags of the way taken and of each way not taken ("highway=path informal=yes ..."), with their angles.
 */
data class RawJunction(
    val indexInTrack: Int,
    val command: Int,
    val chosenTags: String?,
    val alternatives: List<Pair<String?, Float>>,
)

/**
 * Which junctions are worth a cue (Session 20B). Social trails, dead-end spurs, closed or private ways,
 * sidewalks and driveways don't make a junction meaningful; with only those to choose from, there's no
 * cue. Going straight on is cued only where another real way also leaves nearly straight ahead.
 */
object JunctionFilter {
    // BRouter's VoiceHint commands.
    private const val C = 1
    private const val TL = 2
    private const val TSLL = 3
    private const val TSHL = 4
    private const val TR = 5
    private const val TSLR = 6
    private const val TSHR = 7
    private const val KL = 8
    private const val KR = 9
    private const val TLU = 10
    private const val TRU = 11
    private const val TU = 15
    private const val EL = 17
    private const val ER = 18

    /** Another way within this of straight ahead makes going straight a choice worth calling out. */
    const val STRAIGHT_AMBIGUITY_DEGREES = 30f

    fun turnOf(command: Int): Turn? = when (command) {
        C -> Turn.STRAIGHT
        TL -> Turn.LEFT
        TSLL -> Turn.SLIGHT_LEFT
        TSHL -> Turn.SHARP_LEFT
        TR -> Turn.RIGHT
        TSLR -> Turn.SLIGHT_RIGHT
        TSHR -> Turn.SHARP_RIGHT
        KL, EL -> Turn.KEEP_LEFT
        KR, ER -> Turn.KEEP_RIGHT
        TLU, TRU, TU -> Turn.U_TURN
        else -> null // roundabouts, beelines, off-route, the end
    }

    /** The cue for [junction], or null when it isn't worth one. */
    fun cue(junction: RawJunction): Turn? {
        val turn = turnOf(junction.command) ?: return null
        val real = junction.alternatives.filterNot { (tags, _) -> trivial(tags) }
        if (real.isEmpty()) return null
        if (turn == Turn.STRAIGHT && real.none { (_, angle) -> abs(angle) <= STRAIGHT_AMBIGUITY_DEGREES }) return null
        return turn
    }

    /** A way that doesn't make a junction a choice: a social trail, a spur, a way you may not take, a sidewalk. */
    fun trivial(tags: String?): Boolean {
        if (tags.isNullOrBlank()) return false
        val kv = tags.split(' ').mapNotNull { part -> part.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
        if (kv["informal"] == "yes") return true
        if (kv["noexit"] == "yes") return true
        if (kv["trail_visibility"] in setOf("no", "horrible")) return true
        val footOk = kv["foot"] in setOf("yes", "designated", "permissive")
        if (kv["foot"] in setOf("no", "private", "use_sidepath")) return true
        if (!footOk && kv["access"] in setOf("no", "private")) return true
        if (kv["highway"] in setOf("construction", "proposed", "platform", "corridor", "elevator", "raceway", "bus_guideway")) return true
        if (kv["highway"] == "service" && kv["service"] in setOf("driveway", "parking_aisle", "drive-through")) return true
        if (kv["footway"] in setOf("sidewalk", "crossing", "access_aisle")) return true
        return false
    }
}

/**
 * Where the followed line was matched to the trail network and the cues found there (Session 20B).
 * [matched] are along-the-line intervals where the router's line kept to it; outside them a cue could be
 * missing, so none is given there.
 */
data class CuePlan(val cues: List<TurnCue>, val matched: List<ClosedFloatingPointRange<Double>>) {
    fun matchedAt(meters: Double): Boolean = matched.any { meters in it }

    /** Where matching resumes after [meters], if it does. */
    fun resumesAt(meters: Double): Double? = matched.filter { it.start > meters }.minOfOrNull { it.start }

    /** True if every point from [from] to [to] is in a matched interval. */
    fun covers(from: Double, to: Double): Boolean {
        var at = from
        for (r in matched.sortedBy { it.start }) {
            if (r.start > at + JOIN_TOLERANCE) continue
            if (r.endInclusive >= at) at = r.endInclusive
            if (at >= to) return true
        }
        return at >= to
    }

    /** The next cue ahead of [meters] that the hiker can be told about (the way there is matched). */
    fun next(meters: Double): TurnCue? = cues.firstOrNull { it.alongMeters > meters - PASSED_METERS }
        ?.takeIf { covers(meters, it.alongMeters) }

    /** Adds [more] (a newly matched stretch), keeping cues in order and one per junction. */
    fun plus(more: CuePlan): CuePlan {
        val all = (cues + more.cues).sortedBy { it.alongMeters }
        val unique = mutableListOf<TurnCue>()
        for (c in all) if (unique.none { abs(it.alongMeters - c.alongMeters) <= SAME_JUNCTION_METERS }) unique += c
        return CuePlan(unique, mergeRanges(matched + more.matched))
    }

    companion object {
        val EMPTY = CuePlan(emptyList(), emptyList())

        /** Cues this close along the line are the same junction (seen from overlapping stretches). */
        const val SAME_JUNCTION_METERS = 25.0

        /** A cue stays up until this far past it (GPS wobble at the junction). */
        const val PASSED_METERS = 10.0

        private const val JOIN_TOLERANCE = 1.0

        fun mergeRanges(ranges: List<ClosedFloatingPointRange<Double>>): List<ClosedFloatingPointRange<Double>> {
            val out = mutableListOf<ClosedFloatingPointRange<Double>>()
            for (r in ranges.sortedBy { it.start }) {
                val last = out.lastOrNull()
                if (last != null && r.start <= last.endInclusive + JOIN_TOLERANCE) {
                    out[out.lastIndex] = last.start..maxOf(last.endInclusive, r.endInclusive)
                } else {
                    out += r
                }
            }
            return out
        }
    }
}

/**
 * Matching a followed line to the trail network a stretch at a time (Session 20B): short overlapping
 * stretches, so the router has little room to take another way, and every junction falls well inside one
 * of them (the router gives no cue at a stretch's own ends).
 */
object CueMatching {
    const val STRETCH_METERS = 500.0
    const val OVERLAP_METERS = 120.0

    /** Cues this near a stretch's ends are left to the neighbouring stretch. */
    const val END_MARGIN_METERS = 45.0

    /** The routed stretch may stray this far from the line and still be the same way. */
    const val MAX_DEVIATION_METERS = 25.0

    /** Stretches covering [from] to [to] metres along a line [length] long. */
    fun stretches(from: Double, to: Double, length: Double): List<ClosedFloatingPointRange<Double>> {
        val out = mutableListOf<ClosedFloatingPointRange<Double>>()
        var a = from.coerceIn(0.0, length)
        val end = to.coerceIn(0.0, length)
        while (a < end) {
            val b = (a + STRETCH_METERS).coerceAtMost(length)
            out += a..b
            if (b >= end) break
            a = b - OVERLAP_METERS
        }
        return out
    }

    /**
     * True if the routed [routed] line is the same way as [slice]: never more than [MAX_DEVIATION_METERS]
     * from it, and not much longer (a detour round something).
     */
    fun follows(routed: List<GeoPoint>, slice: List<GeoPoint>): Boolean {
        if (routed.size < 2 || slice.size < 2) return false
        val drawn = slice.zipWithNext { a, b -> distanceMeters(a, b) }.sum()
        val length = routed.zipWithNext { a, b -> distanceMeters(a, b) }.sum()
        if (length > drawn * 1.2 + 40) return false
        // Both ways: the router's line keeps to the slice, and the slice to the router's line.
        return Sketches.follows(routed, slice, MAX_DEVIATION_METERS) && Sketches.follows(slice, routed, MAX_DEVIATION_METERS)
    }

    /** Points of the drawn line between its ends, this far apart, that hold the router to it. */
    const val VIA_SPACING_METERS = 120.0

    /** Points every [VIA_SPACING_METERS] along [slice], leaving its ends out (they're the route's own ends). */
    fun vias(slice: List<GeoPoint>): List<GeoPoint> {
        if (slice.size < 2) return emptyList()
        val along = DoubleArray(slice.size)
        for (i in 1 until slice.size) along[i] = along[i - 1] + distanceMeters(slice[i - 1], slice[i])
        val length = along.last()
        val out = mutableListOf<GeoPoint>()
        var m = VIA_SPACING_METERS
        while (m < length - VIA_SPACING_METERS / 2) {
            out += LineCoverage.pointAt(slice, along, m)
            m += VIA_SPACING_METERS
        }
        return out
    }

    /** The interval of a matched stretch [from]..[to] that its cues are trusted in. */
    fun trusted(from: Double, to: Double, length: Double): ClosedFloatingPointRange<Double> =
        (if (from <= 0.0) 0.0 else from + END_MARGIN_METERS)..(if (to >= length) length else to - END_MARGIN_METERS)
}

/** Something to tell the hiker as they go (Session 20B): spoken, shown and, with the screen off, woken for. */
sealed interface Announcement {
    /** A junction cue: [soon] some way before it, else as they reach it. */
    data class Junction(val cue: TurnCue, val meters: Double, val soon: Boolean) : Announcement

    /** A difficult section ahead. */
    data class Section(val warning: RouteWarning, val meters: Double) : Announcement

    /** A named waypoint reached (Session 23G): "Reached Cathedral Peak", or a historic stop with its date. */
    data class Waypoint(val point: NamedPoint) : Announcement
}

/**
 * When to announce cues and difficult sections (Session 20B): each junction once [SOON_METERS] before it
 * and again at [NOW_METERS]; each section once within [SECTION_METERS]. Nothing while off route: the cue is
 * for the line, and the off-route alert says what matters.
 */
class Announcer {
    private val done = HashSet<String>()

    fun update(
        along: Double,
        cue: TurnCue?,
        cueMeters: Double?,
        section: RouteWarning?,
        sectionMeters: Double?,
        offRoute: Boolean,
        /** A named waypoint the hiker is at, and how far along the line it is (Session 23G). */
        waypoint: NamedPoint? = null,
        waypointAlong: Double? = null,
    ): List<Announcement> {
        if (offRoute) return emptyList()
        val out = mutableListOf<Announcement>()
        if (waypoint != null && waypointAlong != null && done.add("w:${waypoint.name}:${waypointAlong.toLong()}")) {
            out += Announcement.Waypoint(waypoint)
        }
        if (cue != null && cueMeters != null && cueMeters >= -CuePlan.PASSED_METERS) {
            val key = "c:${cue.alongMeters.toLong()}"
            when {
                cueMeters <= NOW_METERS -> if (done.add("$key:now")) {
                    done += "$key:soon"
                    out += Announcement.Junction(cue, cueMeters.coerceAtLeast(0.0), soon = false)
                }
                cueMeters <= SOON_METERS -> if (done.add("$key:soon")) out += Announcement.Junction(cue, cueMeters, soon = true)
            }
        }
        if (section != null && sectionMeters != null && sectionMeters > 0 && sectionMeters <= SECTION_METERS) {
            if (done.add("s:${section.hazard}:${section.fromMeters.toLong()}")) out += Announcement.Section(section, sectionMeters)
        }
        return out
    }

    /** Should the screen be on now (battery-saving screen): a cue, a section or the line's end is near. */
    fun attention(cueMeters: Double?, sectionMeters: Double?, offRoute: Boolean): Boolean =
        offRoute || (cueMeters != null && cueMeters in -CuePlan.PASSED_METERS..SOON_METERS) ||
            (sectionMeters != null && sectionMeters in 0.0..SECTION_METERS)

    companion object {
        const val SOON_METERS = 150.0
        const val NOW_METERS = 25.0
        const val SECTION_METERS = 250.0
    }
}
