/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupHikeTest {
    // 5 km due north; 0.001° of latitude is about 111 m.
    private val line = (0..45).map { GeoPoint(39.3 + it * 0.001, -105.1) }
    private var now = Instant.parse("2026-12-16T18:00:00Z")

    private fun at(meters: Double, ago: Long = 0, east: Double = 0.0) =
        GroupPosition(GeoPoint(39.3 + meters / 111_195.0, -105.1 + east / 86_000.0), 5f, now.minusSeconds(ago))

    private fun hike(vararg members: Pair<String, GroupPosition?>, regroup: RegroupPoint? = null, ended: Instant? = null, me: String = "me") =
        GroupHike(
            id = "g", inviteCode = "ABCDEFGH", title = "Devils Head", route = line, trailId = null,
            leaderId = "lead", meId = me, startsAt = now.minusSeconds(3600), endsAt = now.plusSeconds(3600 * 7),
            endedAt = ended, regroup = regroup,
            members = members.map { (id, p) -> GroupMember(id, id.replaceFirstChar { it.uppercase() }, now.minusSeconds(3600), p) },
            serverNow = now,
        )

    @Test fun readsInviteCodesHoweverTheyAreTyped() {
        assertEquals("ABCDEFGH", GroupHikes.code("abcd-efgh"))
        assertEquals("ABCDEFGH", GroupHikes.code(" ABCD EFGH "))
        assertEquals("ABCD2345", GroupHikes.code("https://share.ridgelinegps.com/g/ABCD-2345"))
        assertNull(GroupHikes.code("ABCD-EFG"))
        assertNull("no zero", GroupHikes.code("ABCD-EFG0"))
        assertNull("no I", GroupHikes.code("ABCDEFGI"))
        assertEquals("ABCD-EFGH", GroupHikes.display("ABCDEFGH"))
        assertEquals("https://share.ridgelinegps.com/g/ABCD-EFGH", GroupHikes.link("ABCDEFGH"))
    }

    @Test fun standingsAreAlongTheLineFromMe() {
        val s = GroupStandings(line).of(hike("me" to at(1000.0), "lead" to at(2500.0), "sam" to at(400.0, ago = 600), "off" to at(1500.0, east = 900.0), "new" to null))
        val by = s.associateBy { it.member.id }
        assertTrue(by.getValue("me").isMe)
        assertNull(by.getValue("me").fromMeMeters)
        assertEquals(1500.0, by.getValue("lead").fromMeMeters!!, 15.0)
        assertTrue(by.getValue("lead").isLeader)
        assertEquals(-600.0, by.getValue("sam").fromMeMeters!!, 15.0)
        assertTrue(by.getValue("sam").stale)
        assertEquals(Duration.ofMinutes(10), by.getValue("sam").age)
        assertTrue(by.getValue("off").offRoute)
        assertNull(by.getValue("off").fromMeMeters)
        assertNull(by.getValue("new").alongMeters)
        assertNull(by.getValue("new").age)
        assertFalse(by.getValue("new").stale)
    }

    @Test fun fallingBehindIsToldOnceUntilCaughtUp() {
        val standings = GroupStandings(line)
        val notices = GroupNoticeTracker()
        fun step(me: Double, lead: Double, sam: Double, samAgo: Long = 0): List<GroupNotice> {
            now = now.plusSeconds(60)
            val h = hike("me" to at(me), "lead" to at(lead), "sam" to at(sam, ago = samAgo))
            return notices.update(h, standings.of(h))
        }
        assertEquals(emptyList<GroupNotice>(), step(1000.0, 1200.0, 900.0))
        val fell = step(1500.0, 1700.0, 600.0).single() as GroupNotice.FellBehind
        assertEquals("sam", fell.memberId)
        assertFalse(fell.isMe)
        assertEquals(900.0, fell.gapMeters, 20.0)
        assertEquals("once", emptyList<GroupNotice>(), step(1600.0, 1800.0, 650.0))
        assertEquals("650 m behind: not caught up yet", emptyList<GroupNotice>(), step(1600.0, 1800.0, 950.0))
        assertEquals("caught up", emptyList<GroupNotice>(), step(1600.0, 1800.0, 1200.0))
        assertTrue("again", step(2600.0, 2800.0, 1250.0).single() is GroupNotice.FellBehind)
        // My own falling behind is told as mine.
        val mine = step(1300.0, 2800.0, 2700.0).filterIsInstance<GroupNotice.FellBehind>().single()
        assertTrue(mine.isMe)
    }

    @Test fun anOldPositionTakesNoPartInFallingBehind() {
        val standings = GroupStandings(line)
        val notices = GroupNoticeTracker()
        val h = hike("me" to at(2000.0), "sam" to at(500.0, ago = 20 * 60))
        assertEquals(emptyList<GroupNotice>(), notices.update(h, standings.of(h)))
    }

    @Test fun aNewRegroupPointAndTheEndAreToldOnce() {
        val standings = GroupStandings(line)
        val notices = GroupNoticeTracker()
        val old = RegroupPoint(GeoPoint(39.31, -105.1), "Saddle", now.minusSeconds(600))
        val first = hike("me" to at(100.0), regroup = old)
        assertEquals("already there when I joined", emptyList<GroupNotice>(), notices.update(first, standings.of(first)))
        val newer = RegroupPoint(GeoPoint(39.32, -105.1), null, now)
        val second = hike("me" to at(150.0), regroup = newer)
        assertEquals(listOf(GroupNotice.Regroup(newer)), notices.update(second, standings.of(second)))
        assertEquals(emptyList<GroupNotice>(), notices.update(second, standings.of(second)))
        val over = hike("me" to null, ended = now)
        assertEquals(listOf(GroupNotice.Ended), notices.update(over, standings.of(over)))
        assertEquals(emptyList<GroupNotice>(), notices.update(over, standings.of(over)))
    }

    @Test fun theLeaderIsntToldOfTheirOwnRegroupPoint() {
        val notices = GroupNoticeTracker()
        val standings = GroupStandings(line)
        val h1 = hike("lead" to at(100.0), me = "lead")
        notices.update(h1, standings.of(h1))
        val h2 = hike("lead" to at(100.0), regroup = RegroupPoint(GeoPoint(39.31, -105.1), null, now), me = "lead")
        assertEquals(emptyList<GroupNotice>(), notices.update(h2, standings.of(h2)))
    }

    @Test fun anOutAndBackKeepsEachOneOnTheirOwnLeg() {
        val outAndBack = line + line.reversed().drop(1)
        val standings = GroupStandings(outAndBack)
        // Sam reached the far end and is coming back past the 4.7 km point, a minute later.
        val h1 = hike("me" to at(1800.0), "sam" to at(4950.0))
        standings.of(h1)
        now = now.plusSeconds(60)
        val h2 = hike("me" to at(1900.0), "sam" to at(4700.0))
        val sam = standings.of(h2).first { it.member.id == "sam" }
        assertTrue("Sam is on the way back", sam.alongMeters!! > 5000.0)
        assertEquals(5300.0 - 1900.0, sam.fromMeMeters!!, 30.0)
    }
}
