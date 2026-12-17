/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Duration
import java.time.Instant

/** A member's newest position as the server has it, with the phone's time of the fix. */
data class GroupPosition(val point: GeoPoint, val accuracyMeters: Float?, val recordedAt: Instant)

data class GroupMember(val id: String, val name: String, val joinedAt: Instant, val position: GroupPosition?)

/** Where the leader asked everyone to meet. */
data class RegroupPoint(val point: GeoPoint, val name: String?, val at: Instant)

/**
 * A group hike (Session X4) as a member sees it: the line, who's in it and each one's newest position.
 * [serverNow] is the server's clock when it was read, so ages don't depend on the phone's clock.
 */
data class GroupHike(
    val id: String,
    val inviteCode: String,
    val title: String,
    val route: List<GeoPoint>,
    val trailId: String?,
    val leaderId: String,
    val meId: String,
    val startsAt: Instant,
    val endsAt: Instant,
    val endedAt: Instant?,
    val regroup: RegroupPoint?,
    val members: List<GroupMember>,
    val serverNow: Instant,
) {
    val iLead: Boolean get() = leaderId == meId
    val ended: Boolean get() = endedAt != null
    fun open(now: Instant): Boolean = endedAt == null && now < endsAt
    fun member(id: String): GroupMember? = members.firstOrNull { it.id == id }
    val me: GroupMember? get() = member(meId)
}

/** One member's place in the group, for the list and the map. */
data class GroupStanding(
    val member: GroupMember,
    val isMe: Boolean,
    val isLeader: Boolean,
    /** How far along the line, or null with no position. */
    val alongMeters: Double?,
    val offRouteMeters: Double?,
    /** Positive: ahead of me along the line; negative: behind. Null for me, or with no position. */
    val fromMeMeters: Double?,
    /** How old the position is, or null with none. */
    val age: Duration?,
) {
    /** Not live: say how old it is, never pretend. */
    val stale: Boolean get() = age != null && age > GroupHikes.LIVE_FOR
    val offRoute: Boolean get() = (offRouteMeters ?: 0.0) > GroupHikes.OFF_ROUTE_METERS
}

/** Something to tell the hiker once. */
sealed interface GroupNotice {
    /** [name] (or the hiker, when [isMe]) is more than [gapMeters] behind the next person ahead. */
    data class FellBehind(val memberId: String, val name: String, val isMe: Boolean, val gapMeters: Double) : GroupNotice

    /** The leader dropped a regroup point. */
    data class Regroup(val point: RegroupPoint) : GroupNotice

    /** The hike ended (by the leader or its time); sharing has stopped. */
    data object Ended : GroupNotice
}

object GroupHikes {
    /** A position older than this shows its age as "last seen". */
    val LIVE_FOR: Duration = Duration.ofMinutes(5)

    /** Older than this, a position takes no part in "fallen behind". */
    val TOO_OLD: Duration = Duration.ofMinutes(15)

    /** Farther than this from the line, a member is "off the route" and not compared along it. */
    const val OFF_ROUTE_METERS = 300.0

    /** A gap this big to the next person ahead is "fallen behind"; it clears below [CAUGHT_UP_METERS]. */
    const val FALLEN_METERS = 800.0
    const val CAUGHT_UP_METERS = 500.0

    /** How long a group hike can be set to last, in hours. */
    val LENGTHS = listOf(4, 8, 12, 24, 48)
    const val MAX_MEMBERS = 20

    private const val LETTERS = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
    private val LINK = Regex("^https://share\\.ridgelinegps\\.com/g/([A-Za-z0-9-]{8,9})/?$")

    /** An invite code as typed or pasted ("abcd efgh", "ABCD-EFGH" or the whole link), or null if it isn't one. */
    fun code(input: String): String? {
        val text = input.trim()
        val raw = LINK.find(text)?.groupValues?.get(1) ?: text
        val code = raw.uppercase().filter { it.isLetterOrDigit() }
        return code.takeIf { it.length == 8 && it.all { c -> c in LETTERS } }
    }

    /** "ABCD-EFGH", as shown and said. */
    fun display(code: String): String = if (code.length == 8) code.substring(0, 4) + "-" + code.substring(4) else code

    fun link(code: String): String = "https://${ShareLinks.HOST}/g/${display(code)}"
}

/**
 * Works out where everyone is along the line, keeping one [LineTracker] per member so an out-and-back
 * or a loop that passes itself doesn't put someone on the wrong side. Fed the group each time it's read.
 */
class GroupStandings(route: List<GeoPoint>) {
    private val line = route.takeIf { it.size >= 2 }
    private val trackers = HashMap<String, LineTracker>()
    private val seen = HashMap<String, Instant>()
    private val matched = HashMap<String, LineTracker.Match>()

    fun of(hike: GroupHike): List<GroupStanding> {
        val byId = hike.members.associate { m ->
            val pos = m.position
            val match = if (pos == null || line == null) null else matchOf(m.id, pos)
            m.id to match
        }
        val myAlong = byId[hike.meId]?.takeIf { it.offMeters <= GroupHikes.OFF_ROUTE_METERS }?.alongMeters
        return hike.members.map { m ->
            val match = byId[m.id]
            val onRoute = match != null && match.offMeters <= GroupHikes.OFF_ROUTE_METERS
            GroupStanding(
                member = m,
                isMe = m.id == hike.meId,
                isLeader = m.id == hike.leaderId,
                alongMeters = match?.alongMeters,
                offRouteMeters = match?.offMeters,
                fromMeMeters = if (m.id == hike.meId || !onRoute || myAlong == null) null else match!!.alongMeters - myAlong,
                age = m.position?.let { Duration.between(it.recordedAt, hike.serverNow).coerceAtLeast(Duration.ZERO) },
            )
        }
    }

    private fun matchOf(id: String, pos: GroupPosition): LineTracker.Match {
        // The same fix again: keep the match (the tracker would move on from where it was).
        if (seen[id] == pos.recordedAt) matched[id]?.let { return it }
        val tracker = trackers.getOrPut(id) { LineTracker(line!!) }
        return tracker.update(pos.point).also {
            seen[id] = pos.recordedAt
            matched[id] = it
        }
    }
}

/**
 * Decides what to tell the hiker, once each: someone falling behind (until they've caught up again), a new
 * regroup point from the leader, and the hike ending. Kept for the life of the group on this phone.
 */
class GroupNoticeTracker {
    private val behind = HashSet<String>()
    private var regroupAt: Instant? = null
    private var endedTold = false
    private var first = true

    fun update(hike: GroupHike, standings: List<GroupStanding>): List<GroupNotice> {
        val out = mutableListOf<GroupNotice>()
        if (hike.ended) {
            if (!endedTold && !first) out += GroupNotice.Ended
            endedTold = true
            first = false
            return out
        }
        val regroup = hike.regroup
        // The leader made it; a regroup point that was already there when this phone joined isn't news.
        if (regroup != null && regroup.at != regroupAt && !hike.iLead && !first) out += GroupNotice.Regroup(regroup)
        regroupAt = regroup?.at

        val ranked = standings
            .filter { it.alongMeters != null && !it.offRoute && it.age != null && it.age <= GroupHikes.TOO_OLD }
            .sortedByDescending { it.alongMeters }
        val gaps = ranked.zipWithNext { ahead, next -> next.member.id to (ahead.alongMeters!! - next.alongMeters!!) }.toMap()
        for (s in ranked) {
            val gap = gaps[s.member.id] ?: 0.0
            val id = s.member.id
            if (id !in behind && gap > GroupHikes.FALLEN_METERS) {
                behind += id
                out += GroupNotice.FellBehind(id, s.member.name, s.isMe, gap)
            } else if (id in behind && gap < GroupHikes.CAUGHT_UP_METERS) {
                behind -= id
            }
        }
        // Someone who left or whose position went stale starts afresh.
        behind.retainAll(ranked.map { it.member.id }.toSet())
        first = false
        return out
    }
}
