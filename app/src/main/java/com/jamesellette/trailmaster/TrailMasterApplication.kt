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
import kotlinx.coroutines.launch

@HiltAndroidApp
class TrailMasterApplication : Application(), Configuration.Provider {
    // WorkManager builds workers (offline downloads) through Hilt, so they get their dependencies.
    @Inject lateinit var workerFactory: HiltWorkerFactory

    @Inject lateinit var userMaps: UserMaps

    @Inject lateinit var cloudSync: com.jamesellette.trailmaster.core.integration.sync.CloudSync

    @Inject lateinit var backups: com.jamesellette.trailmaster.core.data.backup.Backups

    /** Session W3: hike photos kept with the account (Pro). */
    @Inject lateinit var photoBackup: com.jamesellette.trailmaster.core.integration.sync.PhotoBackup

    /** Session 23F: notices of hazards on Wishlist trails and ahead on a followed line. */
    @Inject lateinit var hazardNotices: com.jamesellette.trailmaster.core.integration.locator.HazardNotices

    /** Session D03: Guardian, alerts for where you are (hourly, when on). */
    @Inject lateinit var guardian: com.jamesellette.trailmaster.core.guardian.GuardianWatch

    /** Session 23G: photos of deleted hikes are cleared away. */
    @Inject lateinit var hikePhotos: com.jamesellette.trailmaster.core.data.story.HikePhotos

    /** Session 24: the watch app. */
    @Inject lateinit var watchLink: com.jamesellette.trailmaster.core.integration.watch.WatchLink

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
        photoBackup.onAppStart()
        hazardNotices.start()
        guardian.start()
        watchLink.start(this)
        // Session 23G: hikes not yet counted towards trail completion (older ones, imported files), and
        // the photos of hikes deleted since.
        com.jamesellette.trailmaster.core.data.story.TrailProgressWorker.enqueue(this)
        applicationScope.launch { runCatching { hikePhotos.cleanUp() } }
    }

    /** Start-up work that outlives any screen; a failure in one job doesn't cancel the others. */
    private val applicationScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO,
    )
}
