/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.planner

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.YearMonth
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Generate a Hike on Free (owner, Dec 12): [FREE_PER_MONTH] a calendar month; Pro has no limit. A visit to
 * the screen counts once, when its first loop is made: "Try another" and new lengths in the same visit are
 * free. Counted on the phone.
 */
object GenerateLimit {
    const val FREE_PER_MONTH = 3

    /** How many were used in [now]'s month, from what was stored. */
    fun used(storedMonth: String?, storedCount: Int, now: YearMonth): Int =
        if (storedMonth == now.toString()) storedCount.coerceAtLeast(0) else 0

    fun left(used: Int): Int = (FREE_PER_MONTH - used).coerceAtLeast(0)
}

/** Where the month's count is kept. */
@Singleton
class GenerateAllowance @Inject constructor(@param:ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("generate_hike", Context.MODE_PRIVATE)

    fun used(now: YearMonth = YearMonth.now()): Int = GenerateLimit.used(prefs.getString(MONTH, null), prefs.getInt(COUNT, 0), now)

    /** Counts one; returns how many are used this month. */
    fun take(now: YearMonth = YearMonth.now()): Int {
        val used = used(now) + 1
        prefs.edit { putString(MONTH, now.toString()).putInt(COUNT, used) }
        return used
    }

    private companion object {
        const val MONTH = "month"
        const val COUNT = "count"
    }
}
