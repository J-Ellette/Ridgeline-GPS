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
import java.time.ZoneId

/** "Looks good today", "Check first", or too little known to say. */
enum class TodayVerdict { LOOKS_GOOD, CHECK_FIRST, NOT_ENOUGH }

/** Whether a reason counts for the day, against it, or is worth knowing either way. */
enum class ReasonTone { GOOD, NOTE, BAD }

/** One reason behind a verdict, with the facts the words need. */
sealed interface TodayReason {
    val tone: ReasonTone

    /** Closures hikers reported ([byHikers]) or the park posted ([park] titles). */
    data class Closed(val byHikers: Int, val park: List<String>) : TodayReason {
        override val tone get() = ReasonTone.BAD
    }

    data object NoClosures : TodayReason {
        override val tone get() = ReasonTone.GOOD
    }

    /** Hazards hikers reported this week. */
    data class Reports(val count: Int) : TodayReason {
        override val tone get() = ReasonTone.BAD
    }

    /** Snow at nearby stations from [fromFeet] up; [aboveTrail] when that's higher than the line goes. */
    data class Snow(val fromFeet: Double?, val inches: Int, val aboveTrail: Boolean) : TodayReason {
        override val tone get() = if (aboveTrail) ReasonTone.NOTE else ReasonTone.BAD
    }

    data object SnowFree : TodayReason {
        override val tone get() = ReasonTone.GOOD
    }

    /** Snow on [snowMeters] of the line's [lengthMeters], from the day's grid (Session M1). */
    data class SnowOnTrail(val snowMeters: Double, val lengthMeters: Double, val inches: Int) : TodayReason {
        override val tone get() = if (snowMeters >= SnowAlong.SNOW_BAD_METERS) ReasonTone.BAD else ReasonTone.NOTE
    }

    /** No snow along the line in the day's grid. */
    data object SnowFreeAlong : TodayReason {
        override val tone get() = ReasonTone.GOOD
    }

    /** A wildfire burned [meters] of the line in [year] (Session M2): deadfall, washouts, flash floods after rain. */
    data class RecentBurn(val name: String, val year: Int, val meters: Double) : TodayReason {
        override val tone get() = ReasonTone.NOTE
    }

    data class Fire(val name: String, val meters: Double) : TodayReason {
        override val tone get() = if (meters <= RouteConditions.FIRE_WARN_METERS) ReasonTone.BAD else ReasonTone.NOTE
    }

    data class NoFire(val withinMeters: Double) : TodayReason {
        override val tone get() = ReasonTone.GOOD
    }

    data class Air(val category: AqiCategory) : TodayReason {
        override val tone get() = when {
            category.warns -> ReasonTone.BAD
            category == AqiCategory.GOOD -> ReasonTone.GOOD
            else -> ReasonTone.NOTE
        }
    }

    data class Alerts(val titles: List<String>) : TodayReason {
        override val tone get() = ReasonTone.BAD
    }

    data class Avalanche(val danger: AvalancheDanger, val zone: String) : TodayReason {
        override val tone get() = ReasonTone.BAD
    }

    data class ParkWarnings(val park: String, val titles: List<String>) : TodayReason {
        override val tone get() = ReasonTone.NOTE
    }

    /** Water sources along it reported dry. */
    data class DryWater(val count: Int) : TodayReason {
        override val tone get() = ReasonTone.NOTE
    }

    data class Thunder(val at: Instant) : TodayReason {
        override val tone get() = ReasonTone.BAD
    }

    data class Rain(val chance: Int) : TodayReason {
        override val tone get() = if (chance >= GoodToday.RAIN_BAD) ReasonTone.BAD else ReasonTone.NOTE
    }

    data class Heat(val highC: Double) : TodayReason {
        override val tone get() = ReasonTone.BAD
    }

    data class Cold(val feelsLikeC: Double) : TodayReason {
        override val tone get() = ReasonTone.BAD
    }

    data class Wind(val kmh: Double) : TodayReason {
        override val tone get() = ReasonTone.BAD
    }

    /** No rain, storms, heat, cold or wind to speak of: "dry and 62°F". */
    data class Fair(val highC: Double) : TodayReason {
        override val tone get() = ReasonTone.GOOD
    }

    /**
     * A tide-limited section on the line (Session D01): against the day when there's no daylight window below its
     * height long enough to get through; otherwise a note with the [windows].
     */
    data class TideLimited(val section: String, val belowFeet: Double, val windows: List<TideWindow>, val zone: ZoneId) : TodayReason {
        override val tone get() = if (windows.isEmpty()) ReasonTone.BAD else ReasonTone.NOTE
    }

    /** A fire closure along the line (Session X6): the agencies closed the area. */
    data class FireClosure(val unit: String) : TodayReason {
        override val tone get() = ReasonTone.BAD
    }

    /** Campfires banned along the line, for an overnight trip (Session X6): Stage 1 or 2, from [unit]. */
    data class CampfireBan(val stage: FireStage, val unit: String) : TodayReason {
        override val tone get() = ReasonTone.NOTE
    }

    /** Harder than the hardest the hiker said they'd do. */
    data class Harder(val difficulty: Difficulty, val hardest: Difficulty) : TodayReason {
        override val tone get() = ReasonTone.BAD
    }
}

/** The verdict, its reasons (against first, then notes, then for), and when its oldest feed was fetched. */
data class TodayCheck(val verdict: TodayVerdict, val reasons: List<TodayReason>, val asOf: Instant?) {
    val against: List<TodayReason> get() = reasons.filter { it.tone == ReasonTone.BAD }
}

/**
 * "Good today" (Session 23H; Free on a trail page, the list Pro past the top 3): a short verdict for a trail from what the app already has saved: the
 * conditions summary (closures, hiker reports, snow, fire, weather alerts, park alerts, water), the air
 * quality, avalanche danger, today's forecast and the hardest difficulty the hiker said they'd do. It works
 * offline from the last refresh and gives its age. It's a summary of the data with its reasons, never a
 * safety guarantee: anything against the day makes it "Check first", and too little data says so.
 */
object GoodToday {
    /** A rain chance this high is against the day; from [RAIN_NOTE], worth a note. */
    const val RAIN_BAD = 60
    const val RAIN_NOTE = 30
    const val HEAT_C = 32.0
    const val COLD_FEELS_C = -12.0
    const val WIND_KMH = 50.0

    /** A forecast older than this isn't used. */
    val FORECAST_MAX_AGE: Duration = Duration.ofHours(24)

    /** A trail this long (20 miles), or a long-distance one, is taken as an overnight trip (Session X6). */
    const val OVERNIGHT_METERS = 32_187.0

    fun overnight(trail: Trail): Boolean = trail.isLongDistance || trail.lengthMeters >= OVERNIGHT_METERS

    /** Snow at stations this far above the line's highest point still counts (stations aren't on the trail). */
    const val SNOW_MARGIN_FEET = 1_000.0

    fun of(
        now: Instant,
        zone: ZoneId,
        summary: List<SummaryLine>,
        conditions: RouteConditions?,
        weather: WeatherReport?,
        difficulty: Difficulty? = null,
        hardest: Difficulty? = null,
        highestMeters: Double? = null,
        tides: List<SectionTide> = emptyList(),
        /** An overnight trip (Session X6): a campfire ban is worth a note. */
        overnight: Boolean = false,
    ): TodayCheck {
        val reasons = mutableListOf<TodayReason>()
        var known = 0
        for (line in summary) {
            when (line) {
                is SummaryLine.Closures -> reasons += TodayReason.Closed(line.hazards.size, line.park.map { it.title })
                is SummaryLine.NoClosuresReported -> reasons += TodayReason.NoClosures
                is SummaryLine.Reported -> reasons += TodayReason.Reports(line.counts.values.sum())
                is SummaryLine.NoneReported -> Unit
                is SummaryLine.Water -> if (line.dry.isNotEmpty()) reasons += TodayReason.DryWater(line.dry.size)
                is SummaryLine.Snow -> {
                    known++
                    val highestFeet = highestMeters?.let { it * FEET_PER_METER }
                    val above = highestFeet != null && line.lowestFeet != null && line.lowestFeet > highestFeet + SNOW_MARGIN_FEET
                    reasons += TodayReason.Snow(line.lowestFeet, line.deepestInches.toInt(), above)
                }
                is SummaryLine.SnowAlong -> {
                    known++
                    val on = line.snow
                    reasons += if (on.snowFree) TodayReason.SnowFreeAlong else TodayReason.SnowOnTrail(on.snowMeters, on.lengthMeters, on.deepestInches)
                }
                is SummaryLine.NoSnow -> {
                    known++
                    reasons += TodayReason.SnowFree
                }
                is SummaryLine.Burns -> line.burns.recent(now.atZone(zone).year).firstOrNull()?.let {
                    reasons += TodayReason.RecentBurn(it.burn.name, it.burn.year, it.meters)
                }
                is SummaryLine.Fire -> {
                    known++
                    reasons += TodayReason.Fire(line.name, line.distanceMeters)
                }
                is SummaryLine.NoFire -> {
                    known++
                    reasons += TodayReason.NoFire(line.withinMeters)
                }
                is SummaryLine.WeatherAlerts -> reasons += TodayReason.Alerts(line.titles)
                is SummaryLine.NoWeatherAlerts -> Unit
                is SummaryLine.ParkWarnings -> reasons += TodayReason.ParkWarnings(line.parkName, line.alerts.map { it.title })
                is SummaryLine.NoParkAlerts -> Unit
            }
        }

        // Air: the worse of the latest hour and today's forecast.
        val today = now.atZone(zone).toLocalDate()
        val airNow = conditions?.air?.category
        val airToday = conditions?.airForecasts.orEmpty().filter { it.date == today }.mapNotNull { it.category }.maxByOrNull { it.code }
        listOfNotNull(airNow, airToday).maxByOrNull { it.code }?.let {
            known++
            reasons += TodayReason.Air(it)
        }

        // Avalanche danger matters only where there's snow: considerable and up is against the day.
        val snowy = reasons.any { (it is TodayReason.Snow && !it.aboveTrail) || it is TodayReason.SnowOnTrail }
        conditions?.avalanche.orEmpty()
            .filter { it.danger.rated && it.danger.level >= AvalancheDanger.CONSIDERABLE.level && !it.expired(now) }
            .maxByOrNull { it.danger.level }
            ?.takeIf { snowy }
            ?.let { reasons += TodayReason.Avalanche(it.danger, it.name) }

        val forecast = weather?.takeIf { w -> w.forecastFetchedAt?.let { Duration.between(it, now) <= FORECAST_MAX_AGE } == true }
        val hours = forecast?.let { daytime(it, now, zone) }.orEmpty()
        if (hours.isNotEmpty()) {
            known++
            reasons += weatherReasons(hours)
        }

        if (difficulty != null && hardest != null && difficulty.ordinal > hardest.ordinal) reasons += TodayReason.Harder(difficulty, hardest)
        tides.forEach { t -> reasons += TodayReason.TideLimited(t.section.name, t.section.belowFeet, t.usable, t.zone) }

        // Fire restrictions (Session X6): a closure is against any trip; a campfire ban is a note for overnight ones.
        conditions?.fireRules?.restrictions?.let { orders ->
            val closure = orders.firstOrNull { it.stage == FireStage.CLOSURE }
            val ban = orders.firstOrNull { it.stage.bansCampfires && it.stage != FireStage.CLOSURE }
            when {
                closure != null -> reasons += TodayReason.FireClosure(closure.area.unit ?: closure.source.name)
                overnight && ban != null -> reasons += TodayReason.CampfireBan(ban.stage, ban.area.unit ?: ban.source.name)
            }
        }

        val verdict = when {
            reasons.any { it.tone == ReasonTone.BAD } -> TodayVerdict.CHECK_FIRST
            // The weather and at least one of snow, fire or air: enough to call it.
            hours.isNotEmpty() && known >= 2 -> TodayVerdict.LOOKS_GOOD
            else -> TodayVerdict.NOT_ENOUGH
        }
        val fetched = listOfNotNull(
            forecast?.forecastFetchedAt,
            conditions?.snowOnLine?.validAt ?: conditions?.snotelFetchedAt,
            conditions?.firesFetchedAt,
            conditions?.airFetchedAt.takeIf { airNow != null },
        )
        return TodayCheck(verdict, reasons.sortedWith(compareByDescending<TodayReason> { it.tone.ordinal }.thenBy { if (it.isWeather) 0 else 1 }), fetched.minOrNull())
    }

    /** The rest of today's daylight hours where the trail is; after dark, the next day's. */
    internal fun daytime(weather: WeatherReport, now: Instant, zone: ZoneId): List<HourlyForecast> {
        val place = weather.timeZone?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: zone
        val upcoming = weather.hoursFrom(now)
        val today = now.atZone(place).toLocalDate()
        val rest = upcoming.filter { it.isDaytime && it.start.atZone(place).toLocalDate() == today }
        if (rest.isNotEmpty()) return rest
        val next = upcoming.firstOrNull { it.isDaytime } ?: return emptyList()
        val day = next.start.atZone(place).toLocalDate()
        return upcoming.filter { it.isDaytime && it.start.atZone(place).toLocalDate() == day }
    }

    internal fun weatherReasons(hours: List<HourlyForecast>): List<TodayReason> {
        val out = mutableListOf<TodayReason>()
        hours.firstOrNull { it.summary.contains("thunder", ignoreCase = true) }?.let { out += TodayReason.Thunder(it.start) }
        val rain = hours.mapNotNull { it.precipitationChance }.maxOrNull() ?: 0
        if (rain >= RAIN_NOTE) out += TodayReason.Rain(rain)
        val high = hours.maxOf { it.temperatureC }
        if (high >= HEAT_C) out += TodayReason.Heat(high)
        val coldest = hours.minOf { it.feelsLikeC }
        if (coldest <= COLD_FEELS_C) out += TodayReason.Cold(coldest)
        hours.mapNotNull { it.windKmh }.maxOrNull()?.takeIf { it >= WIND_KMH }?.let { out += TodayReason.Wind(it) }
        if (out.none { it.tone == ReasonTone.BAD } && rain < RAIN_NOTE) out += TodayReason.Fair(high)
        return out
    }

    /** The day's weather leads each tone: it's what most hikers look for first. */
    private val TodayReason.isWeather: Boolean
        get() = this is TodayReason.Thunder || this is TodayReason.Rain || this is TodayReason.Heat || this is TodayReason.Cold || this is TodayReason.Wind || this is TodayReason.Fair

    private const val FEET_PER_METER = 3.28084
}
