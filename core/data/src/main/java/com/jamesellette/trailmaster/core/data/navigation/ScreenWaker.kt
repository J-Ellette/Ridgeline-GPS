/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.navigation

import android.content.Context
import android.os.PowerManager
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The battery-saving screen (Session 20B): while navigating, the screen is let go dark on straight stretches,
 * and this turns it back on before a junction cue, a difficult section or an off-route alert. The phone's
 * lock still holds: it wakes to the lock screen with the cue's notification, or to the Record tab if it
 * wasn't locked. Android 14 and up let the user turn this off ("Turn screen on" special app access).
 */
@Singleton
class ScreenWaker @Inject constructor(@ApplicationContext private val context: Context) {
    fun wake(millis: Long = WAKE_MILLIS) {
        val power = context.getSystemService(PowerManager::class.java) ?: return
        if (power.isInteractive) return
        // The screen-waking wake lock levels are deprecated for keeping a screen on, not for this: turning it
        // on from the background is what ACQUIRE_CAUSES_WAKEUP is for.
        @Suppress("DEPRECATION")
        val lock = power.newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE,
            "Ridgeline:navigation-cue",
        )
        runCatching { lock.acquire(millis) }
    }

    private companion object {
        /** Long enough to read the cue; the screen then times out as usual. */
        const val WAKE_MILLIS = 15_000L
    }
}
