/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.database

import android.content.Context
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Every version of the app's database upgrades without losing data. */
@RunWith(AndroidJUnit4::class)
class MigrationTest {
    private val file = ApplicationProvider.getApplicationContext<Context>().getDatabasePath(DB)

    // The file-and-driver form: the name-based one trips over Windows paths under Robolectric.
    @get:Rule
    val helper = MigrationTestHelper(
        instrumentation = InstrumentationRegistry.getInstrumentation(),
        file = file,
        driver = AndroidSQLiteDriver(),
        databaseClass = TrailMasterDatabase::class,
    )

    @Test
    fun version1To2_keepsOfflineRegionsAndAddsDefaults() {
        helper.createDatabase(1).use { db ->
            db.execSQL(
                """
                INSERT INTO offline_regions (id, name, south, west, north, east, min_zoom, max_zoom, layer_ids, status,
                    size_bytes, downloaded_bytes, trail_id, created_at, updated_at)
                VALUES (7, 'Smokies', 35.4, -83.9, 35.8, -83.0, 8, 15, 'usgs-topo', 'COMPLETE', 1000, 1000, NULL, 0, 0)
                """.trimIndent(),
            )
        }
        helper.runMigrationsAndValidate(2).use { db ->
            db.prepare(
                "SELECT name, include_elevation, wifi_only, tile_count, corridor_polyline, corridor_buffer_meters FROM offline_regions WHERE id = 7",
            ).use { c ->
                assertEquals(true, c.step())
                assertEquals("Smokies", c.getText(0))
                assertEquals(0L, c.getLong(1))
                assertEquals(0L, c.getLong(2))
                assertEquals(0L, c.getLong(3))
                assertEquals(true, c.isNull(4))
                assertEquals(1000.0, c.getDouble(5), 0.0)
            }
        }
    }

    @Test
    fun version2To3_addsMapVersion() {
        helper.createDatabase(2).use { db ->
            db.execSQL(
                """
                INSERT INTO offline_regions (id, name, south, west, north, east, min_zoom, max_zoom, layer_ids, status,
                    size_bytes, downloaded_bytes, trail_id, created_at, updated_at, corridor_polyline, corridor_buffer_meters,
                    include_elevation, wifi_only, tile_count, tiles_done, last_error)
                VALUES (8, 'Sanitas', 40.0, -105.3, 40.04, -105.27, 10, 16, 'ridgeline-outdoors', 'COMPLETE', 1, 1, NULL, 0, 0,
                    NULL, 1000.0, 1, 0, 31, 31, NULL)
                """.trimIndent(),
            )
        }
        helper.runMigrationsAndValidate(3).use { db ->
            db.prepare("SELECT name, map_version FROM offline_regions WHERE id = 8").use { c ->
                assertEquals(true, c.step())
                assertEquals("Sanitas", c.getText(0))
                assertEquals(true, c.isNull(1))
            }
        }
    }

    private companion object {
        const val DB = "migration-test"
    }
}
