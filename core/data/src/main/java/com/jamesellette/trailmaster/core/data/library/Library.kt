/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.library

import com.jamesellette.trailmaster.core.database.asEntity
import com.jamesellette.trailmaster.core.database.asModel
import com.jamesellette.trailmaster.core.model.ImportCounts
import com.jamesellette.trailmaster.core.database.dao.ImportDao
import com.jamesellette.trailmaster.core.database.dao.ImportedRecording
import com.jamesellette.trailmaster.core.database.dao.ImportedRoute
import com.jamesellette.trailmaster.core.database.dao.PlaceDao
import com.jamesellette.trailmaster.core.database.dao.RecordingDao
import com.jamesellette.trailmaster.core.database.dao.RouteDao
import com.jamesellette.trailmaster.core.database.entity.PlaceEntity
import com.jamesellette.trailmaster.core.database.entity.RecordingEntity
import com.jamesellette.trailmaster.core.database.entity.RouteEntity
import com.jamesellette.trailmaster.core.database.entity.TrackPointEntity
import com.jamesellette.trailmaster.core.database.entity.WaypointEntity
import com.jamesellette.trailmaster.core.interop.FileWaypoint
import com.jamesellette.trailmaster.core.interop.GeoFile
import com.jamesellette.trailmaster.core.interop.HikeStats
import com.jamesellette.trailmaster.core.interop.PlannedLine
import com.jamesellette.trailmaster.core.interop.Track
import com.jamesellette.trailmaster.core.model.ElevationProfile
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.Place
import com.jamesellette.trailmaster.core.model.PolylineCodec
import com.jamesellette.trailmaster.core.model.Recording
import com.jamesellette.trailmaster.core.model.RecordingStatus
import com.jamesellette.trailmaster.core.model.Route
import com.jamesellette.trailmaster.core.model.RoutingMode
import com.jamesellette.trailmaster.core.model.Trail
import com.jamesellette.trailmaster.core.model.distanceMeters
import com.jamesellette.trailmaster.core.model.DayPlanning
import com.jamesellette.trailmaster.core.model.RouteDrafts
import java.time.Clock
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import kotlin.math.abs
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** How to save an imported file's tracks. */
enum class TracksAs {
    /** Your own hikes: kept with their times, heart rate and pauses (Record tab history). */
    RECORDINGS,
    /** Lines to follow (Plan tab routes); times are dropped. */
    ROUTES,
}

/** Something in an imported file that looks like what's already saved. */
data class LikelyDuplicate(val name: String, val reason: Reason) {
    enum class Reason { SAME_START_TIME, SAME_ROUTE }
}

/** Your routes, recordings and places, and moving them in and out as files (Session 14). */
interface LibraryRepository {
    fun observeRoutes(): Flow<List<Route>>
    fun observeRecordings(): Flow<List<Recording>>
    fun observePlaces(): Flow<List<Place>>

    /** What in [file] seems to be here already: a recording starting within a minute of a track with a similar length, or a route of the same name and length. */
    suspend fun findDuplicates(file: GeoFile): List<LikelyDuplicate>

    /** Saves the file's lines and waypoints in one transaction (all or nothing). */
    suspend fun import(file: GeoFile, tracksAs: TracksAs, fallbackName: String): ImportCounts

    suspend fun routeFile(id: Long): GeoFile?
    suspend fun recordingFile(id: Long): GeoFile?
    suspend fun placesFile(): GeoFile
    suspend fun recordingStats(): List<HikeStats>

    suspend fun deleteRoute(id: Long)
    suspend fun deleteRecording(id: Long)
    suspend fun deletePlace(id: Long)

    /** Keeps a spot from the map (Session 23D: Save a place). Returns its ID. */
    suspend fun savePlace(name: String, point: GeoPoint, description: String? = null): Long

    /** A route that follows a recording's track (Session 23D), kept exactly as walked. Null if it has under two points. */
    suspend fun recordingToRoute(id: Long, name: String): Long?

    /** A line from a share link (Session 23F) saved as a route; its ID, or null when there's no line. */
    suspend fun lineToRoute(name: String, line: List<GeoPoint>): Long?
}

internal class RoomLibraryRepository @Inject constructor(
    private val routes: RouteDao,
    private val recordings: RecordingDao,
    private val places: PlaceDao,
    private val imports: ImportDao,
    private val clock: Clock,
    private val pois: com.jamesellette.trailmaster.core.database.dao.PoiDao,
    private val collections: com.jamesellette.trailmaster.core.database.dao.CollectionDao,
) : LibraryRepository {
    override fun observeRoutes() = routes.observeAll().map { list -> list.map { it.asModel() } }
    override fun observeRecordings() = recordings.observeAll().map { list -> list.map { it.asModel() } }
    override fun observePlaces() = places.observeAll().map { list -> list.map { it.asModel() } }

    override suspend fun findDuplicates(file: GeoFile): List<LikelyDuplicate> {
        val out = mutableListOf<LikelyDuplicate>()
        for (track in file.tracks) {
            val start = track.startTime ?: continue
            val near = imports.recordingsStartedBetween(start.minusSeconds(DUPLICATE_SLACK_S), start.plusSeconds(DUPLICATE_SLACK_S))
            if (near.any { similar(it.distanceMeters, track.lengthMeters) }) out += LikelyDuplicate(near.first().name, LikelyDuplicate.Reason.SAME_START_TIME)
        }
        val lines = file.routes.map { it.name to it.lengthMeters } + file.tracks.filter { !it.hasTimes }.map { it.name to it.lengthMeters }
        for ((name, length) in lines) {
            if (name == null) continue
            if (imports.routesNamed(name).any { similar(it.distanceMeters, length) }) out += LikelyDuplicate(name, LikelyDuplicate.Reason.SAME_ROUTE)
        }
        return out
    }

    override suspend fun import(file: GeoFile, tracksAs: TracksAs, fallbackName: String): ImportCounts {
        val now = clock.instant()
        val baseName = file.name ?: fallbackName
        fun nameOf(name: String?, i: Int, total: Int) = name ?: if (total > 1) "$baseName (${i + 1})" else baseName

        val newRoutes = mutableListOf<ImportedRoute>()
        val newRecordings = mutableListOf<ImportedRecording>()
        // Our own multi-day export (Session 17A): its day tracks are one route again, with its days.
        if (file.staged && file.tracks.size >= 2 && file.tracks.none { it.hasTimes }) {
            stagedRoute(baseName, file.tracks, now)?.let { route -> newRoutes += withNights(route, file.waypoints) }
            val places = file.waypoints.map { w ->
                PlaceEntity(0, w.name?.ifBlank { null } ?: "Waypoint", w.point.latitude, w.point.longitude, w.point.elevationMeters, w.description, w.symbol, w.time, now)
            }
            return imports.save(newRoutes, emptyList(), places)
        }
        file.routes.forEachIndexed { i, r -> lineRoute(nameOf(r.name, i, file.routes.size), r.points, now)?.let { newRoutes += it } }
        file.tracks.forEachIndexed { i, t ->
            val name = nameOf(t.name, i, file.tracks.size)
            if (tracksAs == TracksAs.RECORDINGS && t.hasTimes) recording(name, t)?.let { newRecordings += it }
            else lineRoute(name, t.points.map { it.point }, now)?.let { newRoutes += it }
        }
        val newPlaces = file.waypoints.map { w ->
            PlaceEntity(0, w.name?.ifBlank { null } ?: "Waypoint", w.point.latitude, w.point.longitude, w.point.elevationMeters, w.description, w.symbol, w.time, now)
        }
        return imports.save(newRoutes, newRecordings, newPlaces)
    }

    /**
     * Each "Night N" waypoint of a multi-day export, matched to the downloaded campsite, shelter or lodging
     * of the same name within 50 m, becomes day N's overnight stop again.
     */
    private suspend fun withNights(route: ImportedRoute, waypoints: List<FileWaypoint>): ImportedRoute {
        val nights = waypoints.mapNotNull { w -> Regex("Night (\\d+)").matchEntire(w.description.orEmpty())?.groupValues?.get(1)?.toIntOrNull()?.let { it to w } }
        if (nights.isEmpty()) return route
        val pad = 0.0006
        val stages = route.stages.map { stage ->
            val w = nights.firstOrNull { it.first == stage.order + 1 }?.second ?: return@map stage
            val poi = pois.inArea(
                w.point.latitude - pad, w.point.longitude - pad, w.point.latitude + pad, w.point.longitude + pad,
                DayPlanning.OVERNIGHT,
            ).first().firstOrNull { it.name == w.name && distanceMeters(GeoPoint(it.lat, it.lon), w.point) <= 50.0 }
            if (poi != null) stage.copy(overnightPoiId = poi.id) else stage
        }
        return route.copy(stages = stages)
    }

    /** One route from the day [tracks] of a multi-day export: a waypoint where each day ends, a leg and a stage per day. */
    private fun stagedRoute(name: String, tracks: List<Track>, now: Instant): ImportedRoute? {
        val lines = tracks.map { t -> t.points.map { it.point } }.filter { it.size >= 2 }
        if (lines.size < 2) return null
        val all = lines.flatMapIndexed { i, l -> if (i == 0) l else l.drop(1) }
        val (up, down) = climb(all.mapNotNull { it.elevationMeters })
        val entity = RouteEntity(
            name = name,
            routingMode = RoutingMode.SNAP_TO_TRAILS,
            geometryPolyline = PolylineCodec.encode(all),
            distanceMeters = length(all),
            ascentMeters = up,
            descentMeters = down,
            createdAt = now,
            updatedAt = now,
        )
        // Each day's line is kept as its leg, exactly as exported, so the route can be edited without a signal.
        val waypoints = listOf(WaypointEntity(0, 0, 0, all.first().latitude, all.first().longitude, all.first().elevationMeters, null, null)) +
            lines.mapIndexed { i, l ->
                val end = l.last()
                WaypointEntity(
                    0, 0, i + 1, end.latitude, end.longitude, end.elevationMeters, null, null,
                    legMode = RoutingMode.SNAP_TO_TRAILS,
                    legSource = com.jamesellette.trailmaster.core.model.LegSource.ROUTED,
                    legPolyline = PolylineCodec.encodeWithElevation(l),
                )
            }
        val stages = tracks.filter { it.points.size >= 2 }.mapIndexed { i, t ->
            com.jamesellette.trailmaster.core.database.entity.StageEntity(0, 0, i, t.name?.ifBlank { null } ?: "Day ${i + 1}", i, i + 1, null)
        }
        return ImportedRoute(entity, waypoints, stages)
    }

    private fun lineRoute(name: String, points: List<GeoPoint>, now: Instant): ImportedRoute? {
        if (points.size < 2) return null
        val (up, down) = climb(points.mapNotNull { it.elevationMeters })
        val entity = RouteEntity(
            name = name,
            // An imported line is kept exactly as drawn; Session 15 can re-route it.
            routingMode = RoutingMode.STRAIGHT_LINE,
            geometryPolyline = PolylineCodec.encode(points),
            distanceMeters = length(points),
            ascentMeters = up,
            descentMeters = down,
            createdAt = now,
            updatedAt = now,
        )
        // The ends as waypoints, so the route has a start and finish in the planner.
        val ends = listOf(points.first(), points.last()).mapIndexed { i, p -> WaypointEntity(0, 0, i, p.latitude, p.longitude, p.elevationMeters, null, null) }
        return ImportedRoute(entity, ends)
    }

    private fun recording(name: String, track: Track): ImportedRecording? {
        val timed = track.segments.map { seg -> seg.filter { it.time != null } }.filter { it.isNotEmpty() }
        if (timed.sumOf { it.size } < 2) return null
        val start = timed.first().first().time!!
        val end = timed.last().last().time!!
        val (up, down) = climb(timed.flatten().mapNotNull { it.point.elevationMeters })
        val entity = RecordingEntity(
            name = name,
            status = RecordingStatus.FINISHED,
            startedAt = start,
            endedAt = end,
            distanceMeters = track.lengthMeters,
            movingTimeMillis = movingMillis(timed),
            ascentMeters = up,
            descentMeters = down,
            routeId = null,
            origin = com.jamesellette.trailmaster.core.data.repository.ORIGIN_IMPORTED,
        )
        val points = timed.flatMapIndexed { segment, seg ->
            seg.map { p ->
                TrackPointEntity(
                    recordingId = 0, timestamp = p.time!!, lat = p.point.latitude, lon = p.point.longitude, elevationMeters = p.point.elevationMeters,
                    accuracyMeters = null, speedMetersPerSecond = null, bearingDegrees = null, segment = segment, heartRate = p.heartRate, cadence = p.cadence,
                    temperatureC = p.temperatureC, humidityPercent = p.humidityPercent, pressureHpa = p.pressureHpa,
                )
            }
        }
        return ImportedRecording(entity, points)
    }

    override suspend fun routeFile(id: Long): GeoFile? {
        val route = routes.observe(id).first()?.asModel() ?: return null
        val waypoints = route.waypoints.filter { !it.name.isNullOrBlank() }.map { FileWaypoint(it.name, it.point) }
        if (route.stages.size >= 2) {
            // A multi-day route (Session 17A): a track per day, each night's stop as a waypoint.
            val days = DayPlanning.days(RouteDrafts.of(route), route.stages)
            if (days.size >= 2) {
                val tracks = days.map { d -> Track(d.stage.name, listOf(d.line.map { com.jamesellette.trailmaster.core.interop.TrackPoint(it) })) }
                val nights = days.mapNotNull { d ->
                    val poi = d.stage.overnightPoiId?.let { pois.observe(it).first()?.asModel() } ?: return@mapNotNull null
                    FileWaypoint(poi.name, poi.point, "Night ${d.number}", symbol = overnightSymbol(poi.category))
                }
                return GeoFile(route.name, tracks = tracks, waypoints = waypoints + nights, staged = true)
            }
        }
        return GeoFile(route.name, routes = listOf(PlannedLine(route.name, route.geometry)), waypoints = waypoints)
    }

    /** GPX symbols that Garmin, Gaia GPS and CalTopo draw for each kind of overnight stop. */
    private fun overnightSymbol(category: com.jamesellette.trailmaster.core.model.PoiCategory): String = when (category) {
        com.jamesellette.trailmaster.core.model.PoiCategory.SHELTER -> "Shelter"
        com.jamesellette.trailmaster.core.model.PoiCategory.LODGING -> "Lodging"
        else -> "Campground"
    }

    override suspend fun recordingFile(id: Long): GeoFile? {
        val recording = recordings.observe(id).first()?.asModel() ?: return null
        val points = recordings.observeTrackPoints(id).first().map { it.asModel() }
        if (points.isEmpty()) return null
        val segments = points.groupBy { it.segment }.toSortedMap().values.map { seg ->
            seg.map { com.jamesellette.trailmaster.core.interop.TrackPoint(it.point, it.timestamp, it.heartRate, it.cadence, it.temperatureC, it.humidityPercent, it.pressureHpa) }
        }
        // Field markers (Session 18B) go out as waypoints, with their time and a symbol other apps draw.
        val markers = recordings.observeMarkers(id).first().map { it.asModel() }.map { m ->
            FileWaypoint(m.label, m.point, time = m.time, symbol = m.kind.gpxSymbol)
        }
        return GeoFile(recording.name, tracks = listOf(Track(recording.name, segments)), waypoints = markers)
    }

    override suspend fun placesFile(): GeoFile = GeoFile(
        "My places",
        waypoints = places.observeAll().first().map { p -> FileWaypoint(p.name, GeoPoint(p.lat, p.lon, p.elevationMeters), p.description, p.time, p.symbol) },
    )

    override suspend fun recordingStats(): List<HikeStats> = recordings.observeAll().first().map { r ->
        HikeStats(
            name = r.name,
            start = r.startedAt,
            distanceMeters = r.distanceMeters,
            movingSeconds = r.movingTimeMillis / 1000,
            elapsedSeconds = r.endedAt?.let { Duration.between(r.startedAt, it).seconds } ?: 0,
            ascentMeters = r.ascentMeters,
            descentMeters = r.descentMeters,
        )
    }

    // A deleted thing leaves every collection too (Session 23D).
    override suspend fun deleteRoute(id: Long) {
        routes.delete(id)
        collections.forget(com.jamesellette.trailmaster.core.model.ItemKind.ROUTE, id.toString())
    }

    override suspend fun deleteRecording(id: Long) {
        recordings.delete(id)
        collections.forget(com.jamesellette.trailmaster.core.model.ItemKind.RECORDING, id.toString())
    }

    override suspend fun deletePlace(id: Long) {
        places.delete(id)
        collections.forget(com.jamesellette.trailmaster.core.model.ItemKind.PLACE, id.toString())
    }

    override suspend fun savePlace(name: String, point: GeoPoint, description: String?): Long = places.insert(
        PlaceEntity(0, name.trim().take(80).ifBlank { "Place" }, point.latitude, point.longitude, point.elevationMeters, description?.ifBlank { null }, null, null, clock.instant()),
    )

    override suspend fun recordingToRoute(id: Long, name: String): Long? {
        val line = recordings.observeTrackPoints(id).first().sortedBy { it.timestamp }.map { GeoPoint(it.lat, it.lon, it.elevationMeters) }
        val route = lineRoute(name.trim().take(80).ifBlank { "Route" }, line, clock.instant()) ?: return null
        return imports.saveRoute(route)
    }

    override suspend fun lineToRoute(name: String, line: List<GeoPoint>): Long? {
        val route = lineRoute(name.trim().take(80).ifBlank { "Route" }, line, clock.instant()) ?: return null
        return imports.saveRoute(route)
    }

    companion object {
        private const val DUPLICATE_SLACK_S = 60L
        /** Slower than this between two fixes counts as stopped (a slow uphill walk is ~0.5 m/s). */
        private const val MOVING_MPS = 0.3
        /** A gap longer than this between fixes isn't counted as moving. */
        private val MAX_GAP: Duration = Duration.ofMinutes(5)

        internal fun similar(a: Double, b: Double) = abs(a - b) <= maxOf(a, b) * 0.05 + 10

        internal fun length(points: List<GeoPoint>) = points.zipWithNext { a, b -> distanceMeters(a, b) }.sum()

        internal fun climb(elevations: List<Double>): Pair<Double, Double> = ElevationProfile.climb(elevations)

        /** Time spent moving: intervals between fixes faster than walking-stopped, and not across long gaps. */
        internal fun movingMillis(segments: List<List<com.jamesellette.trailmaster.core.interop.TrackPoint>>): Long =
            segments.sumOf { seg ->
                seg.zipWithNext().sumOf { (a, b) ->
                    val dt = Duration.between(a.time!!, b.time!!)
                    val seconds = dt.toMillis() / 1000.0
                    if (dt.isNegative || dt > MAX_GAP || seconds <= 0) 0L
                    else if (distanceMeters(a.point, b.point) / seconds >= MOVING_MPS) dt.toMillis() else 0L
                }
            }
    }
}

/** Things that aren't stored in the library, as files to share. */
object LibraryFiles {
    /** A trail (its main line, then any branches) with its start as a waypoint. */
    fun trailFile(trail: Trail): GeoFile = GeoFile(
        trail.name,
        routes = listOf(PlannedLine(trail.name, trail.geometry, trail.description.ifBlank { null })) +
            trail.branches.filter { it.size >= 2 }.mapIndexed { i, b -> PlannedLine("${trail.name} (branch ${i + 1})", b) },
        waypoints = listOf(FileWaypoint("${trail.name}: start", trail.start)),
    )

    /** A stretch of a long-distance route. */
    fun lineFile(name: String, line: List<GeoPoint>): GeoFile = GeoFile(name, routes = listOf(PlannedLine(name, line)))
}
