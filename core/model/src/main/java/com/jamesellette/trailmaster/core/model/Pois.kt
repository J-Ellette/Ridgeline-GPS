/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Duration
import java.time.Instant

/** The POI filter chips on the map: each covers one or more categories. */
enum class PoiGroup(val categories: Set<PoiCategory>) {
    WATER(setOf(PoiCategory.DRINKING_WATER, PoiCategory.SPRING)),
    CAMPING(setOf(PoiCategory.BACKCOUNTRY_CAMPSITE, PoiCategory.NPS_CAMPGROUND)),
    SHELTERS(setOf(PoiCategory.SHELTER)),
    CROSSINGS(setOf(PoiCategory.STREAM_CROSSING)),
    TRAILHEADS(setOf(PoiCategory.TRAILHEAD_PARKING)),
    VIEWS(setOf(PoiCategory.VIEWPOINT, PoiCategory.PEAK, PoiCategory.FIRE_LOOKOUT, PoiCategory.WATERFALL, PoiCategory.MOUNTAIN_PASS)),
    SERVICES(setOf(PoiCategory.RANGER_STATION, PoiCategory.TOILET, PoiCategory.NPS_VISITOR_CENTER)),
    TOWNS(setOf(PoiCategory.RESUPPLY_TOWN, PoiCategory.LODGING, PoiCategory.POST_OFFICE)),

    /** Everyday places for town walks and generated loops (Session 17D); shops added in Session D04. */
    AROUND_TOWN(
        setOf(
            PoiCategory.GROCERY, PoiCategory.CONVENIENCE_STORE, PoiCategory.OUTFITTER, PoiCategory.GAS_STATION,
            PoiCategory.RESTAURANT, PoiCategory.BUS_STOP, PoiCategory.PARK,
        ),
    ),

    /** Warming huts, yurts and sno-parks (Session 21C). */
    WINTER(setOf(PoiCategory.WARMING_HUT, PoiCategory.YURT, PoiCategory.SNO_PARK)),

    /** Recreation.gov facilities, read from the independent national catalog. */
    RECREATION(setOf(PoiCategory.RIDB_CAMPGROUND, PoiCategory.RIDB_SITE, PoiCategory.RIDB_ENTRANCE)),

    /** Hospitals, urgent care and search-and-rescue bases (Session 23B); also listed on the First aid screen. */
    EMERGENCY(setOf(PoiCategory.HOSPITAL, PoiCategory.URGENT_CARE, PoiCategory.RESCUE_BASE)),
    ;

    companion object {
        /** On until the user changes them: what matters most on foot. */
        val DEFAULT: Set<PoiGroup> = setOf(WATER, CAMPING, SHELTERS)

        fun categories(groups: Set<PoiGroup>): Set<PoiCategory> = groups.flatMapTo(HashSet()) { it.categories }
    }
}

/** Things the detail sheet says about a POI, worked out from its category and OSM tags. */
sealed interface PoiNote {
    /** Springs and seasonal taps can run dry. */
    data object WaterMayBeUnreliable : PoiNote
    /** Natural water: filter or treat it. */
    data object TreatWater : PoiNote
    /** Tagged as not drinkable. */
    data object NotDrinkingWater : PoiNote
    data object BearBox : PoiNote
    /** Food storage rules or a canister requirement, in the source's words. */
    data class FoodStorage(val text: String) : PoiNote
    data class Seasonal(val text: String) : PoiNote
    data class OpeningHours(val text: String) : PoiNote
    data object Fee : PoiNote
    data object NoFee : PoiNote
    data object ReservationNeeded : PoiNote
    data object Backcountry : PoiNote
    data class Capacity(val text: String) : PoiNote
    /** A peak's topographic prominence in metres (Wikidata). */
    data class Prominence(val metres: Int) : PoiNote

    companion object {
        fun of(poi: Poi): List<PoiNote> = buildList {
            val d = poi.details
            val water = poi.category == PoiCategory.DRINKING_WATER || poi.category == PoiCategory.SPRING
            val seasonal = d["seasonal"]
            if (d["drinking_water"] == "no") add(NotDrinkingWater)
            if (water && (poi.category == PoiCategory.SPRING || d["intermittent"] == "yes" || (seasonal != null && seasonal != "no"))) {
                add(WaterMayBeUnreliable)
            }
            if (poi.category == PoiCategory.SPRING) add(TreatWater)
            if (d["bear_box"] == "yes") add(BearBox)
            d["food_storage"]?.takeIf { it.isNotBlank() && it != "no" }?.let { add(FoodStorage(it)) }
            if (seasonal != null && seasonal != "no" && seasonal != "yes") add(Seasonal(seasonal))
            d["opening_hours"]?.takeIf { it.isNotBlank() }?.let { add(OpeningHours(it)) }
            when (d["fee"]) {
                null -> Unit
                "no" -> add(NoFee)
                else -> add(Fee)
            }
            if (d["reservation"] in setOf("required", "yes")) add(ReservationNeeded)
            if (d["backcountry"] == "yes") add(Backcountry)
            d["capacity"]?.takeIf { it.isNotBlank() }?.let { add(Capacity(it)) }
            d["prominence_m"]?.toIntOrNull()?.takeIf { it > 0 }?.let { add(Prominence(it)) }
        }
    }
}

/**
 * The latest reading from a USGS stream gauge near a crossing: flow (cubic feet per second) and/or
 * gauge height (feet), when it was measured, and when the app fetched it (shown when offline).
 */
data class GaugeReading(
    val siteId: String,
    val siteName: String,
    val distanceMeters: Double,
    val dischargeCfs: Double?,
    val gaugeHeightFeet: Double?,
    val observedAt: Instant,
    val fetchedAt: Instant,
) {
    /** A reading this old says little about the crossing today. */
    fun isStale(now: Instant): Boolean = Duration.between(observedAt, now) > STALE

    companion object {
        val STALE: Duration = Duration.ofDays(2)
    }
}

/** Where a point sits relative to a line: how far along it, and how far off it (metres). */
data class AlongLine(val alongMeters: Double, val offMeters: Double)

/**
 * The point's nearest place on [line] (projected onto each segment on a local flat-earth grid,
 * accurate to well under a metre at trail scale).
 */
fun alongLine(line: List<GeoPoint>, point: GeoPoint): AlongLine? {
    if (line.size < 2) return null
    val cosLat = kotlin.math.cos(Math.toRadians(point.latitude))
    val mPerDegLat = 111_195.0
    fun x(p: GeoPoint) = (p.longitude - point.longitude) * mPerDegLat * cosLat
    fun y(p: GeoPoint) = (p.latitude - point.latitude) * mPerDegLat
    var best: AlongLine? = null
    var walked = 0.0
    for (i in 0 until line.lastIndex) {
        val ax = x(line[i]); val ay = y(line[i])
        val bx = x(line[i + 1]); val by = y(line[i + 1])
        val dx = bx - ax; val dy = by - ay
        val len2 = dx * dx + dy * dy
        val t = if (len2 > 0) (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0) else 0.0
        val px = ax + t * dx; val py = ay + t * dy
        val off = kotlin.math.sqrt(px * px + py * py)
        val segment = kotlin.math.sqrt(len2)
        if (best == null || off < best.offMeters) best = AlongLine(walked + t * segment, off)
        walked += segment
    }
    return best
}
