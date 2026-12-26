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

    @Test
    fun version3To4_keepsTrailsAndTheirSearchAndAddsTrailRegions() {
        helper.createDatabase(3).use { db ->
            db.execSQL(
                """
                INSERT INTO trails (id, name, description, length_m, ascent_m, descent_m, shape, difficulty, land_manager,
                    verification_status, start_lat, start_lon, south, west, north, east, geometry_polyline,
                    is_long_distance, dogs_allowed, permit_required, updated_at)
                VALUES ('w73591190', 'Mount Sanitas Trail', '', 1931.0, 393.0, 0.0, 'POINT_TO_POINT', 'MODERATE', 'LOCAL_PARK',
                    'VERIFIED', 40.02, -105.29, 40.02, -105.3, 40.03, -105.29, '', 0, NULL, 0, 0)
                """.trimIndent(),
            )
        }
        helper.runMigrationsAndValidate(4, listOf(Migrations.MIGRATION_3_4)).use { db ->
            db.prepare("SELECT name, permit_required FROM trails WHERE id = 'w73591190'").use { c ->
                assertEquals(true, c.step())
                assertEquals("Mount Sanitas Trail", c.getText(0))
                assertEquals(0L, c.getLong(1))
            }
            // The full-text index still finds it, and new rows are indexed by the recreated triggers.
            db.execSQL(
                """
                INSERT INTO trails (id, name, description, length_m, ascent_m, descent_m, shape, difficulty, land_manager,
                    verification_status, start_lat, start_lon, south, west, north, east, geometry_polyline,
                    is_long_distance, dogs_allowed, permit_required, updated_at)
                VALUES ('r1', 'Royal Arch', '', 1272.0, 261.0, 34.0, 'POINT_TO_POINT', 'MODERATE', 'LOCAL_PARK',
                    'VERIFIED', 39.99, -105.29, 39.98, -105.3, 39.99, -105.28, '', 0, NULL, NULL, 0)
                """.trimIndent(),
            )
            db.prepare("SELECT count(*) FROM trails_fts WHERE trails_fts MATCH 'sanitas OR royal'").use { c ->
                assertEquals(true, c.step())
                assertEquals(2L, c.getLong(0))
            }
            db.execSQL("INSERT INTO trail_regions (code, name, version, trail_count, bytes, installed_at) VALUES ('CO', 'Colorado', 'v', 1, 1, 0)")
            db.execSQL("INSERT INTO trail_region_members (region_code, trail_id) VALUES ('CO', 'w73591190')")
        }
    }

    @Test
    fun version4To5_keepsTrailRegionsAndAddsSpecies() {
        helper.createDatabase(4).use { db ->
            db.execSQL("INSERT INTO trail_regions (code, name, version, trail_count, bytes, installed_at) VALUES ('CO', 'Colorado', 'v', 1, 1, 0)")
        }
        helper.runMigrationsAndValidate(5).use { db ->
            db.prepare("SELECT name FROM trail_regions WHERE code = 'CO'").use { c ->
                assertEquals(true, c.step())
                assertEquals("Colorado", c.getText(0))
            }
            db.execSQL("INSERT INTO species (scientific_name, common_name, species_group) VALUES ('Odocoileus hemionus', 'Mule deer', 'MAMMAL')")
            db.execSQL("INSERT INTO trail_species (trail_id, scientific_name, observations, month_bits) VALUES ('w1', 'Odocoileus hemionus', 3, 1)")
        }
    }

    @Test
    fun version5To6_keepsSpeciesAndAddsRecentSearches() {
        helper.createDatabase(5).use { db ->
            db.execSQL("INSERT INTO species (scientific_name, common_name, species_group) VALUES ('Pica princeps', 'American pika', 'MAMMAL')")
        }
        helper.runMigrationsAndValidate(6).use { db ->
            db.prepare("SELECT common_name FROM species").use { c ->
                assertEquals(true, c.step())
                assertEquals("American pika", c.getText(0))
            }
            db.execSQL("INSERT INTO recent_searches (text, searched_at) VALUES ('lake', 0)")
        }
    }

    @Test
    fun version6To7_keepsRecentSearchesAndAddsSavedTrails() {
        helper.createDatabase(6).use { db ->
            db.execSQL("INSERT INTO recent_searches (text, searched_at) VALUES ('lake', 0)")
        }
        helper.runMigrationsAndValidate(7).use { db ->
            db.prepare("SELECT text FROM recent_searches").use { c ->
                assertEquals(true, c.step())
                assertEquals("lake", c.getText(0))
            }
            db.execSQL("INSERT INTO saved_trails (trail_id, list, saved_at) VALUES ('r1', 'WISHLIST', 0)")
        }
    }

    @Test
    fun version7To8_keepsSavedTrailsAndAddsLongDistanceRoutes() {
        helper.createDatabase(7).use { db ->
            db.execSQL("INSERT INTO saved_trails (trail_id, list, saved_at) VALUES ('r1', 'DONE', 0)")
        }
        helper.runMigrationsAndValidate(8).use { db ->
            db.prepare("SELECT list FROM saved_trails").use { c ->
                assertEquals(true, c.step())
                assertEquals("DONE", c.getText(0))
            }
            db.execSQL("INSERT INTO stage_plans (route_id, reversed, cuts) VALUES ('pct', 1, NULL)")
        }
    }

    private companion object {
        const val DB = "migration-test"
    }

    @Test
    fun version8To9_keepsPoisAndAddsRegionDetailsAndGauges() {
        helper.createDatabase(8).use { db ->
            db.execSQL("INSERT INTO pois (id, name, category, lat, lon, elevation_m, description, seasonal_notes, updated_at) VALUES ('n1', 'Spring', 'SPRING', 40, -105, NULL, '', NULL, 0)")
        }
        helper.runMigrationsAndValidate(9).use { db ->
            db.prepare("SELECT region_code, details FROM pois").use { c ->
                assertEquals(true, c.step())
                assertEquals("", c.getText(0))
                assertEquals("", c.getText(1))
            }
            db.execSQL("INSERT INTO gauge_readings (poi_id, site_id, site_name, distance_m, discharge_cfs, gauge_height_ft, observed_at, fetched_at) VALUES ('n1', 'USGS-1', 'Creek', 100, 2.4, NULL, 0, 0)")
        }
    }

    @Test
    fun version9To10_keepsTrackPointsAndAddsPlaces() {
        helper.createDatabase(9).use { db ->
            db.execSQL("INSERT INTO recordings (id, name, status, started_at, ended_at, distance_m, moving_time_ms, ascent_m, descent_m, route_id) VALUES (1, 'Hike', 'FINISHED', 0, 60000, 100, 60000, 5, 0, NULL)")
            db.execSQL("INSERT INTO track_points (recording_id, timestamp, lat, lon, elevation_m, accuracy_m, speed_mps, bearing_deg) VALUES (1, 0, 40, -105, 1700, NULL, NULL, NULL)")
        }
        helper.runMigrationsAndValidate(10).use { db ->
            db.prepare("SELECT segment, heart_rate FROM track_points").use { c ->
                assertEquals(true, c.step())
                assertEquals(0L, c.getLong(0))
                assertEquals(true, c.isNull(1))
            }
            db.execSQL("INSERT INTO places (name, lat, lon, elevation_m, description, symbol, time, created_at) VALUES ('Spring', 40, -105, NULL, NULL, NULL, NULL, 0)")
        }
    }

    @Test
    fun version10To11_addsAliasesAndConnectedApps() {
        helper.createDatabase(10).use { db ->
            db.execSQL("INSERT INTO places (name, lat, lon, elevation_m, description, symbol, time, created_at) VALUES ('Spring', 40, -105, NULL, NULL, NULL, NULL, 0)")
        }
        helper.runMigrationsAndValidate(11).use { db ->
            db.execSQL("INSERT INTO trail_aliases (alias_id, trail_id) VALUES ('w2', 'r1')")
            db.execSQL("INSERT INTO integration_consents (provider_id, granted_at, revoked_at, consent_version, last_synced_at, last_error) VALUES ('strava', 0, NULL, 1, NULL, NULL)")
            db.execSQL("INSERT INTO sync_jobs (provider_id, created_at, attempts, last_error) VALUES ('strava', 0, 0, NULL)")
            db.execSQL("INSERT INTO synced_activities (provider_id, external_id, name, duplicate, synced_at) VALUES ('strava', '1', 'Hike', 0, 0)")
            db.prepare("SELECT COUNT(*) FROM places").use { c ->
                assertEquals(true, c.step())
                assertEquals(1L, c.getLong(0))
            }
        }
    }

    @Test
    fun version11To12_waypointsKeepTheirLegs() {
        helper.createDatabase(11).use { db ->
            db.execSQL("INSERT INTO routes (id, name, routing_mode, geometry_polyline, distance_m, ascent_m, descent_m, created_at, updated_at) VALUES (1, 'R', 'SNAP_TO_TRAILS', '', 0, 0, 0, 0, 0)")
            db.execSQL("INSERT INTO waypoints (route_id, sort_order, lat, lon, elevation_m, name, poi_id) VALUES (1, 0, 40, -105, NULL, NULL, NULL)")
        }
        helper.runMigrationsAndValidate(12).use { db ->
            db.prepare("SELECT leg_mode, leg_source, leg_polyline FROM waypoints").use { c ->
                assertEquals(true, c.step())
                assertEquals(true, c.isNull(0))
                assertEquals(true, c.isNull(2))
            }
            db.execSQL("INSERT INTO waypoints (route_id, sort_order, lat, lon, elevation_m, name, poi_id, leg_mode, leg_source, leg_polyline) VALUES (1, 1, 40.01, -105, NULL, NULL, NULL, 'STRAIGHT_LINE', 'STRAIGHT', '_p~iF~ps|U')")
        }
    }

    @Test
    fun version12To13_legsGainTheirFlags() {
        helper.createDatabase(12).use { db ->
            db.execSQL("INSERT INTO routes (id, name, routing_mode, geometry_polyline, distance_m, ascent_m, descent_m, created_at, updated_at) VALUES (1, 'R', 'SNAP_TO_TRAILS', '', 0, 0, 0, 0, 0)")
            db.execSQL("INSERT INTO waypoints (route_id, sort_order, lat, lon, elevation_m, name, poi_id, leg_mode, leg_source, leg_polyline) VALUES (1, 1, 40.01, -105, NULL, NULL, NULL, 'SNAP_TO_TRAILS', 'ROUTED', '_p~iF~ps|U')")
        }
        helper.runMigrationsAndValidate(13).use { db ->
            db.prepare("SELECT leg_polyline, leg_flags FROM waypoints").use { c ->
                assertEquals(true, c.step())
                assertEquals("_p~iF~ps|U", c.getText(0))
                assertEquals(true, c.isNull(1))
            }
            db.execSQL("UPDATE waypoints SET leg_flags = 'SCRAMBLE:0:1:4'")
        }
    }

    @Test
    fun version14To15_recordingsGainFieldMarkers() {
        helper.createDatabase(14).use { db ->
            db.execSQL("INSERT INTO recordings (id, name, status, started_at, ended_at, distance_m, moving_time_ms, ascent_m, descent_m, route_id) VALUES (1, 'Hike', 'RECORDING', 0, NULL, 120, 60000, 5, 0, NULL)")
        }
        helper.runMigrationsAndValidate(15).use { db ->
            db.execSQL("INSERT INTO field_markers (recording_id, time, lat, lon, elevation_m, kind, label) VALUES (1, 1000, 40.0, -105.0, 1650.0, 'WATER_DRY', 'Water dry')")
            db.prepare("SELECT r.name, m.label FROM recordings r JOIN field_markers m ON m.recording_id = r.id").use { c ->
                assertEquals(true, c.step())
                assertEquals("Hike", c.getText(0))
                assertEquals("Water dry", c.getText(1))
            }
        }
    }

    @Test
    fun version15To16_recordingsGainHealthFigures() {
        helper.createDatabase(15).use { db ->
            db.execSQL("INSERT INTO recordings (id, name, status, started_at, ended_at, distance_m, moving_time_ms, ascent_m, descent_m, route_id) VALUES (1, 'Hike', 'FINISHED', 0, 1000, 120, 60000, 5, 0, NULL)")
        }
        helper.runMigrationsAndValidate(16).use { db ->
            db.prepare("SELECT name, steps, calories_kcal, avg_heart_rate, max_heart_rate FROM recordings").use { c ->
                assertEquals(true, c.step())
                assertEquals("Hike", c.getText(0))
                assertEquals(true, c.isNull(1))
                assertEquals(true, c.isNull(4))
            }
        }
    }

    @Test
    fun version16To17_hikesSentToApps() {
        helper.createDatabase(16).use { db ->
            db.execSQL("INSERT INTO recordings (id, name, status, started_at, ended_at, distance_m, moving_time_ms, ascent_m, descent_m, route_id) VALUES (1, 'Hike', 'FINISHED', 0, 1000, 120, 60000, 5, 0, NULL)")
        }
        helper.runMigrationsAndValidate(17).use { db ->
            db.execSQL("INSERT INTO exports (provider_id, recording_id, state, ref, external_id, error, updated_at) VALUES ('strava', 1, 'DONE', NULL, '123', NULL, 1000)")
            // A hike goes to an app once: a second row for the same pair is refused.
            db.execSQL("INSERT OR IGNORE INTO exports (provider_id, recording_id, state, updated_at) VALUES ('strava', 1, 'QUEUED', 2000)")
            db.prepare("SELECT COUNT(*), MAX(external_id) FROM exports").use { c ->
                assertEquals(true, c.step())
                assertEquals(1L, c.getLong(0))
                assertEquals("123", c.getText(1))
            }
        }
    }

    @Test
    fun version18To19_keepsRecordingsAndAddsCollections() {
        helper.createDatabase(18).use { db ->
            db.execSQL("INSERT INTO recordings (id, name, status, started_at, ended_at, distance_m, moving_time_ms, ascent_m, descent_m, route_id) VALUES (1, 'Hike', 'FINISHED', 0, 1000, 120, 60000, 5, 0, NULL)")
        }
        helper.runMigrationsAndValidate(19).use { db ->
            db.execSQL("INSERT INTO collections (id, name, created_at, updated_at) VALUES (1, 'Colorado 2027', 0, 0)")
            db.execSQL("INSERT INTO collection_items (collection_id, kind, item_id, added_at) VALUES (1, 'RECORDING', '1', 0)")
            // Deleting a collection takes its rows with it; the recording stays.
            db.execSQL("PRAGMA foreign_keys = ON")
            db.execSQL("DELETE FROM collections WHERE id = 1")
            db.prepare("SELECT (SELECT COUNT(*) FROM collection_items), (SELECT name FROM recordings WHERE id = 1)").use { c ->
                assertEquals(true, c.step())
                assertEquals(0L, c.getLong(0))
                assertEquals("Hike", c.getText(1))
            }
        }
    }

    @Test
    fun version19To20_keepsCollectionsAndAddsSyncIds() {
        helper.createDatabase(19).use { db ->
            db.execSQL("INSERT INTO collections (id, name, created_at, updated_at) VALUES (1, 'Colorado 2027', 0, 0)")
        }
        helper.runMigrationsAndValidate(20).use { db ->
            db.execSQL("INSERT INTO sync_ids (kind, local_id, uid, synced_fingerprint, server_updated) VALUES ('COLLECTION', '1', 'abc', NULL, NULL)")
            db.prepare("SELECT (SELECT name FROM collections WHERE id = 1), (SELECT uid FROM sync_ids WHERE kind = 'COLLECTION' AND local_id = '1')").use { c ->
                assertEquals(true, c.step())
                assertEquals("Colorado 2027", c.getText(0))
                assertEquals("abc", c.getText(1))
            }
        }
    }

    @Test
    fun version20To21_addsWaterReports() {
        helper.createDatabase(20).use { db ->
            db.execSQL("INSERT INTO collections (id, name, created_at, updated_at) VALUES (1, 'Water', 0, 0)")
        }
        helper.runMigrationsAndValidate(21).use { db ->
            db.execSQL("INSERT INTO water_reports (id, poi_id, lat, lon, status, note, observed_at, reported_at, synced, mine, marker_id) VALUES ('r', 'n1', 35.0, -83.0, 'dry', '', 0, 0, 0, 1, 7)")
            db.execSQL("INSERT INTO water_marker_offers (marker_id, answered_at) VALUES (7, 0)")
            db.prepare("SELECT (SELECT status FROM water_reports WHERE id = 'r'), (SELECT COUNT(*) FROM water_marker_offers), (SELECT name FROM collections)").use { c ->
                assertEquals(true, c.step())
                assertEquals("dry", c.getText(0))
                assertEquals(1L, c.getLong(1))
                assertEquals("Water", c.getText(2))
            }
        }
    }

    @Test
    fun version21To22_addsPhotosWeatherAndTrailProgress() {
        helper.createDatabase(21).use { db ->
            db.execSQL("INSERT INTO recordings (id, name, status, started_at, ended_at, distance_m, moving_time_ms, ascent_m, descent_m, route_id) VALUES (1, 'Hike', 'FINISHED', 0, 1, 0, 0, 0, 0, NULL)")
        }
        helper.runMigrationsAndValidate(22).use { db ->
            db.execSQL("INSERT INTO hike_photos (recording_id, file, lat, lon, taken_at, placed_by) VALUES (1, 'photos/1/a.jpg', 35.0, -83.0, 0, 'CAMERA')")
            db.execSQL("INSERT INTO hike_weather (recording_id, at, temperature_c, summary, wind_kmh, precipitation_chance) VALUES (1, 0, 12.0, 'Sunny', NULL, NULL)")
            db.execSQL("INSERT INTO trail_progress (trail_id, samples, bits, share, done_recording_id, done_at, updated_at) VALUES ('w1', 8, x'FF', 1.0, 1, 0, 0)")
            db.execSQL("INSERT INTO progress_counted (recording_id) VALUES (1)")
            db.prepare("SELECT (SELECT file FROM hike_photos), (SELECT summary FROM hike_weather), (SELECT share FROM trail_progress), (SELECT name FROM recordings)").use { c ->
                assertEquals(true, c.step())
                assertEquals("photos/1/a.jpg", c.getText(0))
                assertEquals("Sunny", c.getText(1))
                assertEquals(1.0, c.getDouble(2), 0.0)
                assertEquals("Hike", c.getText(3))
            }
        }
    }

    @Test
    fun version23To24_keepsPoisAndAddsOtherNames() {
        helper.createDatabase(23).use { db ->
            db.execSQL("INSERT INTO pois (id, name, category, lat, lon, elevation_m, description, seasonal_notes, updated_at, region_code, details) VALUES ('n1', 'Bear Spring', 'SPRING', 40, -105, NULL, '', NULL, 0, 'CO', '')")
        }
        helper.runMigrationsAndValidate(24).use { db ->
            db.prepare("SELECT name, alt_names FROM pois").use { c ->
                assertEquals(true, c.step())
                assertEquals("Bear Spring", c.getText(0))
                assertEquals("", c.getText(1))
            }
        }
    }

    @Test
    fun version24To25_addsOptionalWikiFields() = checkTrailUpgrade(24, 25)

    @Test
    fun version25To26_keepsWikiAndAddsOptionalTransit() = checkTrailUpgrade(25, 26)

    @Test
    fun version22To26_keepsTrailHikeAndOfflineRegion() = checkTrailUpgrade(22, 26)

    @Test
    fun version26To27_keepsTrackPointsAndAddsEnvironmentalColumns() {
        helper.createDatabase(26).use { db ->
            db.execSQL("INSERT INTO recordings (id, name, status, started_at, ended_at, distance_m, moving_time_ms, ascent_m, descent_m) VALUES (1, 'Hike', 'FINISHED', 0, 1000, 123, 900, 5, 4)")
            db.execSQL("INSERT INTO track_points (recording_id, timestamp, lat, lon, elevation_m, accuracy_m, speed_mps, bearing_deg) VALUES (1, 0, 40, -105, 1700, NULL, NULL, NULL)")
        }
        helper.runMigrationsAndValidate(27).use { db ->
            db.prepare("SELECT temperature_c, humidity_pct, pressure_hpa FROM track_points WHERE recording_id=1").use { row ->
                assertEquals(true, row.step())
                assertEquals(true, row.isNull(0) && row.isNull(1) && row.isNull(2))
            }
            db.execSQL("UPDATE track_points SET temperature_c=18.5, humidity_pct=55, pressure_hpa=1013.25 WHERE recording_id=1")
            db.prepare("SELECT temperature_c, humidity_pct, pressure_hpa FROM track_points WHERE recording_id=1").use { row ->
                assertEquals(true, row.step())
                assertEquals(18.5, row.getDouble(0), 0.0)
                assertEquals(55.0, row.getDouble(1), 0.0)
                assertEquals(1013.25, row.getDouble(2), 0.0)
            }
        }
    }

    @Test
    fun version27To28_keepsRecordingsAndAddsExpeditions() {
        helper.createDatabase(27).use { db ->
            db.execSQL("INSERT INTO recordings (id, name, status, started_at, ended_at, distance_m, moving_time_ms, ascent_m, descent_m) VALUES (1, 'Day 1', 'FINISHED', 0, 1000, 10000, 900, 5, 4)")
        }
        helper.runMigrationsAndValidate(28).use { db ->
            db.prepare("SELECT name FROM recordings WHERE id=1").use { row ->
                assertEquals(true, row.step())
                assertEquals("Day 1", row.getText(0))
            }
            db.execSQL(
                """
                INSERT INTO expeditions (id, route_id, name, start_date, time_zone, depart_minutes, status, current_day,
                    last_along_m, last_along_at, reviewed, started_at, finished_at, created_at, updated_at)
                VALUES (1, 7, 'Three days', '2027-07-10', 'America/Denver', 480, 'PLANNING', 1, NULL, NULL, '', NULL, NULL, 0, 0)
                """.trimIndent(),
            )
            db.execSQL(
                """
                INSERT INTO expedition_days (expedition_id, number, name, from_m, to_m, camp_name, camp_lat, camp_lon, camp_poi_id,
                    delay_days, moving_s, start_lat, start_lon)
                VALUES (1, 1, 'Day 1', 0, 10000, 'Lake', 40.1, -105.6, NULL, 0, 14400, 40, -105.6)
                """.trimIndent(),
            )
            db.execSQL("INSERT INTO expedition_corrections (expedition_id, item_kind, item_id, day) VALUES (1, 'RECORDING', 1, 1)")
            // Deleting the expedition takes its days and corrections, and never the recording.
            db.execSQL("PRAGMA foreign_keys = ON")
            db.execSQL("DELETE FROM expeditions WHERE id = 1")
            db.prepare("SELECT (SELECT COUNT(*) FROM expedition_days) + (SELECT COUNT(*) FROM expedition_corrections), (SELECT COUNT(*) FROM recordings)").use { row ->
                assertEquals(true, row.step())
                assertEquals(0L, row.getLong(0))
                assertEquals(1L, row.getLong(1))
            }
        }
    }

    @Test
    fun version28To29_keepsRecordingsAndAddsPassport() {
        helper.createDatabase(28).use { db ->
            db.execSQL("INSERT INTO recordings (id, name, status, started_at, ended_at, distance_m, moving_time_ms, ascent_m, descent_m) VALUES (1, 'Loop', 'FINISHED', 0, 1000, 10000, 900, 5, 4)")
            db.execSQL("INSERT INTO recordings (id, name, status, started_at, ended_at, distance_m, moving_time_ms, ascent_m, descent_m) VALUES (2, 'Again', 'FINISHED', 0, 1000, 10000, 900, 5, 4)")
        }
        helper.runMigrationsAndValidate(29).use { db ->
            // Recordings from before keep an empty origin, worked out from their points later.
            db.prepare("SELECT name, origin FROM recordings WHERE id=1").use { row ->
                assertEquals(true, row.step())
                assertEquals("Loop", row.getText(0))
                assertEquals("", row.getText(1))
            }
            db.execSQL("INSERT INTO passport_coverage (recording_id, trail_id, samples, bits) VALUES (1, 't', 8, x'FF')")
            db.execSQL("INSERT INTO passport_coverage (recording_id, trail_id, samples, bits) VALUES (2, 't', 8, x'0F')")
            db.execSQL("INSERT INTO passport_summits (recording_id, poi_id) VALUES (1, 'peak')")
            db.execSQL("INSERT INTO passport_counted (recording_id, signature) VALUES (1, 'v1')")
            // Deleting one hike takes only its own rows; the other hike's coverage stays.
            db.execSQL("PRAGMA foreign_keys = ON")
            db.execSQL("DELETE FROM recordings WHERE id = 1")
            db.prepare("SELECT (SELECT COUNT(*) FROM passport_coverage), (SELECT COUNT(*) FROM passport_summits) + (SELECT COUNT(*) FROM passport_counted)").use { row ->
                assertEquals(true, row.step())
                assertEquals(1L, row.getLong(0))
                assertEquals(0L, row.getLong(1))
            }
        }
    }

    private fun checkTrailUpgrade(from: Int, to: Int) {
        helper.createDatabase(from).use { db ->
            db.execSQL(
                """
                INSERT INTO trails (id, name, description, length_m, ascent_m, descent_m, shape, difficulty, land_manager,
                    verification_status, start_lat, start_lon, south, west, north, east, geometry_polyline,
                    is_long_distance, updated_at)
                VALUES ('r1', 'Royal Arch', '', 1272, 261, 34, 'POINT_TO_POINT', 'MODERATE', 'LOCAL_PARK',
                    'VERIFIED', 39.99, -105.29, 39.98, -105.3, 39.99, -105.28, 'path', 0, 0)
                """.trimIndent(),
            )
            if (from == 25) db.execSQL("UPDATE trails SET wiki_title='Arch', wiki_summary='Sandstone'")
            db.execSQL(
                """
                INSERT INTO recordings (id, name, status, started_at, ended_at, distance_m, moving_time_ms, ascent_m, descent_m)
                VALUES (1, 'Hike', 'FINISHED', 0, 1000, 123, 900, 5, 4)
                """.trimIndent(),
            )
            db.execSQL(
                """
                INSERT INTO offline_regions (id, name, south, west, north, east, min_zoom, max_zoom, layer_ids,
                    status, size_bytes, downloaded_bytes, created_at, updated_at)
                VALUES (7, 'Boulder', 39, -106, 40, -105, 8, 15, 'usgs-topo', 'COMPLETE', 1000, 1000, 0, 0)
                """.trimIndent(),
            )
        }
        helper.runMigrationsAndValidate(to).use { db ->
            db.prepare("SELECT geometry_polyline, wiki_title, wiki_summary FROM trails WHERE id='r1'").use { row ->
                assertEquals(true, row.step())
                assertEquals("path", row.getText(0))
                if (from == 25) {
                    assertEquals("Arch", row.getText(1))
                    assertEquals("Sandstone", row.getText(2))
                } else {
                    assertEquals(true, row.isNull(1) && row.isNull(2))
                }
            }
            if (to == 26) {
                db.prepare("SELECT transit_routes, transit_meters FROM trails WHERE id='r1'").use { row ->
                    assertEquals(true, row.step())
                    assertEquals(true, row.isNull(0) && row.isNull(1))
                }
            }
            db.prepare("SELECT distance_m FROM recordings WHERE id=1 AND status='FINISHED'").use { row ->
                assertEquals(true, row.step())
                assertEquals(123.0, row.getDouble(0), 0.0)
            }
            db.prepare("SELECT downloaded_bytes FROM offline_regions WHERE id=7 AND status='COMPLETE'").use { row ->
                assertEquals(true, row.step())
                assertEquals(1000L, row.getLong(0))
            }
        }
    }
}
