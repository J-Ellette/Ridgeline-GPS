/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.database

import com.jamesellette.trailmaster.core.model.WayFlags
import com.jamesellette.trailmaster.core.database.dao.RouteWithDetails
import com.jamesellette.trailmaster.core.database.dao.LongDistanceRouteWithSections
import com.jamesellette.trailmaster.core.database.entity.StagePlanEntity
import com.jamesellette.trailmaster.core.model.LongDistanceRoute
import com.jamesellette.trailmaster.core.model.RouteSection
import com.jamesellette.trailmaster.core.model.StagePlan
import com.jamesellette.trailmaster.core.database.entity.GaugeReadingEntity
import com.jamesellette.trailmaster.core.database.entity.HazardEntity
import com.jamesellette.trailmaster.core.database.entity.PlaceEntity
import com.jamesellette.trailmaster.core.model.Place
import com.jamesellette.trailmaster.core.model.GaugeReading
import com.jamesellette.trailmaster.core.database.entity.OfflineRegionEntity
import com.jamesellette.trailmaster.core.database.entity.PoiEntity
import com.jamesellette.trailmaster.core.database.entity.RecordingEntity
import com.jamesellette.trailmaster.core.database.entity.RouteEntity
import com.jamesellette.trailmaster.core.database.entity.StageEntity
import com.jamesellette.trailmaster.core.database.entity.FieldMarkerEntity
import com.jamesellette.trailmaster.core.database.entity.TrackPointEntity
import com.jamesellette.trailmaster.core.database.entity.TrailEntity
import com.jamesellette.trailmaster.core.database.entity.WaypointEntity
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.Hazard
import com.jamesellette.trailmaster.core.model.OfflineRegion
import com.jamesellette.trailmaster.core.model.Poi
import com.jamesellette.trailmaster.core.model.LegSource
import com.jamesellette.trailmaster.core.model.PlannedLeg
import com.jamesellette.trailmaster.core.model.PolylineCodec
import com.jamesellette.trailmaster.core.model.Recording
import com.jamesellette.trailmaster.core.model.Route
import com.jamesellette.trailmaster.core.model.Stage
import com.jamesellette.trailmaster.core.model.FieldMarker
import com.jamesellette.trailmaster.core.model.MarkerKind
import com.jamesellette.trailmaster.core.model.TrackPoint
import com.jamesellette.trailmaster.core.model.Trail
import com.jamesellette.trailmaster.core.model.Waypoint
import com.jamesellette.trailmaster.core.model.Species
import com.jamesellette.trailmaster.core.model.SpeciesGroup
import com.jamesellette.trailmaster.core.model.TrailSpecies
import com.jamesellette.trailmaster.core.database.dao.TrailSpeciesRow

fun TrailEntity.asModel(): Trail {
    val parts = PolylineCodec.decodeParts(geometryPolyline)
    return Trail(
        id = id,
        name = name,
        description = description,
        lengthMeters = lengthMeters,
        ascentMeters = ascentMeters,
        descentMeters = descentMeters,
        shape = shape,
        difficulty = difficulty,
        landManager = landManager,
        verificationStatus = verificationStatus,
        start = GeoPoint(startLat, startLon),
        bounds = BoundingBox(south, west, north, east),
        geometry = parts.firstOrNull().orEmpty(),
        branches = parts.drop(1),
        isLongDistance = isLongDistance,
        dogsAllowed = dogsAllowed,
        permitRequired = permitRequired,
        updatedAt = updatedAt,
        transitRoutes = transitRoutes,
        transitMeters = transitMeters,
        wikipedia = com.jamesellette.trailmaster.core.model.WikiSummary.of(wikiTitle, wikiSummary),
    )
}

fun Trail.asEntity() = TrailEntity(
    id = id,
    name = name,
    description = description,
    lengthMeters = lengthMeters,
    ascentMeters = ascentMeters,
    descentMeters = descentMeters,
    shape = shape,
    difficulty = difficulty,
    landManager = landManager,
    verificationStatus = verificationStatus,
    startLat = start.latitude,
    startLon = start.longitude,
    south = bounds.south,
    west = bounds.west,
    north = bounds.north,
    east = bounds.east,
    geometryPolyline = PolylineCodec.encodeParts(listOf(geometry) + branches),
    isLongDistance = isLongDistance,
    dogsAllowed = dogsAllowed,
    permitRequired = permitRequired,
    updatedAt = updatedAt,
    transitRoutes = transitRoutes,
    transitMeters = transitMeters,
    wikiTitle = wikipedia?.title,
    wikiSummary = wikipedia?.text,
)

/** Summary model without waypoints or stages, for lists. */
fun RouteEntity.asModel() = Route(
    id = id,
    name = name,
    routingMode = routingMode,
    geometry = PolylineCodec.decode(geometryPolyline),
    distanceMeters = distanceMeters,
    ascentMeters = ascentMeters,
    descentMeters = descentMeters,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

fun RouteWithDetails.asModel() = route.asModel().copy(
    waypoints = waypoints.sortedBy { it.order }.map { it.asModel() },
    stages = stages.sortedBy { it.order }.map { it.asModel() },
)

fun Route.asEntity() = RouteEntity(
    id = id,
    name = name,
    routingMode = routingMode,
    geometryPolyline = PolylineCodec.encode(geometry),
    distanceMeters = distanceMeters,
    ascentMeters = ascentMeters,
    descentMeters = descentMeters,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

fun WaypointEntity.asModel() = Waypoint(
    id = id,
    routeId = routeId,
    order = order,
    point = GeoPoint(lat, lon, elevationMeters),
    name = name,
    poiId = poiId,
    leg = if (legMode != null && legPolyline != null) {
        PlannedLeg(legMode, PolylineCodec.decodeWithElevation(legPolyline), legSource ?: LegSource.ROUTED, WayFlags.decode(legFlags))
    } else {
        null
    },
)

fun Waypoint.asEntity() = WaypointEntity(
    id = id,
    routeId = routeId,
    order = order,
    lat = point.latitude,
    lon = point.longitude,
    elevationMeters = point.elevationMeters,
    name = name,
    poiId = poiId,
    legMode = leg?.mode,
    legSource = leg?.source,
    legPolyline = leg?.let { PolylineCodec.encodeWithElevation(it.points) },
    legFlags = leg?.let { WayFlags.encode(it.flags) },
)

fun StageEntity.asModel() = Stage(id, routeId, order, name, startWaypoint, endWaypoint, overnightPoiId)

fun Stage.asEntity() = StageEntity(id, routeId, order, name, startWaypoint, endWaypoint, overnightPoiId)

fun PoiEntity.asModel() = Poi(
    id = id,
    name = name,
    category = category,
    point = GeoPoint(lat, lon, elevationMeters),
    description = description,
    seasonalNotes = seasonalNotes,
    updatedAt = updatedAt,
    details = decodeDetails(details),
    altNames = decodeNames(altNames),
)

fun Poi.asEntity(regionCode: String = "") = PoiEntity(
    id = id,
    name = name,
    category = category,
    lat = point.latitude,
    lon = point.longitude,
    elevationMeters = point.elevationMeters,
    description = description,
    seasonalNotes = seasonalNotes,
    updatedAt = updatedAt,
    regionCode = regionCode,
    details = encodeDetails(details),
    altNames = encodeNames(altNames),
)

/** A place's other names, one string for the column (and for search's LIKE). */
fun encodeNames(names: List<String>): String = names.joinToString(RECORD.toString()) { it.replace(RECORD, ' ') }

fun decodeNames(text: String): List<String> = if (text.isEmpty()) emptyList() else text.split(RECORD)

// POI details as key/value pairs joined by ASCII unit and record separators, which OSM text never uses.
private const val UNIT = '\u001F'
private const val RECORD = '\u001E'

fun encodeDetails(details: Map<String, String>): String =
    details.entries.sortedBy { it.key }.joinToString(RECORD.toString()) { (k, v) -> "$k$UNIT${v.replace(UNIT, ' ').replace(RECORD, ' ')}" }

fun decodeDetails(text: String): Map<String, String> =
    if (text.isEmpty()) emptyMap() else text.split(RECORD).mapNotNull { it.split(UNIT, limit = 2).takeIf { kv -> kv.size == 2 }?.let { kv -> kv[0] to kv[1] } }.toMap()

fun GaugeReadingEntity.asModel() = GaugeReading(siteId, siteName, distanceMeters, dischargeCfs, gaugeHeightFeet, observedAt, fetchedAt)

fun GaugeReading.asEntity(poiId: String) = GaugeReadingEntity(poiId, siteId, siteName, distanceMeters, dischargeCfs, gaugeHeightFeet, observedAt, fetchedAt)

fun RecordingEntity.asModel() = Recording(
    id = id,
    name = name,
    status = status,
    startedAt = startedAt,
    endedAt = endedAt,
    distanceMeters = distanceMeters,
    movingTimeMillis = movingTimeMillis,
    ascentMeters = ascentMeters,
    descentMeters = descentMeters,
    routeId = routeId,
    steps = steps,
    caloriesKcal = caloriesKcal,
    averageHeartRate = averageHeartRate,
    maxHeartRate = maxHeartRate,
    origin = origin,
)

fun Recording.asEntity() = RecordingEntity(
    id = id,
    name = name,
    status = status,
    startedAt = startedAt,
    endedAt = endedAt,
    distanceMeters = distanceMeters,
    movingTimeMillis = movingTimeMillis,
    ascentMeters = ascentMeters,
    descentMeters = descentMeters,
    routeId = routeId,
    steps = steps,
    caloriesKcal = caloriesKcal,
    averageHeartRate = averageHeartRate,
    maxHeartRate = maxHeartRate,
    origin = origin,
)

fun TrackPointEntity.asModel() = TrackPoint(
    id = id,
    recordingId = recordingId,
    timestamp = timestamp,
    point = GeoPoint(lat, lon, elevationMeters),
    accuracyMeters = accuracyMeters,
    speedMetersPerSecond = speedMetersPerSecond,
    bearingDegrees = bearingDegrees,
    segment = segment,
    heartRate = heartRate,
    cadence = cadence,
    temperatureC = temperatureC,
    humidityPercent = humidityPercent,
    pressureHpa = pressureHpa,
)

fun TrackPoint.asEntity() = TrackPointEntity(
    id = id,
    recordingId = recordingId,
    timestamp = timestamp,
    lat = point.latitude,
    lon = point.longitude,
    elevationMeters = point.elevationMeters,
    accuracyMeters = accuracyMeters,
    speedMetersPerSecond = speedMetersPerSecond,
    bearingDegrees = bearingDegrees,
    segment = segment,
    heartRate = heartRate,
    cadence = cadence,
    temperatureC = temperatureC,
    humidityPercent = humidityPercent,
    pressureHpa = pressureHpa,
)

fun PlaceEntity.asModel() = Place(id, name, GeoPoint(lat, lon, elevationMeters), description, symbol, time, createdAt)

fun Place.asEntity() = PlaceEntity(id, name, point.latitude, point.longitude, point.elevationMeters, description, symbol, time, createdAt)

fun OfflineRegionEntity.asModel() = OfflineRegion(
    id = id,
    name = name,
    bounds = BoundingBox(south, west, north, east),
    minZoom = minZoom,
    maxZoom = maxZoom,
    layerIds = layerIds,
    status = status,
    sizeBytes = sizeBytes,
    downloadedBytes = downloadedBytes,
    trailId = trailId,
    createdAt = createdAt,
    updatedAt = updatedAt,
    corridor = corridorPolyline?.let { PolylineCodec.decode(it) },
    corridorBufferMeters = corridorBufferMeters,
    includeElevation = includeElevation,
    wifiOnly = wifiOnly,
    tileCount = tileCount,
    tilesDone = tilesDone,
    lastError = lastError,
    mapVersion = mapVersion,
)

fun OfflineRegion.asEntity() = OfflineRegionEntity(
    id = id,
    name = name,
    south = bounds.south,
    west = bounds.west,
    north = bounds.north,
    east = bounds.east,
    minZoom = minZoom,
    maxZoom = maxZoom,
    layerIds = layerIds,
    status = status,
    sizeBytes = sizeBytes,
    downloadedBytes = downloadedBytes,
    trailId = trailId,
    createdAt = createdAt,
    updatedAt = updatedAt,
    corridorPolyline = corridor?.let { PolylineCodec.encode(it) },
    corridorBufferMeters = corridorBufferMeters,
    includeElevation = includeElevation,
    wifiOnly = wifiOnly,
    tileCount = tileCount,
    tilesDone = tilesDone,
    lastError = lastError,
    mapVersion = mapVersion,
)

fun HazardEntity.asModel() = Hazard(
    id = id,
    type = type,
    point = GeoPoint(lat, lon),
    description = description,
    reportedAt = reportedAt,
    expiresAt = expiresAt,
    confirmations = confirmations,
    photoUrl = photoUrl,
    synced = synced,
    clears = clears,
    mine = mine,
    myVote = com.jamesellette.trailmaster.core.model.HazardVote.of(myVote),
)

fun Hazard.asEntity() = HazardEntity(
    id = id,
    type = type,
    lat = point.latitude,
    lon = point.longitude,
    description = description,
    reportedAt = reportedAt,
    expiresAt = expiresAt,
    confirmations = confirmations,
    photoUrl = photoUrl,
    synced = synced,
    clears = clears,
    mine = mine,
    myVote = myVote?.code,
)

fun TrailSpeciesRow.asModel() = TrailSpecies(
    species = Species(
        scientificName = species.scientificName,
        commonName = species.commonName,
        group = SpeciesGroup.entries.firstOrNull { it.name == species.group } ?: SpeciesGroup.OTHER_ANIMAL,
    ),
    observations = observations,
    monthBits = monthBits,
)

fun LongDistanceRouteWithSections.asModel() = LongDistanceRoute(
    id = route.id,
    name = route.name,
    officialName = route.officialName,
    lengthMeters = route.lengthMeters,
    ascentMeters = route.ascentMeters,
    descentMeters = route.descentMeters,
    bounds = BoundingBox(route.south, route.west, route.north, route.east),
    profileSpacingMeters = route.profileSpacingMeters,
    agencyMatch = route.agencyMatch,
    miles = LongDistanceExtras.miles(route.extras),
    alternates = LongDistanceExtras.alternates(route.extras),
    towns = LongDistanceExtras.towns(route.extras),
    wikipedia = LongDistanceExtras.wikipedia(route.extras),
    sections = sections.sortedBy { it.idx }.map { s ->
        RouteSection(
            index = s.idx,
            trailId = s.trailId,
            name = s.name,
            lengthMeters = s.lengthMeters,
            ascentMeters = s.ascentMeters,
            descentMeters = s.descentMeters,
            gapBeforeMeters = s.gapBeforeMeters,
            geometry = PolylineCodec.decode(s.geometryPolyline),
            profile = decodeProfile(s.profile),
        )
    },
)

fun StagePlanEntity.asModel() = StagePlan(
    reversed = reversed,
    cuts = cuts?.let { text -> text.split(',').filter { it.isNotBlank() }.map { it.toDouble() } },
)

fun StagePlan.asEntity(routeId: String) = StagePlanEntity(
    routeId = routeId,
    reversed = reversed,
    cuts = cuts?.joinToString(",") { "%.1f".format(java.util.Locale.ROOT, it) },
)

/** Profiles are stored as whole metres, comma-separated. */
fun encodeProfile(elevations: List<Double>): String = elevations.joinToString(",") { Math.round(it).toString() }

fun decodeProfile(text: String): List<Double> = if (text.isEmpty()) emptyList() else text.split(',').map { it.toDouble() }

fun FieldMarkerEntity.asModel() = FieldMarker(
    id = id,
    recordingId = recordingId,
    time = time,
    point = GeoPoint(lat, lon, elevationMeters),
    kind = MarkerKind.entries.firstOrNull { it.name == kind } ?: MarkerKind.NOTE,
    label = label,
)

fun FieldMarker.asEntity() = FieldMarkerEntity(id, recordingId, time, point.latitude, point.longitude, point.elevationMeters, kind.name, label)
