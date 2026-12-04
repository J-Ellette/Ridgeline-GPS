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
) : ViewModel() {
    val routes: StateFlow<List<Route>> = library.observeRoutes().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val recordings: StateFlow<List<Recording>> = library.observeRecordings().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val places: StateFlow<List<Place>> = library.observePlaces().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    suspend fun statsCsv(): File = exports.writeCsv(library.recordingStats(), "Ridgeline GPS hikes")
    suspend fun placesFile(format: GeoFormat): File = exports.write(library.placesFile(), format, "My places")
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
)

enum class LibraryKind { ROUTE, RECORDING }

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
) : ViewModel() {
    private val kind = LibraryKind.valueOf(checkNotNull(savedState.get<String>(KIND_KEY)))
    private val id = checkNotNull(savedState.get<Long>(ID_KEY))

    /** The route's ID when this is a route (it can be edited); null for a recording. */
    val editableRouteId: Long? = id.takeIf { kind == LibraryKind.ROUTE }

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
            val measured = TrailElevation.profile(context, line)
            _profile.value = if (measured == null) ProfileState.Unavailable else ProfileState.Loaded(measured)
            if (kind == LibraryKind.ROUTE) {
                val route = routes.observeRoute(id).first()
                _warnings.value = route?.let {
                    val draft = RouteDrafts.of(it)
                    com.jamesellette.trailmaster.core.model.RouteWarnings.find(draft, measured, streamCrossingsNear(pois, draft.line))
                }
            }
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
                lines = file.routes.map { it.points } + file.tracks.flatMap { t -> t.segments.map { seg -> seg.map { it.point } } },
                waypoints = file.waypoints.map { it.name to it.point },
                distanceMeters = route?.distanceMeters ?: recording?.distanceMeters ?: 0.0,
                ascentMeters = route?.ascentMeters ?: recording?.ascentMeters ?: 0.0,
                descentMeters = route?.descentMeters ?: recording?.descentMeters ?: 0.0,
                start = recording?.startedAt,
                moving = recording?.let { Duration.ofMillis(it.movingTimeMillis) },
            )
        }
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
    data class Failed(val reason: Reason, val detail: String? = null) : ImportState {
        enum class Reason { UNREADABLE, NOT_GPS, BAD_FILE, BAD_MAP }
    }
    data class Ready(val file: GeoFile, val format: GeoFormat, val duplicates: List<LikelyDuplicate>) : ImportState
    data class Saved(val counts: ImportCounts) : ImportState

    /** The file was an MBTiles map, added to the map layers (Session 14B). */
    data class MapAdded(val name: String) : ImportState
}

@HiltViewModel
class ImportViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val library: LibraryRepository,
    @param:ApplicationContext private val context: Context,
    private val preferences: UserPreferencesRepository,
    entitlements: EntitlementRepository,
    private val userMaps: UserMaps,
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
            context.contentResolver.openInputStream(uri)?.use { input ->
                val data = input.readAtMost(MAX_BYTES + 1)
                if (data.size > MAX_BYTES) throw IOException("too large")
                data
            } ?: return@withContext ImportState.Failed(ImportState.Failed.Reason.UNREADABLE)
        } catch (e: IOException) {
            return@withContext ImportState.Failed(ImportState.Failed.Reason.UNREADABLE)
        } catch (e: SecurityException) {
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
        }
    }

    companion object {
        const val URI_KEY = "uri"
        private const val MAX_BYTES = 64 * 1024 * 1024
    }
}
