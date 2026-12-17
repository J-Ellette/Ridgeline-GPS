/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration.di

import com.jamesellette.trailmaster.core.integration.IntegrationProvider
import com.jamesellette.trailmaster.core.integration.KeystoreSecretBox
import com.jamesellette.trailmaster.core.integration.SecretBox
import com.jamesellette.trailmaster.core.integration.SyncScheduler
import com.jamesellette.trailmaster.core.integration.WorkManagerSyncScheduler
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import dagger.multibindings.Multibinds

/**
 * Connected apps. Each provider is added to the set here; [com.jamesellette.trailmaster.core.integration.Providers]
 * keeps out of release builds any whose terms haven't been checked, and any marked debug-only.
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class IntegrationModule {
    @Multibinds
    abstract fun providers(): Set<IntegrationProvider>

    // Session 19A: Health Connect imports, and sending each finished hike there.
    @Binds
    @IntoSet
    abstract fun healthConnect(provider: com.jamesellette.trailmaster.core.integration.health.HealthConnectProvider): IntegrationProvider

    @Binds
    @IntoSet
    abstract fun healthConnectOnFinish(
        listener: com.jamesellette.trailmaster.core.integration.health.HealthConnectOnFinish,
    ): com.jamesellette.trailmaster.core.data.recording.RecordingFinishedListener

    // Session 19B: Strava (offered only in builds with a Strava client ID), and queueing each finished hike for it.
    @Binds
    @IntoSet
    abstract fun strava(provider: com.jamesellette.trailmaster.core.integration.strava.StravaProvider): IntegrationProvider

    @Binds
    @IntoSet
    abstract fun sendOnFinish(
        listener: com.jamesellette.trailmaster.core.integration.SendOnFinish,
    ): com.jamesellette.trailmaster.core.data.recording.RecordingFinishedListener

    @Binds
    abstract fun scheduler(scheduler: WorkManagerSyncScheduler): SyncScheduler

    // Session 22: the live track sends some of each recording's kept points while a live trip plan is out.
    @Binds
    @IntoSet
    abstract fun liveTrack(
        sender: com.jamesellette.trailmaster.core.integration.locator.LiveTrackSender,
    ): com.jamesellette.trailmaster.core.data.recording.KeptPointListener

    // Session X4: while recording in a group hike, the newest position goes to the group once a minute.
    @Binds
    @IntoSet
    abstract fun groupHike(
        sync: com.jamesellette.trailmaster.core.integration.locator.GroupHikeSync,
    ): com.jamesellette.trailmaster.core.data.recording.KeptPointListener

    // Session 23H: Pro is the account's plan, as the server records it.
    @Binds
    @javax.inject.Singleton
    abstract fun entitlements(
        impl: com.jamesellette.trailmaster.core.integration.locator.AccountEntitlements,
    ): com.jamesellette.trailmaster.core.data.repository.EntitlementRepository

    @Binds
    abstract fun liveUploads(
        scheduler: com.jamesellette.trailmaster.core.integration.locator.WorkManagerLiveUploadScheduler,
    ): com.jamesellette.trailmaster.core.integration.locator.LiveUploadScheduler

    companion object {
        @Provides
        fun secretBox(): SecretBox = KeystoreSecretBox()
    }
}
