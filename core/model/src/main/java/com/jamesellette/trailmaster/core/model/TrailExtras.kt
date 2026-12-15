/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.net.URLDecoder
import java.net.URLEncoder
import java.time.Duration
import java.time.Instant
import kotlin.math.roundToLong

// --- Park alerts (Session 23F) ------------------------------------------------------------------------

/** The NPS alert categories worth showing on a trail page; "Information" ones aren't. */
enum class ParkAlertCategory(val nps: String) {
    CLOSURE("Park Closure"),
    DANGER("Danger"),
    CAUTION("Caution"),
    ;

    companion object {
        fun of(nps: String?): ParkAlertCategory? = entries.firstOrNull { it.nps.equals(nps, ignoreCase = true) }
    }
}

/** A National Park Service alert for the park a trail is in, from the NPS API through our Worker. */
data class ParkAlert(
    val id: String,
    val parkCode: String,
    val parkName: String,
    val category: ParkAlertCategory,
    val title: String,
    val description: String,
    val url: String?,
    /** When NPS last changed it. */
    val updated: Instant?,
)

/** The park a point is in and its current alerts, as fetched at [fetchedAt]; [parkName] null when it's in none. */
data class ParkAlerts(val parkCode: String?, val parkName: String?, val alerts: List<ParkAlert>, val fetchedAt: Instant) {
    /** Closures first, then danger, then caution. */
    val shown: List<ParkAlert> get() = alerts.sortedBy { it.category.ordinal }
}

// --- Permits (Session 23F) ----------------------------------------------------------------------------

/** A Recreation.gov campground or permit office near a trail's start, from the RIDB API through our Worker. */
data class RecFacility(
    val id: String,
    val name: String,
    val isPermit: Boolean,
    val distanceKm: Double,
    val reservable: Boolean,
    val url: String,
    val phone: String?,
)

/** The facilities near a spot, as fetched at [fetchedAt]. */
data class RecFacilities(val facilities: List<RecFacility>, val fetchedAt: Instant)

object Permits {
    /** Federal land, where Recreation.gov sells most permits and passes. */
    private val FEDERAL = setOf(LandManager.NATIONAL_PARK, LandManager.NATIONAL_FOREST, LandManager.BLM, LandManager.FISH_AND_WILDLIFE)

    fun onFederalLand(trail: Trail): Boolean = trail.landManager in FEDERAL

    /** A Recreation.gov search for the trail's name, until there's a real permit source; null off federal land. */
    fun recreationGovUrl(trail: Trail): String? {
        if (!onFederalLand(trail)) return null
        val q = URLEncoder.encode(trail.name.trim(), "UTF-8").replace("+", "%20")
        return "https://www.recreation.gov/search?q=$q"
    }
}

// --- Shareable links (Session 23F) --------------------------------------------------------------------

/** What a trail or route link carries, all in the link itself: nothing is stored on a server. */
data class SharedLine(
    val kind: Kind,
    /** The trail's ID for a trail link (so the app opens its own copy when it has one). */
    val trailId: String?,
    val name: String,
    val distanceMeters: Double,
    val ascentMeters: Double,
    val line: List<GeoPoint>,
) {
    enum class Kind { TRAIL, ROUTE }
}

/**
 * Links that open a trail or route in the app (Android App Links), or a web page with its map and stats:
 * `https://share.ridgelinegps.com/t/<trail id>#…` and `/r#…`. The name, numbers and a simplified line ride in
 * the part after `#`, which browsers never send to the server.
 */
object ShareLinks {
    /** The community board's "New post" page with the app's version filled in, which the hiker sees and can change (Session W5A). */
    fun feedback(versionName: String): String =
        "https://ridgelinegps.com/community/new?version=${enc("Outdoors $versionName".trim())}"

    /** Messages between members, on the website (Session W5B). */
    const val MESSAGES = "https://ridgelinegps.com/messages"

    const val HOST = "share.ridgelinegps.com"
    const val MAX_POINTS = 300
    private const val MAX_NAME = 80
    private val TRAIL_ID = Regex("^[a-z][0-9]{1,15}$")

    fun link(shared: SharedLine): String {
        val line = fit(shared.line)
        val fragment = listOf(
            "n" to shared.name.trim().take(MAX_NAME),
            "d" to shared.distanceMeters.roundToLong().toString(),
            "a" to shared.ascentMeters.roundToLong().toString(),
            "p" to PolylineCodec.encode(line),
        ).joinToString("&") { (k, v) -> "$k=${enc(v)}" }
        val path = when (shared.kind) {
            SharedLine.Kind.TRAIL -> "t/${shared.trailId ?: error("A trail link needs the trail's ID")}"
            SharedLine.Kind.ROUTE -> "r"
        }
        return "https://$HOST/$path#$fragment"
    }

    fun trail(trail: Trail): SharedLine =
        SharedLine(SharedLine.Kind.TRAIL, trail.id, trail.name, trail.lengthMeters, trail.ascentMeters, trail.geometry)

    fun route(route: Route): SharedLine =
        SharedLine(SharedLine.Kind.ROUTE, null, route.name, route.distanceMeters, route.ascentMeters, route.geometry)

    /** Reads a link back; null if it isn't one of ours or is damaged. */
    fun parse(url: String): SharedLine? = runCatching {
        val hash = url.indexOf('#')
        if (hash < 0) return null
        val base = url.substring(0, hash).removePrefix("https://").removePrefix("http://")
        val path = base.removePrefix(HOST).trim('/').split('/').filter { it.isNotEmpty() }
        if (!base.startsWith(HOST)) return null
        val (kind, id) = when {
            path.size == 2 && path[0] == "t" && TRAIL_ID.matches(path[1]) -> SharedLine.Kind.TRAIL to path[1]
            path.size == 1 && path[0] == "r" -> SharedLine.Kind.ROUTE to null
            else -> return null
        }
        val values = url.substring(hash + 1).split('&').mapNotNull { part ->
            val eq = part.indexOf('=')
            if (eq <= 0) null else part.substring(0, eq) to URLDecoder.decode(part.substring(eq + 1), "UTF-8")
        }.toMap()
        val line = PolylineCodec.decode(values["p"] ?: return null)
        if (line.size < 2 || line.size > MAX_POINTS * 2) return null
        if (line.any { it.latitude !in -90.0..90.0 || it.longitude !in -180.0..180.0 }) return null
        SharedLine(
            kind = kind,
            trailId = id,
            name = values["n"].orEmpty().trim().take(MAX_NAME),
            distanceMeters = values["d"]?.toDoubleOrNull()?.takeIf { it >= 0 } ?: 0.0,
            ascentMeters = values["a"]?.toDoubleOrNull()?.takeIf { it >= 0 } ?: 0.0,
            line = line,
        )
    }.getOrNull()

    /** The line simplified, more each time, until it fits in [MAX_POINTS]. */
    internal fun fit(line: List<GeoPoint>): List<GeoPoint> {
        val flat = line.map { GeoPoint(it.latitude, it.longitude) }
        if (flat.size <= MAX_POINTS) return flat
        var tolerance = 5.0
        var out = flat
        while (out.size > MAX_POINTS) {
            out = Sketches.simplify(flat, tolerance)
            tolerance *= 1.6
        }
        return out
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}

// --- Trail conditions summary (Session 23F) -----------------------------------------------------------

/** A water source along the line and its latest report. */
data class WaterNear(val poi: Poi, val alongMeters: Double, val report: WaterReport)

/** Where a summary line's facts came from, named on the card. */
enum class ConditionSource { HIKERS, NPS, NWS, SNOTEL, SNODAS, NIFC, MTBS }

/** One line of the conditions summary; [at] is when its source said so (or was checked). */
sealed interface SummaryLine {
    val source: ConditionSource
    val at: Instant?

    /** Closures reported by hikers or the park. */
    data class Closures(val hazards: List<Hazard>, val park: List<ParkAlert>, override val at: Instant?) : SummaryLine {
        override val source get() = if (hazards.isEmpty()) ConditionSource.NPS else ConditionSource.HIKERS
    }

    /** No closure reported in the app (and, when checked, none from the park). Never "no closures". */
    data class NoClosuresReported(val parkChecked: Boolean, override val at: Instant?) : SummaryLine {
        override val source get() = ConditionSource.HIKERS
    }

    /** Hazards hikers reported recently, counted by type, plus how many older ones are still up. */
    data class Reported(val counts: Map<HazardType, Int>, val older: Int, val firstId: String, override val at: Instant) : SummaryLine {
        override val source get() = ConditionSource.HIKERS
    }

    data class NoneReported(val days: Int) : SummaryLine {
        override val source get() = ConditionSource.HIKERS
        override val at: Instant? get() = null
    }

    /** Sources along the line reported dry or low (and any reported flowing). */
    data class Water(val dry: List<WaterNear>, val low: List<WaterNear>, val flowing: List<WaterNear>, override val at: Instant) : SummaryLine {
        override val source get() = ConditionSource.HIKERS
    }

    /** Snow on the ground at nearby SNOTEL stations, from [lowestFeet] up. */
    data class Snow(val lowestFeet: Double?, val stations: Int, val deepestInches: Double, override val at: Instant?) : SummaryLine {
        override val source get() = ConditionSource.SNOTEL
    }

    /** Snow along the line itself from the day's SNODAS grid (Session M1); [at] is when the analysis is valid. */
    data class SnowAlong(val snow: SnowOnLine) : SummaryLine {
        override val source get() = ConditionSource.SNODAS
        override val at: Instant get() = snow.validAt
    }

    /** The nearby stations had no snow; [highestFeet] is the highest of them. */
    data class NoSnow(val stations: Int, val highestFeet: Double?, override val at: Instant?) : SummaryLine {
        override val source get() = ConditionSource.SNOTEL
    }

    /** Burned areas the line runs through (Session M2), from the fire history overlay's tiles. */
    data class Burns(val burns: BurnsOnLine) : SummaryLine {
        override val source get() = ConditionSource.MTBS
        override val at: Instant? get() = null
    }

    data class Fire(val name: String, val distanceMeters: Double, override val at: Instant?) : SummaryLine {
        override val source get() = ConditionSource.NIFC
    }

    data class NoFire(val withinMeters: Double, override val at: Instant?) : SummaryLine {
        override val source get() = ConditionSource.NIFC
    }

    data class WeatherAlerts(val titles: List<String>, override val at: Instant?) : SummaryLine {
        override val source get() = ConditionSource.NWS
    }

    data class NoWeatherAlerts(override val at: Instant?) : SummaryLine {
        override val source get() = ConditionSource.NWS
    }

    /** Danger and caution alerts from the park (closures go in [Closures]). */
    data class ParkWarnings(val parkName: String, val alerts: List<ParkAlert>, override val at: Instant?) : SummaryLine {
        override val source get() = ConditionSource.NPS
    }

    data class NoParkAlerts(val parkName: String, override val at: Instant?) : SummaryLine {
        override val source get() = ConditionSource.NPS
    }
}

/**
 * One card on trail and route pages that sums up what the app already knows (Session 23F). A feed that was
 * never checked adds nothing; a feed checked with nothing found says "none reported", never "none".
 */
object ConditionsSummary {
    val RECENT: Duration = Duration.ofDays(7)

    fun of(
        now: Instant,
        hazards: List<HazardNear>,
        water: List<WaterNear>,
        conditions: RouteConditions?,
        weatherAlerts: List<WeatherAlert>?,
        weatherCheckedAt: Instant?,
        park: ParkAlerts?,
    ): List<SummaryLine> = buildList {
        val showing = hazards.map { it.hazard }
        val parkClosures = park?.alerts.orEmpty().filter { it.category == ParkAlertCategory.CLOSURE }
        val closures = showing.filter { it.type == HazardType.CLOSURE }
        if (closures.isNotEmpty() || parkClosures.isNotEmpty()) {
            val at = (closures.map { it.reportedAt } + parkClosures.mapNotNull { it.updated }).maxOrNull()
            add(SummaryLine.Closures(closures, parkClosures, at))
        } else {
            add(SummaryLine.NoClosuresReported(parkChecked = park?.parkName != null, at = park?.fetchedAt))
        }

        val others = showing.filter { it.type != HazardType.CLOSURE }
        val recent = others.filter { it.reportedAt.isAfter(now.minus(RECENT)) }
        if (recent.isNotEmpty()) {
            val counts = recent.groupingBy { it.type }.eachCount().entries.sortedByDescending { it.value }.associate { it.key to it.value }
            val newest = recent.maxBy { it.reportedAt }
            add(SummaryLine.Reported(counts, others.size - recent.size, newest.id, newest.reportedAt))
        } else {
            add(SummaryLine.NoneReported(RECENT.toDays().toInt()))
        }

        val current = water.filter { WaterReports.current(it.report, now) }
        if (current.isNotEmpty()) {
            fun of(status: WaterStatus) = current.filter { it.report.status == status }
            add(SummaryLine.Water(of(WaterStatus.DRY), of(WaterStatus.LOW), of(WaterStatus.FLOWING), current.maxOf { it.report.observedAt }))
        }
        // No line for sources nobody reported on: "none reported" for water would read as "no water".

        // Snow along the line itself when the phone has the day's grid; else the nearby stations.
        if (conditions?.snowOnLine != null) {
            add(SummaryLine.SnowAlong(conditions.snowOnLine))
        } else if (conditions?.snotelFetchedAt != null && conditions.snotel.isNotEmpty()) {
            val withSnow = conditions.snotel.filter { (it.snowDepthInches ?: 0.0) > 0.0 }
            if (withSnow.isNotEmpty()) {
                add(
                    SummaryLine.Snow(
                        lowestFeet = withSnow.mapNotNull { it.elevationFeet }.minOrNull(),
                        stations = withSnow.size,
                        deepestInches = withSnow.maxOf { it.snowDepthInches ?: 0.0 },
                        at = withSnow.maxOf { it.fetchedAt },
                    ),
                )
            } else {
                add(SummaryLine.NoSnow(conditions.snotel.size, conditions.snotel.mapNotNull { it.elevationFeet }.maxOrNull(), conditions.snotelFetchedAt))
            }
        }

        // Past fires the line runs through; nothing when it crosses none (MTBS maps only larger fires).
        conditions?.burns?.takeIf { it.crossings.isNotEmpty() }?.let { add(SummaryLine.Burns(it)) }

        if (conditions?.firesFetchedAt != null) {
            val nearest = conditions.fires.minByOrNull { it.distanceMeters }
            if (nearest != null) {
                add(SummaryLine.Fire(nearest.fire.name, nearest.distanceMeters, nearest.fire.updated ?: conditions.firesFetchedAt))
            } else {
                add(SummaryLine.NoFire(RouteConditions.FIRE_NEAR_METERS, conditions.firesFetchedAt))
            }
        }

        if (weatherCheckedAt != null && weatherAlerts != null) {
            val active = weatherAlerts.filter { it.ends == null || it.ends.isAfter(now) }
            if (active.isNotEmpty()) add(SummaryLine.WeatherAlerts(active.map { it.event }.distinct(), weatherCheckedAt))
            else add(SummaryLine.NoWeatherAlerts(weatherCheckedAt))
        }

        if (park?.parkName != null) {
            val warnings = park.shown.filter { it.category != ParkAlertCategory.CLOSURE }
            if (warnings.isNotEmpty()) add(SummaryLine.ParkWarnings(park.parkName, warnings, park.fetchedAt))
            else if (parkClosures.isEmpty()) add(SummaryLine.NoParkAlerts(park.parkName, park.fetchedAt))
        }
    }
}
