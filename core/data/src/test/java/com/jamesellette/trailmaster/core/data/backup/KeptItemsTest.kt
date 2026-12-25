/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.backup

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jamesellette.trailmaster.core.database.TrailMasterDatabase
import com.jamesellette.trailmaster.core.database.entity.CollectionEntity
import com.jamesellette.trailmaster.core.database.entity.CollectionItemEntity
import com.jamesellette.trailmaster.core.database.entity.FieldMarkerEntity
import com.jamesellette.trailmaster.core.database.entity.PlaceEntity
import com.jamesellette.trailmaster.core.database.entity.RecordingEntity
import com.jamesellette.trailmaster.core.database.entity.RouteEntity
import com.jamesellette.trailmaster.core.database.entity.StageEntity
import com.jamesellette.trailmaster.core.database.entity.TrackPointEntity
import com.jamesellette.trailmaster.core.database.entity.WaypointEntity
import com.jamesellette.trailmaster.core.model.ItemKind
import com.jamesellette.trailmaster.core.model.LegSource
import com.jamesellette.trailmaster.core.model.RecordingStatus
import com.jamesellette.trailmaster.core.model.RoutingMode
import com.jamesellette.trailmaster.core.model.SavedList
import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Two phones (two databases): a backup from one restores on the other, and sync's rules hold. */
@RunWith(AndroidJUnit4::class)
class KeptItemsTest {
    private lateinit var phoneA: TrailMasterDatabase
    private lateinit var phoneB: TrailMasterDatabase
    private lateinit var a: KeptItems
    private lateinit var b: KeptItems
    private val t0 = Instant.parse("2026-12-01T15:00:00Z")

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        phoneA = Room.inMemoryDatabaseBuilder(context, TrailMasterDatabase::class.java).allowMainThreadQueries().build()
        phoneB = Room.inMemoryDatabaseBuilder(context, TrailMasterDatabase::class.java).allowMainThreadQueries().build()
        a = KeptItems(phoneA.backupDao())
        b = KeptItems(phoneB.backupDao())
    }

    @After
    fun tearDown() {
        phoneA.close()
        phoneB.close()
    }

    /** A route with two days, a hike that followed it (with heart rate and a marker), a place, a saved trail and a collection of them. */
    private suspend fun fillPhoneA(): Long {
        val dao = phoneA.backupDao()
        val route = dao.putRoute(
            RouteEntity(name = "Loop", routingMode = RoutingMode.SNAP_TO_TRAILS, geometryPolyline = "abc", distanceMeters = 5000.0, ascentMeters = 300.0, descentMeters = 300.0, createdAt = t0, updatedAt = t0),
            listOf(
                WaypointEntity(0, 0, 0, 35.0, -83.0, 900.0, "Start", null),
                WaypointEntity(0, 0, 1, 35.1, -83.1, 950.0, null, "poi-1", legMode = RoutingMode.SNAP_TO_TRAILS, legSource = LegSource.ROUTED, legPolyline = "xyz"),
            ),
            listOf(StageEntity(0, 0, 0, "Day 1", 0, 1, "camp-9")),
        )
        val hike = dao.putRecording(
            RecordingEntity(name = "Loop hike", status = RecordingStatus.FINISHED, startedAt = t0, endedAt = t0.plusSeconds(3600), distanceMeters = 5100.0, movingTimeMillis = 3_000_000, ascentMeters = 310.0, descentMeters = 305.0, routeId = route, averageHeartRate = 120),
            listOf(
                TrackPointEntity(recordingId = 0, timestamp = t0, lat = 35.0, lon = -83.0, elevationMeters = 900.0, accuracyMeters = 4f, speedMetersPerSecond = null, bearingDegrees = null, heartRate = 110, temperatureC = 18.5, humidityPercent = 55.0, pressureHpa = 1013.25),
                TrackPointEntity(recordingId = 0, timestamp = t0.plusSeconds(5), lat = 35.0001, lon = -83.0001, elevationMeters = null, accuracyMeters = null, speedMetersPerSecond = 1.2f, bearingDegrees = 45f, segment = 1, cadence = 55),
            ),
            listOf(FieldMarkerEntity(0, 0, t0.plusSeconds(5), 35.0001, -83.0001, null, "WATER", "Spring")),
        )
        val place = dao.putPlace(PlaceEntity(0, "Spring", 35.2, -83.2, null, "Good water", null, null, t0))
        dao.putSavedTrail("trail-7", mapOf(SavedList.WISHLIST to t0))
        dao.putCollection(
            CollectionEntity(name = "Smokies", createdAt = t0, updatedAt = t0),
            listOf(
                CollectionItemEntity(0, ItemKind.ROUTE, route.toString(), t0),
                CollectionItemEntity(0, ItemKind.RECORDING, hike.toString(), t0),
                CollectionItemEntity(0, ItemKind.PLACE, place.toString(), t0),
                CollectionItemEntity(0, ItemKind.TRAIL, "trail-7", t0),
            ),
        )
        return route
    }

    private suspend fun backupOf(items: KeptItems): List<KeptItem> = mutableListOf<KeptItem>().also { list -> items.forEach { list += it } }

    @Test
    fun restore_bringsEverythingAcrossWhole() = runTest {
        fillPhoneA()
        val backup = backupOf(a)
        assertEquals(listOf(ItemKind.ROUTE, ItemKind.RECORDING, ItemKind.PLACE, ItemKind.TRAIL, ItemKind.COLLECTION), backup.map { it.kind })
        backup.forEach { assertEquals(ApplyOutcome.ADDED, b.apply(it, ApplyMode.RESTORE)) }

        val dao = phoneB.backupDao()
        val route = dao.routes().single()
        assertEquals("Loop", route.name)
        assertEquals(listOf("Start", null), dao.waypoints(route.id).map { it.name })
        assertEquals("xyz", dao.waypoints(route.id)[1].legPolyline)
        assertEquals("camp-9", dao.stages(route.id).single().overnightPoiId)
        val hike = dao.recordings().single()
        assertEquals(route.id, hike.routeId)
        assertEquals(120, hike.averageHeartRate)
        val points = dao.trackPoints(hike.id)
        assertEquals(listOf(110, null), points.map { it.heartRate })
        assertEquals(listOf(18.5, null), points.map { it.temperatureC })
        assertEquals(listOf(55.0, null), points.map { it.humidityPercent })
        assertEquals(listOf(1013.25, null), points.map { it.pressureHpa })
        assertEquals(listOf(0, 1), points.map { it.segment })
        assertEquals(45f, points[1].bearingDegrees)
        assertNull(points[1].elevationMeters)
        assertEquals("Spring", dao.markers(hike.id).single().label)
        assertEquals("Good water", dao.places().single().description)
        assertEquals(SavedList.WISHLIST, dao.savedTrails().single().list)
        val collection = dao.collections().single()
        assertEquals(setOf(ItemKind.ROUTE, ItemKind.RECORDING, ItemKind.PLACE, ItemKind.TRAIL), dao.collectionItems(collection.id).map { it.kind }.toSet())

        // The same things have the same lasting IDs on both phones.
        assertEquals(a.things().map { it.uid }.toSet(), b.things().map { it.uid }.toSet())
    }

    @Test
    fun restoringTwice_addsNothingAndMergesListsAndCollections() = runTest {
        fillPhoneA()
        val backup = backupOf(a)
        backup.forEach { b.apply(it, ApplyMode.RESTORE) }
        // Phone B changes things after the first restore.
        val dao = phoneB.backupDao()
        val route = dao.routes().single()
        dao.putRoute(route.copy(name = "Loop (mine)"), dao.waypoints(route.id), dao.stages(route.id))
        dao.putSavedTrail("trail-7", mapOf(SavedList.DONE to t0))
        val collection = dao.collections().single()
        dao.putCollection(collection, emptyList())

        val outcomes = backup.map { b.apply(it, ApplyMode.RESTORE) }
        assertTrue(ApplyOutcome.ADDED !in outcomes)
        assertEquals(1, dao.routes().size)
        assertEquals("Loop (mine)", dao.routes().single().name)
        assertEquals(setOf(SavedList.WISHLIST, SavedList.DONE), dao.savedTrails().map { it.list }.toSet())
        assertEquals(4, dao.collectionItems(collection.id).size)

        // A third time: nothing to add or merge at all.
        assertTrue(backup.map { b.apply(it, ApplyMode.RESTORE) }.all { it == ApplyOutcome.ALREADY_HERE })
    }

    @Test
    fun sync_replacesUnchangedThingsButKeepsLocalChanges() = runTest {
        fillPhoneA()
        val first = backupOf(a)
        first.forEach { b.apply(it, ApplyMode.SYNC, serverUpdated = 1) }
        val bRoute = phoneB.backupDao().routes().single()

        // Phone A renames the route; phone B hasn't touched it, so B takes the new name.
        val aDao = phoneA.backupDao()
        val aRoute = aDao.routes().single()
        aDao.putRoute(aRoute.copy(name = "Loop renamed", updatedAt = t0.plusSeconds(60)), aDao.waypoints(aRoute.id), aDao.stages(aRoute.id))
        val renamed = backupOf(a).first { it.kind == ItemKind.ROUTE }
        assertEquals(ApplyOutcome.REPLACED, b.apply(renamed, ApplyMode.SYNC, serverUpdated = 2))
        assertEquals("Loop renamed", phoneB.backupDao().routes().single().name)
        // The same copy read again (sync reads with a minute's overlap) is skipped.
        assertEquals(ApplyOutcome.SKIPPED, b.apply(renamed, ApplyMode.SYNC, serverUpdated = 2))

        // Phone B changes the place; a copy from the account doesn't overwrite it.
        val bDao = phoneB.backupDao()
        val place = bDao.places().single()
        bDao.putPlace(place.copy(name = "Spring (dry in fall)"))
        val placeFromA = first.first { it.kind == ItemKind.PLACE }
        assertEquals(ApplyOutcome.SKIPPED, b.apply(placeFromA, ApplyMode.SYNC, serverUpdated = 3))
        assertEquals("Spring (dry in fall)", bDao.places().single().name)

        // A deletion from the account removes the unchanged route and takes it out of the collection.
        assertEquals(ApplyOutcome.DELETED, b.apply(KeptItem(ItemKind.ROUTE, renamed.uid, null), ApplyMode.SYNC, serverUpdated = 4))
        assertNull(bDao.route(bRoute.id))
        assertTrue(bDao.collectionItems(bDao.collections().single().id).none { it.kind == ItemKind.ROUTE })
        // ...but not the changed place.
        assertEquals(ApplyOutcome.SKIPPED, b.apply(KeptItem(ItemKind.PLACE, placeFromA.uid, null), ApplyMode.SYNC, serverUpdated = 5))
        assertNotNull(bDao.place(place.id))
    }

    @Test
    fun deletedHere_isReportedOnceSynced_andNotBroughtBack() = runTest {
        fillPhoneA()
        val things = a.things()
        // Mark everything synced, as a push would.
        things.forEach { a.markSynced(it.kind, it.uid, it.fingerprint, 10) }
        val dao = phoneA.backupDao()
        val place = dao.places().single()
        val placeUid = things.first { it.kind == ItemKind.PLACE }.uid
        // As the app does: the place goes, and so does its spot in the collection.
        dao.deletePlace(place.id)
        dao.forgetInCollections(ItemKind.PLACE, place.id.toString())

        val now = a.things()
        assertEquals(listOf(placeUid), a.deletedSinceSync(now).map { it.uid })
        // The account's older copy doesn't bring it back before the deletion is sent.
        val copy = KeptItem(ItemKind.PLACE, placeUid, org.json.JSONObject().put("name", "Spring").put("lat", 35.2).put("lon", -83.2).put("created", 0))
        assertEquals(ApplyOutcome.SKIPPED, a.apply(copy, ApplyMode.SYNC, serverUpdated = 11))
        assertTrue(dao.places().isEmpty())
        // The only other change to send is the collection that held the place.
        assertEquals(listOf(ItemKind.COLLECTION), now.filter { it.fingerprint != it.synced?.syncedFingerprint }.map { it.kind })
    }

    @Test
    fun track_survivesPacking() {
        val points = listOf(
            TrackPointEntity(recordingId = 0, timestamp = t0, lat = 35.123456789, lon = -83.987654321, elevationMeters = 1234.5, accuracyMeters = 3.5f, speedMetersPerSecond = 1.25f, bearingDegrees = 270f, segment = 0, heartRate = 140, cadence = 52),
            TrackPointEntity(recordingId = 0, timestamp = t0.plusMillis(1500), lat = 35.2, lon = -83.9, elevationMeters = null, accuracyMeters = null, speedMetersPerSecond = null, bearingDegrees = null, segment = 2),
        )
        val back = Track.decode(Track.encode(points))
        assertEquals(points.map { it.copy(id = 0) }, back)
        assertTrue(Track.decode(Track.encode(emptyList())).isEmpty())
    }

    @Test
    fun payloads_carryWhatTheWebsiteCantLookUp_withoutLookingChanged() = runTest {
        fillPhoneA()
        val before = a.things().associate { it.uid to it.fingerprint }
        // The state's file arrives: the trail has a name, and the hike passed a spring and has its forecast.
        val sql = phoneA.openHelper.writableDatabase
        sql.execSQL(
            "INSERT INTO trails (id, name, description, length_m, ascent_m, descent_m, shape, difficulty, land_manager, verification_status, start_lat, start_lon, south, west, north, east, geometry_polyline, is_long_distance, updated_at) " +
                "VALUES ('trail-7', 'Bear Creek', '', 1234.6, 0, 0, '${com.jamesellette.trailmaster.core.model.TrailShape.entries[0]}', '${com.jamesellette.trailmaster.core.model.Difficulty.entries[0]}', '${com.jamesellette.trailmaster.core.model.LandManager.entries[0]}', '${com.jamesellette.trailmaster.core.model.VerificationStatus.entries[0]}', 35.0, -83.0, 35.0, -83.0, 35.0, -83.0, '', 0, 0)",
        )
        sql.execSQL("INSERT INTO pois (id, name, category, lat, lon, description, updated_at) VALUES ('p1', 'Cold Spring', 'SPRING', 35.0001, -83.0001, '', 0)")
        sql.execSQL("INSERT INTO pois (id, name, category, lat, lon, description, updated_at) VALUES ('p2', 'Far Spring', 'SPRING', 35.0015, -83.0015, '', 0)")
        val hikeId = phoneA.backupDao().recordings().single().id
        sql.execSQL("INSERT INTO hike_weather (recording_id, at, temperature_c, summary) VALUES ($hikeId, ${t0.toEpochMilli()}, 4.5, 'Clear')")

        val items = backupOf(a)
        val info = items.first { it.kind == ItemKind.TRAIL }.payload!!.getJSONObject("info")
        assertEquals("Bear Creek", info.getString("name"))
        assertEquals(1235, info.getInt("length"))
        val story = items.first { it.kind == ItemKind.RECORDING }.payload!!.getJSONObject("story")
        assertEquals("Cold Spring", story.getJSONArray("places").getJSONObject(0).getString("name"))
        assertEquals(1, story.getJSONArray("places").length())
        assertEquals("Clear", story.getJSONObject("weather").getString("summary"))
        assertEquals("none of it looks like the hiker's change", before, a.things().associate { it.uid to it.fingerprint })
        // Another phone takes both as usual.
        items.forEach { assertEquals(ApplyOutcome.ADDED, b.apply(it, ApplyMode.SYNC, serverUpdated = 1)) }
    }
}
