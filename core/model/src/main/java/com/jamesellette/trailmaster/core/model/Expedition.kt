/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.max

/**
 * Expedition mode (Session E02): one lasting record for a multi-day hike that ties the planned route and its
 * days (Session 17A) to the preparation before departure, the navigation on the trail (Sessions 20A–20B) and
 * the journal afterwards, built from the recordings, markers and photos (Sessions 18A–18B and 23G). The
 * recordings themselves are never changed: the journal only stores which day each one belongs to.
 */
enum class ExpeditionStatus { PLANNING, ACTIVE, FINISHED }

/** A day of the expedition: a snapshot of the route's day, so the record survives the route being edited. */
data class ExpeditionDay(
    /** 1-based. */
    val number: Int,
    val name: String,
    val fromMeters: Double,
    val toMeters: Double,
    val campName: String? = null,
    val campPoint: GeoPoint? = null,
    val campPoiId: String? = null,
    /** Days spent before this one that weren't planned (a rest day, a storm day); it and later days move. */
    val delayDays: Int = 0,
    /** Moving time at the hiker's pace when the day was planned, for the daylight check; null without a profile. */
    val movingTime: Duration? = null,
    /** Where the day starts, for its daylight. */
    val startPoint: GeoPoint? = null,
) {
    val lengthMeters: Double get() = toMeters - fromMeters
}

data class Expedition(
    val id: Long = 0,
    val routeId: Long,
    val name: String,
    val startDate: LocalDate,
    /** The place's zone, so day dates and daylight are the trail's, not wherever the phone was set. */
    val timeZone: String,
    /** When each day's walking is planned to start, for the daylight check. */
    val departTime: LocalTime = Expeditions.DEFAULT_DEPART,
    val status: ExpeditionStatus = ExpeditionStatus.PLANNING,
    val days: List<ExpeditionDay>,
    val currentDay: Int = 1,
    /** How far along the whole route the hiker last was, kept so following resumes on the right leg. */
    val lastAlongMeters: Double? = null,
    val lastAlongAt: Instant? = null,
    /** Checks the hiker has looked at and accepted; never shown as green. */
    val reviewed: Set<ExpeditionCheckKind> = emptySet(),
    val startedAt: Instant? = null,
    val finishedAt: Instant? = null,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    val zone: ZoneId get() = runCatching { ZoneId.of(timeZone) }.getOrDefault(ZoneId.of("UTC"))
    val lengthMeters: Double get() = days.maxOfOrNull { it.toMeters } ?: 0.0
    val dayCount: Int get() = days.size

    fun day(number: Int): ExpeditionDay? = days.firstOrNull { it.number == number }

    /** The calendar date of day [number]: the start date, one a day, moved by every delay up to it. */
    fun dateOf(number: Int): LocalDate {
        val delays = days.filter { it.number <= number }.sumOf { it.delayDays }
        return startDate.plusDays((number - 1).toLong() + delays)
    }

    val lastDate: LocalDate get() = dateOf(days.maxOfOrNull { it.number } ?: 1)
}

/** What's checked before departure. */
enum class ExpeditionCheckKind { MAPS, ELEVATION, ROUTING, POIS, FORECAST, FIRE, WATER, CAMPS, DAYLIGHT, CONTACT, TRIP_PLAN, RETURN }

/** A check's state. Only [READY] is green; [UNKNOWN] means there's nothing on the phone to say either way. */
enum class CheckStatus { READY, WARNING, MISSING, UNKNOWN }

data class ExpeditionCheck(
    val kind: ExpeditionCheckKind,
    val status: CheckStatus,
    /** Share of the line covered, for downloads. */
    val share: Double? = null,
    /** When the data was fetched or confirmed. */
    val at: Instant? = null,
    /** The days the check is about (no camp, after dark, no mapped water). */
    val days: List<Int> = emptyList(),
    /** A distance: the longest mapped water gap. */
    val meters: Double? = null,
    /** Uncovered stretches, for the map and the download. */
    val gaps: List<LineGap> = emptyList(),
    /** Fire: what's in effect (the worst stage), and whether campfires are banned. */
    val fireStage: FireStage? = null,
    val campfireBan: Boolean = false,
    /** Return: the trip plan's return date, and the expedition's last day. */
    val date: LocalDate? = null,
    val reviewed: Boolean = false,
) {
    /** Still needing the hiker: not ready and not looked at. */
    val unresolved: Boolean get() = status != CheckStatus.READY && !reviewed
}

/** What the phone knows before departure; null for anything it couldn't load. */
data class PreflightInput(
    val readiness: Readiness?,
    val fire: FireRulesHere?,
    val water: WaterAnalysis?,
    val tripPlan: TripPlan?,
    val now: Instant,
)

/** Where the hiker is on the trail, from following the route. */
data class ExpeditionPosition(
    val point: GeoPoint?,
    val alongMeters: Double,
    val offMeters: Double = 0.0,
    val offRoute: Boolean = false,
    /** Moving time to the end of the whole route at the hiker's own pace, when following has one. */
    val remainingTime: Duration? = null,
    val nextName: String? = null,
    val nextMeters: Double? = null,
)

data class BatteryState(val percent: Int, val charging: Boolean)

/** The on-trail panel's items, in the order they're shown: anything needing attention first. */
enum class DashboardItem { POSITION, REMAINING, NEXT_WAYPOINT, WATER, CAMP, DAYLIGHT, BATTERY }

data class ExpeditionDashboard(
    val day: ExpeditionDay,
    val dayCount: Int,
    val position: ExpeditionPosition,
    val todayLeftMeters: Double,
    val totalLeftMeters: Double,
    val nextName: String?,
    val nextMeters: Double?,
    val waterName: String?,
    /** To the next mapped water ahead; null when there's none ahead on the route. */
    val waterMeters: Double?,
    /** The next mapped water is past tonight's camp, or there's none. */
    val noWaterBeforeCamp: Boolean,
    val campName: String?,
    val campMeters: Double,
    /** The day's last stop: the finish rather than a camp. */
    val finishToday: Boolean,
    val daylightLeft: Duration?,
    val timeToCamp: Duration?,
    /** Arrival would be after sunset at the current pace. */
    val darkBeforeCamp: Boolean,
    val battery: BatteryState?,
    val lowBattery: Boolean,
    val order: List<DashboardItem>,
) {
    val urgent: Set<DashboardItem> get() = buildSet {
        if (position.offRoute) add(DashboardItem.POSITION)
        if (darkBeforeCamp) add(DashboardItem.DAYLIGHT)
        if (lowBattery) add(DashboardItem.BATTERY)
        if (noWaterBeforeCamp && waterName != null) add(DashboardItem.WATER)
    }
}

/** Where the trip stands against its dates. */
data class ScheduleState(
    /** Today is later than the current day's date: days behind the plan (0 when on time). */
    val daysBehind: Int,
    /** The current day's date is still ahead (started early or ahead of plan). */
    val daysAhead: Int,
    val today: LocalDate,
    val plannedDate: LocalDate,
)

/** A recording, marker or photo in the journal. */
enum class JournalKind { RECORDING, MARKER, PHOTO }

/** The hiker's correction: this item belongs to [day], or with null, isn't part of the expedition. */
data class JournalCorrection(val kind: JournalKind, val itemId: Long, val day: Int?)

/** A recording as the journal needs it: its time-ordered points (thinned is fine). */
data class JournalTrack(
    val id: Long,
    val name: String,
    val startedAt: Instant,
    val endedAt: Instant?,
    val distanceMeters: Double,
    val movingTimeMillis: Long,
    val ascentMeters: Double,
    val points: List<GeoPoint>,
)

/** A marker or photo, with the recording it was taken on. */
data class JournalPoint(
    val kind: JournalKind,
    val id: Long,
    val recordingId: Long,
    val time: Instant,
    val point: GeoPoint?,
    val label: String,
)

/** Why an item is where it is. */
enum class Placement {
    /** Matched to the route, in time order. */
    ROUTE,

    /** Off the route: by its date. */
    DATE,

    /** With the recording it belongs to. */
    RECORDING,

    /** Moved by the hiker. */
    CORRECTED,
}

data class Placed<T>(val item: T, val placement: Placement)

data class JournalDay(
    val day: ExpeditionDay,
    val date: LocalDate,
    val recordings: List<Placed<JournalTrack>>,
    val markers: List<Placed<JournalPoint>>,
    val photos: List<Placed<JournalPoint>>,
) {
    val recordedMeters: Double get() = recordings.sumOf { it.item.distanceMeters }
    val movingMillis: Long get() = recordings.sumOf { it.item.movingTimeMillis }
    val ascentMeters: Double get() = recordings.sumOf { it.item.ascentMeters }
}

data class ExpeditionJournal(
    val days: List<JournalDay>,
    /** Recordings from the trip's dates that couldn't be placed: off the route and outside its dates. */
    val unplaced: List<JournalTrack>,
    /** Items the hiker took out of the expedition. */
    val leftOut: List<JournalTrack>,
    val leftOutPoints: List<JournalPoint>,
)

object Expeditions {
    val DEFAULT_DEPART: LocalTime = LocalTime.of(8, 0)

    /** Arriving within this of a day's end counts as reaching its camp. */
    const val ARRIVED_METERS = 150.0

    /** Breaks on top of moving time, for the daylight check before departure: 20%. */
    const val BREAKS = 1.2

    /** A recording point this close to the route is matched to it. */
    const val MATCH_METERS = 250.0

    /** Under this battery level the panel says so. */
    const val LOW_BATTERY = 20

    /** Progress kept for resuming: every this far, or this often. */
    const val KEEP_EVERY_METERS = 50.0
    val KEEP_EVERY: Duration = Duration.ofMinutes(1)

    /** Two days are the same when their ends are within this. */
    private const val SAME_METERS = 1.0

    // --- The itinerary ---

    /**
     * The expedition's days from the route's [days] (Session 17A), with each night's [camps] by POI ID and the
     * moving times at the hiker's pace. A day keeps its [previous] delay by number.
     */
    fun daysFrom(
        days: List<RouteDay>,
        camps: Map<String, Poi> = emptyMap(),
        movingTimes: Map<Int, Duration> = emptyMap(),
        previous: List<ExpeditionDay> = emptyList(),
    ): List<ExpeditionDay> = days.sortedBy { it.number }.mapIndexed { i, d ->
        val number = i + 1
        val camp = d.stage.overnightPoiId?.let { camps[it] }
        val last = i == days.lastIndex
        ExpeditionDay(
            number = number,
            name = d.stage.name,
            fromMeters = d.fromMeters,
            toMeters = d.toMeters,
            campName = if (last) null else camp?.name,
            campPoint = if (last) null else camp?.point ?: d.line.lastOrNull(),
            campPoiId = if (last) null else d.stage.overnightPoiId,
            delayDays = previous.firstOrNull { it.number == number }?.delayDays ?: 0,
            movingTime = movingTimes[d.number],
            startPoint = d.line.firstOrNull(),
        )
    }

    /** The route's days no longer match the expedition's: a day moved, a camp changed, days were added or joined. */
    fun itineraryChanged(current: List<ExpeditionDay>, fromRoute: List<ExpeditionDay>): Boolean {
        if (current.size != fromRoute.size) return true
        return current.zip(fromRoute).any { (a, b) ->
            kotlin.math.abs(a.fromMeters - b.fromMeters) > SAME_METERS || kotlin.math.abs(a.toMeters - b.toMeters) > SAME_METERS || a.campPoiId != b.campPoiId
        }
    }

    /**
     * Takes the route's new days. The hiker's place along the route decides the current day again (never
     * earlier than a day already finished), and delays stay with their day numbers.
     */
    fun rebase(expedition: Expedition, newDays: List<ExpeditionDay>, now: Instant): Expedition {
        val days = newDays.map { d -> d.copy(delayDays = expedition.day(d.number)?.delayDays ?: d.delayDays) }
        val current = expedition.lastAlongMeters?.let { dayAt(days, it) } ?: expedition.currentDay.coerceIn(1, max(1, days.size))
        return expedition.copy(days = days, currentDay = current.coerceIn(1, max(1, days.size)), updatedAt = now)
    }

    /** The day [alongMeters] falls in: a day's end counts as reached [ARRIVED_METERS] before it. */
    fun dayAt(days: List<ExpeditionDay>, alongMeters: Double): Int {
        val sorted = days.sortedBy { it.number }
        if (sorted.isEmpty()) return 1
        return sorted.firstOrNull { alongMeters < it.toMeters - ARRIVED_METERS }?.number ?: sorted.last().number
    }

    /**
     * Progress along the route at [at]: kept for resuming, and the current day moves on once its camp is
     * reached. It never moves back by itself (an out-and-back passes earlier days' ground again); the hiker
     * can set it.
     */
    fun progress(expedition: Expedition, alongMeters: Double, at: Instant): Expedition = expedition.copy(
        currentDay = maxOf(expedition.currentDay, dayAt(expedition.days, alongMeters)),
        lastAlongMeters = alongMeters,
        lastAlongAt = at,
        updatedAt = at,
    )

    /** Whether new progress is worth writing down: far enough or long enough since the last. */
    fun worthKeeping(expedition: Expedition, alongMeters: Double, at: Instant): Boolean {
        val last = expedition.lastAlongMeters ?: return true
        val lastAt = expedition.lastAlongAt ?: return true
        if (dayAt(expedition.days, alongMeters) != dayAt(expedition.days, last)) return true
        return kotlin.math.abs(alongMeters - last) >= KEEP_EVERY_METERS || Duration.between(lastAt, at) >= KEEP_EVERY
    }

    // --- The schedule ---

    fun schedule(expedition: Expedition, now: Instant): ScheduleState {
        val today = now.atZone(expedition.zone).toLocalDate()
        val planned = expedition.dateOf(expedition.currentDay)
        val diff = ChronoUnit.DAYS.between(planned, today).toInt()
        return ScheduleState(daysBehind = max(0, diff), daysAhead = max(0, -diff), today = today, plannedDate = planned)
    }

    /** A missed or rest day: day [fromDay] and every day after it move [by] days later. */
    fun shift(expedition: Expedition, fromDay: Int, by: Int, now: Instant): Expedition = expedition.copy(
        days = expedition.days.map { if (it.number == fromDay) it.copy(delayDays = max(0, it.delayDays + by)) else it },
        updatedAt = now,
    )

    // --- Before departure ---

    /** Every check, in the order the list shows them. */
    fun preflight(expedition: Expedition, input: PreflightInput): List<ExpeditionCheck> {
        val reviewed = expedition.reviewed
        fun ExpeditionCheck.mark() = copy(reviewed = kind in reviewed && status != CheckStatus.READY)
        return listOf(
            download(ExpeditionCheckKind.MAPS, input.readiness?.get(ReadinessKind.MAPS)),
            download(ExpeditionCheckKind.ELEVATION, input.readiness?.get(ReadinessKind.ELEVATION)),
            download(ExpeditionCheckKind.ROUTING, input.readiness?.get(ReadinessKind.ROUTING)),
            download(ExpeditionCheckKind.POIS, input.readiness?.get(ReadinessKind.POIS)),
            forecast(input.readiness?.get(ReadinessKind.WEATHER)),
            fire(input.fire),
            water(expedition, input.water),
            camps(expedition),
            daylight(expedition),
            contact(input.tripPlan, input.now),
            tripPlan(expedition, input.tripPlan, input.now),
            returnBy(expedition, input.tripPlan, input.now),
        ).map { it.mark() }
    }

    private fun download(kind: ExpeditionCheckKind, item: ReadinessItem?): ExpeditionCheck = when (item?.status) {
        null, ReadinessStatus.NOT_APPLICABLE -> ExpeditionCheck(kind, CheckStatus.UNKNOWN)
        ReadinessStatus.READY -> ExpeditionCheck(kind, CheckStatus.READY, share = 1.0)
        ReadinessStatus.PARTIAL -> ExpeditionCheck(kind, CheckStatus.WARNING, share = item.coveredShare, gaps = item.gaps)
        ReadinessStatus.MISSING -> ExpeditionCheck(kind, CheckStatus.MISSING, share = 0.0, gaps = item.gaps)
    }

    private fun forecast(item: ReadinessItem?): ExpeditionCheck = when (item?.status) {
        ReadinessStatus.READY -> ExpeditionCheck(ExpeditionCheckKind.FORECAST, CheckStatus.READY, at = item.fetchedAt)
        ReadinessStatus.PARTIAL -> ExpeditionCheck(ExpeditionCheckKind.FORECAST, CheckStatus.WARNING, at = item.fetchedAt)
        ReadinessStatus.MISSING -> ExpeditionCheck(ExpeditionCheckKind.FORECAST, CheckStatus.MISSING, at = item.fetchedAt)
        null, ReadinessStatus.NOT_APPLICABLE -> ExpeditionCheck(ExpeditionCheckKind.FORECAST, CheckStatus.UNKNOWN)
    }

    /** Restrictions in effect are a warning to read; none from sources that cover the route is ready. */
    private fun fire(here: FireRulesHere?): ExpeditionCheck {
        val kind = ExpeditionCheckKind.FIRE
        if (here == null || !here.covered) return ExpeditionCheck(kind, CheckStatus.UNKNOWN, at = here?.asOf)
        return when {
            here.restrictions.isNotEmpty() -> ExpeditionCheck(kind, CheckStatus.WARNING, at = here.asOf, fireStage = here.worst, campfireBan = here.campfireBan)
            here.failed.isNotEmpty() -> ExpeditionCheck(kind, CheckStatus.UNKNOWN, at = here.asOf)
            else -> ExpeditionCheck(kind, CheckStatus.READY, at = here.asOf)
        }
    }

    /**
     * Water is never green: a mapped source doesn't prove there's water or that it's safe (Session E01). It's a
     * warning to review, with the longest mapped gap and the days with no mapped source at all.
     */
    private fun water(expedition: Expedition, analysis: WaterAnalysis?): ExpeditionCheck {
        val kind = ExpeditionCheckKind.WATER
        analysis ?: return ExpeditionCheck(kind, CheckStatus.UNKNOWN)
        val dry = expedition.days.filter { d -> analysis.stops.none { it.alongMeters >= d.fromMeters && it.alongMeters <= d.toMeters } }.map { it.number }
        val longest = analysis.longest?.distanceMeters ?: analysis.lengthMeters
        return ExpeditionCheck(kind, if (analysis.hasMappedSources) CheckStatus.WARNING else CheckStatus.MISSING, days = dry, meters = longest)
    }

    private fun camps(expedition: Expedition): ExpeditionCheck {
        val nights = expedition.days.sortedBy { it.number }.dropLast(1)
        val missing = nights.filter { it.campName.isNullOrBlank() }.map { it.number }
        return ExpeditionCheck(ExpeditionCheckKind.CAMPS, if (missing.isEmpty()) CheckStatus.READY else CheckStatus.WARNING, days = missing)
    }

    /**
     * Each day's moving time, plus [BREAKS], from the planned start time against sunset at the day's start on
     * its date. Days without a moving time (no elevation profile) can't be checked.
     */
    private fun daylight(expedition: Expedition): ExpeditionCheck {
        val kind = ExpeditionCheckKind.DAYLIGHT
        val late = mutableListOf<Int>()
        var unknown = 0
        for (d in expedition.days) {
            val moving = d.movingTime
            val start = d.startPoint
            if (moving == null || start == null) { unknown++; continue }
            val date = expedition.dateOf(d.number)
            val sun = SunTimes.of(start, date)
            val sunset = sun.sunset
            if (sunset == null) {
                // Polar night has no daylight to walk in; midnight sun has no sunset to beat.
                if (sun.allDay == false) late += d.number
                continue
            }
            val depart = date.atTime(expedition.departTime).atZone(expedition.zone).toInstant()
            val walking = Duration.ofSeconds((moving.seconds * BREAKS).toLong())
            if (depart.plus(walking).isAfter(sunset)) late += d.number
        }
        val status = when {
            late.isNotEmpty() -> CheckStatus.WARNING
            unknown == expedition.days.size -> CheckStatus.UNKNOWN
            unknown > 0 -> CheckStatus.WARNING
            else -> CheckStatus.READY
        }
        return ExpeditionCheck(kind, status, days = late)
    }

    private fun plan(tripPlan: TripPlan?, now: Instant): TripPlan? = tripPlan?.takeIf { it.status == TripPlanStatus.PLANNED && it.isCurrent(now) }

    private fun contact(tripPlan: TripPlan?, now: Instant): ExpeditionCheck {
        val plan = plan(tripPlan, now) ?: return ExpeditionCheck(ExpeditionCheckKind.CONTACT, CheckStatus.MISSING)
        // Without an email the contact only has the hiker's own message: nobody is told if they're overdue.
        return ExpeditionCheck(ExpeditionCheckKind.CONTACT, if (plan.draft.contactEmail.isNullOrBlank()) CheckStatus.WARNING else CheckStatus.READY)
    }

    private fun tripPlan(expedition: Expedition, tripPlan: TripPlan?, now: Instant): ExpeditionCheck {
        val plan = plan(tripPlan, now) ?: return ExpeditionCheck(ExpeditionCheckKind.TRIP_PLAN, CheckStatus.MISSING)
        val starts = plan.draft.startsAt.atZone(expedition.zone).toLocalDate()
        // A plan that starts after the first day doesn't cover the trip.
        return ExpeditionCheck(ExpeditionCheckKind.TRIP_PLAN, if (starts.isAfter(expedition.startDate)) CheckStatus.WARNING else CheckStatus.READY, at = plan.createdAt, date = starts)
    }

    private fun returnBy(expedition: Expedition, tripPlan: TripPlan?, now: Instant): ExpeditionCheck {
        val kind = ExpeditionCheckKind.RETURN
        val plan = plan(tripPlan, now) ?: return ExpeditionCheck(kind, CheckStatus.MISSING, date = expedition.lastDate)
        val back = plan.draft.returnBy.atZone(expedition.zone).toLocalDate()
        return ExpeditionCheck(kind, if (back.isBefore(expedition.lastDate)) CheckStatus.WARNING else CheckStatus.READY, date = back)
    }

    // --- On the trail ---

    /**
     * The on-trail panel. [water] is each mapped source's distance along the route, with its name.
     * [sun] is today's sunrise and sunset where the hiker is.
     */
    fun dashboard(
        expedition: Expedition,
        position: ExpeditionPosition,
        water: List<Pair<String, Double>>,
        sun: SunTimes?,
        battery: BatteryState?,
        pace: HikingPace,
        now: Instant,
    ): ExpeditionDashboard? {
        val day = expedition.day(expedition.currentDay) ?: expedition.days.firstOrNull() ?: return null
        val along = position.alongMeters
        val total = (expedition.lengthMeters - along).coerceAtLeast(0.0)
        val today = (day.toMeters - along).coerceAtLeast(0.0)
        val nextWater = water.filter { it.second > along + 1.0 }.minByOrNull { it.second }
        val timeToCamp = position.remainingTime?.takeIf { total > 0 }?.let { Duration.ofSeconds((it.seconds * (today / total)).toLong()) }
            ?: RouteStats.movingTime(today, pace)
        val daylight = sun?.daylightLeft(now)
        val dark = daylight != null && today > ARRIVED_METERS && timeToCamp > daylight
        val low = battery != null && !battery.charging && battery.percent <= LOW_BATTERY
        val dashboard = ExpeditionDashboard(
            day = day,
            dayCount = expedition.dayCount,
            position = position,
            todayLeftMeters = today,
            totalLeftMeters = total,
            nextName = position.nextName,
            nextMeters = position.nextMeters,
            waterName = nextWater?.first,
            waterMeters = nextWater?.let { it.second - along },
            noWaterBeforeCamp = nextWater == null || nextWater.second > day.toMeters,
            campName = day.campName,
            campMeters = today,
            finishToday = day.number == expedition.days.maxOf { it.number },
            daylightLeft = daylight,
            timeToCamp = timeToCamp,
            darkBeforeCamp = dark,
            battery = battery,
            lowBattery = low,
            order = emptyList(),
        )
        val urgent = dashboard.urgent
        return dashboard.copy(order = DashboardItem.entries.sortedBy { if (it in urgent) 0 else 1 })
    }

    // --- The journal ---

    /**
     * The trip as one journal: each recording placed on a day by where it walked along the route, in time
     * order (so an out-and-back's way back isn't put on the way out's day); one off the route by its date;
     * markers and photos with their recording. The hiker's [corrections] win. Nothing here changes a track.
     */
    fun journal(
        expedition: Expedition,
        route: List<GeoPoint>,
        tracks: List<JournalTrack>,
        points: List<JournalPoint>,
        corrections: List<JournalCorrection>,
    ): ExpeditionJournal {
        val fixed = corrections.associateBy { it.kind to it.itemId }
        val numbers = expedition.days.map { it.number }.toSet()
        val line = route.takeIf { it.size >= 2 }
        // Where the last matched point was: each recording is matched on from there, and a point far off the
        // line (a side trip to town) starts the matching again from there instead of jumping elsewhere.
        var lastGood = 0.0
        val placed = HashMap<Long, Placed<Int>>()
        val unplaced = mutableListOf<JournalTrack>()
        val leftOut = mutableListOf<JournalTrack>()
        for (track in tracks.sortedBy { it.startedAt }) {
            val alongs = mutableListOf<Double>()
            if (line != null) {
                var tracker = LineTracker(line, lastGood)
                for (p in track.points) {
                    val m = tracker.update(p)
                    if (m.offMeters <= MATCH_METERS) {
                        alongs += m.alongMeters
                        lastGood = m.alongMeters
                    } else if (tracker.alongMeters != lastGood) {
                        tracker = LineTracker(line, lastGood)
                    }
                }
            }
            val correction = fixed[JournalKind.RECORDING to track.id]
            if (correction != null) {
                if (correction.day == null || correction.day !in numbers) leftOut += track else placed[track.id] = Placed(correction.day, Placement.CORRECTED)
                continue
            }
            val byRoute = alongs.takeIf { it.isNotEmpty() }?.let { a -> dayAt(expedition.days, a.sorted()[a.size / 2]) }
            val byDate = run {
                val date = track.startedAt.atZone(expedition.zone).toLocalDate()
                expedition.days.firstOrNull { expedition.dateOf(it.number) == date }?.number
            }
            when {
                byRoute != null -> placed[track.id] = Placed(byRoute, Placement.ROUTE)
                byDate != null -> placed[track.id] = Placed(byDate, Placement.DATE)
                else -> unplaced += track
            }
        }
        val pointDays = HashMap<Pair<JournalKind, Long>, Placed<Int>>()
        val leftOutPoints = mutableListOf<JournalPoint>()
        for (p in points) {
            val correction = fixed[p.kind to p.id]
            when {
                correction != null && (correction.day == null || correction.day !in numbers) -> leftOutPoints += p
                correction != null -> pointDays[p.kind to p.id] = Placed(correction.day!!, Placement.CORRECTED)
                else -> placed[p.recordingId]?.let { pointDays[p.kind to p.id] = Placed(it.item, Placement.RECORDING) }
                    ?: run { if (tracks.any { it.id == p.recordingId && it in leftOut }) leftOutPoints += p }
            }
        }
        val byId = tracks.associateBy { it.id }
        val days = expedition.days.sortedBy { it.number }.map { d ->
            JournalDay(
                day = d,
                date = expedition.dateOf(d.number),
                recordings = placed.filter { it.value.item == d.number }.mapNotNull { (id, at) -> byId[id]?.let { Placed(it, at.placement) } }.sortedBy { it.item.startedAt },
                markers = points.filter { it.kind == JournalKind.MARKER && pointDays[it.kind to it.id]?.item == d.number }
                    .map { Placed(it, pointDays.getValue(it.kind to it.id).placement) }.sortedBy { it.item.time },
                photos = points.filter { it.kind == JournalKind.PHOTO && pointDays[it.kind to it.id]?.item == d.number }
                    .map { Placed(it, pointDays.getValue(it.kind to it.id).placement) }.sortedBy { it.item.time },
            )
        }
        return ExpeditionJournal(days, unplaced, leftOut, leftOutPoints)
    }

    /** The earliest and latest a recording can start and still be part of [expedition]: a day either side of its dates. */
    fun window(expedition: Expedition, now: Instant): Pair<Instant, Instant> {
        val zone = expedition.zone
        val from = expedition.startDate.minusDays(1).atStartOfDay(zone).toInstant()
        val planned = expedition.lastDate.plusDays(2).atStartOfDay(zone).toInstant()
        val until = listOfNotNull(planned, expedition.finishedAt?.plus(Duration.ofHours(1)), if (expedition.status == ExpeditionStatus.ACTIVE) now.plus(Duration.ofHours(1)) else null).max()
        return from to until
    }
}
