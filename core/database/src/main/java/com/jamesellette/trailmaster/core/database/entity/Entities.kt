/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Fts4
import androidx.room.Index
import androidx.room.PrimaryKey
import com.jamesellette.trailmaster.core.model.Difficulty
import com.jamesellette.trailmaster.core.model.DownloadStatus
import com.jamesellette.trailmaster.core.model.HazardType
import com.jamesellette.trailmaster.core.model.LandManager
import com.jamesellette.trailmaster.core.model.LegSource
import com.jamesellette.trailmaster.core.model.PoiCategory
import com.jamesellette.trailmaster.core.model.RecordingStatus
import com.jamesellette.trailmaster.core.model.RoutingMode
import com.jamesellette.trailmaster.core.model.SavedList
import com.jamesellette.trailmaster.core.model.TrailShape
import com.jamesellette.trailmaster.core.model.VerificationStatus
import java.time.Instant

// Lines are stored as encoded polylines (PolylineCodec, ~0.1 m precision) to keep rows small.
// A trail's geometry_polyline holds its main line, then any branches, separated by spaces.
// Bounding boxes are stored as four indexed columns so area queries stay cheap.

@Entity(
    tableName = "trails",
    indices = [Index("start_lat", "start_lon"), Index("north", "south", "east", "west")],
)
data class TrailEntity(
    @PrimaryKey val id: String,
    val name: String,
    val description: String,
    @ColumnInfo(name = "length_m") val lengthMeters: Double,
    @ColumnInfo(name = "ascent_m") val ascentMeters: Double,
    @ColumnInfo(name = "descent_m") val descentMeters: Double,
    val shape: TrailShape,
    val difficulty: Difficulty,
    @ColumnInfo(name = "land_manager") val landManager: LandManager,
    @ColumnInfo(name = "verification_status") val verificationStatus: VerificationStatus,
    @ColumnInfo(name = "start_lat") val startLat: Double,
    @ColumnInfo(name = "start_lon") val startLon: Double,
    val south: Double,
    val west: Double,
    val north: Double,
    val east: Double,
    @ColumnInfo(name = "geometry_polyline") val geometryPolyline: String,
    @ColumnInfo(name = "is_long_distance") val isLongDistance: Boolean,
    @ColumnInfo(name = "dogs_allowed") val dogsAllowed: Boolean?,
    @ColumnInfo(name = "permit_required") val permitRequired: Boolean?,
    @ColumnInfo(name = "updated_at") val updatedAt: Instant,
    /** The trail's Wikipedia article and its opening, shortened (Session D06; CC BY-SA 4.0). */
    @ColumnInfo(name = "wiki_title") val wikiTitle: String? = null,
    @ColumnInfo(name = "wiki_summary") val wikiSummary: String? = null,
    @ColumnInfo(name = "transit_routes") val transitRoutes: String? = null,
    @ColumnInfo(name = "transit_meters") val transitMeters: Int? = null,
)

/** A trail file installed from our host (one per US state). */
@Entity(tableName = "trail_regions")
data class TrailRegionEntity(
    @PrimaryKey val code: String,
    val name: String,
    /** The version of the file installed, from the trail manifest. */
    val version: String,
    @ColumnInfo(name = "trail_count") val trailCount: Int,
    val bytes: Long,
    @ColumnInfo(name = "installed_at") val installedAt: Instant,
)

/** Which trails came from which region. A trail across a state line belongs to both. */
@Entity(
    tableName = "trail_region_members",
    primaryKeys = ["region_code", "trail_id"],
    indices = [Index("trail_id")],
)
data class TrailRegionMemberEntity(
    @ColumnInfo(name = "region_code") val regionCode: String,
    @ColumnInfo(name = "trail_id") val trailId: String,
)

/** A species some installed trail lists, by scientific name. Unused ones are removed with their trails. */
@Entity(tableName = "species")
data class SpeciesEntity(
    @PrimaryKey @ColumnInfo(name = "scientific_name") val scientificName: String,
    @ColumnInfo(name = "common_name") val commonName: String?,
    /** A [com.jamesellette.trailmaster.core.model.SpeciesGroup] name. */
    @ColumnInfo(name = "species_group") val group: String,
)

/** A species reported near a trail: how many observations, and in which months (bit 0 is January). */
@Entity(
    tableName = "trail_species",
    primaryKeys = ["trail_id", "scientific_name"],
    indices = [Index("scientific_name")],
)
data class TrailSpeciesEntity(
    @ColumnInfo(name = "trail_id") val trailId: String,
    @ColumnInfo(name = "scientific_name") val scientificName: String,
    val observations: Int,
    @ColumnInfo(name = "month_bits") val monthBits: Int,
)

/** Full-text index over trails. External content, so Room keeps it in sync with triggers. */
@Fts4(contentEntity = TrailEntity::class)
@Entity(tableName = "trails_fts")
data class TrailFtsEntity(
    val name: String,
    val description: String,
)

@Entity(tableName = "routes")
data class RouteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    @ColumnInfo(name = "routing_mode") val routingMode: RoutingMode,
    @ColumnInfo(name = "geometry_polyline") val geometryPolyline: String,
    @ColumnInfo(name = "distance_m") val distanceMeters: Double,
    @ColumnInfo(name = "ascent_m") val ascentMeters: Double,
    @ColumnInfo(name = "descent_m") val descentMeters: Double,
    @ColumnInfo(name = "created_at") val createdAt: Instant,
    @ColumnInfo(name = "updated_at") val updatedAt: Instant,
)

@Entity(
    tableName = "waypoints",
    foreignKeys = [
        ForeignKey(
            entity = RouteEntity::class,
            parentColumns = ["id"],
            childColumns = ["route_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["route_id", "sort_order"], unique = true)],
)
data class WaypointEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "route_id") val routeId: Long,
    @ColumnInfo(name = "sort_order") val order: Int,
    val lat: Double,
    val lon: Double,
    @ColumnInfo(name = "elevation_m") val elevationMeters: Double?,
    val name: String?,
    @ColumnInfo(name = "poi_id") val poiId: String?,
    /** How the leg reaching this waypoint was drawn (Session 15); null for the first waypoint and older routes. */
    @ColumnInfo(name = "leg_mode") val legMode: RoutingMode? = null,
    @ColumnInfo(name = "leg_source") val legSource: LegSource? = null,
    /** The leg's line, an encoded polyline, so editing a route offline keeps legs already routed. */
    @ColumnInfo(name = "leg_polyline") val legPolyline: String? = null,
    /** The leg's difficult stretches (Session 16B), as `WayFlags.encode` writes them. */
    @ColumnInfo(name = "leg_flags") val legFlags: String? = null,
)

@Entity(
    tableName = "stages",
    foreignKeys = [
        ForeignKey(
            entity = RouteEntity::class,
            parentColumns = ["id"],
            childColumns = ["route_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["route_id", "sort_order"], unique = true)],
)
data class StageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "route_id") val routeId: Long,
    @ColumnInfo(name = "sort_order") val order: Int,
    val name: String,
    @ColumnInfo(name = "start_waypoint") val startWaypoint: Int,
    @ColumnInfo(name = "end_waypoint") val endWaypoint: Int,
    @ColumnInfo(name = "overnight_poi_id") val overnightPoiId: String?,
)

@Entity(tableName = "pois", indices = [Index("lat", "lon"), Index("category"), Index("region_code")])
data class PoiEntity(
    @PrimaryKey val id: String,
    val name: String,
    val category: PoiCategory,
    val lat: Double,
    val lon: Double,
    @ColumnInfo(name = "elevation_m") val elevationMeters: Double?,
    val description: String,
    @ColumnInfo(name = "seasonal_notes") val seasonalNotes: String?,
    @ColumnInfo(name = "updated_at") val updatedAt: Instant,
    /** The trail file (state) the POI came from; replaced or removed with it. */
    @ColumnInfo(name = "region_code", defaultValue = "") val regionCode: String = "",
    /** OSM tags kept for the detail sheet, encoded by [com.jamesellette.trailmaster.core.database.encodeDetails]. */
    @ColumnInfo(defaultValue = "") val details: String = "",
    /** Other names (Session D02), encoded by [com.jamesellette.trailmaster.core.database.encodeNames]; searched with the name. */
    @ColumnInfo(name = "alt_names", defaultValue = "") val altNames: String = "",
)

/** The latest reading from the USGS gauge nearest a stream crossing, kept for when there's no signal. */
@Entity(tableName = "gauge_readings")
data class GaugeReadingEntity(
    @PrimaryKey @ColumnInfo(name = "poi_id") val poiId: String,
    @ColumnInfo(name = "site_id") val siteId: String,
    @ColumnInfo(name = "site_name") val siteName: String,
    @ColumnInfo(name = "distance_m") val distanceMeters: Double,
    @ColumnInfo(name = "discharge_cfs") val dischargeCfs: Double?,
    @ColumnInfo(name = "gauge_height_ft") val gaugeHeightFeet: Double?,
    @ColumnInfo(name = "observed_at") val observedAt: Instant,
    @ColumnInfo(name = "fetched_at") val fetchedAt: Instant,
)

@Entity(tableName = "recordings", indices = [Index("status")])
data class RecordingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val status: RecordingStatus,
    @ColumnInfo(name = "started_at") val startedAt: Instant,
    @ColumnInfo(name = "ended_at") val endedAt: Instant?,
    @ColumnInfo(name = "distance_m") val distanceMeters: Double,
    @ColumnInfo(name = "moving_time_ms") val movingTimeMillis: Long,
    @ColumnInfo(name = "ascent_m") val ascentMeters: Double,
    @ColumnInfo(name = "descent_m") val descentMeters: Double,
    @ColumnInfo(name = "route_id") val routeId: Long?,
    // Session 19A: health figures, when a source provides them.
    val steps: Long? = null,
    @ColumnInfo(name = "calories_kcal") val caloriesKcal: Double? = null,
    @ColumnInfo(name = "avg_heart_rate") val averageHeartRate: Int? = null,
    @ColumnInfo(name = "max_heart_rate") val maxHeartRate: Int? = null,
    /**
     * Session E03: RECORDED in the app or IMPORTED from a file; empty for recordings from before version 29,
     * which the passport tells apart by whether their points carry GPS accuracy.
     */
    @ColumnInfo(defaultValue = "") val origin: String = "",
)

@Entity(
    tableName = "track_points",
    foreignKeys = [
        ForeignKey(
            entity = RecordingEntity::class,
            parentColumns = ["id"],
            childColumns = ["recording_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("recording_id", "timestamp")],
)
data class TrackPointEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "recording_id") val recordingId: Long,
    val timestamp: Instant,
    val lat: Double,
    val lon: Double,
    @ColumnInfo(name = "elevation_m") val elevationMeters: Double?,
    @ColumnInfo(name = "accuracy_m") val accuracyMeters: Float?,
    @ColumnInfo(name = "speed_mps") val speedMetersPerSecond: Float?,
    @ColumnInfo(name = "bearing_deg") val bearingDegrees: Float?,
    @ColumnInfo(defaultValue = "0") val segment: Int = 0,
    @ColumnInfo(name = "heart_rate") val heartRate: Int? = null,
    val cadence: Int? = null,
    @ColumnInfo(name = "temperature_c") val temperatureC: Double? = null,
    @ColumnInfo(name = "humidity_pct") val humidityPercent: Double? = null,
    @ColumnInfo(name = "pressure_hpa") val pressureHpa: Double? = null,
)

/** A field marker dropped while recording (Session 18B). */
@Entity(
    tableName = "field_markers",
    foreignKeys = [
        ForeignKey(
            entity = RecordingEntity::class,
            parentColumns = ["id"],
            childColumns = ["recording_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("recording_id")],
)
data class FieldMarkerEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "recording_id") val recordingId: Long,
    val time: Instant,
    val lat: Double,
    val lon: Double,
    @ColumnInfo(name = "elevation_m") val elevationMeters: Double?,
    val kind: String,
    val label: String,
)

@Entity(tableName = "offline_regions")
data class OfflineRegionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val south: Double,
    val west: Double,
    val north: Double,
    val east: Double,
    @ColumnInfo(name = "min_zoom") val minZoom: Int,
    @ColumnInfo(name = "max_zoom") val maxZoom: Int,
    @ColumnInfo(name = "layer_ids") val layerIds: List<String>,
    val status: DownloadStatus,
    @ColumnInfo(name = "size_bytes") val sizeBytes: Long,
    @ColumnInfo(name = "downloaded_bytes") val downloadedBytes: Long,
    @ColumnInfo(name = "trail_id") val trailId: String?,
    @ColumnInfo(name = "created_at") val createdAt: Instant,
    @ColumnInfo(name = "updated_at") val updatedAt: Instant,
    // Added in version 2 (Session 8).
    /** Encoded polyline of a corridor download's route; null for a rectangle. */
    @ColumnInfo(name = "corridor_polyline") val corridorPolyline: String? = null,
    @ColumnInfo(name = "corridor_buffer_meters", defaultValue = "1000.0") val corridorBufferMeters: Double = 1000.0,
    @ColumnInfo(name = "include_elevation", defaultValue = "0") val includeElevation: Boolean = false,
    @ColumnInfo(name = "wifi_only", defaultValue = "0") val wifiOnly: Boolean = false,
    @ColumnInfo(name = "tile_count", defaultValue = "0") val tileCount: Long = 0,
    @ColumnInfo(name = "tiles_done", defaultValue = "0") val tilesDone: Long = 0,
    @ColumnInfo(name = "last_error") val lastError: String? = null,
    // Added in version 3 (Session 9B).
    @ColumnInfo(name = "map_version") val mapVersion: String? = null,
)

@Entity(tableName = "hazards", indices = [Index("lat", "lon"), Index("expires_at")])
data class HazardEntity(
    @PrimaryKey val id: String,
    val type: HazardType,
    val lat: Double,
    val lon: Double,
    val description: String,
    @ColumnInfo(name = "reported_at") val reportedAt: Instant,
    @ColumnInfo(name = "expires_at") val expiresAt: Instant,
    val confirmations: Int,
    @ColumnInfo(name = "photo_url") val photoUrl: String?,
    val synced: Boolean,
    // Added in version 18 (Session 23): community reports.
    @ColumnInfo(defaultValue = "0") val clears: Int = 0,
    @ColumnInfo(defaultValue = "0") val mine: Boolean = false,
    @ColumnInfo(name = "my_vote") val myVote: String? = null,
)

/** Something the user searched for on Explore, newest first; the same text is kept once. */
@Entity(tableName = "recent_searches")
data class RecentSearchEntity(
    @PrimaryKey val text: String,
    @ColumnInfo(name = "searched_at") val searchedAt: Instant,
)

/**
 * A trail saved to one of the user's lists (Wishlist, Done). A saved trail is kept on the phone
 * even if its state is removed or a new file drops it.
 */
@Entity(
    tableName = "saved_trails",
    primaryKeys = ["trail_id", "list"],
    indices = [Index("list", "saved_at")],
)
data class SavedTrailEntity(
    @ColumnInfo(name = "trail_id") val trailId: String,
    val list: SavedList,
    @ColumnInfo(name = "saved_at") val savedAt: Instant,
)

/** A saved or imported place (a waypoint not tied to a route). */
@Entity(tableName = "places", indices = [Index("lat", "lon")])
data class PlaceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val lat: Double,
    val lon: Double,
    @ColumnInfo(name = "elevation_m") val elevationMeters: Double?,
    val description: String?,
    val symbol: String?,
    val time: Instant?,
    @ColumnInfo(name = "created_at") val createdAt: Instant,
)
