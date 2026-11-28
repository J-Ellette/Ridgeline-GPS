package com.jamesellette.trailmaster

import android.app.Application
import dagger.hilt.android.HiltAndroidApp

@HiltAndroidApp
class TrailMasterApplication : Application() {
    override fun onCreate() {
        // Before super.onCreate() (where Hilt builds its graph) so start-up crashes are reported too.
        CrashReporting.init(this)
        super.onCreate()
    }
}
