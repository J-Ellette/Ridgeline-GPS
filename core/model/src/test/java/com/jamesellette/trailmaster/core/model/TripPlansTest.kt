/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Duration
import java.time.Instant
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TripPlansTest {
    private val now = Instant.parse("2026-12-06T16:00:00Z")
    private val draft = TripPlanDraft(
        hikerName = "Sam", title = "Mesa Trail to Bear Peak", trailheadName = "Chautauqua Trailhead",
        trailhead = GeoPoint(39.999, -105.2935), route = emptyList(), timeZone = "America/Denver",
        startsAt = now, returnBy = Instant.parse("2026-12-07T01:30:00Z"), alertAfterMinutes = 60,
        contactName = "Alex", contactEmail = "alex@example.com", instructions = "Call Boulder County Sheriff.", live = false,
    )
    private val plan = TripPlan("p1", "AbCdEfGhIjKlMnOpQrStUv-_", draft, TripPlanStatus.PLANNED, null, null, now)

    @Test
    fun `a good draft has no problems`() {
        assertEquals(emptyList<TripPlanProblem>(), TripPlans.problems(draft, now))
        assertEquals(emptyList<TripPlanProblem>(), TripPlans.problems(draft.copy(contactEmail = " "), now))
    }

    @Test
    fun `the database's checks are made first`() {
        val bad = draft.copy(
            hikerName = " ", title = "x".repeat(121), returnBy = now.minusSeconds(60),
            contactName = "", contactEmail = "alex@", instructions = "y".repeat(2001),
        )
        assertEquals(
            listOf(
                TripPlanProblem.NAME_MISSING, TripPlanProblem.TITLE_TOO_LONG, TripPlanProblem.RETURN_BEFORE_START,
                TripPlanProblem.CONTACT_MISSING, TripPlanProblem.EMAIL_INVALID, TripPlanProblem.INSTRUCTIONS_TOO_LONG,
            ),
            TripPlans.problems(bad, now),
        )
        assertEquals(listOf(TripPlanProblem.RETURN_PASSED), TripPlans.problems(draft.copy(startsAt = now.minusSeconds(7200), returnBy = now.minusSeconds(60)), now))
        assertEquals(listOf(TripPlanProblem.TOO_LONG), TripPlans.problems(draft.copy(returnBy = now.plus(Duration.ofDays(30))), now))
    }

    @Test
    fun `long routes are thinned to fit`() {
        val wiggly = (0 until 12_000).map { i -> GeoPoint(39.0 + i * 0.00001, -105.0 + (if (i % 2 == 0) 0.0 else 0.0002)) }
        val thinned = TripPlans.thin(wiggly)
        assertTrue(thinned.size in 2..TripPlans.MAX_ROUTE_POINTS)
        assertEquals(wiggly.first(), thinned.first())
        assertEquals(wiggly.last(), thinned.last())
        val short = wiggly.take(10)
        assertEquals(short, TripPlans.thin(short))
    }

    @Test
    fun `cleaning trims and blanks become nulls`() {
        val clean = TripPlans.cleaned(draft.copy(hikerName = " Sam ", trailheadName = " ", contactEmail = "", instructions = "  "))
        assertEquals("Sam", clean.hikerName)
        assertEquals(null, clean.trailheadName)
        assertEquals(null, clean.contactEmail)
        assertEquals(null, clean.instructions)
    }

    @Test
    fun `the share message carries the essentials in the plan's time zone`() {
        val text = TripPlans.shareMessage(plan, Locale.US)
        assertTrue(text, text.startsWith("Trip plan: Mesa Trail to Bear Peak"))
        assertTrue(text, text.contains("plans to be back by Dec 6, 2026, 6:30 PM MST"))
        assertTrue(text, text.contains("Trailhead: Chautauqua Trailhead, 39.99900, -105.29350"))
        assertTrue(text, text.contains("https://share.ridgelinegps.com/p/AbCdEfGhIjKlMnOpQrStUv-_"))
        assertTrue(text, text.contains("hasn't checked in by Dec 6, 2026, 7:30 PM MST, you'll get an email"))
        assertTrue(text, text.contains("If I'm not back: Call Boulder County Sheriff."))
        assertTrue(text, text.contains("isn't a rescue service"))
        assertFalse(text, text.contains("live location"))
        val noEmail = TripPlans.shareMessage(plan.copy(draft = draft.copy(contactEmail = null, live = true)), Locale.US)
        assertFalse(noEmail.contains("you'll get an email"))
        assertTrue(noEmail.contains("Map, route, live location and updates"))
    }

    @Test
    fun `positions are sent only while a live plan is out`() {
        val live = plan.copy(draft = draft.copy(live = true))
        assertTrue(live.sendsPositions(now))
        assertTrue(live.sendsPositions(draft.returnBy.plus(Duration.ofHours(11))))
        assertFalse(live.sendsPositions(draft.returnBy.plus(Duration.ofHours(12))))
        assertFalse(plan.sendsPositions(now))
        assertFalse(live.copy(status = TripPlanStatus.BACK).sendsPositions(now))
    }

    @Test
    fun `a plan stays on the phone while it matters`() {
        assertTrue(plan.isCurrent(now))
        assertFalse(plan.isCurrent(draft.returnBy.plus(Duration.ofDays(7))))
        val back = plan.copy(status = TripPlanStatus.BACK, backAt = now)
        assertTrue(back.isCurrent(now.plus(Duration.ofHours(23))))
        assertFalse(back.isCurrent(now.plus(Duration.ofHours(25))))
        assertFalse(plan.copy(status = TripPlanStatus.CANCELLED).isCurrent(now))
        assertEquals(Instant.parse("2026-12-07T02:30:00Z"), plan.alertAt)
    }
}
