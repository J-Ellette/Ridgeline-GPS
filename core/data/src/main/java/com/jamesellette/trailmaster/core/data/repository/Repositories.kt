/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.repository

import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.DownloadStatus
import com.jamesellette.trailmaster.core.model.Hazard
import com.jamesellette.trailmaster.core.model.OfflineRegion
import com.jamesellette.trailmaster.core.model.Poi
import com.jamesellette.trailmaster.core.model.PoiCategory
import com.jamesellette.trailmaster.core.model.Recording
import com.jamesellette.trailmaster.core.model.Route
import com.jamesellette.trailmaster.core.model.SavedList
import com.jamesellette.trailmaster.core.model.TrackPoint
import com.jamesellette.trailmaster.core.model.TrailFilter
import com.jamesellette.trailmaster.core.model.GaugeReading
import com.jamesellette.trailmaster.core.model.FieldMarker
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.Trail
import com.jamesellette.trailmaster.core.model.TrailSpecies
import com.jamesellette.trailmaster.core.data.offline.OfflineDraft
import com.jamesellette.trailmaster.core.model.OfflineRegionSpec
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

interface TrailRepository {
    fun observeTrail(id: String): Flow<Trail?>
    fun observeTrailCount(): Flow<Int>

    /** Offline full-text search over trail names and descriptions. */
    fun search(query: String, limit: Int = 50): Flow<List<Trail>>
    fun trailsInArea(bounds: BoundingBox, limit: Int = 200): Flow<List<Trail>>

    /**
     * Explore: trails passing [filter], in [area] and/or matching [text] (offline full-text search).
     * With [near], nearest start first; otherwise trails mostly inside [area] first, then longest.
     * Blank [text] means no text search.
     */
    fun find(
        filter: TrailFilter = TrailFilter(),
        area: BoundingBox? = null,
        text: String? = null,
        near: GeoPoint? = null,
        limit: Int = 200,
    ): Flow<List<Trail>>

    /** Whether any installed trail says if it needs a permit (until then the filter means nothing). */
    fun observeHasPermitData(): Flow<Boolean>

    /** Recent Explore searches, newest first. */
    fun observeRecentSearches(limit: Int = 8): Flow<List<String>>
    suspend fun addRecentSearch(text: String)
    suspend fun clearRecentSearches()

    suspend fun upsert(trails: List<Trail>)

    /** Species reported near a trail (from its trail file), most-observed first; empty if none. */
    fun observeSpecies(trailId: String): Flow<List<TrailSpecies>>

    /** The lists [trailId] is saved to. */
    fun observeSavedLists(trailId: String): Flow<Set<SavedList>>

    /** Trails saved to [list], most recently saved first. */
    fun observeSavedTrails(list: SavedList): Flow<List<Trail>>

    /** Adds [trailId] to [list], or takes it off. A saved trail stays on the phone. */
    suspend fun setSaved(trailId: String, list: SavedList, saved: Boolean)
}

interface RouteRepository {
    /** Route summaries, without waypoints or stages. */
    fun observeRoutes(): Flow<List<Route>>
    fun observeRoute(id: Long): Flow<Route?>

    /** Inserts or updates the route with its waypoints and stages. Returns its ID. */
    suspend fun save(route: Route): Long
    suspend fun delete(id: Long)
}

interface PoiRepository {
    fun observePoi(id: String): Flow<Poi?>
    fun poisInArea(bounds: BoundingBox, categories: Set<PoiCategory> = PoiCategory.entries.toSet(), limit: Int = 5_000): Flow<List<Poi>>

    /** POIs and towns on the phone whose name contains [text], nearest to [near] first. Works offline. */
    fun searchPois(text: String, near: GeoPoint?, limit: Int = 20): Flow<List<Poi>>

    /** How many POIs are on the phone (they come with each state's trails). */
    fun observePoiCount(): Flow<Int>

    /** The cached reading from the gauge nearest a stream crossing, if one was fetched. */
    fun observeGauge(poiId: String): Flow<GaugeReading?>

    /** Fetches the nearest gauge's latest reading for [poi] and caches it; false if there's no gauge nearby. Throws IOException offline. */
    suspend fun refreshGauge(poi: Poi): Boolean
    suspend fun upsert(pois: List<Poi>)
}

interface RecordingRepository {
    fun observeRecordings(): Flow<List<Recording>>
    fun observeRecording(id: Long): Flow<Recording?>
    fun observeTrackPoints(recordingId: Long): Flow<List<TrackPoint>>

    /** Starts a new recording in the RECORDING state. Returns its ID. */
    suspend fun start(name: String, routeId: Long? = null): Long
    suspend fun update(recording: Recording)
    suspend fun addTrackPoint(point: TrackPoint)

    /** A recording left RECORDING or PAUSED, e.g. after a crash, for resuming. */
    suspend fun findUnfinished(): Recording?
    suspend fun delete(id: Long)

    /** Field markers dropped on a recording (Session 18B), oldest first. */
    fun observeMarkers(recordingId: Long): Flow<List<FieldMarker>>
    suspend fun addMarker(marker: FieldMarker): Long
    suspend fun deleteMarker(id: Long)

    /** Heart rates by track point ID, from a watch afterwards (Session 19A). */
    suspend fun setHeartRates(byPointId: Map<Long, Int>)
}

interface OfflineRegionRepository {
    fun observeRegions(): Flow<List<OfflineRegion>>
    fun observeRegion(id: Long): Flow<OfflineRegion?>
    suspend fun create(region: OfflineRegion): Long
    suspend fun updateProgress(id: Long, status: DownloadStatus, downloadedBytes: Long)

    /** Cancels any download and deletes the region and the tiles no other region uses. */
    suspend fun delete(id: Long)

    /** Saves the region and starts downloading it. Returns its ID. */
    suspend fun startDownload(spec: OfflineRegionSpec, wifiOnly: Boolean): Long
    suspend fun pause(id: Long)
    suspend fun resume(id: Long)

    /** Downloads every tile again, for fresh maps. */
    suspend fun refresh(id: Long)

    /** The area picked on the map or from a route, waiting for the download screen. */
    val draft: StateFlow<OfflineDraft?>
    fun setDraft(draft: OfflineDraft?)

    /** The Explore map shows its "pick an area" frame while this is true. */
    val selectingArea: StateFlow<Boolean>
    fun setSelectingArea(active: Boolean)

    /** The Ridgeline Outdoors map version on our host now, or null if unknown (e.g. offline). */
    suspend fun latestMapVersion(): String?

    /** "Show on map": the Explore map moves here, then clears it. */
    val focus: StateFlow<BoundingBox?>
    fun showOnMap(bounds: BoundingBox?)
}

/** Hazard reports kept on the phone (Session 23): fetched ones, and the hiker's own until they're sent. */
interface HazardRepository {
    fun activeHazards(bounds: BoundingBox): Flow<List<Hazard>>
    suspend fun report(hazard: Hazard)
    suspend fun deleteExpired(): Int
    fun observe(id: String): Flow<Hazard?>
    suspend fun get(id: String): Hazard?
    suspend fun delete(id: String)
    /** Reports made here and not yet sent, oldest first. */
    suspend fun unsent(): List<Hazard>
    /** What the server lists for [bounds] replaces what was fetched there before; unsent reports stay. */
    suspend fun replaceArea(bounds: BoundingBox, fetched: List<Hazard>)
    /** Signing out: this account's reports (sent or not) leave the phone. */
    suspend fun forgetMine()
}

/** A recording's origin (Session E03): recorded in the app. */
const val ORIGIN_RECORDED = "RECORDED"

/** A recording's origin (Session E03): imported from a file. */
const val ORIGIN_IMPORTED = "IMPORTED"
