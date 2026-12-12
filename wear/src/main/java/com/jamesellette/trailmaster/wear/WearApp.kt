/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.wear

import android.app.Application
import android.content.Context

/** The Wear OS app (Session 24). Small enough to do without Hilt: its few shared objects live here. */
class WearApp : Application() {
    val alerts by lazy { WatchAlerts(this) }
    val phone by lazy { PhoneLink(this).also { link -> link.onChange = { before, after -> glances.changed(before, after) } } }
    val glances by lazy { Glances(this) }
}

val Context.wearApp: WearApp get() = applicationContext as WearApp
