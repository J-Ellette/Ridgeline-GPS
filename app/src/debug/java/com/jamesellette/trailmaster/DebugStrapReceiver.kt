/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.jamesellette.trailmaster.core.data.sensors.HeartRateStrap
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Debug builds only: drives the pretend heart-rate strap from adb, since the emulator has no Bluetooth
 * peripherals. "advertise" shows it when scanning; "bpm" sends a reading (with "contact" false for a
 * strap that's slipped off the skin).
 *
 *     adb shell am broadcast -n com.jamesellette.trailmaster.debug/com.jamesellette.trailmaster.DebugStrapReceiver --ez advertise true
 *     adb shell am broadcast -n com.jamesellette.trailmaster.debug/com.jamesellette.trailmaster.DebugStrapReceiver --ei bpm 128
 */
@AndroidEntryPoint
class DebugStrapReceiver : BroadcastReceiver() {
    @Inject lateinit var strap: HeartRateStrap

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.hasExtra("advertise")) strap.debugAdvertise(intent.getBooleanExtra("advertise", true))
        if (intent.hasExtra("bpm")) strap.debugReading(intent.getIntExtra("bpm", 0), intent.getBooleanExtra("contact", true))
    }
}
