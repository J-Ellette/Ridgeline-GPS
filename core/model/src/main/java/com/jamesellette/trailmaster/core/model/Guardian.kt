/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Duration
import java.time.Instant
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/**
 * Guardian (Session D03): alerts for where you are, from the official feeds. This is Guardian Lite, free in
 * every app of the family; Guardian Pro (saved places, larger areas, NGFS, fire context and more) belongs to
 * the stand-alone Guardian app. The rules here are pure, so the Guardian app can reuse them as they are.
 */
enum class GuardianKind {
    /** NWS Red Flag Warnings, Flash Flood Warnings and Fire Weather Watches. */
    WARNINGS,

    /** New or growing wildfire perimeters (NIFC). */
    FIRES,

    /** New satellite fire hotspots (NASA FIRMS). */
    HOTSPOTS,

    /** Unhealthy air quality where you are (AirNow). */
    AIR,

    /** River gauges above flood stage (NOAA's National Water Prediction Service). */
    FLOODS,

    EARTHQUAKES,
}

/** Guardian's settings: off by default; the area around you, 10 or 25 miles. */
data class GuardianSettings(
    val on: Boolean = false,
    val radiusMiles: Int = DEFAULT_RADIUS_MILES,
    val kinds: Set<GuardianKind> = GuardianKind.entries.toSet(),
) {
    val radiusMeters: Double get() = radiusMiles * METERS_PER_MILE

    companion object {
        /** Guardian Lite's areas; larger ones are Guardian Pro. */
        val RADII_MILES = listOf(10, 25)
        const val DEFAULT_RADIUS_MILES = 25
        const val METERS_PER_MILE = 1609.344

        /** The NWS events Guardian Lite watches (their exact names in the NWS API). */
        val CIVIL_EVENTS = listOf(
            "Evacuation Immediate", "Shelter In Place Warning", "Fire Warning",
            "Civil Emergency Message", "Civil Danger Warning", "Local Area Emergency",
        )
        // Keep the original indices stable for the persisted notification memory.
        val TSUNAMI_EVENTS = listOf("Tsunami Warning", "Tsunami Advisory")
        val NWS_EVENTS = listOf("Red Flag Warning", "Flash Flood Warning", "Fire Weather Watch") + CIVIL_EVENTS + TSUNAMI_EVENTS
    }
}

/** NWS flood categories at a river gauge; [level] orders them. Action stage is below flood stage, so it isn't here. */
enum class FloodCategory(val level: Int, val nwps: String) {
    MINOR(1, "minor"),
    MODERATE(2, "moderate"),
    MAJOR(3, "major"),
    ;

    companion object {
        fun of(name: String?): FloodCategory? = entries.firstOrNull { it.nwps == name?.trim()?.lowercase() }
    }
}

/** Something active in the area: what Guardian may tell you about, and what its screen lists. */
sealed interface GuardianReport {
    val kind: GuardianKind

    /** What "already told" is kept by. */
    val key: String
}

/** An NWS alert covering part of the area. [references] are the earlier versions an update replaces. */
data class GuardianWarning(
    val id: String,
    val event: String,
    val headline: String?,
    val areaDescription: String?,
    val ends: Instant?,
    val references: List<String> = emptyList(),
    val issuer: String? = null,
    val message: String? = null,
    val expires: Instant? = null,
    val zones: List<String> = emptyList(),
    val issued: Instant? = null,
    val severity: String? = null,
    val proximity: Double? = null,
    val cancelled: Boolean = false,
    val sourceUrl: String? = null,
    val fullText: String? = null,
) : GuardianReport {
    override val kind get() = GuardianKind.WARNINGS
    override val key get() = id
}

/** USGS impact colours apply to the whole event. Keep even high-impact reports regional. */
data class GuardianQuake(
    val id: String,
    val magnitude: Double,
    val depthKm: Double?,
    val occurred: Instant,
    val distance: Double,
    val bearing: Double,
    val tsunami: Boolean,
    val url: String,
) : GuardianReport {
    override val kind get() = GuardianKind.EARTHQUAKES
    override val key get() = "quake:$id"

    companion object {
        // X8 notification policy, not a prediction of local shaking.
        fun relevant(magnitude: Double, pager: String?, meters: Double, radius: Double): Boolean {
            val miles = meters / GuardianSettings.METERS_PER_MILE
            return miles <= 250 && (magnitude >= 6 || pager in setOf("yellow", "orange", "red") ||
                (magnitude >= 5 && miles <= 100) || (magnitude >= 4 && meters <= radius))
        }
    }
}

/** A wildfire whose perimeter reaches the area. */
data class GuardianFire(val fire: FirePerimeter, val discovered: Instant? = null, val origin: GeoPoint? = null) : GuardianReport {
    override val kind get() = GuardianKind.FIRES
    override val key get() = "fire:${fire.id.trim().removeSurrounding("{", "}").lowercase()}"
}

/** The satellite hotspots in the area that aren't at a mapped fire, each by its own [keys] entry. */
data class GuardianHotspots(val keys: List<String>, val latest: Instant?) : GuardianReport {
    override val kind get() = GuardianKind.HOTSPOTS
    override val key get() = "hotspots"
}

/** Air quality where you are, when it's Unhealthy or worse. */
data class GuardianAir(val category: AqiCategory, val observedAt: Instant?) : GuardianReport {
    override val kind get() = GuardianKind.AIR
    override val key get() = AIR_KEY

    companion object {
        const val AIR_KEY = "air"
    }
}

/** A river gauge in the area above flood stage. */
data class GuardianFlood(val gaugeId: String, val name: String, val category: FloodCategory, val stageFeet: Double?, val observedAt: Instant?, val point: GeoPoint? = null) : GuardianReport {
    override val kind get() = GuardianKind.FLOODS
    override val key get() = "flood:$gaugeId"
}

/** A notification to send: the report, and for a fire whether it's growing rather than new; for hotspots, how many are new. */
data class GuardianNotice(val report: GuardianReport, val growing: Boolean = false, val newHotspots: Int = 0)

/** What Guardian has told you about: the level told (acres, category) and when, and when it was last seen. */
data class GuardianTold(val level: Double, val toldAt: Instant, val seenAt: Instant)

/** Guardian's memory between checks. [started] is false until the first check after Guardian is turned on. */
data class GuardianMemory(val started: Boolean = false, val told: Map<String, GuardianTold> = emptyMap())

/** The area Guardian watches: a circle around where you are. */
data class GuardianArea(val center: GeoPoint, val radiusMeters: Double) {
    /** The bounding box, for the feeds that take one. */
    val bounds: BoundingBox
        get() {
            val north = LoopPlanning.destination(center, radiusMeters, 0.0).latitude
            val south = LoopPlanning.destination(center, radiusMeters, 180.0).latitude
            val east = LoopPlanning.destination(center, radiusMeters, 90.0).longitude
            val west = LoopPlanning.destination(center, radiusMeters, 270.0).longitude
            return BoundingBox(south, west, north, east)
        }

    /**
     * Places spread over the area, for alerts issued by zone: the centre, then 8 around at half the radius and
     * 8 at the edge. NWS fire weather and forecast zones are tens of kilometres across, so a zone that reaches
     * well into the area holds at least one of them.
     */
    fun samples(): List<GeoPoint> = listOf(center) + listOf(0.5, 1.0).flatMap { f ->
        (0 until 8).map { i -> LoopPlanning.destination(center, radiusMeters * f, i * 45.0 + if (f < 1) 22.5 else 0.0) }
    }

    fun contains(p: GeoPoint): Boolean = distanceMeters(center, p) <= radiusMeters

    /** Whether any of [rings] reaches the area: the centre inside, or an edge within the radius. */
    fun reaches(rings: List<List<GeoPoint>>): Boolean = Guardian.distance(center, rings) <= radiusMeters
}

/** Guardian's rules: what's new since the last check, so each report is told once. */
object Guardian {
    /** A fire is "growing" again once it's this much larger than when last told, and at least [GROWTH_ACRES] more. */
    const val GROWTH_FACTOR = 1.25
    const val GROWTH_ACRES = 100.0

    /** Unhealthy air is told again only if it gets worse, or after this long. */
    val AIR_AGAIN: Duration = Duration.ofHours(12)

    /** How long a report out of sight is remembered, by kind. */
    private fun keep(kind: GuardianKind?): Duration = when (kind) {
        GuardianKind.EARTHQUAKES -> Duration.ofDays(7)
        GuardianKind.FIRES -> Duration.ofDays(30)
        GuardianKind.WARNINGS -> Duration.ofDays(7)
        GuardianKind.HOTSPOTS -> Duration.ofDays(2)
        GuardianKind.FLOODS -> Duration.ofDays(1)
        GuardianKind.AIR, null -> Duration.ofDays(2)
    }

    private fun kindOf(key: String): GuardianKind? = when {
        key.startsWith("quake:") -> GuardianKind.EARTHQUAKES
        key.startsWith("fire:") -> GuardianKind.FIRES
        key.startsWith("spot:") -> GuardianKind.HOTSPOTS
        key.startsWith("flood:") -> GuardianKind.FLOODS
        key == GuardianAir.AIR_KEY -> GuardianKind.AIR
        else -> GuardianKind.WARNINGS
    }

    /**
     * What to tell about [reports] (everything found in the area now), and the memory after. The first check
     * after Guardian is turned on tells nothing: what's already there is on the Guardian screen, and only what's
     * new from then on is notified.
     */
    fun decide(reports: List<GuardianReport>, memory: GuardianMemory, now: Instant): Pair<List<GuardianNotice>, GuardianMemory> {
        val told = memory.told.toMutableMap()
        val notices = mutableListOf<GuardianNotice>()
        fun seen(key: String, level: Double = told[key]?.level ?: 0.0) {
            told[key] = GuardianTold(level, told[key]?.toldAt ?: now, now)
        }
        fun tell(key: String, level: Double) {
            told[key] = GuardianTold(level, now, now)
        }
        for (r in reports) {
            when (r) {
                is GuardianWarning -> {
                    // An update of an alert already told isn't told again; one that turns a watch into a
                    // warning is a new event, so it is.
                    val event = eventLevel(r.event)
                    val earlier = (listOf(r.id) + r.references).any { told[it]?.level == event }
                    if (!earlier) {
                        notices += GuardianNotice(r)
                        tell(r.id, event)
                    } else {
                        told[r.id] = GuardianTold(event, told[r.id]?.toldAt ?: now, now)
                    }
                    r.references.filter { it in told }.forEach { seen(it) }
                }
                is GuardianQuake -> {
                    if (r.key !in told) notices += GuardianNotice(r)
                    seen(r.key)
                }
                is GuardianFire -> {
                    val acres = r.fire.acres ?: 0.0
                    val before = told[r.key]
                    when {
                        before == null -> { notices += GuardianNotice(r); tell(r.key, acres) }
                        acres >= before.level * GROWTH_FACTOR && acres - before.level >= GROWTH_ACRES -> {
                            notices += GuardianNotice(r, growing = true); tell(r.key, acres)
                        }
                        else -> seen(r.key)
                    }
                }
                is GuardianHotspots -> {
                    val fresh = r.keys.filter { it !in told }
                    if (fresh.isNotEmpty()) notices += GuardianNotice(r, newHotspots = fresh.size)
                    r.keys.forEach { if (it in told) seen(it) else tell(it, 0.0) }
                }
                is GuardianAir -> {
                    val code = r.category.code.toDouble()
                    val before = told[r.key]
                    if (r.category.code >= AqiCategory.UNHEALTHY.code &&
                        (before == null || code > before.level || Duration.between(before.toldAt, now) >= AIR_AGAIN)
                    ) {
                        notices += GuardianNotice(r); tell(r.key, code)
                    } else if (before != null) {
                        seen(r.key)
                    }
                }
                is GuardianFlood -> {
                    val level = r.category.level.toDouble()
                    val before = told[r.key]
                    if (before == null || level > before.level) {
                        notices += GuardianNotice(r); tell(r.key, level)
                    } else {
                        seen(r.key)
                    }
                }
            }
        }
        // Forget what's been out of sight for a while, so a gauge that floods again, say, is told again.
        val kept = told.filter { (key, t) -> Duration.between(t.seenAt, now) < keep(kindOf(key)) }
        val after = GuardianMemory(started = true, told = kept)
        return (if (memory.started) notices else emptyList()) to after
    }

    /** Which event an NWS alert is, as a number for the memory (an unknown event gets its own). */
    private fun eventLevel(event: String): Double =
        GuardianSettings.NWS_EVENTS.indexOf(event).takeIf { it >= 0 }?.toDouble() ?: (100.0 + (event.hashCode() and 0xFFFF))

    /** The distance from [p] to the nearest of [rings], in metres: 0 inside. */
    fun distance(p: GeoPoint, rings: List<List<GeoPoint>>): Double {
        if (rings.isEmpty()) return Double.MAX_VALUE
        if (rings.any { it.size >= 3 && Hazards.inside(it, p) }) return 0.0
        val mPerLat = 111_195.0
        val mPerLon = mPerLat * cos(Math.toRadians(p.latitude))
        var best = Double.MAX_VALUE
        for (ring in rings) {
            if (ring.size == 1) best = min(best, distanceMeters(p, ring[0]))
            for (i in 1 until ring.size) {
                val ax = (ring[i - 1].longitude - p.longitude) * mPerLon
                val ay = (ring[i - 1].latitude - p.latitude) * mPerLat
                val bx = (ring[i].longitude - p.longitude) * mPerLon
                val by = (ring[i].latitude - p.latitude) * mPerLat
                val dx = bx - ax
                val dy = by - ay
                val len = dx * dx + dy * dy
                val t = if (len == 0.0) 0.0 else max(0.0, min(1.0, -(ax * dx + ay * dy) / len))
                val x = ax + t * dx
                val y = ay + t * dy
                best = min(best, kotlin.math.sqrt(x * x + y * y))
            }
        }
        return best
    }

    /** A hotspot's key: where and when it was seen, so the same detection is never counted twice. */
    fun hotspotKey(h: FireHotspot): String =
        String.format(java.util.Locale.ROOT, "spot:%.4f,%.4f,%d", h.point.latitude, h.point.longitude, h.detectedAt.epochSecond)

    /** Low-confidence detections (VIIRS "low", MODIS under 30) aren't worth waking anyone for. */
    fun confident(h: FireHotspot): Boolean {
        val c = h.confidence?.trim()?.lowercase() ?: return true
        c.toIntOrNull()?.let { return it >= 30 }
        return c != "l" && c != "low"
    }

    /** Hotspots within this distance of a mapped fire (or a prescribed burn) are that fire, not a new one. */
    const val AT_FIRE_METERS = 2_000.0
}
