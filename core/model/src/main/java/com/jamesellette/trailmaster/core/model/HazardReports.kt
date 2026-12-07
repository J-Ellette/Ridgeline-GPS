/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Duration
import java.time.Instant

/** The server's codes for [HazardType] (Session 23). */
val HazardType.code: String get() = name.lowercase()

fun hazardTypeOf(code: String?): HazardType = HazardType.entries.firstOrNull { it.code == code } ?: HazardType.OTHER

/** A report the hiker is about to send. */
data class HazardDraft(
    val type: HazardType?,
    val point: GeoPoint,
    val note: String = "",
    val lasts: Duration,
)

enum class HazardProblem { NO_TYPE, NOTE_TOO_LONG, TOO_LONG_LASTING, NOTE_NEEDED }

/** A hazard near a line: how far along it and how far off. */
data class HazardNear(val hazard: Hazard, val alongMeters: Double, val offMeters: Double)

/** The rules for hazard reports (Session 23); the server checks the same limits. */
object HazardReports {
    const val MAX_NOTE = 300

    /** The longest a report stays up; a hiker can say it's still there to keep it in view. */
    val MAX_LASTS: Duration = Duration.ofDays(30)

    /** How long each kind usually lasts, as the form's first choice. */
    fun defaultLasts(type: HazardType): Duration = when (type) {
        HazardType.WASHOUT, HazardType.CLOSURE, HazardType.BLOWDOWN -> Duration.ofDays(30)
        HazardType.SNOW -> Duration.ofDays(7)
        HazardType.BEAR_ACTIVITY -> Duration.ofDays(3)
        HazardType.WILDFIRE -> Duration.ofDays(2)
        HazardType.OTHER -> Duration.ofDays(7)
    }

    /** The choices the form offers for how long a report stays up. */
    val LASTS_CHOICES: List<Duration> = listOf(1L, 2L, 3L, 7L, 14L, 30L).map(Duration::ofDays)

    /** Hidden on the phone at once when this many more hikers say it's gone than say it's there. */
    const val CLEARED_MARGIN = 2

    /** Within this distance of a trail's line, a hazard is "on" the trail. */
    const val NEAR_TRAIL_METERS = 150.0

    fun problems(draft: HazardDraft): List<HazardProblem> = buildList {
        val note = draft.note.trim()
        if (draft.type == null) add(HazardProblem.NO_TYPE)
        // "Something else" needs a word on what it is.
        if (draft.type == HazardType.OTHER && note.isEmpty()) add(HazardProblem.NOTE_NEEDED)
        if (note.length > MAX_NOTE) add(HazardProblem.NOTE_TOO_LONG)
        if (draft.lasts > MAX_LASTS || draft.lasts <= Duration.ZERO) add(HazardProblem.TOO_LONG_LASTING)
    }

    /** Still showing: not expired, and not cleared by more hikers than confirmed it. */
    fun showing(hazard: Hazard, now: Instant): Boolean =
        hazard.expiresAt.isAfter(now) && hazard.clears - hazard.confirmations < CLEARED_MARGIN

    /** Hazards within [NEAR_TRAIL_METERS] of [line], in order along it. */
    fun along(line: List<GeoPoint>, hazards: List<Hazard>, now: Instant): List<HazardNear> {
        if (line.size < 2) return emptyList()
        return hazards.filter { showing(it, now) }
            .mapNotNull { h -> alongLine(line, h.point)?.takeIf { it.offMeters <= NEAR_TRAIL_METERS }?.let { HazardNear(h, it.alongMeters, it.offMeters) } }
            .sortedBy { it.alongMeters }
    }
}
