/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration.watch

import com.jamesellette.trailmaster.core.model.UnitSystem
import com.jamesellette.trailmaster.core.watch.WatchPicture
import com.jamesellette.trailmaster.core.watch.WatchPictureAsk

/**
 * Draws the Outdoors map for the watch (Session 24F). The map's renderer lives with the map screens
 * (`:feature:map`), which binds this; [WatchLink] only asks it.
 */
interface WatchMapPainter {
    /** The Outdoors map around [ask], with contours in [units]; never throws. */
    suspend fun paint(ask: WatchPictureAsk, units: UnitSystem): WatchPicture
}
