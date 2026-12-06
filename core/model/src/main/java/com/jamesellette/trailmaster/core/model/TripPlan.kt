/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * A trip plan (Session 22): where the hiker is going, when they'll be back and what their trusted
 * contact should do if they aren't. Free; the live track on the same shared page is Pro.
 */
data class TripPlanDraft(
    val hikerName: String,
    val title: String,
    val trailheadName: String?,
    val trailhead: GeoPoint,
    /** The planned line, thinned to at most [TripPlans.MAX_ROUTE_POINTS]; empty when there's no route. */
    val route: List<GeoPoint>,
    /** The place's zone ("America/Denver"), so times read the same for the hiker and the contact. */
    val timeZone: String,
    val startsAt: Instant,
    val returnBy: Instant,
    /** How long after [returnBy] the contact is emailed if there's no check-in. */
    val alertAfterMinutes: Int,
    val contactName: String,
    /** Without one, nobody is emailed: the plan is only shared by the hiker's own message. */
    val contactEmail: String?,
    val instructions: String?,
    val live: Boolean,
)

enum class TripPlanStatus { PLANNED, BACK, CANCELLED }

data class TripPlan(
    val id: String,
    val linkToken: String,
    val draft: TripPlanDraft,
    val status: TripPlanStatus,
    val backAt: Instant?,
    /** When the overdue email was queued; null while it hasn't been. */
    val alertQueuedAt: Instant?,
    val createdAt: Instant,
) {
    val live: Boolean get() = draft.live
    val alertAt: Instant get() = draft.returnBy.plus(Duration.ofMinutes(draft.alertAfterMinutes.toLong()))

    /** Still worth showing on the phone: open, or closed in the last day. */
    fun isCurrent(now: Instant): Boolean = when (status) {
        TripPlanStatus.PLANNED -> now.isBefore(draft.returnBy.plus(TripPlans.KEPT_AFTER_RETURN))
        TripPlanStatus.BACK -> backAt?.let { now.isBefore(it.plus(Duration.ofDays(1))) } ?: false
        TripPlanStatus.CANCELLED -> false
    }

    /** Positions are sent only while the plan is out and live, and never long after the return time. */
    fun sendsPositions(now: Instant): Boolean =
        status == TripPlanStatus.PLANNED && live && now.isBefore(draft.returnBy.plus(TripPlans.LIVE_AFTER_RETURN))
}

/** What's wrong with a draft, in the order the form shows its fields. */
enum class TripPlanProblem {
    NAME_MISSING, NAME_TOO_LONG, TITLE_MISSING, TITLE_TOO_LONG, RETURN_BEFORE_START, RETURN_PASSED, TOO_LONG,
    CONTACT_MISSING, CONTACT_TOO_LONG, EMAIL_INVALID, INSTRUCTIONS_TOO_LONG, ROUTE_TOO_LONG,
}

object TripPlans {
    const val MAX_ROUTE_POINTS = 5000
    const val MAX_NAME = 80
    const val MAX_TITLE = 120
    const val MAX_INSTRUCTIONS = 2000
    const val SHARE_BASE = "https://share.ridgelinegps.com/p/"
    val MAX_LENGTH: Duration = Duration.ofDays(30)

    /** The server deletes a plan 7 days after its return time. */
    val KEPT_AFTER_RETURN: Duration = Duration.ofDays(7)

    /** A forgotten live track stops by itself this long after the return time. */
    val LIVE_AFTER_RETURN: Duration = Duration.ofHours(12)

    /** The grace choices the form offers, in minutes. */
    val GRACE_CHOICES = listOf(0, 30, 60, 120, 240)

    private val EMAIL = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")

    /** The same checks the database makes, so the form can say what's wrong before sending. */
    fun problems(draft: TripPlanDraft, now: Instant): List<TripPlanProblem> = buildList {
        val name = draft.hikerName.trim()
        if (name.isEmpty()) add(TripPlanProblem.NAME_MISSING) else if (name.length > MAX_NAME) add(TripPlanProblem.NAME_TOO_LONG)
        val title = draft.title.trim()
        if (title.isEmpty()) add(TripPlanProblem.TITLE_MISSING) else if (title.length > MAX_TITLE) add(TripPlanProblem.TITLE_TOO_LONG)
        if (!draft.returnBy.isAfter(draft.startsAt)) add(TripPlanProblem.RETURN_BEFORE_START)
        else if (!draft.returnBy.isAfter(now)) add(TripPlanProblem.RETURN_PASSED)
        if (!draft.returnBy.isBefore(draft.startsAt.plus(MAX_LENGTH))) add(TripPlanProblem.TOO_LONG)
        val contact = draft.contactName.trim()
        if (contact.isEmpty()) add(TripPlanProblem.CONTACT_MISSING) else if (contact.length > MAX_NAME) add(TripPlanProblem.CONTACT_TOO_LONG)
        draft.contactEmail?.trim()?.takeIf { it.isNotEmpty() }?.let { if (it.length > 254 || !EMAIL.matches(it)) add(TripPlanProblem.EMAIL_INVALID) }
        if ((draft.instructions?.trim()?.length ?: 0) > MAX_INSTRUCTIONS) add(TripPlanProblem.INSTRUCTIONS_TOO_LONG)
        if (draft.route.size > MAX_ROUTE_POINTS) add(TripPlanProblem.ROUTE_TOO_LONG)
    }

    /** The draft as it's sent: trimmed, blanks as nulls, the route thinned to fit. */
    fun cleaned(draft: TripPlanDraft): TripPlanDraft = draft.copy(
        hikerName = draft.hikerName.trim(),
        title = draft.title.trim(),
        trailheadName = draft.trailheadName?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_TITLE),
        route = thin(draft.route),
        contactName = draft.contactName.trim(),
        contactEmail = draft.contactEmail?.trim()?.takeIf { it.isNotEmpty() },
        instructions = draft.instructions?.trim()?.takeIf { it.isNotEmpty() },
    )

    /** A route small enough to send: simplified harder until it's within [MAX_ROUTE_POINTS]. */
    fun thin(route: List<GeoPoint>, max: Int = MAX_ROUTE_POINTS): List<GeoPoint> {
        if (route.size <= max) return route
        var tolerance = 5.0
        var thinned = Sketches.simplify(route, tolerance)
        while (thinned.size > max) {
            tolerance *= 2
            thinned = Sketches.simplify(route, tolerance)
        }
        return thinned
    }

    fun shareUrl(linkToken: String): String = SHARE_BASE + linkToken

    /**
     * The message the hiker sends from the share sheet. It carries the essentials as plain text, so they
     * reach the contact even if the link's page can't be opened.
     */
    fun shareMessage(plan: TripPlan, locale: Locale = Locale.getDefault()): String {
        val d = plan.draft
        val zone = runCatching { ZoneId.of(d.timeZone) }.getOrDefault(ZoneId.of("UTC"))
        val time = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(locale).withZone(zone)
        val zoneName = DateTimeFormatter.ofPattern("zzz", locale).withZone(zone)
        fun at(instant: Instant) = "${time.format(instant)} ${zoneName.format(instant)}"
        val th = d.trailhead
        val lines = buildList {
            add("Trip plan: ${d.title}")
            add("${d.hikerName} starts ${at(d.startsAt)} and plans to be back by ${at(d.returnBy)}.")
            add("Trailhead: ${d.trailheadName?.let { "$it, " } ?: ""}${"%.5f".format(Locale.US, th.latitude)}, ${"%.5f".format(Locale.US, th.longitude)}")
            add("Map, route${if (d.live) ", live location" else ""} and updates: ${shareUrl(plan.linkToken)}")
            if (d.contactEmail != null) {
                add(
                    "If ${d.hikerName} hasn't checked in by ${at(plan.alertAt)}, you'll get an email from Ridgeline GPS.",
                )
            }
            d.instructions?.let { add("If I'm not back: $it") }
            add("Ridgeline GPS isn't a rescue service. In an emergency call 911.")
        }
        return lines.joinToString("\n\n")
    }
}
