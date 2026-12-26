/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.navigation

import com.jamesellette.trailmaster.core.model.FollowTarget

/**
 * Where following should pick up again (Session E02). An expedition keeps how far along its route the hiker
 * was, so when following starts again (an app restart, a reboot, the next morning) the first position is
 * matched near there rather than wherever on the line is nearest: on an out-and-back the way back passes the
 * same ground as the way out.
 */
interface FollowResume {
    /** How far along [target]'s line to resume, or null to match from its start as usual. */
    suspend fun resumeAlong(target: FollowTarget): Double?

    /** Following has matched the hiker [alongMeters] along [target]'s line. Must return at once. */
    fun onAlong(target: FollowTarget, alongMeters: Double)
}
