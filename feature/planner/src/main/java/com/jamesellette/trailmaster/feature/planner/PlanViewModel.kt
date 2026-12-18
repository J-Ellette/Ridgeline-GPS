/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.planner

import com.jamesellette.trailmaster.core.interop.readAtMost
import com.jamesellette.trailmaster.core.data.usermaps.UserMaps
import com.jamesellette.trailmaster.core.data.usermaps.UserMapException
import com.jamesellette.trailmaster.core.data.usermaps.Mbtiles
import com.jamesellette.trailmaster.core.data.usermaps.geopdf.FileSource
import com.jamesellette.trailmaster.core.data.usermaps.geopdf.GeoPdf
import com.jamesellette.trailmaster.core.data.usermaps.geopdf.GeoPdfException
import com.jamesellette.trailmaster.core.data.usermaps.geopdf.GeoPdfMap
import com.jamesellette.trailmaster.core.data.usermaps.geopdf.GeoPdfTiler
import com.jamesellette.trailmaster.core.data.usermaps.geopdf.PdfDocument
import com.jamesellette.trailmaster.core.data.usermaps.geopdf.TilePlan
import android.graphics.Bitmap
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import android.content.Context
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.library.Exports
import com.jamesellette.trailmaster.core.data.library.LibraryRepository
import com.jamesellette.trailmaster.core.data.library.LikelyDuplicate
import com.jamesellette.trailmaster.core.data.library.TracksAs
import com.jamesellette.trailmaster.core.data.offline.OfflineDraft
import com.jamesellette.trailmaster.core.data.repository.EntitlementRepository
import com.jamesellette.trailmaster.core.data.repository.OfflineRegionRepository
import com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository
import com.jamesellette.trailmaster.core.model.ImportCounts
import com.jamesellette.trailmaster.core.interop.GeoFile
import com.jamesellette.trailmaster.core.interop.GeoFiles
import com.jamesellette.trailmaster.core.interop.GeoFormat
import com.jamesellette.trailmaster.core.interop.GeoFormatException
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.LayerSelection
import com.jamesellette.trailmaster.core.model.OfflineArea
import com.jamesellette.trailmaster.core.model.Place
import com.jamesellette.trailmaster.core.model.Recording
import com.jamesellette.trailmaster.core.model.Route
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.DayPlanning
import com.jamesellette.trailmaster.core.model.ElevationProfile
import com.jamesellette.trailmaster.core.model.Poi
import com.jamesellette.trailmaster.core.model.RouteDay
import com.jamesellette.trailmaster.core.model.RouteDraft
import com.jamesellette.trailmaster.core.model.splitAt
import com.jamesellette.trailmaster.core.model.HikingPace
import com.jamesellette.trailmaster.core.model.RouteDrafts
import com.jamesellette.trailmaster.feature.map.ProfileState
import com.jamesellette.trailmaster.feature.map.streamCrossingsNear
import com.jamesellette.trailmaster.feature.map.terrain.TrailElevation
import kotlinx.coroutines.withContext

/** The Plan tab's library: routes, recordings and places, and exports of them. */
@HiltViewModel
class PlanViewModel @Inject constructor(
    private val library: LibraryRepository,
    private val exports: Exports,
    private val collections: com.jamesellette.trailmaster.core.data.library.CollectionsRepository,
    preferences: UserPreferencesRepository,
    entitlements: EntitlementRepository,
) : ViewModel() {
    val routes: StateFlow<List<Route>> = library.observeRoutes().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val recordings: StateFlow<List<Recording>> = library.observeRecordings().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val places: StateFlow<List<Place>> = library.observePlaces().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Everything kept, as one list (Session 23D): what search looks through and the Trails tab lists. */
    val entries: StateFlow<List<com.jamesellette.trailmaster.core.model.LibraryEntry>> = collections.observeLibrary()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val collectionList: StateFlow<List<com.jamesellette.trailmaster.core.model.ItemCollection>> = collections.observeCollections()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val layers: StateFlow<LayerSelection?> = combine(preferences.preferences, entitlements.tier) { prefs, tier ->
        prefs.mapLayers.allowedFor(tier)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    suspend fun statsCsv(): File = exports.writeCsv(library.recordingStats(), "Ridgeline GPS hikes")
    suspend fun placesFile(format: GeoFormat): File = exports.write(library.placesFile(), format, "My places")

    /** The lines and pins of [refs] (the saved trails' map). */
    suspend fun mapOf(refs: List<com.jamesellette.trailmaster.core.model.ItemRef>) = collections.mapContents(refs)

    fun createCollection(name: String, onDone: (Long) -> Unit) {
        viewModelScope.launch { onDone(collections.create(name)) }
    }
}

/** What a library item page shows: a route or a recording, as lines, waypoints and numbers. */
data class LibraryItem(
    val kind: LibraryKind,
    val id: Long,
    val name: String,
    val lines: List<List<GeoPoint>>,
    val waypoints: List<Pair<String?, GeoPoint>>,
    val distanceMeters: Double,
    val ascentMeters: Double,
    val descentMeters: Double,
    val start: Instant? = null,
    val moving: Duration? = null,
    /** A recording's heart rate, steps and calories (Session 19A), when there are any. */
    val averageHeartRate: Int? = null,
    val maxHeartRate: Int? = null,
    val steps: Long? = null,
    val caloriesKcal: Double? = null,
)

enum class LibraryKind { ROUTE, RECORDING }

/** A day of a multi-day route with its own profile, overnight stop and water (with distances into the day). */
data class DayInfo(
    val day: RouteDay,
    val profile: ElevationProfile?,
    val overnight: Poi?,
    val water: List<Pair<Poi, Double>>,
    /** Tide-limited sections on the day's stretch (Session D01). */
    val tides: List<com.jamesellette.trailmaster.core.model.TideSection> = emptyList(),
)

/** A campsite, shelter or lodging near the route where a day could end. */
data class StopCandidate(val poi: Poi, val alongMeters: Double, val offMeters: Double)

data class DaysState(val days: List<DayInfo>, val candidates: List<StopCandidate>, val selected: Int? = null)

@HiltViewModel
class LibraryItemViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val library: LibraryRepository,
    private val exports: Exports,
    private val offline: OfflineRegionRepository,
    private val preferences: UserPreferencesRepository,
    entitlements: EntitlementRepository,
    private val routes: com.jamesellette.trailmaster.core.data.repository.RouteRepository,
    @param:ApplicationContext private val context: Context,
    private val pois: com.jamesellette.trailmaster.core.data.repository.PoiRepository,
    private val healthHikes: com.jamesellette.trailmaster.core.integration.health.HealthConnectHikes,
    private val recordingRepo: com.jamesellette.trailmaster.core.data.repository.RecordingRepository,
    private val integrations: com.jamesellette.trailmaster.core.integration.IntegrationManager,
    /** "Start hike" (Session 20A). */
    val startHike: com.jamesellette.trailmaster.core.data.navigation.StartHike,
    private val tides: com.jamesellette.trailmaster.core.data.hazards.TideRepository,
) : ViewModel() {
    private val kind = LibraryKind.valueOf(checkNotNull(savedState.get<String>(KIND_KEY)))
    private val id = checkNotNull(savedState.get<Long>(ID_KEY))

    /** What "Start hike" follows: this route, or this recording's track (an imported GPX, a past hike). */
    fun followTarget(name: String) = com.jamesellette.trailmaster.core.model.FollowTarget(
        if (kind == LibraryKind.ROUTE) com.jamesellette.trailmaster.core.model.FollowKind.ROUTE else com.jamesellette.trailmaster.core.model.FollowKind.RECORDING,
        id.toString(),
        name,
    )

    /** A recording with the apps hikes are sent to (Session 19B: Strava): sent, sending, or not yet. */
    val sends: StateFlow<List<com.jamesellette.trailmaster.core.integration.HikeSend>> =
        (if (kind == LibraryKind.RECORDING) integrations.observeHikeSends(id) else kotlinx.coroutines.flow.flowOf(emptyList()))
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun sendTo(providerId: String) {
        viewModelScope.launch { integrations.sendHike(providerId, id) }
    }

    /** The route's ID when this is a route (it can be edited); null for a recording. */
    val editableRouteId: Long? = id.takeIf { kind == LibraryKind.ROUTE }

    /** The hike's ID, for its water report offers (Session 23F). */
    val recordingId: Long? = id.takeIf { kind == LibraryKind.RECORDING }

    /** The route as a share link (Session 23F), handed to [onLink]. */
    fun shareLink(onLink: (String) -> Unit) {
        if (kind != LibraryKind.ROUTE) return
        viewModelScope.launch {
            val route = library.observeRoutes().first().firstOrNull { it.id == id } ?: return@launch
            if (route.geometry.size >= 2) onLink(com.jamesellette.trailmaster.core.model.ShareLinks.link(com.jamesellette.trailmaster.core.model.ShareLinks.route(route)))
        }
    }

    /** This route or recording, for collections (Session 23D). */
    val ref: com.jamesellette.trailmaster.core.model.ItemRef =
        if (kind == LibraryKind.ROUTE) com.jamesellette.trailmaster.core.model.ItemRef.route(id) else com.jamesellette.trailmaster.core.model.ItemRef.recording(id)

    /** Keeps this recording's track as a route named [name] (Session 23D), then hands back the route's ID. */
    fun saveAsRoute(name: String, onDone: (Long) -> Unit) {
        viewModelScope.launch { library.recordingToRoute(id, name)?.let(onDone) }
    }

    private val _item = MutableStateFlow<LibraryItem?>(null)
    val item: StateFlow<LibraryItem?> = _item.asStateFlow()
    val missing = MutableStateFlow(false)

    val layers: StateFlow<LayerSelection?> = combine(preferences.preferences, entitlements.tier) { prefs, tier ->
        prefs.mapLayers.allowedFor(tier)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The line's elevation (Session 16), measured once the item has loaded. */
    private val _profile = MutableStateFlow<ProfileState>(ProfileState.Loading)
    val profile: StateFlow<ProfileState> = _profile.asStateFlow()

    val pace: StateFlow<HikingPace> = preferences.preferences.map { it.hikingPace }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HikingPace.AVERAGE)

    fun setPace(pace: HikingPace) {
        viewModelScope.launch { preferences.setHikingPace(pace) }
    }

    val steepnessOn = MutableStateFlow(false)

    /** A route's difficult sections (Session 16B); null for a recording or until worked out. */
    private val _warnings = MutableStateFlow<List<com.jamesellette.trailmaster.core.model.RouteWarning>?>(null)
    val warnings: StateFlow<List<com.jamesellette.trailmaster.core.model.RouteWarning>?> = _warnings.asStateFlow()

    fun measureProfile() {
        val line = _item.value?.lines?.maxByOrNull { it.size }?.takeIf { it.size >= 2 } ?: return run { _profile.value = ProfileState.Unavailable }
        _profile.value = ProfileState.Loading
        viewModelScope.launch {
            val winter = com.jamesellette.trailmaster.core.model.RouteWarnings.avalancheSeasonNow()
            val measured = TrailElevation.profile(context, line, slopes = winter && kind == LibraryKind.ROUTE)
            _profile.value = if (measured == null) ProfileState.Unavailable else ProfileState.Loaded(measured)
            if (kind == LibraryKind.ROUTE) {
                val route = routes.observeRoute(id).first()
                _warnings.value = route?.let {
                    val draft = RouteDrafts.of(it)
                    com.jamesellette.trailmaster.core.model.RouteWarnings.find(
                        draft, measured, streamCrossingsNear(pois, draft.line), avalancheTerrain = winter, tides = tides.context(),
                    )
                }
                measuredProfile = measured
                refreshDays()
            }
        }
    }

    // --- Days of a multi-day route (Session 17A) ---

    private var measuredProfile: ElevationProfile? = null
    private val _days = MutableStateFlow<DaysState?>(null)

    /** The route's days and the overnight stops near it; null for a recording or until worked out. */
    val days: StateFlow<DaysState?> = _days.asStateFlow()

    /** Works out the days, their stops and water, and the stops along the route. */
    private suspend fun refreshDays() {
        val route = routes.observeRoute(id).first() ?: return
        val draft = RouteDrafts.of(route)
        val line = draft.line
        if (line.size < 2) return
        val along = DayPlanning.cumulative(line)
        val box = BoundingBox.of(line) ?: return
        val pad = 0.004
        val nearby = runCatching {
            pois.poisInArea(BoundingBox(box.south - pad, box.west - pad, box.north + pad, box.east + pad), DayPlanning.OVERNIGHT + DayPlanning.WATER).first()
        }.getOrDefault(emptyList())
        val located = nearby.mapNotNull { p -> DayPlanning.locate(line, along, p.point)?.let { p to it } }
        val candidates = located.filter { (p, at) -> p.category in DayPlanning.OVERNIGHT && at.offMeters <= DayPlanning.STOP_METERS }
            .map { (p, at) -> StopCandidate(p, at.alongMeters, at.offMeters) }
            .sortedBy { it.alongMeters }
        val water = located.filter { (p, at) -> p.category in DayPlanning.WATER && at.offMeters <= DayPlanning.WATER_METERS }
        val stops = nearby.associateBy { it.id }
        val profile = measuredProfile
        val days = DayPlanning.days(draft, route.stages).map { d ->
            DayInfo(
                day = d,
                profile = profile?.slice(d.fromMeters, d.toMeters)?.takeIf { it.points.size >= 2 },
                overnight = d.stage.overnightPoiId?.let { stops[it] },
                water = water.filter { (_, at) -> at.alongMeters >= d.fromMeters && at.alongMeters <= d.toMeters }
                    .map { (p, at) -> p to at.alongMeters - d.fromMeters }
                    .sortedBy { it.second },
                tides = com.jamesellette.trailmaster.core.model.TideSections.on(tides.sections, d.line).map { it.section },
            )
        }
        _days.value = DaysState(days, candidates, _days.value?.selected?.takeIf { it in days.indices })
    }

    /** One day as a file to share: its line as a track, and its night stop as a waypoint. */
    suspend fun exportDay(index: Int, format: GeoFormat): File? {
        val info = _days.value?.days?.getOrNull(index) ?: return null
        val name = (_item.value?.name ?: "Route") + " - Day " + info.day.number
        val night = info.overnight?.let { listOf(com.jamesellette.trailmaster.core.interop.FileWaypoint(it.name, it.point, "Night ${info.day.number}")) }.orEmpty()
        val file = GeoFile(
            name,
            tracks = listOf(com.jamesellette.trailmaster.core.interop.Track(name, listOf(info.day.line.map { com.jamesellette.trailmaster.core.interop.TrackPoint(it) }))),
            waypoints = night,
        )
        return exports.write(file, format, name)
    }

    /** Shows one day on the map and in the stats (null: the whole route). */
    fun selectDay(index: Int?) {
        _days.value = _days.value?.copy(selected = index)
    }

    /** Splits the route into [count] days of about the same moving time, ending at a nearby stop where there is one. */
    fun splitEvenly(count: Int) = editDays { route, draft ->
        val stops = _days.value?.candidates.orEmpty()
        val cuts = DayPlanning.evenSplits(draft.lengthMeters, measuredProfile, pace.value, count, stops.map { it.alongMeters })
        var d = draft
        val ends = mutableListOf<Int>()
        val nights = HashMap<GeoPoint, String>()
        for (cut in cuts) {
            val (next, index) = d.splitAt(cut)
            d = next
            ends += index
            stops.firstOrNull { kotlin.math.abs(it.alongMeters - cut) < 1.0 }?.let { nights[d.points[index]] = it.poi.id }
        }
        Triple(d, ends, nights)
    }

    /** Ends a day at [stop] (adding a waypoint there if needed), keeping the other day ends. */
    fun endDayAt(stop: StopCandidate) = editDays { route, draft ->
        val keep = route.stages.dropLast(1).mapNotNull { draft.points.getOrNull(it.endWaypoint) }
        val (d, index) = draft.splitAt(stop.alongMeters)
        val ends = keep.map { d.points.indexOf(it) }.filter { it >= 0 } + index
        Triple(d, ends, mapOf(d.points[index] to stop.poi.id))
    }

    /** Joins day [index] with the next one. */
    fun joinWithNext(index: Int) = editDays { route, draft ->
        val stages = route.stages.sortedBy { it.order }
        val ends = stages.dropLast(1).filterIndexed { i, _ -> i != index }.map { it.endWaypoint }
        Triple(draft, ends, emptyMap())
    }

    /** Back to a single day. */
    fun clearDays() = editDays { _, draft -> Triple(draft, emptyList(), emptyMap()) }

    /**
     * Applies a change to the days: [change] returns the (possibly split) draft, the waypoints where days
     * end and overnight stops to set by end point. Days that still end where they did keep their name and stop.
     */
    private fun editDays(change: (Route, RouteDraft) -> Triple<RouteDraft, List<Int>, Map<GeoPoint, String>>) {
        viewModelScope.launch {
            val route = routes.observeRoute(id).first() ?: return@launch
            val before = RouteDrafts.of(route)
            val (draft, ends, nights) = change(route, before)
            val endPoints = route.stages.mapNotNull { s -> before.points.getOrNull(s.endWaypoint)?.let { s to it } }.toMap()
            val stages = DayPlanning.stages(draft, ends, route.stages, endPoints).map { s ->
                nights[draft.points[s.endWaypoint]]?.let { s.copy(overnightPoiId = it) } ?: s
            }
            routes.save(
                route.copy(
                    geometry = draft.line,
                    waypoints = RouteDrafts.waypoints(draft),
                    stages = stages,
                    updatedAt = Instant.now(),
                ),
            )
            _days.value = _days.value?.copy(selected = null)
            refreshDays()
        }
    }

    /** Renames the route. */
    fun rename(name: String) {
        val trimmed = name.trim().take(80).ifEmpty { return }
        viewModelScope.launch {
            val route = routes.observeRoute(id).first() ?: return@launch
            routes.save(route.copy(name = trimmed, updatedAt = Instant.now()))
            load()
        }
    }

    /** Saves a copy of the route under a new name and hands back its ID. */
    fun duplicate(copyName: String, onDone: (Long) -> Unit) {
        viewModelScope.launch {
            val route = routes.observeRoute(id).first() ?: return@launch
            val now = Instant.now()
            val copyId = routes.save(
                route.copy(
                    id = 0,
                    name = copyName,
                    waypoints = route.waypoints.map { it.copy(id = 0, routeId = 0) },
                    stages = route.stages.map { it.copy(id = 0, routeId = 0) },
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            onDone(copyId)
        }
    }

    /** Turns the route round: it starts where it finished, each leg kept as it was drawn. */
    fun reverse() {
        viewModelScope.launch {
            val route = routes.observeRoute(id).first() ?: return@launch
            val draft = RouteDrafts.of(route).reversed()
            routes.save(
                route.copy(
                    geometry = draft.line,
                    waypoints = RouteDrafts.waypoints(draft),
                    // Stages run the other way too: their waypoint numbers count from the new start.
                    stages = route.stages.sortedByDescending { it.order }.mapIndexed { i, st ->
                        st.copy(order = i, startWaypoint = draft.points.lastIndex - st.endWaypoint, endWaypoint = draft.points.lastIndex - st.startWaypoint)
                    },
                    ascentMeters = route.descentMeters,
                    descentMeters = route.ascentMeters,
                    updatedAt = Instant.now(),
                ),
            )
            load()
            measureProfile()
        }
    }

    init {
        viewModelScope.launch {
            load()
            measureProfile()
            // Session 19A: a watch's heart rate and steps, from Health Connect, read while the page is open.
            if (kind == LibraryKind.RECORDING && runCatching { healthHikes.enrich(id) }.getOrNull() != null) load()
        }
    }

    private suspend fun load() {
        run {
            val file = file()
            if (file == null) {
                missing.value = true
                return
            }
            val recording = if (kind == LibraryKind.RECORDING) library.observeRecordings().first().firstOrNull { it.id == id } else null
            val route = if (kind == LibraryKind.ROUTE) library.observeRoutes().first().firstOrNull { it.id == id } else null
            _item.value = LibraryItem(
                kind = kind,
                id = id,
                name = file.name ?: "",
                lines = route?.let { listOf(it.geometry) }
                    ?: (file.routes.map { it.points } + file.tracks.flatMap { t -> t.segments.map { seg -> seg.map { it.point } } }),
                waypoints = file.waypoints.map { it.name to it.point },
                distanceMeters = route?.distanceMeters ?: recording?.distanceMeters ?: 0.0,
                ascentMeters = route?.ascentMeters ?: recording?.ascentMeters ?: 0.0,
                descentMeters = route?.descentMeters ?: recording?.descentMeters ?: 0.0,
                start = recording?.startedAt,
                moving = recording?.let { Duration.ofMillis(it.movingTimeMillis) },
                averageHeartRate = recording?.averageHeartRate,
                maxHeartRate = recording?.maxHeartRate,
                steps = recording?.steps,
                caloriesKcal = recording?.let { r -> r.caloriesKcal ?: estimateCalories(r.id) },
            )
        }
    }

    /** From body weight, if the user entered it (Profile), when a watch hasn't given a figure. */
    private suspend fun estimateCalories(recordingId: Long): Double? {
        val weight = preferences.preferences.first().bodyWeightKg ?: return null
        return com.jamesellette.trailmaster.core.model.Calories.hiking(recordingRepo.observeTrackPoints(recordingId).first(), weight).takeIf { it > 0 }
    }

    private suspend fun file(): GeoFile? = when (kind) {
        LibraryKind.ROUTE -> library.routeFile(id)
        LibraryKind.RECORDING -> library.recordingFile(id)
    }

    suspend fun export(format: GeoFormat): File? = file()?.let { exports.write(it, format, it.name ?: "Route") }

    fun delete(onDone: () -> Unit) {
        viewModelScope.launch {
            when (kind) {
                LibraryKind.ROUTE -> library.deleteRoute(id)
                LibraryKind.RECORDING -> library.deleteRecording(id)
            }
            onDone()
        }
    }

    /** Hands the item's line to the download screen as a corridor; false if it has none. */
    fun prepareDownload(): Boolean {
        val item = _item.value ?: return false
        val line = item.lines.maxByOrNull { it.size }?.takeIf { it.size >= 2 } ?: return false
        offline.setDraft(OfflineDraft(item.name, OfflineArea.Corridor(line)))
        return true
    }

    companion object {
        const val KIND_KEY = "kind"
        const val ID_KEY = "id"
    }
}

/** Reading an incoming file. */
sealed interface ImportState {
    data object Reading : ImportState

    /** A big PDF map: opening its page can take a few minutes on a phone (Session X2). */
    data object ReadingBigMap : ImportState
    data class Failed(val reason: Reason, val detail: String? = null, val pdf: GeoPdfException.Reason? = null) : ImportState {
        enum class Reason { UNREADABLE, NOT_GPS, BAD_FILE, BAD_MAP, BAD_PDF }
    }
    data class Ready(val file: GeoFile, val format: GeoFormat, val duplicates: List<LikelyDuplicate>) : ImportState
    data class Saved(val counts: ImportCounts) : ImportState

    /** The file was an MBTiles map, added to the map layers (Session 14B); [showOnMap] for a GeoPDF, which goes to the map. */
    data class MapAdded(val name: String, val showOnMap: Boolean = false) : ImportState

    /** A GeoPDF, read and ready to draw into a map (Session X2). [frame] is its outline on the map. */
    data class MapPreview(
        val name: String,
        val page: Bitmap,
        val scale: Int,
        val widthMeters: Double,
        val heightMeters: Double,
        val projection: String,
        val plan: TilePlan,
        val frame: List<GeoPoint>,
    ) : ImportState

    /** Drawing a GeoPDF's tiles: [progress] from 0 to 1. */
    data class MapImporting(val preview: MapPreview, val progress: Float) : ImportState
}

@HiltViewModel
class ImportViewModel @Inject constructor(
    private val cloudSync: com.jamesellette.trailmaster.core.integration.sync.CloudSync,
    savedState: SavedStateHandle,
    private val library: LibraryRepository,
    @param:ApplicationContext private val context: Context,
    private val preferences: UserPreferencesRepository,
    entitlements: EntitlementRepository,
    private val userMaps: UserMaps,
    private val offline: OfflineRegionRepository,
) : ViewModel() {
    private val uri = Uri.parse(checkNotNull(savedState.get<String>(URI_KEY)))

    private val _state = MutableStateFlow<ImportState>(ImportState.Reading)
    val state: StateFlow<ImportState> = _state.asStateFlow()

    val tracksAs = MutableStateFlow(TracksAs.RECORDINGS)

    val layers: StateFlow<LayerSelection?> = combine(preferences.preferences, entitlements.tier) { prefs, tier ->
        prefs.mapLayers.allowedFor(tier)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The file's own name, as the fallback name for what's inside. */
    private var displayName: String = "Imported"

    init {
        viewModelScope.launch { _state.value = read() }
    }

    private suspend fun read(): ImportState = withContext(Dispatchers.IO) {
        val bytes = try {
            displayName = displayName(uri) ?: displayName
            // An MBTiles map (a SQLite file, often far bigger than a GPS file) becomes a map layer.
            val head = context.contentResolver.openInputStream(uri)?.use { it.readAtMost(16) }
            if (head != null && Mbtiles.isSqlite(head)) return@withContext addMap()
            // A PDF: a GeoPDF map, drawn into tiles (Session X2).
            val start = context.contentResolver.openInputStream(uri)?.use { it.readAtMost(1024) }
            if (start != null && String(start, Charsets.ISO_8859_1).contains("%PDF-")) return@withContext readPdf()
            context.contentResolver.openInputStream(uri)?.use { input ->
                val data = input.readAtMost(MAX_BYTES + 1)
                if (data.size > MAX_BYTES) throw IOException("too large")
                data
            } ?: return@withContext ImportState.Failed(ImportState.Failed.Reason.UNREADABLE)
        } catch (e: IOException) {
            android.util.Log.w("Import", "Couldn't read the file", e)
            return@withContext ImportState.Failed(ImportState.Failed.Reason.UNREADABLE)
        } catch (e: SecurityException) {
            android.util.Log.w("Import", "Not allowed to read the file", e)
            return@withContext ImportState.Failed(ImportState.Failed.Reason.UNREADABLE)
        }
        val format = GeoFormat.detect(bytes.copyOf(minOf(bytes.size, 1024)), displayName)
            ?: return@withContext ImportState.Failed(ImportState.Failed.Reason.NOT_GPS)
        try {
            val file = GeoFiles.read(ByteArrayInputStream(bytes), format)
            ImportState.Ready(file, format, library.findDuplicates(file))
        } catch (e: GeoFormatException) {
            ImportState.Failed(ImportState.Failed.Reason.BAD_FILE, e.message)
        }
    }

    private var pdfFile: File? = null
    private var geoMap: GeoPdfMap? = null
    private var tiler: GeoPdfTiler? = null
    private var importJob: Job? = null

    /** Copies the PDF to the cache (the renderer needs a file), finds its map, and draws a preview. */
    private fun readPdf(): ImportState {
        val dir = File(context.cacheDir, "geopdf").apply { mkdirs() }
        // Copies left by imports that were cut short.
        dir.listFiles()?.forEach { if (it.lastModified() < System.currentTimeMillis() - 86_400_000L) it.delete() }
        val file = File(dir, UUID.randomUUID().toString() + ".pdf")
        pdfFile = file
        context.contentResolver.openInputStream(uri)?.use { input -> file.outputStream().use { input.copyTo(it, 256 * 1024) } }
            ?: return ImportState.Failed(ImportState.Failed.Reason.UNREADABLE)
        if (file.length() > BIG_PDF_BYTES) _state.value = ImportState.ReadingBigMap
        return try {
            val map = PdfDocument(FileSource(file)).use { GeoPdf.read(it) }
            val t = GeoPdfTiler(file, map)
            tiler = t
            geoMap = map
            val (w, h) = map.sizeMeters
            val frame = GeoPdfMap.densify(map.frame, 8).mapNotNull { map.toLatLon(it)?.let { ll -> GeoPoint(ll[0], ll[1]) } }
            ImportState.MapPreview(
                name = map.title?.takeUnless { it.endsWith(".pdf", ignoreCase = true) } ?: displayName.substringBeforeLast('.').ifBlank { "My map" },
                page = t.thumbnail(1200, FRAME_COLOR),
                scale = map.scale,
                widthMeters = w,
                heightMeters = h,
                projection = map.projection.label,
                plan = t.plan(),
                frame = frame + frame.take(1),
            )
        } catch (e: GeoPdfException) {
            ImportState.Failed(ImportState.Failed.Reason.BAD_PDF, e.detail, e.reason)
        } catch (e: IOException) {
            ImportState.Failed(ImportState.Failed.Reason.BAD_PDF, null, GeoPdfException.Reason.UNREADABLE)
        }
    }

    /** Draws the GeoPDF into a map; [cancelMap] stops it. */
    fun importMap() {
        val preview = _state.value as? ImportState.MapPreview ?: return
        val t = tiler ?: return
        if (importJob?.isActive == true) return
        _state.value = ImportState.MapImporting(preview, 0f)
        importJob = viewModelScope.launch {
            try {
                val map = userMaps.addGeoPdf(t, preview.plan, preview.name, geoMap?.author) { p ->
                    if (_state.value is ImportState.MapImporting) _state.value = ImportState.MapImporting(preview, p)
                }
                // Show it straight away, over the base map, and go there.
                preferences.updateMapLayers { it.copy(overlayIds = it.overlayIds + map.id) }
                offline.showOnMap(map.bounds)
                _state.value = ImportState.MapAdded(map.name, showOnMap = true)
                cleanUp()
            } catch (e: CancellationException) {
                _state.value = preview
                throw e
            } catch (e: Exception) {
                _state.value = ImportState.Failed(ImportState.Failed.Reason.BAD_MAP, e.message)
            }
        }
    }

    fun cancelMap() {
        importJob?.cancel()
    }

    private fun cleanUp() {
        tiler?.close()
        tiler = null
        pdfFile?.delete()
        pdfFile = null
    }

    override fun onCleared() {
        val job = importJob
        if (job?.isActive == true) {
            // The renderer is in use until the drawing stops at the end of a block.
            job.invokeOnCompletion { cleanUp() }
            job.cancel()
        } else {
            cleanUp()
        }
    }

    private suspend fun addMap(): ImportState = try {
        val map = userMaps.add(uri, displayName)
        // Show it straight away.
        preferences.updateMapLayers { if (map.overlay) it.copy(overlayIds = it.overlayIds + map.id) else it.withBase(map.id) }
        ImportState.MapAdded(map.name)
    } catch (e: UserMapException) {
        ImportState.Failed(ImportState.Failed.Reason.BAD_MAP, e.message)
    }

    private fun displayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment

    fun save() {
        val ready = _state.value as? ImportState.Ready ?: return
        viewModelScope.launch {
            val name = displayName.substringBeforeLast('.').ifBlank { "Imported" }
            _state.value = ImportState.Saved(library.import(ready.file, tracksAs.value, name))
            cloudSync.soon()
        }
    }

    companion object {
        const val URI_KEY = "uri"
        private const val MAX_BYTES = 64 * 1024 * 1024
        /** The outline of what's kept, on the page preview. */
        private const val FRAME_COLOR = 0xFFE65100.toInt()

        /** Above this, the page can take minutes to open, so the screen says so. */
        private const val BIG_PDF_BYTES = 80L * 1024 * 1024
    }
}
