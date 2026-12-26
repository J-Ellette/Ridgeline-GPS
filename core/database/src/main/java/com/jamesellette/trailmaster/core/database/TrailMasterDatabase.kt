/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.database

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import com.jamesellette.trailmaster.core.database.dao.HazardDao
import com.jamesellette.trailmaster.core.database.dao.IntegrationDao
import com.jamesellette.trailmaster.core.database.entity.IntegrationConsentEntity
import com.jamesellette.trailmaster.core.database.entity.SyncJobEntity
import com.jamesellette.trailmaster.core.database.entity.SyncedActivityEntity
import com.jamesellette.trailmaster.core.database.entity.ExportEntity
import com.jamesellette.trailmaster.core.database.entity.TrailAliasEntity
import com.jamesellette.trailmaster.core.database.dao.OfflineRegionDao
import com.jamesellette.trailmaster.core.database.dao.PoiDao
import com.jamesellette.trailmaster.core.database.dao.RecentSearchDao
import com.jamesellette.trailmaster.core.database.dao.SavedTrailDao
import com.jamesellette.trailmaster.core.database.dao.LongDistanceDao
import com.jamesellette.trailmaster.core.database.dao.PlaceDao
import com.jamesellette.trailmaster.core.database.dao.ImportDao
import com.jamesellette.trailmaster.core.database.dao.RecordingDao
import com.jamesellette.trailmaster.core.database.dao.RouteDao
import com.jamesellette.trailmaster.core.database.dao.TrailDao
import com.jamesellette.trailmaster.core.database.dao.TrailRegionDao
import com.jamesellette.trailmaster.core.database.entity.HazardEntity
import com.jamesellette.trailmaster.core.database.entity.OfflineRegionEntity
import com.jamesellette.trailmaster.core.database.entity.PoiEntity
import com.jamesellette.trailmaster.core.database.entity.FieldMarkerEntity
import com.jamesellette.trailmaster.core.database.entity.GaugeReadingEntity
import com.jamesellette.trailmaster.core.database.entity.PlaceEntity
import com.jamesellette.trailmaster.core.database.entity.RecordingEntity
import com.jamesellette.trailmaster.core.database.entity.RouteEntity
import com.jamesellette.trailmaster.core.database.entity.StageEntity
import com.jamesellette.trailmaster.core.database.entity.TrackPointEntity
import com.jamesellette.trailmaster.core.database.entity.TrailEntity
import com.jamesellette.trailmaster.core.database.entity.TrailFtsEntity
import com.jamesellette.trailmaster.core.database.entity.TrailRegionEntity
import com.jamesellette.trailmaster.core.database.entity.TrailRegionMemberEntity
import com.jamesellette.trailmaster.core.database.entity.TrailSpeciesEntity
import com.jamesellette.trailmaster.core.database.entity.RecentSearchEntity
import com.jamesellette.trailmaster.core.database.entity.SavedTrailEntity
import com.jamesellette.trailmaster.core.database.entity.LongDistanceRouteEntity
import com.jamesellette.trailmaster.core.database.entity.LongDistanceSectionEntity
import com.jamesellette.trailmaster.core.database.entity.StagePlanEntity
import com.jamesellette.trailmaster.core.database.entity.SpeciesEntity
import com.jamesellette.trailmaster.core.database.entity.WaypointEntity

/**
 * Migrations strategy: bump [version] on every schema change. Prefer Room auto-migrations
 * (`autoMigrations = [AutoMigration(from = 1, to = 2)]`); write manual ones in [Migrations.ALL]
 * when an auto-migration can't express the change. Never use destructive migration: this
 * database holds user recordings that exist nowhere else.
 */
@Database(
    version = 29,
    exportSchema = true,
    autoMigrations = [
        // Session 8: offline region corridor, elevation, Wi-Fi-only and progress columns.
        AutoMigration(from = 1, to = 2),
        // Session 9B: which Ridgeline Outdoors map version an offline region holds.
        AutoMigration(from = 2, to = 3),
        // Session 10B: species reported near each trail (3 to 4 is hand-written, in Migrations).
        AutoMigration(from = 4, to = 5),
        // Session 11: recent Explore searches.
        AutoMigration(from = 5, to = 6),
        // Session 12A: trails saved to Wishlist and Done.
        AutoMigration(from = 6, to = 7),
        // Session 12B: long-distance routes, their sections, and the user's stage plans.
        AutoMigration(from = 7, to = 8),
        // Session 13: POIs from the trail files (region and details), and cached stream gauge readings.
        AutoMigration(from = 8, to = 9),
        // Session 14A: imported places, and track points' segment, heart rate and cadence.
        AutoMigration(from = 9, to = 10),
        // Session 14B: trail aliases (merged copies and pieces), connected apps and their sync queue.
        AutoMigration(from = 10, to = 11),
        // Session 15: each waypoint keeps the leg that reaches it (mode, how it was drawn, its line).
        AutoMigration(from = 11, to = 12),
        AutoMigration(from = 12, to = 13),
        AutoMigration(from = 13, to = 14),
        // Session 18B: field markers dropped while recording.
        AutoMigration(from = 14, to = 15),
        // Session 19A: recordings' steps, calories and heart rate.
        AutoMigration(from = 15, to = 16),
        // Session 19B: hikes sent to connected apps (Strava).
        AutoMigration(from = 16, to = 17),
        // Session 23: community hazard reports (clears, mine, my vote).
        AutoMigration(from = 17, to = 18),
        // Session 23D: collections of routes, recordings, places and trails.
        AutoMigration(from = 18, to = 19),
        // Session 23E: lasting IDs for backup and sync.
        AutoMigration(from = 19, to = 20),
        // Session 23F: community water reports, and Water dry markers already offered as one.
        AutoMigration(from = 20, to = 21),
        // Session 23G: hike photos, the forecast at a hike's start, and trail completion.
        AutoMigration(from = 21, to = 22),
        // Session W3: photo backup (a photo's ID on the account, whether it's there, and deletions to send).
        AutoMigration(from = 22, to = 23),
        // Session D02: places' other names (USGS GNIS variants), for search.
        AutoMigration(from = 23, to = 24),
        // Session D06: a trail's Wikipedia article and summary.
        AutoMigration(from = 24, to = 25),
        AutoMigration(from = 25, to = 26),
        AutoMigration(from = 26, to = 27),
        // Session E02: expeditions, their days and the journal's corrections.
        AutoMigration(from = 27, to = 28),
        // Session E03: recordings' origin, and the passport's per-recording coverage and summits.
        AutoMigration(from = 28, to = 29),
    ],
    entities = [
        TrailEntity::class,
        TrailFtsEntity::class,
        TrailRegionEntity::class,
        TrailRegionMemberEntity::class,
        SpeciesEntity::class,
        TrailSpeciesEntity::class,
        RecentSearchEntity::class,
        SavedTrailEntity::class,
        LongDistanceRouteEntity::class,
        LongDistanceSectionEntity::class,
        StagePlanEntity::class,
        RouteEntity::class,
        WaypointEntity::class,
        StageEntity::class,
        PoiEntity::class,
        GaugeReadingEntity::class,
        PlaceEntity::class,
        RecordingEntity::class,
        TrackPointEntity::class,
        FieldMarkerEntity::class,
        OfflineRegionEntity::class,
        HazardEntity::class,
        TrailAliasEntity::class,
        IntegrationConsentEntity::class,
        SyncJobEntity::class,
        SyncedActivityEntity::class,
        ExportEntity::class,
        com.jamesellette.trailmaster.core.database.entity.CollectionEntity::class,
        com.jamesellette.trailmaster.core.database.entity.CollectionItemEntity::class,
        com.jamesellette.trailmaster.core.database.entity.SyncIdEntity::class,
        com.jamesellette.trailmaster.core.database.entity.WaterReportEntity::class,
        com.jamesellette.trailmaster.core.database.entity.WaterMarkerOfferEntity::class,
        com.jamesellette.trailmaster.core.database.entity.HikePhotoEntity::class,
        com.jamesellette.trailmaster.core.database.entity.HikeWeatherEntity::class,
        com.jamesellette.trailmaster.core.database.entity.TrailProgressEntity::class,
        com.jamesellette.trailmaster.core.database.entity.ProgressCountedEntity::class,
        com.jamesellette.trailmaster.core.database.entity.PhotoBackupDeletionEntity::class,
        com.jamesellette.trailmaster.core.database.entity.ExpeditionEntity::class,
        com.jamesellette.trailmaster.core.database.entity.ExpeditionDayEntity::class,
        com.jamesellette.trailmaster.core.database.entity.ExpeditionCorrectionEntity::class,
        com.jamesellette.trailmaster.core.database.entity.PassportCoverageEntity::class,
        com.jamesellette.trailmaster.core.database.entity.PassportSummitEntity::class,
        com.jamesellette.trailmaster.core.database.entity.PassportCountedEntity::class,
    ],
)
@TypeConverters(Converters::class)
abstract class TrailMasterDatabase : RoomDatabase() {
    abstract fun trailDao(): TrailDao
    abstract fun trailRegionDao(): TrailRegionDao
    abstract fun recentSearchDao(): RecentSearchDao
    abstract fun savedTrailDao(): SavedTrailDao
    abstract fun longDistanceDao(): LongDistanceDao
    abstract fun placeDao(): PlaceDao
    abstract fun importDao(): ImportDao
    abstract fun routeDao(): RouteDao
    abstract fun poiDao(): PoiDao
    abstract fun recordingDao(): RecordingDao
    abstract fun offlineRegionDao(): OfflineRegionDao
    abstract fun hazardDao(): HazardDao
    abstract fun integrationDao(): IntegrationDao
    abstract fun collectionDao(): com.jamesellette.trailmaster.core.database.dao.CollectionDao
    abstract fun backupDao(): com.jamesellette.trailmaster.core.database.dao.BackupDao
    abstract fun waterReportDao(): com.jamesellette.trailmaster.core.database.dao.WaterReportDao
    abstract fun storyDao(): com.jamesellette.trailmaster.core.database.dao.StoryDao
    abstract fun expeditionDao(): com.jamesellette.trailmaster.core.database.dao.ExpeditionDao
    abstract fun passportDao(): com.jamesellette.trailmaster.core.database.dao.PassportDao

    companion object {
        const val NAME = "trailmaster.db"
    }
}
