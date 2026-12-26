/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.backup

import com.jamesellette.trailmaster.core.database.asModel
import com.jamesellette.trailmaster.core.database.dao.BackupDao
import com.jamesellette.trailmaster.core.database.entity.CollectionEntity
import com.jamesellette.trailmaster.core.database.entity.CollectionItemEntity
import com.jamesellette.trailmaster.core.database.entity.FieldMarkerEntity
import com.jamesellette.trailmaster.core.database.entity.PlaceEntity
import com.jamesellette.trailmaster.core.database.entity.RecordingEntity
import com.jamesellette.trailmaster.core.database.entity.RouteEntity
import com.jamesellette.trailmaster.core.database.entity.StageEntity
import com.jamesellette.trailmaster.core.database.entity.SyncIdEntity
import com.jamesellette.trailmaster.core.database.entity.TrackPointEntity
import com.jamesellette.trailmaster.core.database.entity.WaypointEntity
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.HikeTimeline
import com.jamesellette.trailmaster.core.model.ItemKind
import com.jamesellette.trailmaster.core.model.LegSource
import com.jamesellette.trailmaster.core.model.Moment
import com.jamesellette.trailmaster.core.model.PolylineCodec
import com.jamesellette.trailmaster.core.model.RecordingStatus
import com.jamesellette.trailmaster.core.model.RoutingMode
import com.jamesellette.trailmaster.core.model.SavedList
import com.jamesellette.trailmaster.core.model.TripReports
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.time.Instant
import java.util.Base64
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/** One kept thing as a backup and the account hold it: its kind, lasting ID and content (null: deleted). */
data class KeptItem(val kind: ItemKind, val uid: String, val payload: JSONObject?)

/** A thing on this phone, as sync sees it. */
data class LocalThing(val kind: ItemKind, val localId: String, val uid: String, val fingerprint: String, val synced: SyncIdEntity?)

/** How a backup or the account's copy meets what's on the phone. */
enum class ApplyMode {
    /**
     * Restoring a backup: adds what isn't here. Something already here (the same lasting ID) is left as it
     * is, except that a saved trail's lists and a collection's contents are merged. Restoring the same
     * backup twice changes nothing; nothing on the phone is ever deleted.
     */
    RESTORE,

    /**
     * Sync: the account's copy replaces this phone's, unless this phone changed it since the last sync
     * (then this phone's goes up next). A thing deleted on another phone is deleted here, unless it changed here.
     */
    SYNC,
}

enum class ApplyOutcome { ADDED, MERGED, REPLACED, DELETED, ALREADY_HERE, SKIPPED }

/**
 * Every route, finished hike, place, saved trail and collection as [KeptItem]s, and back (Session 23E).
 * Rows are copied whole, so legs, days, heart rate, markers and dates all survive. References between
 * things (a hike's route, a collection's contents) travel as lasting IDs.
 */
@Singleton
class KeptItems @Inject constructor(private val dao: BackupDao) {
    /** Writes go one at a time: applying an item reads and then writes its lasting ID. */
    private val lock = Mutex()

    // --- Lasting IDs ---------------------------------------------------------------------------------------------

    /** The lasting ID of the thing with [localId], made now if it has none. A trail's is its own ID. */
    suspend fun uidOf(kind: ItemKind, localId: String, known: MutableMap<Pair<ItemKind, String>, SyncIdEntity>? = null): String {
        if (kind == ItemKind.TRAIL) {
            if (known?.containsKey(kind to localId) != true && dao.syncIdByUid(kind, localId) == null) dao.putSyncId(SyncIdEntity(kind, localId, localId))
            return localId
        }
        known?.get(kind to localId)?.let { return it.uid }
        val existing = dao.syncIds().firstOrNull { it.kind == kind && it.localId == localId }
        if (existing != null) return existing.uid.also { known?.put(kind to localId, existing) }
        val made = SyncIdEntity(kind, localId, UUID.randomUUID().toString())
        dao.putSyncId(made)
        known?.put(kind to localId, made)
        return made.uid
    }

    /** Local ID to lasting ID of every [kind] the account has (synced at least once). */
    suspend fun syncedUids(kind: ItemKind): Map<String, String> =
        dao.syncIds().filter { it.kind == kind && it.syncedFingerprint != null }.associate { it.localId to it.uid }

    /** The local ID of the thing with lasting ID [uid], if it's on this phone. */
    suspend fun localIdOf(kind: ItemKind, uid: String): String? =
        dao.syncIdByUid(kind, uid)?.localId?.takeIf { exists(kind, it) }

    // --- Reading -------------------------------------------------------------------------------------------------

    /** Every kept thing on the phone, in the order a restore needs (collections last), one at a time. */
    suspend fun forEach(block: suspend (KeptItem) -> Unit) {
        for (t in things()) payload(t.kind, t.localId)?.let { block(KeptItem(t.kind, t.uid, it)) }
    }

    /** Every kept thing with its fingerprint and what was last synced (for sync to see what changed). */
    suspend fun things(): List<LocalThing> {
        val ids = dao.syncIds().associateBy { it.kind to it.localId }.toMutableMap()
        val out = mutableListOf<LocalThing>()
        suspend fun add(kind: ItemKind, localId: String, fingerprint: String) {
            val uid = uidOf(kind, localId, ids)
            out += LocalThing(kind, localId, uid, fingerprint, ids[kind to localId])
        }
        dao.routes().forEach { add(ItemKind.ROUTE, it.id.toString(), hash(routePayload(it).toString())) }
        dao.recordings().forEach { add(ItemKind.RECORDING, it.id.toString(), recordingFingerprint(it)) }
        dao.places().forEach { add(ItemKind.PLACE, it.id.toString(), hash(placePayload(it).toString())) }
        dao.savedTrails().map { it.trailId }.distinct().forEach { id -> trailPayload(id)?.let { add(ItemKind.TRAIL, id, trailFingerprint(it)) } }
        dao.collections().forEach { c -> add(ItemKind.COLLECTION, c.id.toString(), hash(collectionPayload(c).toString())) }
        return out
    }

    /** Lasting IDs whose thing is gone from the phone, synced before: deletions to send. Unsynced ones are dropped. */
    suspend fun deletedSinceSync(present: List<LocalThing>): List<SyncIdEntity> {
        val here = present.map { it.kind to it.localId }.toSet()
        ItemKind.entries.forEach { kind -> dao.dropUnsyncedOrphans(kind, present.filter { it.kind == kind }.map { it.localId }.ifEmpty { listOf("") }) }
        return dao.syncIds().filter { it.syncedFingerprint != null && (it.kind to it.localId) !in here }
    }

    suspend fun payload(kind: ItemKind, localId: String): JSONObject? = when (kind) {
        ItemKind.ROUTE -> localId.toLongOrNull()?.let { dao.route(it) }?.let { routePayload(it) }
        ItemKind.RECORDING -> localId.toLongOrNull()?.let { dao.recording(it) }?.takeIf { it.status == RecordingStatus.FINISHED }?.let { recordingPayload(it) }
        ItemKind.PLACE -> localId.toLongOrNull()?.let { dao.place(it) }?.let { placePayload(it) }
        ItemKind.TRAIL -> trailPayload(localId)
        ItemKind.COLLECTION -> localId.toLongOrNull()?.let { dao.collection(it) }?.let { collectionPayload(it) }
    }

    /** The fingerprint of the thing with [localId] as it is now; null if it's gone. */
    suspend fun fingerprint(kind: ItemKind, localId: String): String? = when (kind) {
        ItemKind.RECORDING -> localId.toLongOrNull()?.let { dao.recording(it) }?.let { recordingFingerprint(it) }
        ItemKind.TRAIL -> trailPayload(localId)?.let { trailFingerprint(it) }
        else -> payload(kind, localId)?.let { hash(it.toString()) }
    }

    /** The lists a trail is on; its name and place ("info") come from this phone's trail files, not the hiker. */
    private fun trailFingerprint(payload: JSONObject): String =
        hash(JSONObject().put("trail", payload.getString("trail")).put("lists", payload.getJSONObject("lists")).toString())

    /** Notes that the thing with [uid] now matches the account's copy, last changed there at [serverUpdated]. */
    suspend fun markSynced(kind: ItemKind, uid: String, fingerprint: String?, serverUpdated: Long?) {
        val row = dao.syncIdByUid(kind, uid) ?: return
        dao.putSyncId(row.copy(syncedFingerprint = fingerprint, serverUpdated = serverUpdated))
    }

    suspend fun forgetDeleted(kind: ItemKind, localId: String) = dao.deleteSyncId(kind, localId)

    suspend fun clearSynced() = dao.clearSynced()

    /**
     * After reading everything the account has ([onAccount], deletions included): what was synced before but isn't
     * there any more counts as never sent, so it goes up again. The account drops things without a deletion a
     * year after Pro ends (Session W4); the phone's copies are the hiker's and stay.
     */
    suspend fun forgetMissing(onAccount: Set<Pair<ItemKind, String>>) {
        dao.syncIds().filter { it.syncedFingerprint != null && (it.kind to it.uid) !in onAccount }.forEach { dao.clearSynced(it.kind, it.uid) }
    }

    // --- Applying ------------------------------------------------------------------------------------------------

    suspend fun apply(item: KeptItem, mode: ApplyMode, serverUpdated: Long? = null): ApplyOutcome = lock.withLock {
        val row = dao.syncIdByUid(item.kind, item.uid)
        val here = row?.let { exists(item.kind, it.localId) } == true
        val payload = item.payload
        if (payload == null) {
            if (mode == ApplyMode.RESTORE || row == null) return@withLock ApplyOutcome.SKIPPED
            if (!here) {
                dao.deleteSyncId(row.kind, row.localId)
                return@withLock ApplyOutcome.SKIPPED
            }
            if (row.syncedFingerprint != null && fingerprint(row.kind, row.localId) != row.syncedFingerprint) return@withLock ApplyOutcome.SKIPPED
            delete(row.kind, row.localId)
            dao.deleteSyncId(row.kind, row.localId)
            return@withLock ApplyOutcome.DELETED
        }
        when (mode) {
            ApplyMode.RESTORE -> {
                if (here) return@withLock merge(item.kind, row!!.localId, payload)
                val localId = write(item.kind, null, payload)
                // A lasting ID whose thing was deleted here points at the restored one now.
                row?.let { dao.deleteSyncId(it.kind, it.localId) }
                dao.putSyncId((row ?: SyncIdEntity(item.kind, localId, item.uid)).copy(localId = localId))
                ApplyOutcome.ADDED
            }
            ApplyMode.SYNC -> {
                if (row != null) {
                    val last = row.serverUpdated
                    if (serverUpdated != null && last != null && serverUpdated <= last) return@withLock ApplyOutcome.SKIPPED
                    // Deleted here since the last sync: the deletion goes up next.
                    if (!here && row.syncedFingerprint != null) return@withLock ApplyOutcome.SKIPPED
                    // Changed here since the last sync: this phone's goes up next.
                    if (here && row.syncedFingerprint != null && fingerprint(row.kind, row.localId) != row.syncedFingerprint) return@withLock ApplyOutcome.SKIPPED
                }
                val localId = write(item.kind, row?.localId?.takeIf { here }, payload)
                val fp = fingerprint(item.kind, localId)
                if (row != null && row.localId != localId) dao.deleteSyncId(row.kind, row.localId)
                dao.putSyncId(SyncIdEntity(item.kind, localId, item.uid, fp, serverUpdated))
                if (here) ApplyOutcome.REPLACED else ApplyOutcome.ADDED
            }
        }
    }

    private suspend fun exists(kind: ItemKind, localId: String): Boolean = when (kind) {
        ItemKind.ROUTE -> localId.toLongOrNull()?.let { dao.route(it) } != null
        ItemKind.RECORDING -> localId.toLongOrNull()?.let { dao.recording(it) } != null
        ItemKind.PLACE -> localId.toLongOrNull()?.let { dao.place(it) } != null
        ItemKind.TRAIL -> dao.savedTrail(localId).isNotEmpty()
        ItemKind.COLLECTION -> localId.toLongOrNull()?.let { dao.collection(it) } != null
    }

    private suspend fun delete(kind: ItemKind, localId: String) {
        when (kind) {
            ItemKind.ROUTE -> localId.toLongOrNull()?.let { dao.deleteRoute(it) }
            ItemKind.RECORDING -> localId.toLongOrNull()?.let { dao.deleteRecording(it) }
            ItemKind.PLACE -> localId.toLongOrNull()?.let { dao.deletePlace(it) }
            ItemKind.TRAIL -> dao.deleteSavedTrail(localId)
            ItemKind.COLLECTION -> localId.toLongOrNull()?.let { dao.deleteCollection(it) }
        }
        if (kind != ItemKind.COLLECTION && kind != ItemKind.TRAIL) dao.forgetInCollections(kind, localId)
    }

    /** Restore into something already here: lists and contents are merged; everything else stays as it is. */
    private suspend fun merge(kind: ItemKind, localId: String, payload: JSONObject): ApplyOutcome = when (kind) {
        ItemKind.TRAIL -> {
            val mine = dao.savedTrail(localId).associate { it.list to it.savedAt }
            val theirs = lists(payload)
            if (theirs.keys.all { it in mine }) ApplyOutcome.ALREADY_HERE
            else {
                dao.putSavedTrail(localId, theirs + mine)
                ApplyOutcome.MERGED
            }
        }
        ItemKind.COLLECTION -> {
            val c = dao.collection(localId.toLong())!!
            val before = dao.collectionItems(c.id).map { it.kind to it.itemId }.toSet()
            val items = collectionItems(c.id, payload).filter { (it.kind to it.itemId) !in before }
            if (items.isEmpty()) ApplyOutcome.ALREADY_HERE
            else {
                dao.putCollection(c, items, replaceItems = false)
                ApplyOutcome.MERGED
            }
        }
        else -> ApplyOutcome.ALREADY_HERE
    }

    /** Writes [payload] as the thing with [localId] (a new one when null). Returns its local ID. */
    private suspend fun write(kind: ItemKind, localId: String?, payload: JSONObject): String {
        val id = localId?.toLongOrNull() ?: 0L
        return when (kind) {
            ItemKind.ROUTE -> dao.putRoute(routeEntity(id, payload), waypoints(payload), stages(payload)).toString()
            ItemKind.RECORDING -> {
                val routeId = payload.optStringOrNull("route")?.let { dao.syncIdByUid(ItemKind.ROUTE, it)?.localId?.toLongOrNull() }
                dao.putRecording(recordingEntity(id, payload, routeId), trackPoints(payload), markers(payload)).toString()
            }
            ItemKind.PLACE -> dao.putPlace(placeEntity(id, payload)).toString()
            ItemKind.TRAIL -> {
                val trailId = localId ?: payload.getString("trail")
                dao.putSavedTrail(trailId, lists(payload))
                trailId
            }
            ItemKind.COLLECTION -> {
                val c = CollectionEntity(id, payload.getString("name"), instant(payload, "created"), instant(payload, "updated"))
                dao.putCollection(c, collectionItems(0, payload)).toString()
            }
        }
    }

    // --- Routes --------------------------------------------------------------------------------------------------

    private suspend fun routePayload(r: RouteEntity): JSONObject = JSONObject()
        .put("name", r.name)
        .put("mode", r.routingMode.name)
        .put("geometry", r.geometryPolyline)
        .put("distance", r.distanceMeters)
        .put("ascent", r.ascentMeters)
        .put("descent", r.descentMeters)
        .put("created", r.createdAt.toEpochMilli())
        .put("updated", r.updatedAt.toEpochMilli())
        .put(
            "waypoints",
            JSONArray(
                dao.waypoints(r.id).map { w ->
                    JSONObject().put("order", w.order).put("lat", w.lat).put("lon", w.lon).putOpt("ele", w.elevationMeters)
                        .putOpt("name", w.name).putOpt("poi", w.poiId).putOpt("legMode", w.legMode?.name).putOpt("legSource", w.legSource?.name)
                        .putOpt("legLine", w.legPolyline).putOpt("legFlags", w.legFlags)
                },
            ),
        )
        .put(
            "stages",
            JSONArray(
                dao.stages(r.id).map { s ->
                    JSONObject().put("order", s.order).put("name", s.name).put("start", s.startWaypoint).put("end", s.endWaypoint).putOpt("night", s.overnightPoiId)
                },
            ),
        )

    private fun routeEntity(id: Long, p: JSONObject) = RouteEntity(
        id = id,
        name = p.getString("name"),
        routingMode = enumOr<RoutingMode>(p.optString("mode"), null) ?: RoutingMode.SNAP_TO_TRAILS,
        geometryPolyline = p.getString("geometry"),
        distanceMeters = p.getDouble("distance"),
        ascentMeters = p.optDouble("ascent", 0.0),
        descentMeters = p.optDouble("descent", 0.0),
        createdAt = instant(p, "created"),
        updatedAt = instant(p, "updated"),
    )

    private fun waypoints(p: JSONObject) = p.optJSONArray("waypoints").objects().map { w ->
        WaypointEntity(
            0, 0, w.getInt("order"), w.getDouble("lat"), w.getDouble("lon"), w.optDoubleOrNull("ele"), w.optStringOrNull("name"), w.optStringOrNull("poi"),
            legMode = w.optStringOrNull("legMode")?.let { enumOr<RoutingMode>(it, null) },
            legSource = w.optStringOrNull("legSource")?.let { enumOr<LegSource>(it, null) },
            legPolyline = w.optStringOrNull("legLine"),
            legFlags = w.optStringOrNull("legFlags"),
        )
    }

    private fun stages(p: JSONObject) = p.optJSONArray("stages").objects().map { s ->
        StageEntity(0, 0, s.getInt("order"), s.getString("name"), s.getInt("start"), s.getInt("end"), s.optStringOrNull("night"))
    }

    // --- Recordings ----------------------------------------------------------------------------------------------

    private suspend fun recordingFingerprint(r: RecordingEntity): String {
        val routeUid = r.routeId?.let { routeUidIfAny(it) }
        return hash(
            listOf(
                r.name, r.status, r.startedAt.toEpochMilli(), r.endedAt?.toEpochMilli(), r.distanceMeters, r.movingTimeMillis, r.ascentMeters,
                r.descentMeters, routeUid, r.steps, r.caloriesKcal, r.averageHeartRate, r.maxHeartRate, dao.trackPointCount(r.id), dao.markers(r.id).size,
            ).joinToString("|"),
        )
    }

    private suspend fun routeUidIfAny(routeId: Long): String? =
        dao.route(routeId)?.let { uidOf(ItemKind.ROUTE, routeId.toString()) }

    private suspend fun recordingPayload(r: RecordingEntity): JSONObject {
        val points = dao.trackPoints(r.id)
        return recordingPayload(r, points).putOpt("line", line(points)).putOpt("story", story(r, points))
    }

    /** The track simplified, one polyline per stretch: what the website draws when it shows every hike at once (W4). */
    private fun line(points: List<TrackPointEntity>): JSONArray? {
        val segments = points.groupBy { it.segment }.values.map { seg -> seg.map { GeoPoint(it.lat, it.lon) } }
        return TripReports.fit(segments, LINE_POINTS).takeIf { it.isNotEmpty() }?.let { l -> JSONArray(l.map { PolylineCodec.encode(it) }) }
    }

    /**
     * What the hike's timeline needs and the website can't look up (W4): the named places it passed, from this
     * phone's downloaded states, and the forecast kept at its start. Null when there's neither.
     */
    private suspend fun story(r: RecordingEntity, points: List<TrackPointEntity>): JSONObject? {
        if (points.isEmpty()) return null
        val near = dao.placesIn(
            points.minOf { it.lat } - PLACES_PAD, points.minOf { it.lon } - PLACES_PAD, points.maxOf { it.lat } + PLACES_PAD, points.maxOf { it.lon } + PLACES_PAD,
            HikeTimeline.PLACES,
        )
        val passed = if (near.isEmpty()) emptyList() else {
            HikeTimeline.build(points.map { it.asModel() }, places = near.map { it.asModel() }, ascentMeters = r.ascentMeters).filterIsInstance<Moment.Place>()
        }
        val weather = dao.weather(r.id)
        if (passed.isEmpty() && weather == null) return null
        return JSONObject()
            .put(
                "places",
                JSONArray(
                    passed.map { p ->
                        JSONObject().put("time", p.time.toEpochMilli()).put("lat", p.point.latitude).put("lon", p.point.longitude)
                            .put("name", p.name).put("category", p.category.name).put("summit", p.summit)
                    },
                ),
            )
            .putOpt("weather", weather?.let { JSONObject().put("time", it.at.toEpochMilli()).put("celsius", it.temperatureC).put("summary", it.summary) })
    }

    private suspend fun recordingPayload(r: RecordingEntity, points: List<TrackPointEntity>): JSONObject = JSONObject()
        .put("name", r.name)
        .put("started", r.startedAt.toEpochMilli())
        .putOpt("ended", r.endedAt?.toEpochMilli())
        .put("distance", r.distanceMeters)
        .put("moving", r.movingTimeMillis)
        .put("ascent", r.ascentMeters)
        .put("descent", r.descentMeters)
        .putOpt("route", r.routeId?.let { routeUidIfAny(it) })
        .putOpt("origin", r.origin.takeIf { it.isNotEmpty() })
        .putOpt("steps", r.steps)
        .putOpt("calories", r.caloriesKcal)
        .putOpt("avgHeartRate", r.averageHeartRate)
        .putOpt("maxHeartRate", r.maxHeartRate)
        .put("track", Track.encode(points))
        .put(
            "markers",
            JSONArray(
                dao.markers(r.id).map { m ->
                    JSONObject().put("time", m.time.toEpochMilli()).put("lat", m.lat).put("lon", m.lon).putOpt("ele", m.elevationMeters).put("kind", m.kind).put("label", m.label)
                },
            ),
        )

    private fun recordingEntity(id: Long, p: JSONObject, routeId: Long?) = RecordingEntity(
        id = id,
        name = p.getString("name"),
        status = RecordingStatus.FINISHED,
        startedAt = instant(p, "started"),
        endedAt = p.optLongOrNull("ended")?.let(Instant::ofEpochMilli),
        distanceMeters = p.optDouble("distance", 0.0),
        movingTimeMillis = p.optLong("moving", 0L),
        ascentMeters = p.optDouble("ascent", 0.0),
        descentMeters = p.optDouble("descent", 0.0),
        routeId = routeId,
        steps = p.optLongOrNull("steps"),
        caloriesKcal = p.optDoubleOrNull("calories"),
        averageHeartRate = p.optLongOrNull("avgHeartRate")?.toInt(),
        maxHeartRate = p.optLongOrNull("maxHeartRate")?.toInt(),
        origin = p.optStringOrNull("origin").orEmpty(),
    )

    private fun trackPoints(p: JSONObject): List<TrackPointEntity> = p.optStringOrNull("track")?.let { Track.decode(it) }.orEmpty()

    private fun markers(p: JSONObject) = p.optJSONArray("markers").objects().map { m ->
        FieldMarkerEntity(0, 0, Instant.ofEpochMilli(m.getLong("time")), m.getDouble("lat"), m.getDouble("lon"), m.optDoubleOrNull("ele"), m.getString("kind"), m.optString("label"))
    }

    // --- Places, saved trails and collections ----------------------------------------------------------------

    private fun placePayload(pl: PlaceEntity): JSONObject = JSONObject()
        .put("name", pl.name)
        .put("lat", pl.lat)
        .put("lon", pl.lon)
        .putOpt("ele", pl.elevationMeters)
        .putOpt("description", pl.description)
        .putOpt("symbol", pl.symbol)
        .putOpt("time", pl.time?.toEpochMilli())
        .put("created", pl.createdAt.toEpochMilli())

    private fun placeEntity(id: Long, p: JSONObject) = PlaceEntity(
        id, p.getString("name"), p.getDouble("lat"), p.getDouble("lon"), p.optDoubleOrNull("ele"), p.optStringOrNull("description"),
        p.optStringOrNull("symbol"), p.optLongOrNull("time")?.let(Instant::ofEpochMilli), instant(p, "created"),
    )

    private suspend fun trailPayload(trailId: String): JSONObject? {
        val rows = dao.savedTrail(trailId).takeIf { it.isNotEmpty() } ?: return null
        val lists = JSONObject()
        rows.sortedBy { it.list }.forEach { lists.put(it.list.name, it.savedAt.toEpochMilli()) }
        // Its name and where it is, for the website, which has no trail files (W4). Other phones have their own.
        val info = dao.trailInfo(trailId)?.let { t ->
            JSONObject().put("name", t.name).put("length", Math.round(t.lengthMeters)).put("lat", t.startLat).put("lon", t.startLon).putOpt("region", t.region)
        }
        return JSONObject().put("trail", trailId).put("lists", lists).putOpt("info", info)
    }

    private fun lists(p: JSONObject): Map<SavedList, Instant> {
        val lists = p.optJSONObject("lists") ?: return emptyMap()
        return lists.keys().asSequence().mapNotNull { key -> enumOr<SavedList>(key, null)?.let { it to Instant.ofEpochMilli(lists.getLong(key)) } }.toMap()
    }

    private suspend fun collectionPayload(c: CollectionEntity): JSONObject {
        val items = JSONArray()
        for (i in dao.collectionItems(c.id)) {
            // Things in a collection are named by lasting ID; one that's gone from the phone is left out.
            val uid = if (i.kind == ItemKind.TRAIL) i.itemId else if (exists(i.kind, i.itemId)) uidOf(i.kind, i.itemId) else continue
            items.put(JSONObject().put("kind", i.kind.name).put("uid", uid).put("added", i.addedAt.toEpochMilli()))
        }
        return JSONObject().put("name", c.name).put("created", c.createdAt.toEpochMilli()).put("updated", c.updatedAt.toEpochMilli()).put("items", items)
    }

    /** A collection's contents as rows on this phone: things not here (yet) are left out, trails always kept. */
    private suspend fun collectionItems(collectionId: Long, p: JSONObject): List<CollectionItemEntity> =
        p.optJSONArray("items").objects().mapNotNull { o ->
            val kind = enumOr<ItemKind>(o.optString("kind"), null) ?: return@mapNotNull null
            val uid = o.optString("uid").ifEmpty { return@mapNotNull null }
            val localId = if (kind == ItemKind.TRAIL) uid else dao.syncIdByUid(kind, uid)?.localId?.takeIf { exists(kind, it) } ?: return@mapNotNull null
            CollectionItemEntity(collectionId, kind, localId, Instant.ofEpochMilli(o.optLong("added", 0L)))
        }

    companion object {
        /**
         * Raised when hikes and saved trails gain something for the website, so sync sends them all once more (2, W4:
         * a hike's line and story, a trail's name). Not part of the fingerprints: those say what the hiker changed,
         * and a raised one would make a hike deleted on another phone look changed here, and bring it back.
         */
        const val PAYLOAD_VERSION = 2

        /** Points kept on a hike's line for the website's Your map. */
        private const val LINE_POINTS = 300
        private const val PLACES_PAD = 0.002

        /** The order a restore applies things in: what collections and hikes point to comes first. */
        val ORDER = listOf(ItemKind.ROUTE, ItemKind.RECORDING, ItemKind.PLACE, ItemKind.TRAIL, ItemKind.COLLECTION)

        internal fun hash(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }.take(32)

        private fun instant(p: JSONObject, key: String): Instant = Instant.ofEpochMilli(p.optLong(key, 0L))

        private inline fun <reified E : Enum<E>> enumOr(name: String, fallback: E?): E? = enumValues<E>().firstOrNull { it.name == name } ?: fallback
    }
}

/** A hike's track points, packed as columns of numbers, gzipped and in base64: about a tenth the size of plain JSON. */
internal object Track {
    private val COLUMNS = listOf("t", "lat", "lon", "ele", "acc", "spd", "brg", "seg", "hr", "cad", "temp", "hum", "pres")

    fun encode(points: List<TrackPointEntity>): String {
        val cols = COLUMNS.associateWith { JSONArray() }
        val start = points.firstOrNull()?.timestamp?.toEpochMilli() ?: 0L
        for (p in points) {
            cols.getValue("t").put(p.timestamp.toEpochMilli() - start)
            cols.getValue("lat").put(p.lat)
            cols.getValue("lon").put(p.lon)
            cols.getValue("ele").put(p.elevationMeters ?: JSONObject.NULL)
            cols.getValue("acc").put(p.accuracyMeters?.toDouble() ?: JSONObject.NULL)
            cols.getValue("spd").put(p.speedMetersPerSecond?.toDouble() ?: JSONObject.NULL)
            cols.getValue("brg").put(p.bearingDegrees?.toDouble() ?: JSONObject.NULL)
            cols.getValue("seg").put(p.segment)
            cols.getValue("hr").put(p.heartRate ?: JSONObject.NULL)
            cols.getValue("cad").put(p.cadence ?: JSONObject.NULL)
            cols.getValue("temp").put(p.temperatureC ?: JSONObject.NULL)
            cols.getValue("hum").put(p.humidityPercent ?: JSONObject.NULL)
            cols.getValue("pres").put(p.pressureHpa ?: JSONObject.NULL)
        }
        val json = JSONObject().put("start", start).also { o -> cols.forEach { (k, v) -> o.put(k, v) } }.toString()
        val bytes = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(json.toByteArray()) } }.toByteArray()
        return Base64.getEncoder().encodeToString(bytes)
    }

    fun decode(text: String): List<TrackPointEntity> {
        val json = GZIPInputStream(ByteArrayInputStream(Base64.getDecoder().decode(text))).use { it.readBytes().toString(Charsets.UTF_8) }
        val o = JSONObject(json)
        val start = o.optLong("start", 0L)
        val t = o.getJSONArray("t")
        fun col(name: String) = o.optJSONArray(name)
        val lat = col("lat")!!
        val lon = col("lon")!!
        return (0 until t.length()).map { i ->
            TrackPointEntity(
                recordingId = 0,
                timestamp = Instant.ofEpochMilli(start + t.getLong(i)),
                lat = lat.getDouble(i),
                lon = lon.getDouble(i),
                elevationMeters = col("ele")?.numberOrNull(i),
                accuracyMeters = col("acc")?.numberOrNull(i)?.toFloat(),
                speedMetersPerSecond = col("spd")?.numberOrNull(i)?.toFloat(),
                bearingDegrees = col("brg")?.numberOrNull(i)?.toFloat(),
                segment = col("seg")?.optInt(i, 0) ?: 0,
                heartRate = col("hr")?.numberOrNull(i)?.toInt(),
                cadence = col("cad")?.numberOrNull(i)?.toInt(),
                temperatureC = col("temp")?.numberOrNull(i),
                humidityPercent = col("hum")?.numberOrNull(i),
                pressureHpa = col("pres")?.numberOrNull(i),
            )
        }
    }

    private fun JSONArray.numberOrNull(i: Int): Double? = if (isNull(i)) null else optDouble(i).takeIf { !it.isNaN() }
}

internal fun JSONArray?.objects(): List<JSONObject> = this?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()
internal fun JSONObject.optStringOrNull(key: String): String? = if (isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }
internal fun JSONObject.optDoubleOrNull(key: String): Double? = if (isNull(key)) null else optDouble(key).takeIf { !it.isNaN() }
internal fun JSONObject.optLongOrNull(key: String): Long? = if (isNull(key) || !has(key)) null else optLong(key)
