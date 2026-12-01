/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.database

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/** Hand-written migrations for changes Room's auto-migrations can't handle. */
object Migrations {

    /**
     * Session 10: trail files. `permit_required` becomes nullable (unknown), which means rebuilding the
     * trails table; that drops the full-text index's sync triggers, so they're recreated here and the
     * index rebuilt. Adds the installed trail regions and their members.
     */
    val MIGRATION_3_4 = object : Migration(3, 4) {
        override fun migrate(connection: SQLiteConnection) {
            val columns = "`id`, `name`, `description`, `length_m`, `ascent_m`, `descent_m`, `shape`, `difficulty`, " +
                "`land_manager`, `verification_status`, `start_lat`, `start_lon`, `south`, `west`, `north`, `east`, " +
                "`geometry_polyline`, `is_long_distance`, `dogs_allowed`, `permit_required`, `updated_at`"
            connection.execSQL(
                "CREATE TABLE IF NOT EXISTS `_new_trails` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `description` TEXT NOT NULL, " +
                    "`length_m` REAL NOT NULL, `ascent_m` REAL NOT NULL, `descent_m` REAL NOT NULL, `shape` TEXT NOT NULL, " +
                    "`difficulty` TEXT NOT NULL, `land_manager` TEXT NOT NULL, `verification_status` TEXT NOT NULL, " +
                    "`start_lat` REAL NOT NULL, `start_lon` REAL NOT NULL, `south` REAL NOT NULL, `west` REAL NOT NULL, " +
                    "`north` REAL NOT NULL, `east` REAL NOT NULL, `geometry_polyline` TEXT NOT NULL, " +
                    "`is_long_distance` INTEGER NOT NULL, `dogs_allowed` INTEGER, `permit_required` INTEGER, " +
                    "`updated_at` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            )
            // Keep rowids: they're the full-text index's document IDs.
            connection.execSQL("INSERT INTO `_new_trails` (rowid, $columns) SELECT rowid, $columns FROM `trails`")
            connection.execSQL("DROP TABLE `trails`")
            connection.execSQL("ALTER TABLE `_new_trails` RENAME TO `trails`")
            connection.execSQL("CREATE INDEX IF NOT EXISTS `index_trails_start_lat_start_lon` ON `trails` (`start_lat`, `start_lon`)")
            connection.execSQL("CREATE INDEX IF NOT EXISTS `index_trails_north_south_east_west` ON `trails` (`north`, `south`, `east`, `west`)")
            FTS_TRIGGERS.forEach { connection.execSQL(it) }
            connection.execSQL("INSERT INTO `trails_fts`(`trails_fts`) VALUES ('rebuild')")

            connection.execSQL(
                "CREATE TABLE IF NOT EXISTS `trail_regions` (`code` TEXT NOT NULL, `name` TEXT NOT NULL, `version` TEXT NOT NULL, " +
                    "`trail_count` INTEGER NOT NULL, `bytes` INTEGER NOT NULL, `installed_at` INTEGER NOT NULL, PRIMARY KEY(`code`))",
            )
            connection.execSQL(
                "CREATE TABLE IF NOT EXISTS `trail_region_members` (`region_code` TEXT NOT NULL, `trail_id` TEXT NOT NULL, " +
                    "PRIMARY KEY(`region_code`, `trail_id`))",
            )
            connection.execSQL("CREATE INDEX IF NOT EXISTS `index_trail_region_members_trail_id` ON `trail_region_members` (`trail_id`)")
        }
    }

    /** Room's sync triggers for the trails full-text index (as in the exported schema). */
    private val FTS_TRIGGERS = listOf(
        "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_trails_fts_BEFORE_UPDATE BEFORE UPDATE ON `trails` " +
            "BEGIN DELETE FROM `trails_fts` WHERE `docid`=OLD.`rowid`; END",
        "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_trails_fts_BEFORE_DELETE BEFORE DELETE ON `trails` " +
            "BEGIN DELETE FROM `trails_fts` WHERE `docid`=OLD.`rowid`; END",
        "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_trails_fts_AFTER_UPDATE AFTER UPDATE ON `trails` " +
            "BEGIN INSERT INTO `trails_fts`(`docid`, `name`, `description`) VALUES (NEW.`rowid`, NEW.`name`, NEW.`description`); END",
        "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_trails_fts_AFTER_INSERT AFTER INSERT ON `trails` " +
            "BEGIN INSERT INTO `trails_fts`(`docid`, `name`, `description`) VALUES (NEW.`rowid`, NEW.`name`, NEW.`description`); END",
    )

    val ALL: Array<Migration> = arrayOf(MIGRATION_3_4)
}
