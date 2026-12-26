/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Instant

/**
 * A trail from our trail files (Session 10). IDs are stable strings from the pipeline: "r<id>" for an
 * OpenStreetMap route relation, "w<id>" for named paths (the lowest OSM way ID among them).
 */
data class Trail(
    val id: String,
    val name: String,
    val description: String = "",
    val lengthMeters: Double,
    val ascentMeters: Double,
    val descentMeters: Double,
    val shape: TrailShape,
    val difficulty: Difficulty,
    val landManager: LandManager = LandManager.UNKNOWN,
    val verificationStatus: VerificationStatus = VerificationStatus.UNVERIFIED,
    val start: GeoPoint,
    val bounds: BoundingBox,
    /** The main line, running from [start]. */
    val geometry: List<GeoPoint> = emptyList(),
    /** Other parts of the trail: spurs, or pieces that don't join the main line. */
    val branches: List<List<GeoPoint>> = emptyList(),
    val isLongDistance: Boolean = false,
    /** Null when unknown, so missing data never decides a filter. */
    val dogsAllowed: Boolean? = null,
    /** Null when unknown. */
    val permitRequired: Boolean? = null,
    val updatedAt: Instant,
    /** The opening of the trail's Wikipedia article, when OSM links one (Session D06). */
    val wikipedia: WikiSummary? = null,
    /** Scheduled services at the nearest stop and straight-line metres to the trail start. */
    val transitRoutes: String? = null,
    val transitMeters: Int? = null,
)

/** A user-planned route. Local IDs are 0 until saved. */
data class Route(
    val id: Long = 0,
    val name: String,
    val routingMode: RoutingMode = RoutingMode.SNAP_TO_TRAILS,
    val geometry: List<GeoPoint> = emptyList(),
    val distanceMeters: Double = 0.0,
    val ascentMeters: Double = 0.0,
    val descentMeters: Double = 0.0,
    val waypoints: List<Waypoint> = emptyList(),
    val stages: List<Stage> = emptyList(),
    val createdAt: Instant,
    val updatedAt: Instant,
)

data class Waypoint(
    val id: Long = 0,
    val routeId: Long = 0,
    /** Position of this waypoint along the route, starting at 0. */
    val order: Int,
    val point: GeoPoint,
    val name: String? = null,
    val poiId: String? = null,
    /** The leg that reaches this waypoint (Session 15); null for the first and for older routes. */
    val leg: PlannedLeg? = null,
)

/** One day of a multi-day route, spanning waypoint indexes [startWaypoint]..[endWaypoint]. */
data class Stage(
    val id: Long = 0,
    val routeId: Long = 0,
    val order: Int,
    val name: String,
    val startWaypoint: Int,
    val endWaypoint: Int,
    val overnightPoiId: String? = null,
)

data class Poi(
    val id: String,
    val name: String,
    val category: PoiCategory,
    val point: GeoPoint,
    val description: String = "",
    val seasonalNotes: String? = null,
    val updatedAt: Instant,
    /** A few OSM tags kept for the detail sheet (seasonal, opening_hours, fee, bear_box, ...). */
    val details: Map<String, String> = emptyMap(),
    /** Other names it goes by (USGS GNIS variants, Session D02), found by search too. */
    val altNames: List<String> = emptyList(),
) {
    /** From USGS GNIS rather than OpenStreetMap (Session D02). */
    val fromGnis: Boolean get() = details["data_source"] == GNIS

    /** An OpenStreetMap place whose name came from USGS GNIS. */
    val nameFromGnis: Boolean get() = details["name_source"] == GNIS

    /** A shop or urgent care OSM lacks, from Overture Maps Places (Session D04). */
    val fromOverture: Boolean get() = details["data_source"] == OVERTURE

    val fromAllThePlaces: Boolean get() = details["data_source"] == ALL_THE_PLACES

    val enrichedByAllThePlaces: Boolean get() = details["hours_source"] == ALL_THE_PLACES || details["amenities_source"] == ALL_THE_PLACES

    /** The datasets Overture credits for this place, such as "Foursquare, Meta"; empty if none was named. */
    val overtureSources: String get() = details["overture_sources"].orEmpty()

    /** The opening of its Wikipedia article, for peaks, passes, towns and the like that link one (Session D06). */
    val wikipedia: WikiSummary? get() = WikiSummary.of(details)

    private companion object {
        const val GNIS = "USGS GNIS"
        const val OVERTURE = "Overture Maps"
        const val ALL_THE_PLACES = "All the Places"
    }
}

data class Recording(
    val id: Long = 0,
    val name: String,
    val status: RecordingStatus,
    val startedAt: Instant,
    val endedAt: Instant? = null,
    val distanceMeters: Double = 0.0,
    val movingTimeMillis: Long = 0,
    val ascentMeters: Double = 0.0,
    val descentMeters: Double = 0.0,
    /** The planned route being followed, if any. */
    val routeId: Long? = null,
    /** From Health Connect or a sensor (Session 19A), when there is one. */
    val steps: Long? = null,
    /** Estimated from body weight and the track, or a watch's figure (Session 19A). */
    val caloriesKcal: Double? = null,
    val averageHeartRate: Int? = null,
    val maxHeartRate: Int? = null,
    /** Session E03: "RECORDED", "IMPORTED", or empty for a recording from before the passport. */
    val origin: String = "",
)

/** One GPS fix. Stored one row per fix as it arrives, so nothing is lost on a crash. */
data class TrackPoint(
    val id: Long = 0,
    val recordingId: Long,
    val timestamp: Instant,
    val point: GeoPoint,
    val accuracyMeters: Float? = null,
    val speedMetersPerSecond: Float? = null,
    val bearingDegrees: Float? = null,
    /** Pauses and signal loss start a new segment (0, 1, ...). */
    val segment: Int = 0,
    val heartRate: Int? = null,
    /** As FIT counts it for walking and running: strides (one foot) a minute, half the steps. */
    val cadence: Int? = null,
    val temperatureC: Double? = null,
    val humidityPercent: Double? = null,
    val pressureHpa: Double? = null,
)

data class OfflineRegion(
    val id: Long = 0,
    val name: String,
    /** The rectangle, or the box around a corridor. */
    val bounds: BoundingBox,
    val minZoom: Int,
    val maxZoom: Int,
    val layerIds: List<String>,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    /** Estimated size before download; see [downloadedBytes] for what is stored. */
    val sizeBytes: Long = 0,
    val downloadedBytes: Long = 0,
    /** Set when the region is a trail corridor download. */
    val trailId: String? = null,
    val createdAt: Instant,
    val updatedAt: Instant,
    /** The route of a corridor download; null for a rectangle. */
    val corridor: List<GeoPoint>? = null,
    val corridorBufferMeters: Double = OfflineArea.DEFAULT_CORRIDOR_METERS,
    val includeElevation: Boolean = false,
    /** Download only on unmetered networks. */
    val wifiOnly: Boolean = false,
    val tileCount: Long = 0,
    val tilesDone: Long = 0,
    /** Why the last download attempt stopped, if it failed. */
    val lastError: String? = null,
    /** The Ridgeline Outdoors map version this region holds (e.g. "2026-11"), if it includes that map. */
    val mapVersion: String? = null,
) {
    val area: OfflineArea
        get() = corridor?.takeIf { it.size >= 2 }?.let { OfflineArea.Corridor(it, corridorBufferMeters) }
            ?: OfflineArea.Rectangle(bounds)

    val spec: OfflineRegionSpec
        get() = OfflineRegionSpec(name, area, layerIds.toSet(), includeElevation, minZoom, maxZoom)

    /** 0..1 */
    val progress: Float get() = if (tileCount <= 0) 0f else (tilesDone.toFloat() / tileCount).coerceIn(0f, 1f)
}

/**
 * A hazard hikers reported (Session 23): a washout, closure, blowdown, snow, bear activity, a fire or
 * something else, at a point, until it expires. Others say whether it's still there.
 */
data class Hazard(
    val id: String,
    val type: HazardType,
    val point: GeoPoint,
    val description: String = "",
    val reportedAt: Instant,
    val expiresAt: Instant,
    /** Hikers who said it's still there. */
    val confirmations: Int = 0,
    /** The photo's public address on the server, or (before it's sent) null. */
    val photoUrl: String? = null,
    /** False until the report has been uploaded to the backend. */
    val synced: Boolean = false,
    /** Hikers who said it's gone. */
    val clears: Int = 0,
    /** Reported from this account (it can be taken down; it can't be voted on). */
    val mine: Boolean = false,
    /** What this account said about it, if anything. */
    val myVote: HazardVote? = null,
)

/** "Still there" or "It's cleared". */
enum class HazardVote(val code: String) {
    CONFIRM("confirm"),
    CLEAR("clear"),
    ;

    companion object {
        fun of(code: String?): HazardVote? = entries.firstOrNull { it.code == code }
    }
}

/** A place the user saved or imported (a GPX or KML waypoint): a spring, a campsite, the car. */
data class Place(
    val id: Long = 0,
    val name: String,
    val point: GeoPoint,
    val description: String? = null,
    /** GPX's waypoint symbol, kept so it survives export. */
    val symbol: String? = null,
    val time: Instant? = null,
    val createdAt: Instant,
)

/** What an import saved. */
data class ImportCounts(val routes: Int, val recordings: Int, val places: Int)
