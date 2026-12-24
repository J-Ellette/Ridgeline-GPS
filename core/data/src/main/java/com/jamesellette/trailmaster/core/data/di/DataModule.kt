/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.di

import com.jamesellette.trailmaster.core.data.repository.HazardRepository
import com.jamesellette.trailmaster.core.data.repository.LongDistanceRepository
import com.jamesellette.trailmaster.core.data.library.LibraryRepository
import com.jamesellette.trailmaster.core.data.library.RoomLibraryRepository
import com.jamesellette.trailmaster.core.data.repository.RoomLongDistanceRepository
import com.jamesellette.trailmaster.core.data.repository.OfflineRegionRepository
import com.jamesellette.trailmaster.core.data.repository.PoiRepository
import com.jamesellette.trailmaster.core.data.repository.RecordingRepository
import com.jamesellette.trailmaster.core.data.repository.RoomHazardRepository
import com.jamesellette.trailmaster.core.data.offline.RoomOfflineRegionRepository
import com.jamesellette.trailmaster.core.data.repository.RoomPoiRepository
import com.jamesellette.trailmaster.core.data.repository.RoomRecordingRepository
import com.jamesellette.trailmaster.core.data.repository.RoomRouteRepository
import com.jamesellette.trailmaster.core.data.repository.RoomTrailRepository
import com.jamesellette.trailmaster.core.data.repository.RouteRepository
import com.jamesellette.trailmaster.core.data.repository.TrailRepository
import com.jamesellette.trailmaster.core.data.trails.DefaultTrailRegionRepository
import com.jamesellette.trailmaster.core.data.trails.TrailRegionRepository
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
internal abstract class DataModule {
    @Binds @Singleton abstract fun trails(impl: RoomTrailRepository): TrailRepository
    @Binds @Singleton abstract fun routes(impl: RoomRouteRepository): RouteRepository
    @Binds @Singleton abstract fun pois(impl: RoomPoiRepository): PoiRepository
    @Binds @Singleton abstract fun recordings(impl: RoomRecordingRepository): RecordingRepository
    @Binds @Singleton abstract fun offlineRegions(impl: RoomOfflineRegionRepository): OfflineRegionRepository
    @Binds @Singleton abstract fun hazards(impl: RoomHazardRepository): HazardRepository
    // EntitlementRepository is bound in the account module (Session 23H): Pro comes from the account.
    @Binds @Singleton abstract fun trailRegions(impl: DefaultTrailRegionRepository): TrailRegionRepository
    @Binds @Singleton abstract fun longDistance(impl: RoomLongDistanceRepository): LongDistanceRepository
    @Binds @Singleton abstract fun library(impl: RoomLibraryRepository): LibraryRepository
    @Binds @Singleton abstract fun collections(impl: com.jamesellette.trailmaster.core.data.library.RoomCollectionsRepository): com.jamesellette.trailmaster.core.data.library.CollectionsRepository
    @Binds abstract fun sensorProbe(impl: com.jamesellette.trailmaster.core.data.sensors.AndroidSensorProbe): com.jamesellette.trailmaster.core.data.sensors.SensorProbe
    @Binds @Singleton abstract fun sensorCalibration(impl: com.jamesellette.trailmaster.core.data.sensors.AndroidSensorCalibrationStore): com.jamesellette.trailmaster.core.data.sensors.SensorCalibrationStore

    companion object {
        /** Injectable so tests can fix the time. */
        @Provides
        @Singleton
        fun clock(): Clock = Clock.systemUTC()
    }
}
