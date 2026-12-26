/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.database.di

import android.content.Context
import androidx.room.Room
import com.jamesellette.trailmaster.core.database.Migrations
import com.jamesellette.trailmaster.core.database.OfflineTileDatabase
import com.jamesellette.trailmaster.core.database.TrailMasterDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): TrailMasterDatabase =
        Room.databaseBuilder(context, TrailMasterDatabase::class.java, TrailMasterDatabase.NAME)
            .addMigrations(*Migrations.ALL)
            .build()

    @Provides fun trailDao(db: TrailMasterDatabase) = db.trailDao()
    @Provides fun trailRegionDao(db: TrailMasterDatabase) = db.trailRegionDao()
    @Provides fun recentSearchDao(db: TrailMasterDatabase) = db.recentSearchDao()
    @Provides fun savedTrailDao(db: TrailMasterDatabase) = db.savedTrailDao()
    @Provides fun collectionDao(db: TrailMasterDatabase) = db.collectionDao()
    @Provides fun backupDao(db: TrailMasterDatabase) = db.backupDao()
    @Provides fun waterReportDao(db: TrailMasterDatabase) = db.waterReportDao()
    @Provides fun storyDao(db: TrailMasterDatabase) = db.storyDao()
    @Provides fun expeditionDao(db: TrailMasterDatabase) = db.expeditionDao()
    @Provides fun passportDao(db: TrailMasterDatabase) = db.passportDao()
    @Provides fun longDistanceDao(db: TrailMasterDatabase) = db.longDistanceDao()
    @Provides fun placeDao(db: TrailMasterDatabase) = db.placeDao()
    @Provides fun importDao(db: TrailMasterDatabase) = db.importDao()
    @Provides fun routeDao(db: TrailMasterDatabase) = db.routeDao()
    @Provides fun poiDao(db: TrailMasterDatabase) = db.poiDao()
    @Provides fun recordingDao(db: TrailMasterDatabase) = db.recordingDao()
    @Provides fun offlineRegionDao(db: TrailMasterDatabase) = db.offlineRegionDao()
    @Provides fun hazardDao(db: TrailMasterDatabase) = db.hazardDao()
    @Provides fun integrationDao(db: TrailMasterDatabase) = db.integrationDao()

    @Provides
    @Singleton
    fun provideTileDatabase(@ApplicationContext context: Context): OfflineTileDatabase =
        // Tiles can always be downloaded again, so a schema change may simply start over.
        Room.databaseBuilder(context, OfflineTileDatabase::class.java, OfflineTileDatabase.NAME)
            .fallbackToDestructiveMigration(dropAllTables = true)
            .build()

    @Provides fun offlineTileDao(db: OfflineTileDatabase) = db.tileDao()
}
