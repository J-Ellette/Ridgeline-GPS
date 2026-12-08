/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.jamesellette.trailmaster.core.data.trails.TrailUpdateWorker
import com.jamesellette.trailmaster.core.data.usermaps.UserMaps
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class TrailMasterApplication : Application(), Configuration.Provider {
    // WorkManager builds workers (offline downloads) through Hilt, so they get their dependencies.
    @Inject lateinit var workerFactory: HiltWorkerFactory

    @Inject lateinit var userMaps: UserMaps

    @Inject lateinit var cloudSync: com.jamesellette.trailmaster.core.integration.sync.CloudSync

    @Inject lateinit var backups: com.jamesellette.trailmaster.core.data.backup.Backups

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    override fun onCreate() {
        // Before super.onCreate() (where Hilt builds its graph) so start-up crashes are reported too.
        CrashReporting.init(this)
        super.onCreate()
        // The user's MBTiles maps join the layer list before any screen reads the saved layer choice.
        userMaps.load()
        // Session 22B: downloaded states' trail files update themselves, daily on Wi-Fi.
        TrailUpdateWorker.schedule(this)
        // Session 23E: the automatic backup's schedule, and a sync soon after start when it's on.
        com.jamesellette.trailmaster.core.data.backup.BackupWorker.schedule(this, backups.state.value.every)
        cloudSync.onAppStart()
    }
}
