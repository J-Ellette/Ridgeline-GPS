/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.database

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jamesellette.trailmaster.core.database.entity.SpeciesEntity
import com.jamesellette.trailmaster.core.database.entity.TrailSpeciesEntity
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.Difficulty
import com.jamesellette.trailmaster.core.model.DownloadStatus
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.Hazard
import com.jamesellette.trailmaster.core.model.HazardType
import com.jamesellette.trailmaster.core.model.OfflineRegion
import com.jamesellette.trailmaster.core.model.Poi
import com.jamesellette.trailmaster.core.model.PoiCategory
import com.jamesellette.trailmaster.core.model.Recording
import com.jamesellette.trailmaster.core.model.RecordingStatus
import com.jamesellette.trailmaster.core.model.Route
import com.jamesellette.trailmaster.core.model.Stage
import com.jamesellette.trailmaster.core.model.TrackPoint
import com.jamesellette.trailmaster.core.model.Trail
import com.jamesellette.trailmaster.core.model.TrailShape
import com.jamesellette.trailmaster.core.model.Waypoint
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DaoTest {
    private lateinit var db: TrailMasterDatabase
    private val now = Instant.parse("2026-11-28T12:00:00Z")

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, TrailMasterDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() = db.close()

    private fun trail(id: String, name: String, description: String = "", lat: Double = 35.0, lon: Double = -83.0) =
        Trail(
            id = id,
            name = name,
            description = description,
            lengthMeters = 5000.0,
            ascentMeters = 300.0,
            descentMeters = 300.0,
            shape = TrailShape.LOOP,
            difficulty = Difficulty.MODERATE,
            start = GeoPoint(lat, lon),
            bounds = BoundingBox(lat, lon, lat + 0.02, lon + 0.02),
            geometry = listOf(GeoPoint(lat, lon), GeoPoint(lat + 0.01, lon + 0.01), GeoPoint(lat + 0.02, lon + 0.02)),
            updatedAt = now,
        )

    private fun recording(status: RecordingStatus, startedAt: Instant = now) =
        Recording(name = "Hike", status = status, startedAt = startedAt)

    private suspend fun upsertTrails(vararg trails: Trail) = db.trailDao().upsert(trails.map { it.asEntity() })

    // --- Trails ---

    @Test
    fun trail_upsertAndRead_roundTripsGeometry() = runTest {
        val original = trail("t1", "Charlies Bunion")
        db.trailDao().upsert(listOf(original.asEntity()))
        val loaded = db.trailDao().observe("t1").first()!!.asModel()
        assertEquals(original.copy(geometry = loaded.geometry), loaded)
        assertEquals(original.geometry.size, loaded.geometry.size)
    }

    @Test
    fun trail_branchesAndUnknownPermitRoundTrip() = runTest {
        val spur = listOf(GeoPoint(35.01, -83.01), GeoPoint(35.012, -83.0))
        val original = trail("t1", "Charlies Bunion").copy(branches = listOf(spur), dogsAllowed = null, permitRequired = null)
        db.trailDao().upsert(listOf(original.asEntity()))
        val loaded = db.trailDao().observe("t1").first()!!.asModel()
        assertEquals(1, loaded.branches.size)
        assertEquals(spur.size, loaded.branches[0].size)
        assertNull(loaded.permitRequired)
        assertNull(loaded.dogsAllowed)
    }

    // --- Trail regions ---

    private fun region(code: String, version: String) =
        com.jamesellette.trailmaster.core.database.entity.TrailRegionEntity(code, code, version, 0, 0, now)

    @Test
    fun trailRegion_updateDropsTrailsTheNewFileLacks() = runTest {
        val dao = db.trailRegionDao()
        dao.install(region("CO", "v1"), listOf(trail("a", "A"), trail("b", "B")).map { it.asEntity() })
        dao.install(region("CO", "v2"), listOf(trail("a", "A renamed"), trail("c", "C")).map { it.asEntity() })
        assertEquals("A renamed", db.trailDao().observe("a").first()!!.name)
        assertNull(db.trailDao().observe("b").first())
        assertNotNull(db.trailDao().observe("c").first())
        assertEquals("v2", dao.get("CO")!!.version)
    }

    @Test
    fun trailRegion_removeKeepsTrailsAnotherRegionOrADownloadUses() = runTest {
        val dao = db.trailRegionDao()
        // "border" crosses into Utah; "used" has an offline map download.
        dao.install(region("CO", "v1"), listOf(trail("border", "Border"), trail("used", "Used"), trail("gone", "Gone")).map { it.asEntity() })
        dao.install(region("UT", "v1"), listOf(trail("border", "Border")).map { it.asEntity() })
        db.offlineRegionDao().insert(
            OfflineRegion(
                name = "Used corridor", bounds = BoundingBox(35.0, -83.0, 35.1, -82.9), minZoom = 10, maxZoom = 14,
                layerIds = listOf("usgs-topo"), trailId = "used", createdAt = now, updatedAt = now,
            ).asEntity(),
        )
        dao.remove("CO")
        assertNull(dao.get("CO"))
        assertNotNull(db.trailDao().observe("border").first())
        assertNotNull(db.trailDao().observe("used").first())
        assertNull(db.trailDao().observe("gone").first())
        // The full-text index followed the deletes.
        assertEquals(listOf("border"), db.trailDao().search("bor*", 10).first().map { it.id })
        assertEquals(emptyList<String>(), db.trailDao().search("gone*", 10).first().map { it.id })
    }

    @Test
    fun trailRegion_speciesFollowTheirTrails() = runTest {
        val dao = db.trailRegionDao()
        val deer = SpeciesEntity("Odocoileus hemionus", "Mule deer", "MAMMAL")
        val paintbrush = SpeciesEntity("Castilleja miniata", null, "PLANT")
        dao.install(
            region("CO", "v1"),
            listOf(trail("a", "A"), trail("b", "B")).map { it.asEntity() },
            listOf(deer, paintbrush),
            listOf(TrailSpeciesEntity("a", deer.scientificName, 3, 1), TrailSpeciesEntity("a", paintbrush.scientificName, 9, 96),
                TrailSpeciesEntity("b", paintbrush.scientificName, 2, 64)),
        )
        val a = db.trailDao().observeSpecies("a").first().map { it.asModel() }
        assertEquals(listOf("Castilleja miniata", "Odocoileus hemionus"), a.map { it.species.scientificName }) // most seen first
        assertEquals("Castilleja miniata", a[0].species.displayName) // no English name
        assertTrue(a[0].seenIn(java.time.Month.JULY) && !a[0].seenIn(java.time.Month.MAY))

        // An update replaces a trail's list; trail b is dropped, and with it the species only it listed.
        dao.install(region("CO", "v2"), listOf(trail("a", "A").asEntity()), listOf(deer), listOf(TrailSpeciesEntity("a", deer.scientificName, 5, 1)))
        assertEquals(listOf(5), db.trailDao().observeSpecies("a").first().map { it.observations })
        assertEquals(emptyList<Any>(), db.trailDao().observeSpecies("b").first())
        dao.remove("CO")
        assertEquals(emptyList<Any>(), db.trailDao().observeSpecies("a").first())
    }

    @Test
    fun trail_upsertReplacesExisting() = runTest {
        db.trailDao().upsert(listOf(trail("t1", "Old name").asEntity()))
        db.trailDao().upsert(listOf(trail("t1", "New name").asEntity()))
        assertEquals(1, db.trailDao().observeCount().first())
        assertEquals("New name", db.trailDao().observe("t1").first()!!.name)
    }

    @Test
    fun trail_fullTextSearch_matchesNameAndDescriptionWithPrefix() = runTest {
        upsertTrails(
            trail("t1", "Pacific Crest Trail"),
            trail("t2", "Mount Whitney", description = "Junction with the pacific crest trail"),
            trail("t3", "Appalachian Trail"),
        )
        val results = db.trailDao().search("pacif* crest*", limit = 10).first()
        assertEquals(listOf("t2", "t1"), results.map { it.id }) // ordered by name
    }

    @Test
    fun trail_fullTextSearch_staysInSyncAfterUpdateAndDelete() = runTest {
        upsertTrails(trail("t1", "Long Trail"))
        upsertTrails(trail("t1", "John Muir Trail"))
        assertTrue(db.trailDao().search("long*", 10).first().isEmpty())
        assertEquals(1, db.trailDao().search("muir*", 10).first().size)
        db.trailDao().delete("t1")
        assertTrue(db.trailDao().search("muir*", 10).first().isEmpty())
    }

    @Test
    fun trail_inArea_returnsOverlappingOnly() = runTest {
        upsertTrails(trail("near", "Near", lat = 35.0, lon = -83.0), trail("far", "Far", lat = 45.0, lon = -70.0))
        val results = db.trailDao().inArea(34.9, -83.1, 35.01, -82.99, limit = 50).first()
        assertEquals(listOf("near"), results.map { it.id })
    }

    // --- Routes ---

    private fun sampleRoute() = Route(
        name = "Three-day loop",
        geometry = listOf(GeoPoint(35.0, -83.0), GeoPoint(35.1, -83.1)),
        waypoints = listOf(
            Waypoint(order = 1, point = GeoPoint(35.1, -83.1), name = "Camp"),
            Waypoint(order = 0, point = GeoPoint(35.0, -83.0, 1200.0), name = "Trailhead"),
        ),
        stages = listOf(Stage(order = 0, name = "Day 1", startWaypoint = 0, endWaypoint = 1)),
        createdAt = now,
        updatedAt = now,
    )

    private suspend fun saveRoute(route: Route): Long =
        db.routeDao().save(route.asEntity(), route.waypoints.map { it.asEntity() }, route.stages.map { it.asEntity() })

    @Test
    fun route_saveWithDetails_returnsOrderedWaypointsAndStages() = runTest {
        val id = saveRoute(sampleRoute())
        val loaded = db.routeDao().observe(id).first()!!.asModel()
        assertEquals(listOf("Trailhead", "Camp"), loaded.waypoints.map { it.name })
        assertEquals(1200.0, loaded.waypoints.first().point.elevationMeters)
        assertEquals(listOf("Day 1"), loaded.stages.map { it.name })
        assertTrue(loaded.waypoints.all { it.routeId == id })
    }

    @Test
    fun route_resave_replacesWaypoints() = runTest {
        val id = saveRoute(sampleRoute())
        val edited = sampleRoute().copy(
            id = id,
            name = "Renamed",
            waypoints = listOf(Waypoint(order = 0, point = GeoPoint(36.0, -84.0))),
        )
        assertEquals(id, saveRoute(edited))
        val loaded = db.routeDao().observe(id).first()!!
        assertEquals("Renamed", loaded.route.name)
        assertEquals(1, loaded.waypoints.size)
        assertEquals(1, db.routeDao().observeAll().first().size)
    }

    @Test
    fun route_delete_cascadesToWaypointsAndStages() = runTest {
        val id = saveRoute(sampleRoute())
        db.routeDao().delete(id)
        assertNull(db.routeDao().observe(id).first())
        val db2 = db.openHelper.readableDatabase
        db2.query("SELECT COUNT(*) FROM waypoints").use { it.moveToFirst(); assertEquals(0, it.getInt(0)) }
        db2.query("SELECT COUNT(*) FROM stages").use { it.moveToFirst(); assertEquals(0, it.getInt(0)) }
    }

    // --- POIs ---

    @Test
    fun poi_inArea_filtersByCategory() = runTest {
        db.poiDao().upsert(
            listOf(
                Poi("p1", "Spring", PoiCategory.SPRING, GeoPoint(35.0, -83.0), updatedAt = now).asEntity(),
                Poi("p2", "Shelter", PoiCategory.SHELTER, GeoPoint(35.0, -83.0), updatedAt = now).asEntity(),
                Poi("p3", "Far spring", PoiCategory.SPRING, GeoPoint(40.0, -80.0), updatedAt = now).asEntity(),
            ),
        )
        val water = db.poiDao().inArea(34.0, -84.0, 36.0, -82.0, listOf(PoiCategory.SPRING)).first()
        assertEquals(listOf("p1"), water.map { it.id })
    }

    // --- Recordings ---

    @Test
    fun recording_trackPointsStoredInOrder() = runTest {
        val id = db.recordingDao().insert(recording(RecordingStatus.RECORDING).asEntity())
        repeat(3) { i ->
            db.recordingDao().insertTrackPoint(
                TrackPoint(
                    recordingId = id,
                    timestamp = now.plusSeconds(i.toLong()),
                    point = GeoPoint(35.0 + i * 0.001, -83.0, 1000.0 + i),
                    accuracyMeters = 4f,
                ).asEntity(),
            )
        }
        val points = db.recordingDao().observeTrackPoints(id).first().map { it.asModel() }
        assertEquals(3, points.size)
        assertEquals(listOf(1000.0, 1001.0, 1002.0), points.map { it.point.elevationMeters })
    }

    @Test
    fun recording_findUnfinished_returnsLatestActiveOrPaused() = runTest {
        assertNull(db.recordingDao().findUnfinished())
        db.recordingDao().insert(recording(RecordingStatus.FINISHED, now.plusSeconds(100)).asEntity())
        db.recordingDao().insert(recording(RecordingStatus.PAUSED, now).asEntity())
        val unfinished = db.recordingDao().findUnfinished()
        assertNotNull(unfinished)
        assertEquals(RecordingStatus.PAUSED, unfinished!!.status)
    }

    @Test
    fun recording_delete_cascadesToTrackPoints() = runTest {
        val id = db.recordingDao().insert(recording(RecordingStatus.FINISHED).asEntity())
        db.recordingDao().insertTrackPoint(
            TrackPoint(recordingId = id, timestamp = now, point = GeoPoint(35.0, -83.0)).asEntity(),
        )
        db.recordingDao().delete(id)
        assertEquals(0, db.recordingDao().trackPointCount(id))
    }

    // --- Offline regions ---

    @Test
    fun offlineRegion_insertAndUpdateProgress() = runTest {
        val id = db.offlineRegionDao().insert(
            OfflineRegion(
                name = "Smokies",
                bounds = BoundingBox(35.4, -83.9, 35.8, -83.0),
                minZoom = 8,
                maxZoom = 15,
                layerIds = listOf("usgs-topo", "hillshade"),
                sizeBytes = 1_000,
                createdAt = now,
                updatedAt = now,
            ).asEntity(),
        )
        db.offlineRegionDao().updateProgress(id, DownloadStatus.DOWNLOADING, 500, now.plusSeconds(5))
        val loaded = db.offlineRegionDao().observe(id).first()!!.asModel()
        assertEquals(listOf("usgs-topo", "hillshade"), loaded.layerIds)
        assertEquals(DownloadStatus.DOWNLOADING, loaded.status)
        assertEquals(500, loaded.downloadedBytes)
    }

    @Test
    fun offlineRegion_corridorAndCountsRoundTrip() = runTest {
        val line = listOf(GeoPoint(40.0206, -105.2963), GeoPoint(40.0344, -105.3052))
        val id = db.offlineRegionDao().insert(
            OfflineRegion(
                name = "Sanitas",
                bounds = BoundingBox(40.0206, -105.3052, 40.0344, -105.2963),
                minZoom = 12,
                maxZoom = 15,
                layerIds = listOf("usgs-topo"),
                createdAt = now,
                updatedAt = now,
                corridor = line,
                includeElevation = true,
                wifiOnly = true,
                tileCount = 80,
            ).asEntity(),
        )
        db.offlineRegionDao().setCounts(id, tilesDone = 40, downloadedBytes = 1_234)
        db.offlineRegionDao().setStatus(id, DownloadStatus.FAILED, "2 tiles failed", now)
        val loaded = db.offlineRegionDao().get(id)!!.asModel()
        assertEquals(line, loaded.corridor)
        assertTrue(loaded.area is com.jamesellette.trailmaster.core.model.OfflineArea.Corridor)
        assertTrue(loaded.includeElevation && loaded.wifiOnly)
        assertEquals(0.5f, loaded.progress, 0f)
        assertEquals("2 tiles failed", loaded.lastError)
    }

    @Test
    fun offlineTiles_sharedTilesSurviveDeletingOneRegion() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tiles = Room.inMemoryDatabaseBuilder(context, OfflineTileDatabase::class.java).allowMainThreadQueries().build()
        val dao = tiles.tileDao()
        dao.insertRegionTiles(listOf(RegionTileEntity(1, "a"), RegionTileEntity(1, "shared"), RegionTileEntity(2, "shared")))
        listOf("a", "shared").forEach { dao.upsert(TileEntity(it, byteArrayOf(1, 2, 3), 200, "image/png", 0)) }
        dao.markDone(1, listOf("a", "shared"))
        assertEquals(2, dao.doneCount(1))
        assertEquals(6, dao.regionBytes(1))
        assertEquals(listOf("shared"), dao.pending(2, 10))

        dao.deleteRegion(1)
        assertNull(dao.tile("a"))
        assertNotNull(dao.tile("shared"))
        dao.deleteRegion(2)
        assertNull(dao.tile("shared"))
        tiles.close()
    }

    // --- Hazards ---

    @Test
    fun hazard_activeInArea_excludesExpired_andDeleteExpiredRemovesThem() = runTest {
        fun hazard(id: String, expires: Instant) = Hazard(
            id = id,
            type = HazardType.BLOWDOWN,
            point = GeoPoint(35.0, -83.0),
            reportedAt = now.minus(Duration.ofDays(1)),
            expiresAt = expires,
        ).asEntity()
        db.hazardDao().upsert(listOf(hazard("live", now.plus(Duration.ofDays(2))), hazard("old", now.minusSeconds(1))))
        val active = db.hazardDao().activeInArea(now, 34.0, -84.0, 36.0, -82.0).first()
        assertEquals(listOf("live"), active.map { it.id })
        assertEquals(1, db.hazardDao().deleteExpired(now))
        assertEquals(listOf("live"), db.hazardDao().unsynced().map { it.id })
    }
}
