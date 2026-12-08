/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.library

import com.jamesellette.trailmaster.core.data.repository.RecordingRepository
import com.jamesellette.trailmaster.core.data.repository.RouteRepository
import com.jamesellette.trailmaster.core.data.repository.TrailRepository
import com.jamesellette.trailmaster.core.database.asModel
import com.jamesellette.trailmaster.core.database.dao.CollectionDao
import com.jamesellette.trailmaster.core.database.entity.CollectionEntity
import com.jamesellette.trailmaster.core.interop.FileWaypoint
import com.jamesellette.trailmaster.core.interop.GeoFile
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.ItemCollection
import com.jamesellette.trailmaster.core.model.ItemKind
import com.jamesellette.trailmaster.core.model.ItemRef
import com.jamesellette.trailmaster.core.model.LibraryEntry
import java.time.Clock
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** What a set of kept things looks like on a map: lines (routes, tracks, trails) and pins (places). */
data class MapContents(val lines: List<List<GeoPoint>>, val points: List<GeoPoint>) {
    val all: List<GeoPoint> get() = lines.flatten() + points
}

/**
 * Everything the hiker keeps, as one list (Session 23D: searching all of it), and their collections:
 * named sets of routes, recordings, places and trails, each with a map, totals, an offline download
 * and a zip of GPX files.
 */
interface CollectionsRepository {
    /** Routes, recordings, places and saved trails, newest first. */
    fun observeLibrary(): Flow<List<LibraryEntry>>

    fun observeCollections(): Flow<List<ItemCollection>>
    fun observeCollection(id: Long): Flow<ItemCollection?>

    /** What's in a collection, newest added first (each entry's time is when it was added). Deleted things drop out. */
    fun observeEntries(id: Long): Flow<List<LibraryEntry>>

    /** The collections [ref] is in. */
    fun observeMembership(ref: ItemRef): Flow<Set<Long>>

    /** A new collection, holding [items] from the start. Returns its ID. */
    suspend fun create(name: String, items: List<ItemRef> = emptyList()): Long
    suspend fun rename(id: Long, name: String)
    suspend fun delete(id: Long)
    suspend fun add(id: Long, items: List<ItemRef>)
    suspend fun remove(id: Long, items: List<ItemRef>)

    /** Puts [ref] in exactly [collectionIds]. */
    suspend fun setMembership(ref: ItemRef, collectionIds: Set<Long>)

    /** The lines and pins of [refs], for a map and an offline download. */
    suspend fun mapContents(refs: List<ItemRef>): MapContents

    /** Each of [refs] as its own file (a zip of GPX files). */
    suspend fun files(refs: List<ItemRef>): List<GeoFile>
}

internal class RoomCollectionsRepository @Inject constructor(
    private val dao: CollectionDao,
    private val library: LibraryRepository,
    private val trails: TrailRepository,
    private val routes: RouteRepository,
    private val recordings: RecordingRepository,
    private val clock: Clock,
) : CollectionsRepository {
    override fun observeLibrary(): Flow<List<LibraryEntry>> = combine(
        library.observeRoutes(),
        library.observeRecordings(),
        library.observePlaces(),
        dao.observeSavedTrails(),
    ) { routeList, recordingList, placeList, saved ->
        val routeEntries = routeList.map { r -> LibraryEntry(ItemRef.route(r.id), r.name, r.createdAt, r.distanceMeters, r.ascentMeters) }
        val recordingEntries = recordingList.map { r -> LibraryEntry(ItemRef.recording(r.id), r.name, r.startedAt, r.distanceMeters, r.ascentMeters) }
        val placeEntries = placeList.map { p -> LibraryEntry(ItemRef.place(p.id), p.name, p.createdAt, point = p.point, extra = p.description) }
        val trailEntries = saved.groupBy { it.trail.id }.map { (_, rows) ->
            val t = rows.first().trail.asModel()
            LibraryEntry(
                ItemRef.trail(t.id), t.name, rows.maxOf { it.savedAt }, t.lengthMeters, t.ascentMeters,
                point = t.start, extra = t.description.ifBlank { null }, lists = rows.map { it.list }.toSet(),
            )
        }
        (routeEntries + recordingEntries + placeEntries + trailEntries).sortedByDescending { it.time }
    }

    override fun observeCollections(): Flow<List<ItemCollection>> = dao.observeAll().map { rows ->
        rows.map { (c, count) -> ItemCollection(c.id, c.name, c.createdAt, c.updatedAt, count) }
    }

    override fun observeCollection(id: Long): Flow<ItemCollection?> =
        combine(dao.observe(id), dao.observeItems(id)) { c, items -> c?.let { ItemCollection(it.id, it.name, it.createdAt, it.updatedAt, items.size) } }

    override fun observeEntries(id: Long): Flow<List<LibraryEntry>> = combine(dao.observeItems(id), observeLibrary()) { items, all ->
        val byRef = all.associateBy { it.ref }
        items.mapNotNull { item ->
            val ref = ItemRef(item.kind, item.itemId)
            val known = byRef[ref] ?: if (item.kind == ItemKind.TRAIL) trailEntry(item.itemId) else null
            known?.copy(time = item.addedAt)
        }
    }

    /** A trail in a collection that isn't on Wishlist or Done. */
    private suspend fun trailEntry(id: String): LibraryEntry? {
        val t = trails.observeTrail(id).first() ?: return null
        return LibraryEntry(ItemRef.trail(t.id), t.name, t.updatedAt, t.lengthMeters, t.ascentMeters, point = t.start, extra = t.description.ifBlank { null })
    }

    override fun observeMembership(ref: ItemRef): Flow<Set<Long>> = dao.observeMembership(ref.kind, ref.id).map { it.toSet() }

    override suspend fun create(name: String, items: List<ItemRef>): Long {
        val now = clock.instant()
        val id = dao.insert(CollectionEntity(name = clean(name), createdAt = now, updatedAt = now))
        if (items.isNotEmpty()) dao.add(id, items.map { it.kind to it.id }, now)
        return id
    }

    override suspend fun rename(id: Long, name: String) = dao.rename(id, clean(name), clock.instant())
    override suspend fun delete(id: Long) = dao.delete(id)
    override suspend fun add(id: Long, items: List<ItemRef>) = dao.add(id, items.map { it.kind to it.id }, clock.instant())
    override suspend fun remove(id: Long, items: List<ItemRef>) = dao.remove(id, items.map { it.kind to it.id }, clock.instant())
    override suspend fun setMembership(ref: ItemRef, collectionIds: Set<Long>) = dao.setMembership(ref.kind, ref.id, collectionIds, clock.instant())

    override suspend fun mapContents(refs: List<ItemRef>): MapContents {
        val lines = mutableListOf<List<GeoPoint>>()
        val points = mutableListOf<GeoPoint>()
        for (ref in refs) {
            when (ref.kind) {
                ItemKind.ROUTE -> ref.id.toLongOrNull()?.let { routes.observeRoute(it).first() }?.geometry?.let { lines += it }
                ItemKind.RECORDING -> ref.id.toLongOrNull()?.let { id ->
                    recordings.observeTrackPoints(id).first().groupBy { it.segment }.toSortedMap().values.forEach { seg -> lines += seg.map { it.point } }
                }
                ItemKind.TRAIL -> trails.observeTrail(ref.id).first()?.let { t -> lines += t.geometry; lines += t.branches }
                ItemKind.PLACE -> ref.id.toLongOrNull()?.let { id -> library.observePlaces().first().firstOrNull { it.id == id } }?.let { points += it.point }
                ItemKind.COLLECTION -> Unit
            }
        }
        return MapContents(lines.filter { it.size >= 2 }, points)
    }

    override suspend fun files(refs: List<ItemRef>): List<GeoFile> {
        val places = library.observePlaces().first().associateBy { it.id.toString() }
        return refs.mapNotNull { ref ->
            when (ref.kind) {
                ItemKind.ROUTE -> ref.id.toLongOrNull()?.let { library.routeFile(it) }
                ItemKind.RECORDING -> ref.id.toLongOrNull()?.let { library.recordingFile(it) }
                ItemKind.TRAIL -> trails.observeTrail(ref.id).first()?.let { LibraryFiles.trailFile(it) }
                ItemKind.PLACE -> places[ref.id]?.let { p -> GeoFile(p.name, waypoints = listOf(FileWaypoint(p.name, p.point, p.description, p.time, p.symbol))) }
                ItemKind.COLLECTION -> null
            }
        }
    }

    private fun clean(name: String) = name.trim().take(MAX_NAME).ifBlank { "Collection" }

    private companion object {
        const val MAX_NAME = 80
    }
}
