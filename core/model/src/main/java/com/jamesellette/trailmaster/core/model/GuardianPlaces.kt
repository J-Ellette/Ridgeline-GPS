package com.jamesellette.trailmaster.core.model

import java.time.Instant

/** Standalone Pro watch definition. A missing kind is off. Never include the label in server queries. */
data class GuardianPlace(
    val id: String,
    val label: String,
    val point: GeoPoint,
    val radiiMiles: Map<GuardianKind, Int>,
    val remoteConsent: Boolean = false,
) {
    init {
        require(id.isNotBlank() && label.isNotBlank())
        require(radiiMiles.values.all { it in 1..100 })
    }
}

data class PlaceWatch(val placeId: String, val kind: GuardianKind, val area: GuardianArea)
data class PlaceNotice(val notice: GuardianNotice, val placeIds: Set<String>)
data class PlaceResult(val notices: List<PlaceNotice>, val memory: Map<PlaceWatch, GuardianMemory>)

/** Independent from the staff archive and the free device watch. No persistence or network access here. */
object GuardianPlaces {
    fun subscriptions(places: List<GuardianPlace>, pro: Boolean): List<PlaceWatch> {
        if (!pro) return emptyList()
        require(places.distinctBy { it.id }.size == places.size)
        return places.filter { it.remoteConsent }.flatMap { place ->
            place.radiiMiles.map { (kind, miles) ->
                PlaceWatch(place.id, kind, GuardianArea(place.point, miles * GuardianSettings.METERS_PER_MILE))
            }
        }
    }

    /** Feed adapters must match against each supplied area (including polygon holes and zones).
     * A missing batch means a missed check. A successful empty batch establishes a quiet baseline.
     * A move, new radius or restored subscription starts fresh. Revocation drops its old memory.
     */
    fun evaluate(
        active: List<PlaceWatch>,
        matched: Map<PlaceWatch, List<GuardianReport>>,
        previous: Map<PlaceWatch, GuardianMemory>,
        now: Instant,
    ): PlaceResult {
        val memory = mutableMapOf<PlaceWatch, GuardianMemory>()
        val hits = mutableListOf<Pair<String, GuardianNotice>>()
        for (watch in active.distinct()) {
            val before = previous[watch] ?: GuardianMemory()
            val reports = matched[watch]
            if (reports == null) {
                memory[watch] = before
                continue
            }
            val replaced = reports.filterIsInstance<GuardianWarning>().flatMap { it.references }.toSet()
            val current = reports.filter { report ->
                report.kind == watch.kind && (report !is GuardianWarning ||
                    (!report.cancelled && report.id !in replaced && report.expires?.isAfter(now) != false &&
                        report.ends?.isAfter(now) != false && (report.proximity ?: 0.0) <= watch.area.radiusMeters))
            }.distinctBy { it.key }
            val (notices, after) = Guardian.decide(current, before, now)
            memory[watch] = after
            for (notice in notices) hits += watch.placeId to notice
        }
        // Air and hotspot keys describe local conditions, not a globally shared incident.
        val grouped = hits.groupBy { (id, notice) ->
            when (notice.report.kind) {
                GuardianKind.AIR, GuardianKind.HOTSPOTS -> id to notice.report.key
                else -> null to notice.report.key
            }
        }
        return PlaceResult(grouped.values.map { group ->
            PlaceNotice(group.first().second, group.map { it.first }.toSet())
        }, memory)
    }
}
