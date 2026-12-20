/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.database

import com.jamesellette.trailmaster.core.database.entity.SyncedActivityEntity
import com.jamesellette.trailmaster.core.database.entity.SyncJobEntity
import com.jamesellette.trailmaster.core.database.entity.IntegrationConsentEntity
import com.jamesellette.trailmaster.core.database.entity.TrailAliasEntity
import com.jamesellette.trailmaster.core.model.RoutingMode
import com.jamesellette.trailmaster.core.model.ImportCounts
import com.jamesellette.trailmaster.core.database.entity.WaypointEntity
import com.jamesellette.trailmaster.core.database.entity.TrackPointEntity
import com.jamesellette.trailmaster.core.database.entity.RouteEntity
import com.jamesellette.trailmaster.core.database.entity.RecordingEntity
import com.jamesellette.trailmaster.core.database.entity.PlaceEntity
import com.jamesellette.trailmaster.core.database.dao.ImportedRoute
import com.jamesellette.trailmaster.core.database.dao.ImportedRecording
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jamesellette.trailmaster.core.database.entity.LongDistanceRouteEntity
import com.jamesellette.trailmaster.core.database.entity.LongDistanceSectionEntity
import com.jamesellette.trailmaster.core.database.entity.RecentSearchEntity
import com.jamesellette.trailmaster.core.database.entity.SavedTrailEntity
import com.jamesellette.trailmaster.core.database.entity.SpeciesEntity
import com.jamesellette.trailmaster.core.database.entity.TrailSpeciesEntity
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.Difficulty
import com.jamesellette.trailmaster.core.model.DownloadStatus
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.Hazard
import com.jamesellette.trailmaster.core.model.HazardType
import com.jamesellette.trailmaster.core.model.LandManager
import com.jamesellette.trailmaster.core.model.OfflineRegion
import com.jamesellette.trailmaster.core.model.Poi
import com.jamesellette.trailmaster.core.model.PoiCategory
import com.jamesellette.trailmaster.core.model.Recording
import com.jamesellette.trailmaster.core.model.RecordingStatus
import com.jamesellette.trailmaster.core.model.Route
import com.jamesellette.trailmaster.core.model.SavedList
import com.jamesellette.trailmaster.core.model.StagePlan
import com.jamesellette.trailmaster.core.model.PolylineCodec
import com.jamesellette.trailmaster.core.model.Stage
import com.jamesellette.trailmaster.core.model.TrackPoint
import com.jamesellette.trailmaster.core.model.Trail
import com.jamesellette.trailmaster.core.model.TrailFilter
import com.jamesellette.trailmaster.core.model.TrailForm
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
        // Session SP1: which state files each trail came from.
        assertEquals(listOf("CO", "UT"), dao.regionsOf("border"))
        assertEquals(listOf("CO"), dao.regionsOf("gone"))
        assertEquals(emptyList<String>(), dao.regionsOf("nowhere"))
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

    // --- Explore ---

    private fun hike(id: String, miles: Double, gainFeet: Double, shape: TrailShape = TrailShape.LOOP) =
        trail(id, "Trail $id").copy(lengthMeters = miles * 1609.344, ascentMeters = gainFeet * 0.3048, shape = shape)

    private suspend fun find(
        filter: TrailFilter = TrailFilter(),
        area: BoundingBox? = null,
        fts: String? = null,
        order: TrailOrder = TrailOrder.IN_AREA,
        near: GeoPoint? = null,
    ) = db.trailDao().find(filter, area, fts, order, near).first().map { it.id }

    @Test
    fun explore_loopsUnderSixMilesAndUnder1500Feet() = runTest {
        upsertTrails(
            hike("fits", 5.9, 1400.0),
            hike("tooLong", 6.1, 800.0),
            hike("tooSteep", 4.0, 1600.0),
            hike("line", 3.0, 500.0, TrailShape.POINT_TO_POINT),
            hike("small", 1.0, 100.0),
        )
        val filter = TrailFilter(maxLengthMeters = 6 * 1609.344, maxAscentMeters = 1500 * 0.3048, forms = setOf(TrailForm.LOOP))
        assertEquals(setOf("fits", "small"), find(filter).toSet())
        assertEquals(setOf("line"), find(TrailFilter(forms = setOf(TrailForm.LINE))).toSet())
    }

    @Test
    fun explore_filtersMatchTheModel() = runTest {
        val trails = listOf(
            hike("a", 2.0, 200.0).copy(difficulty = Difficulty.EASY, landManager = LandManager.STATE_PARK, transitRoutes = "Bus 204", transitMeters = 650, dogsAllowed = true),
            hike("b", 8.0, 2500.0).copy(difficulty = Difficulty.HARD, landManager = LandManager.NATIONAL_PARK, dogsAllowed = false),
            hike("c", 4.0, 900.0, TrailShape.OUT_AND_BACK).copy(landManager = LandManager.NATIONAL_FOREST, permitRequired = true),
            hike("d", 12.0, 3500.0).copy(difficulty = Difficulty.STRENUOUS),
        )
        upsertTrails(*trails.toTypedArray())
        val filters = listOf(
            TrailFilter(maxMinutes = 120),
            TrailFilter(maxMinutes = 300),
            TrailFilter(difficulties = setOf(Difficulty.EASY, Difficulty.HARD)),
            TrailFilter(landManagers = setOf(LandManager.NATIONAL_PARK, LandManager.NATIONAL_FOREST)),
            TrailFilter(dogsAllowed = true),
            TrailFilter(noPermit = true),
            TrailFilter(carFree = true),
            TrailFilter(forms = setOf(TrailForm.LOOP, TrailForm.LINE)),
        )
        assertEquals(listOf("a"), find(TrailFilter(carFree = true)))
        filters.forEach { filter ->
            assertEquals(filter.toString(), trails.filter(filter::matches).map { it.id }.toSet(), find(filter).toSet())
        }
        // Unknown dog rules and permits never hide a trail.
        assertEquals(setOf("a", "c", "d"), find(TrailFilter(dogsAllowed = true)).toSet())
        assertEquals(setOf("a", "b", "d"), find(TrailFilter(noPermit = true)).toSet())
    }

    @Test
    fun explore_inAreaPutsTrailsInsideBeforeLongOnesPassingThrough() = runTest {
        val long = trail("long", "Long Trail").copy(lengthMeters = 500_000.0, bounds = BoundingBox(30.0, -90.0, 40.0, -80.0))
        val local = trail("local", "Local Loop", lat = 35.0, lon = -83.0)
        upsertTrails(long, local)
        val view = BoundingBox(34.99, -83.01, 35.03, -82.97)
        assertEquals(listOf("local", "long"), find(area = view))
    }

    @Test
    fun explore_textSearchNearestFirstWithFilters() = runTest {
        upsertTrails(
            trail("farLake", "Lake Trail", lat = 40.0, lon = -105.0),
            trail("nearLake", "Lake Loop", lat = 35.0, lon = -83.0),
            trail("ridge", "Ridge Trail", lat = 35.0, lon = -83.0),
        )
        assertEquals(listOf("nearLake", "farLake"), find(fts = "lake*", order = TrailOrder.NEAREST, near = GeoPoint(35.1, -83.1)))
        assertEquals(listOf("farLake", "nearLake"), find(fts = "lake*", order = TrailOrder.NEAREST, near = GeoPoint(40.0, -105.0)))
        val longOnly = TrailFilter(maxLengthMeters = 1000.0)
        assertTrue(find(longOnly, fts = "lake*").isEmpty())
    }

    @Test
    fun explore_permitDataAndRecentSearches() = runTest {
        upsertTrails(trail("t1", "One"))
        assertEquals(false, db.trailDao().observeHasPermitData().first())
        upsertTrails(trail("t2", "Two").copy(permitRequired = false))
        assertEquals(true, db.trailDao().observeHasPermitData().first())

        val recent = db.recentSearchDao()
        recent.add(RecentSearchEntity("lake", now), keep = 2)
        recent.add(RecentSearchEntity("ridge", now.plusSeconds(1)), keep = 2)
        recent.add(RecentSearchEntity("lake", now.plusSeconds(2)), keep = 2)
        recent.add(RecentSearchEntity("falls", now.plusSeconds(3)), keep = 2)
        assertEquals(listOf("falls", "lake"), recent.observe(10).first().map { it.text })
    }


    @Test
    fun savedTrails_listsAndSurviveTheirStateBeingRemoved() = runTest {
        val regions = db.trailRegionDao()
        regions.install(region("CO", "v1"), listOf(trail("a", "A"), trail("b", "B"), trail("c", "C")).map { it.asEntity() })
        val saved = db.savedTrailDao()
        saved.save(SavedTrailEntity("a", SavedList.WISHLIST, now))
        saved.save(SavedTrailEntity("b", SavedList.WISHLIST, now.plusSeconds(1)))
        saved.save(SavedTrailEntity("b", SavedList.DONE, now.plusSeconds(2)))
        assertEquals(listOf("b", "a"), saved.observeTrails(SavedList.WISHLIST).first().map { it.id })
        assertEquals(setOf(SavedList.WISHLIST, SavedList.DONE), saved.observeLists("b").first().toSet())

        saved.remove("b", SavedList.WISHLIST)
        assertEquals(listOf(SavedList.DONE), saved.observeLists("b").first())

        // Removing Colorado keeps the saved trails and drops the rest.
        regions.remove("CO")
        assertNotNull(db.trailDao().observe("a").first())
        assertNotNull(db.trailDao().observe("b").first())
        assertNull(db.trailDao().observe("c").first())
    }

    // --- Long-distance routes ---

    private fun ldRoute(id: String, name: String) =
        LongDistanceRouteEntity(id, name, "$name National Scenic Trail", 2000.0, 100.0, 50.0, 35.0, -83.0, 35.1, -82.9, 100.0, 0.9)

    private fun ldSection(routeId: String, idx: Int, trailId: String) = LongDistanceSectionEntity(
        routeId, idx, trailId, "Section $idx", 1000.0, 50.0, 25.0, 0.0,
        PolylineCodec.encode(listOf(GeoPoint(35.0 + idx * 0.01, -83.0), GeoPoint(35.01 + idx * 0.01, -83.0))),
        encodeProfile(List(11) { 1000.0 + it }),
    )

    @Test
    fun longDistance_installReplacesRoutesAndKeepsStagePlans() = runTest {
        val dao = db.longDistanceDao()
        dao.install(region("US-LD", "v1"), listOf(ldRoute("at", "Appalachian Trail"), ldRoute("pct", "Pacific Crest Trail")),
            listOf(ldSection("at", 1, "r2"), ldSection("at", 0, "r1"), ldSection("pct", 0, "r9")))
        val at = dao.observeRoute("at").first()!!.asModel()
        assertEquals(listOf("r1", "r2"), at.sections.map { it.trailId })
        assertEquals(1010.0, at.sections[0].profile.last(), 1e-9)
        assertEquals(listOf("at"), dao.observeRoutesWithSection("r2").first().map { it.id })
        assertEquals(listOf("pct"), dao.search(listOf("crest")).first().map { it.id })
        assertEquals(listOf("pct"), dao.search(listOf("pacific", "scenic")).first().map { it.id })

        dao.savePlan(StagePlan(reversed = true, cuts = listOf(500.0, 1500.0)).asEntity("at"))
        dao.install(region("US-LD", "v2"), listOf(ldRoute("at", "Appalachian Trail")), listOf(ldSection("at", 0, "r1")))
        assertNull(dao.observeRoute("pct").first())
        assertEquals(1, dao.observeRoute("at").first()!!.sections.size)
        assertEquals("v2", db.trailRegionDao().get("US-LD")!!.version)
        // The user's plan survives updates and removal.
        dao.remove("US-LD")
        assertNull(db.trailRegionDao().get("US-LD"))
        assertEquals(StagePlan(true, listOf(500.0, 1500.0)), dao.observePlan("at").first()!!.asModel())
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

    @Test
    fun poi_search_findsOtherNames() = runTest {
        // Session D02: a GNIS place is found by its official name and by the names it used to go by.
        db.poiDao().upsert(
            listOf(
                Poi("g169674", "Bishop Peak", PoiCategory.PEAK, GeoPoint(38.0, -105.0), updatedAt = now, altNames = listOf("Bishop Mountain", "Old Baldy")).asEntity(),
                Poi("n1", "Cold Spring", PoiCategory.SPRING, GeoPoint(38.0, -105.0), updatedAt = now).asEntity(),
            ),
        )
        assertEquals(listOf("g169674"), db.poiDao().search("%Bishop Mountain%", 38.0, -105.0, 0.79, 10).first().map { it.id })
        assertEquals(listOf("g169674"), db.poiDao().search("%baldy%", 38.0, -105.0, 0.79, 10).first().map { it.id })
        val found = db.poiDao().search("%bishop%", 38.0, -105.0, 0.79, 10).first().single().asModel()
        assertEquals(listOf("Bishop Mountain", "Old Baldy"), found.altNames)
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
    fun recording_markersKeptInOrderAndDeletedWithTheRecording() = runTest {
        val dao = db.recordingDao()
        val id = dao.insert(recording(RecordingStatus.RECORDING).asEntity())
        dao.insertMarker(
            com.jamesellette.trailmaster.core.model.FieldMarker(
                recordingId = id, time = now.plusSeconds(60), point = GeoPoint(35.001, -83.0, 1010.0),
                kind = com.jamesellette.trailmaster.core.model.MarkerKind.NOTE, label = "Spring is dry",
            ).asEntity(),
        )
        val carId = dao.insertMarker(
            com.jamesellette.trailmaster.core.model.FieldMarker(
                recordingId = id, time = now, point = GeoPoint(35.0, -83.0),
                kind = com.jamesellette.trailmaster.core.model.MarkerKind.CAR_PARKED, label = "Car parked",
            ).asEntity(),
        )
        val markers = dao.observeMarkers(id).first().map { it.asModel() }
        assertEquals(listOf("Car parked", "Spring is dry"), markers.map { it.label })
        assertEquals(com.jamesellette.trailmaster.core.model.MarkerKind.CAR_PARKED, markers.first().kind)
        assertEquals(1010.0, markers.last().point.elevationMeters)

        dao.deleteMarker(carId)
        assertEquals(1, dao.observeMarkers(id).first().size)
        dao.delete(id)
        assertEquals(0, dao.observeMarkers(id).first().size)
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

    @Test
    fun pois_replacedWithTheirStateAndRemovedWithIt() = runTest {
        val dao = db.trailRegionDao()
        fun poi(id: String, cat: PoiCategory, lat: Double) =
            Poi(id, id, cat, GeoPoint(lat, -105.0), updatedAt = now, details = mapOf("fee" to "no")).asEntity("CO")
        dao.install(region("CO", "v1"), listOf(trail("a", "A").asEntity()), pois = listOf(poi("n1", PoiCategory.SPRING, 40.0), poi("n2", PoiCategory.SHELTER, 40.1)))
        dao.install(region("CO", "v2"), listOf(trail("a", "A").asEntity()), pois = listOf(poi("n1", PoiCategory.SPRING, 40.0)))
        assertEquals(1, db.poiDao().observeCount().first())
        val spring = db.poiDao().observe("n1").first()!!.asModel()
        assertEquals(mapOf("fee" to "no"), spring.details)
        dao.remove("CO")
        assertEquals(0, db.poiDao().observeCount().first())
    }

    // --- Imports (Session 14A) ---

    private fun importedRoute(name: String) = ImportedRoute(
        RouteEntity(name = name, routingMode = RoutingMode.STRAIGHT_LINE, geometryPolyline = PolylineCodec.encode(listOf(GeoPoint(40.0, -105.0), GeoPoint(40.01, -105.0))),
            distanceMeters = 1112.0, ascentMeters = 0.0, descentMeters = 0.0, createdAt = now, updatedAt = now),
        listOf(WaypointEntity(0, 0, 0, 40.0, -105.0, null, "Start", null)),
    )

    private fun importedRecording(start: Instant) = ImportedRecording(
        RecordingEntity(name = "Hike", status = RecordingStatus.FINISHED, startedAt = start, endedAt = start.plusSeconds(60), distanceMeters = 100.0,
            movingTimeMillis = 60_000, ascentMeters = 5.0, descentMeters = 0.0, routeId = null),
        listOf(
            TrackPointEntity(recordingId = 0, timestamp = start, lat = 40.0, lon = -105.0, elevationMeters = 1700.0, accuracyMeters = null,
                speedMetersPerSecond = null, bearingDegrees = null, segment = 0, heartRate = 98, cadence = 52),
            TrackPointEntity(recordingId = 0, timestamp = start.plusSeconds(60), lat = 40.001, lon = -105.0, elevationMeters = 1705.0, accuracyMeters = null,
                speedMetersPerSecond = null, bearingDegrees = null, segment = 1, heartRate = 120, cadence = null),
        ),
    )

    @Test
    fun import_savesRoutesRecordingsAndPlacesTogether() = runTest {
        val dao = db.importDao()
        val counts = dao.save(
            listOf(importedRoute("Loop")), listOf(importedRecording(now)),
            listOf(PlaceEntity(0, "Spring", 40.0, -105.0, 1800.0, "Reliable", "Drinking Water", null, now)),
        )
        assertEquals(ImportCounts(1, 1, 1), counts)
        val route = db.routeDao().observeAll().first().single()
        assertEquals("Start", db.routeDao().observe(route.id).first()!!.waypoints.single().name)
        val recording = db.recordingDao().observeAll().first().single()
        val points = db.recordingDao().observeTrackPoints(recording.id).first().map { it.asModel() }
        assertEquals(listOf(0, 1), points.map { it.segment })
        assertEquals(listOf(98, 120), points.map { it.heartRate })
        assertEquals("Spring", db.placeDao().observeAll().first().single().name)
        assertEquals(1, dao.recordingsStartedBetween(now.minusSeconds(60), now.plusSeconds(60)).size)
        assertEquals(1, dao.routesNamed("Loop").size)
    }

    @Test
    fun import_thatFailsLeavesNothingBehind() = runTest {
        val dao = db.importDao()
        dao.save(emptyList(), emptyList(), listOf(PlaceEntity(7, "Existing", 40.0, -105.0, null, null, null, null, now)))
        // The same place ID again fails the insert, after the route and recording were written.
        val result = runCatching {
            dao.save(listOf(importedRoute("Loop")), listOf(importedRecording(now)), listOf(PlaceEntity(7, "Clash", 40.0, -105.0, null, null, null, null, now)))
        }
        assertTrue(result.isFailure)
        assertTrue(db.routeDao().observeAll().first().isEmpty())
        assertTrue(db.recordingDao().observeAll().first().isEmpty())
        assertEquals(listOf("Existing"), db.placeDao().observeAll().first().map { it.name })
    }

    // --- Trail aliases and connected apps (Session 14B) ---

    @Test
    fun trailAliases_savedTrailsFollowTheMergedTrailAndOldIdsStillWork() = runTest {
        val regions = db.trailRegionDao()
        regions.install(region("ME", "v1"), listOf(trail("r1", "Precipice Trail"), trail("w2", "The Precipice Trail")).map { it.asEntity() })
        val saved = db.savedTrailDao()
        saved.save(SavedTrailEntity("w2", SavedList.WISHLIST, now))
        saved.save(SavedTrailEntity("w2", SavedList.DONE, now))
        saved.save(SavedTrailEntity("r1", SavedList.DONE, now))
        // The new file has one Precipice Trail; the copy's ID points to it.
        regions.install(region("ME", "v2"), listOf(trail("r1", "Precipice Trail").asEntity()), aliases = listOf(TrailAliasEntity("w2", "r1")))
        assertEquals(listOf("r1"), saved.observeTrails(SavedList.WISHLIST).first().map { it.id })
        assertEquals(listOf("r1"), saved.observeTrails(SavedList.DONE).first().map { it.id })
        // Nothing refers to the copy any more, so it's gone, and its old ID opens the merged trail.
        assertEquals("r1", db.trailDao().observe("w2").first()?.id)
        assertEquals("r1", db.trailDao().observe("r1").first()?.id)
        // Removing the region drops the alias with its trail.
        saved.remove("r1", SavedList.WISHLIST)
        saved.remove("r1", SavedList.DONE)
        regions.remove("ME")
        assertNull(db.trailDao().observe("w2").first())
    }

    @Test
    fun collections_holdThingsOnceKeepTheirTrailsAndFollowMergedOnes() = runTest {
        val dao = db.collectionDao()
        val trip = dao.insert(com.jamesellette.trailmaster.core.database.entity.CollectionEntity(name = "Colorado 2027", createdAt = now, updatedAt = now))
        val weekend = dao.insert(com.jamesellette.trailmaster.core.database.entity.CollectionEntity(name = "Weekend trips", createdAt = now, updatedAt = now))
        val trail = com.jamesellette.trailmaster.core.model.ItemKind.TRAIL
        val route = com.jamesellette.trailmaster.core.model.ItemKind.ROUTE
        dao.add(trip, listOf(trail to "w2", route to "5"), now)
        // Adding again changes nothing; one thing can be in several collections.
        dao.add(trip, listOf(route to "5"), now.plusSeconds(1))
        dao.setMembership(route, "5", setOf(trip, weekend), now.plusSeconds(2))
        assertEquals(2, dao.observeItems(trip).first().size)
        assertEquals(setOf(trip, weekend), dao.observeMembership(route, "5").first().toSet())
        assertEquals(listOf(2, 1), dao.observeAll().first().sortedBy { it.collection.id }.map { it.itemCount })

        // A trail in a collection survives its region being updated, and follows the trail it was merged into.
        val regions = db.trailRegionDao()
        regions.install(region("ME", "v1"), listOf(trail("r1", "Precipice Trail"), trail("w2", "The Precipice Trail")).map { it.asEntity() })
        regions.install(region("ME", "v2"), listOf(trail("r1", "Precipice Trail").asEntity()), aliases = listOf(TrailAliasEntity("w2", "r1")))
        assertEquals(listOf("r1"), dao.observeItems(trip).first().filter { it.kind == trail }.map { it.itemId })
        regions.install(region("ME", "v3"), emptyList())
        assertNotNull(db.trailDao().observe("r1").first())

        // A deleted route leaves every collection; deleting a collection leaves the others alone.
        dao.forget(route, "5")
        assertEquals(emptyList<Long>(), dao.observeMembership(route, "5").first())
        dao.delete(trip)
        assertEquals(listOf(weekend), dao.observeAll().first().map { it.collection.id })
        assertEquals(0, dao.observeItems(trip).first().size)
    }

    @Test
    fun integrations_disconnectWithdrawsConsentAndClearsTheQueue() = runTest {
        val dao = db.integrationDao()
        dao.upsertConsent(IntegrationConsentEntity("strava", now, null, 1, null, null))
        dao.insertJob(SyncJobEntity(providerId = "strava", createdAt = now))
        dao.insertSynced(SyncedActivityEntity("strava", "123", "Hike", false, now))
        dao.insertSynced(SyncedActivityEntity("strava", "123", "Hike again", false, now))
        assertEquals(listOf("123"), dao.syncedIds("strava", listOf("123", "456")))
        assertEquals(1, dao.observeJobs().first().size)

        dao.disconnect("strava", now.plusSeconds(60))
        assertEquals(now.plusSeconds(60), dao.consent("strava")?.revokedAt)
        assertTrue(dao.jobs("strava").isEmpty())
        assertTrue(dao.syncedIds("strava", listOf("123")).isEmpty())
    }
}
