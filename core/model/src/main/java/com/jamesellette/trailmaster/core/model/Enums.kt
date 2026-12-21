/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

enum class Difficulty { EASY, MODERATE, HARD, STRENUOUS }

enum class TrailShape { LOOP, OUT_AND_BACK, POINT_TO_POINT }

enum class LandManager {
    NATIONAL_PARK,
    NATIONAL_FOREST,
    BLM,
    STATE_PARK,
    FISH_AND_WILDLIFE,
    LOCAL_PARK,
    PRIVATE,
    OTHER,
    UNKNOWN,
}

/** Trails start unverified; an agency-data match starts as [VERIFIED]. */
enum class VerificationStatus { UNVERIFIED, COMMUNITY_CHECKED, VERIFIED }

enum class PoiCategory {
    DRINKING_WATER,
    SPRING,
    BACKCOUNTRY_CAMPSITE,
    SHELTER,
    FIRE_LOOKOUT,
    RANGER_STATION,
    TRAILHEAD_PARKING,
    VIEWPOINT,
    PEAK,
    RESUPPLY_TOWN,
    LODGING,
    TOILET,
    STREAM_CROSSING,

    // Town services (Session 17C, resupply towns on long-distance routes) and everyday places (17D).
    POST_OFFICE,
    GROCERY,
    CONVENIENCE_STORE,
    RESTAURANT,
    BUS_STOP,
    PARK,

    // Winter places (Session 21C), found by name in OSM: warming huts, backcountry yurts and sno-parks.
    WARMING_HUT,
    YURT,
    SNO_PARK,

    // Help in an emergency (Session 23B): hospitals with an emergency room, urgent care and search-and-rescue bases.
    HOSPITAL,
    URGENT_CARE,
    RESCUE_BASE,

    // Landmarks (Session D02), from OpenStreetMap and USGS GNIS.
    WATERFALL,
    MOUNTAIN_PASS,

    // Shops near trails and in resupply towns (Session D04), from OpenStreetMap and Overture Maps.
    OUTFITTER,
    GAS_STATION,

    RIDB_CAMPGROUND,
    RIDB_SITE,
    RIDB_ENTRANCE,

    // National park visitor centers and campgrounds (Session SP2), from the National Park Service.
    NPS_VISITOR_CENTER,
    NPS_CAMPGROUND,
}

enum class RoutingMode { SNAP_TO_TRAILS, SNAP_TO_ROADS, STRAIGHT_LINE }

enum class RecordingStatus { RECORDING, PAUSED, FINISHED }

enum class HazardType { WASHOUT, CLOSURE, BLOWDOWN, SNOW, BEAR_ACTIVITY, WILDFIRE, OTHER }

enum class DownloadStatus { QUEUED, DOWNLOADING, PAUSED, COMPLETE, FAILED }
