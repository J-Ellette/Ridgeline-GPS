/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration.health

import java.time.LocalDate

/** Whether an app is known to share something through Health Connect. */
enum class Support { YES, NO, NOT_CONFIRMED }

/**
 * What another fitness app shares through Health Connect (Session 19A): whether its workouts, a
 * watch's heart rate, steps and routes reach us, and whether it takes in our hikes. Only what the
 * app's maker (or Google, for its own apps) has published counts as YES; reports from elsewhere are
 * NOT_CONFIRMED. Apps change this often: [CHECKED] says when it was last looked at.
 */
data class HealthApp(
    val name: String,
    val workouts: Support,
    val heartRate: Support,
    val steps: Support,
    val routes: Support,
    /** Reads workouts other apps write, so our hikes show in it. */
    val readsOurHikes: Support,
    val source: String,
)

object HealthCompatibility {
    val CHECKED: LocalDate = LocalDate.of(2026, 12, 4)

    val APPS: List<HealthApp> = listOf(
        // Samsung's developer FAQ: syncs both ways; exercise, heart rate and steps are listed. Routes aren't.
        HealthApp("Samsung Health", Support.YES, Support.YES, Support.YES, Support.NOT_CONFIRMED, Support.YES, "https://developer.samsung.com/health/health-connect-faq.html"),
        // Google's help page lists exercise (with routes), heart rate and steps as read and written.
        HealthApp("Fitbit (Google Health)", Support.YES, Support.YES, Support.YES, Support.YES, Support.YES, "https://support.google.com/fitbit/answer/14506680"),
        // Garmin writes to Health Connect but never reads from it (news and support reports; no Garmin data-type list found).
        HealthApp("Garmin Connect", Support.YES, Support.YES, Support.YES, Support.NOT_CONFIRMED, Support.NO, "https://www.androidpolice.com/garmin-data-sharing-google-health-connect-details/"),
        HealthApp("COROS", Support.NOT_CONFIRMED, Support.NOT_CONFIRMED, Support.NOT_CONFIRMED, Support.NOT_CONFIRMED, Support.NOT_CONFIRMED, ""),
        HealthApp("Suunto", Support.NOT_CONFIRMED, Support.NOT_CONFIRMED, Support.NOT_CONFIRMED, Support.NOT_CONFIRMED, Support.NOT_CONFIRMED, ""),
        HealthApp("Polar Flow", Support.NOT_CONFIRMED, Support.NOT_CONFIRMED, Support.NOT_CONFIRMED, Support.NOT_CONFIRMED, Support.NOT_CONFIRMED, ""),
        HealthApp("Zepp (Amazfit)", Support.NOT_CONFIRMED, Support.NOT_CONFIRMED, Support.NOT_CONFIRMED, Support.NOT_CONFIRMED, Support.NOT_CONFIRMED, ""),
        HealthApp("WHOOP", Support.NOT_CONFIRMED, Support.NOT_CONFIRMED, Support.NOT_CONFIRMED, Support.NOT_CONFIRMED, Support.NOT_CONFIRMED, ""),
        HealthApp("MyFitnessPal", Support.NOT_CONFIRMED, Support.NOT_CONFIRMED, Support.NOT_CONFIRMED, Support.NOT_CONFIRMED, Support.NOT_CONFIRMED, ""),
    )
}
