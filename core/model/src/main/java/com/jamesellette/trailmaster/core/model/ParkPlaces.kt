/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.DayOfWeek
import java.time.LocalDate

/**
 * Session SP2: national park visitor centers and campgrounds from the National Park Service API
 * (public domain), collected monthly by tools/mapbuild/nps.py and kept on the phone. Hours, fees and
 * amenities are the park's own words; blank means the park didn't say, never "no".
 */
object ParkPlaces {
    const val PREFIX = "nps:"

    /** One set of opening hours as the park published it: its name, then Monday to Sunday. */
    data class WeekHours(val name: String, val days: List<String>)

    /** A dated exception: a holiday closure, or shorter hours on the day. */
    data class Closure(val start: LocalDate, val end: LocalDate, val name: String, val hours: String) {
        val closed: Boolean get() = hours.equals("Closed", ignoreCase = true)
    }

    data class Fee(val cost: String, val title: String)

    fun isParkPlace(poi: Poi) = poi.id.startsWith(PREFIX)

    fun weekHours(poi: Poi): List<WeekHours> = lines(poi.details["hours"]).mapNotNull { line ->
        val parts = line.split('\t')
        if (parts.size == 8) WeekHours(parts[0], parts.drop(1)) else null
    }

    fun closures(poi: Poi): List<Closure> = lines(poi.details["closures"]).mapNotNull { line ->
        val parts = line.split('\t')
        if (parts.size != 4) return@mapNotNull null
        val start = runCatching { LocalDate.parse(parts[0]) }.getOrNull() ?: return@mapNotNull null
        val end = runCatching { LocalDate.parse(parts[1]) }.getOrNull() ?: return@mapNotNull null
        Closure(start, end, parts[2], parts[3])
    }

    /** Exceptions from [today] to [days] ahead, soonest first. */
    fun closuresAhead(poi: Poi, today: LocalDate, days: Long = 60): List<Closure> =
        closures(poi).filter { !it.end.isBefore(today) && !it.start.isAfter(today.plusDays(days)) }.sortedBy { it.start }

    /** The hours on [date]: a dated exception first, else the published week; null when the park gave none. */
    fun hoursOn(poi: Poi, date: LocalDate): String? {
        closures(poi).firstOrNull { !date.isBefore(it.start) && !date.isAfter(it.end) }?.let { return it.hours }
        val week = weekHours(poi).firstOrNull() ?: return null
        return week.days[date.dayOfWeek.value - DayOfWeek.MONDAY.value].ifBlank { null }
    }

    fun fees(poi: Poi): List<Fee> = lines(poi.details["fees"]).mapNotNull { line ->
        val parts = line.split('\t')
        if (parts.size == 2 && parts[0].isNotBlank()) Fee(parts[0], parts[1]) else null
    }

    /** The Recreation.gov campground this one is, matched when the file was built. */
    fun recreationGovId(poi: Poi): String? = poi.details["ridb"]?.takeIf { it.isNotBlank() }

    /** Where to check the place: its own page, else the park's. */
    fun pageUrl(poi: Poi): String? = poi.details["url"]?.takeIf { it.isNotBlank() }
        ?: poi.details["park"]?.takeIf { it.matches(Regex("[a-z]{4,10}")) }?.let { "https://www.nps.gov/$it/index.htm" }

    /**
     * One marker per place: drops the Recreation.gov campground matched to a park campground, and an
     * OpenStreetMap campsite or ranger station of the same name close by, noting each on the park's
     * place so the sheet credits every source.
     */
    fun merge(park: List<Poi>, others: List<Poi>): List<Poi> {
        if (park.isEmpty()) return others
        val dropped = HashSet<String>()
        val merged = park.map { place ->
            var result = place
            recreationGovId(place)?.let { id ->
                val ridb = "ridb:c$id"
                if (others.any { it.id == ridb }) dropped += ridb
            }
            val kinds = if (place.category == PoiCategory.NPS_CAMPGROUND) {
                setOf(PoiCategory.BACKCOUNTRY_CAMPSITE)
            } else {
                setOf(PoiCategory.RANGER_STATION)
            }
            val name = words(place.name)
            // Cheap tests first: this runs for every place in view.
            others.filter { it.category in kinds && it.id !in dropped && name.isNotEmpty() &&
                kotlin.math.abs(it.point.latitude - place.point.latitude) < 0.01 &&
                distanceMeters(place.point, it.point) <= SAME_PLACE_METERS && words(it.name) == name }
                .forEach { osm ->
                    dropped += osm.id
                    result = result.copy(details = result.details + ("osm" to "yes"))
                }
            result
        }
        return others.filter { it.id !in dropped } + merged
    }

    /** The same words once "Campground", bracketed notes and the like are set aside. */
    fun sameName(a: String, b: String): Boolean {
        val x = words(a)
        return x.isNotEmpty() && x == words(b)
    }

    private fun words(name: String): Set<String> =
        WORD.findAll(name.lowercase().replace(BRACKETS, " ")).map { it.value }.filterNot { it in GENERIC }.toSet()

    private val WORD = Regex("[a-z0-9]+")
    private val BRACKETS = Regex("\\([^)]*\\)")

    private fun lines(text: String?) = text.orEmpty().split('\n').filter { it.isNotBlank() }

    private const val SAME_PLACE_METERS = 400.0
    private val GENERIC = setOf(
        "campground", "campgrounds", "camp", "cg", "the", "of", "and", "at", "area", "nps", "overnight", "public", "use",
    )
}

/** A park place near a trail's start (Session SP2). */
data class NearbyParkPlace(val poi: Poi, val distanceKm: Double)
