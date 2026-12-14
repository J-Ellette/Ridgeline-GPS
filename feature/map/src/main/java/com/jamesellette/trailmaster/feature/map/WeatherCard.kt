/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import android.text.format.DateFormat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jamesellette.trailmaster.core.data.weather.WeatherRepository
import com.jamesellette.trailmaster.core.model.AlertsStatus
import com.jamesellette.trailmaster.core.model.FreshnessLevel
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.HourlyForecast
import com.jamesellette.trailmaster.core.model.SunTimes
import com.jamesellette.trailmaster.core.model.UvEstimate
import com.jamesellette.trailmaster.core.model.UvLevel
import com.jamesellette.trailmaster.core.model.UvReading
import com.jamesellette.trailmaster.core.model.UvSource
import com.jamesellette.trailmaster.core.model.WatchFor
import com.jamesellette.trailmaster.core.model.WatchKind
import com.jamesellette.trailmaster.core.model.WeatherAlert
import com.jamesellette.trailmaster.core.model.WeatherReport
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

const val WEATHER_TAG = "weather"
const val WEATHER_REFRESH_TAG = "weather:refresh"
const val WEATHER_AGE_TAG = "weather:age"
const val WEATHER_ALERTS_TAG = "weather:alerts"
const val WEATHER_NOW_TAG = "weather:now"
const val WEATHER_SUN_TAG = "weather:sun"
const val WEATHER_UV_TAG = "weather:uv"
const val WEATHER_WATCH_TAG = "weather:watch"

/** Amber, as the readiness card's warnings. */
val CAUTION_COLOR = Color(0xFFD97706)

/**
 * The weather card on trail and route pages (Session 21A): the forecast, active alerts, sun and UV at the
 * start of [line] (alerts along all of it), with when each was fetched. It updates itself when what's saved
 * is over half an hour old and there's signal; with none, it shows what was saved and how old it is.
 * [watchFor] is the safety-relevant wildlife reported near a trail in season.
 */
@Composable
fun WeatherCard(
    line: List<GeoPoint>,
    weather: WeatherRepository,
    modifier: Modifier = Modifier,
    watchFor: List<WatchFor> = emptyList(),
    elevationMeters: Double? = null,
) {
    val start = line.firstOrNull() ?: return
    val report by produceState<WeatherReport?>(null, start) { weather.observe(start).collect { value = it } }
    var outcome by remember(start) { mutableStateOf<WeatherRepository.Outcome?>(null) }
    var updating by remember(start) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun update(force: Boolean) {
        if (updating) return
        updating = true
        scope.launch {
            try {
                val result = runCatching { if (force) weather.refresh(line) else weather.refreshIfOlder(line) }
                result.getOrNull()?.let { outcome = it }
            } finally {
                updating = false
            }
        }
    }
    LaunchedEffect(start) { update(force = false) }
    val now = rememberNow()
    val zone = zoneOf(report)

    Card(
        modifier.fillMaxWidth().testTag(WEATHER_TAG),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.weather_title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
                    report?.place?.let { Text(stringResource(R.string.weather_near, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                if (updating) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                } else {
                    IconButton(onClick = { update(force = true) }, modifier = Modifier.testTag(WEATHER_REFRESH_TAG)) {
                        Icon(painterResource(R.drawable.ic_replay), contentDescription = stringResource(R.string.weather_refresh))
                    }
                }
            }
            WeatherAge(report, outcome, now)
            LocalTimeNote(zone, now)
            val r = report
            if (r != null || outcome != WeatherRepository.Outcome.NOT_COVERED) {
                AlertsBlock(r?.alertsStatus(now) ?: AlertsStatus.Unavailable(null), now, zone)
            }
            if (r != null) {
                r.hourAt(now)?.let { NowRow(it) }
                HourlyStrip(r.hoursFrom(now).take(HOURS_SHOWN), zone)
            }
            SunRow(start, now, zone)
            NightSkyRow(start, now, zone)
            UvRow(uvFor(r, start, LocalDate.now(zone), elevationMeters))
            if (watchFor.isNotEmpty()) WatchForBlock(watchFor)
            Text(stringResource(R.string.weather_sources), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** How old the saved forecast is, and why it isn't newer. */
@Composable
fun WeatherAge(report: WeatherReport?, outcome: WeatherRepository.Outcome?, now: Instant) {
    val fetched = report?.forecastFetchedAt
    val (text, color) = if (fetched == null) {
        when (outcome) {
            WeatherRepository.Outcome.NOT_COVERED -> stringResource(R.string.weather_not_covered) to MaterialTheme.colorScheme.onSurfaceVariant
            else -> stringResource(R.string.weather_none) to CAUTION_COLOR
        }
    } else {
        val age = ago(fetched, now)
        when (report.forecastAge(now).level) {
            FreshnessLevel.FRESH, FreshnessLevel.NEVER -> stringResource(R.string.weather_fetched, age) to MaterialTheme.colorScheme.onSurfaceVariant
            FreshnessLevel.AGING -> stringResource(R.string.weather_aging, age) to CAUTION_COLOR
            FreshnessLevel.EXPIRED -> stringResource(R.string.weather_expired, age) to MaterialTheme.colorScheme.error
        }
    }
    Column(Modifier.testTag(WEATHER_AGE_TAG)) {
        Text(text, style = MaterialTheme.typography.bodySmall, color = color)
        if (outcome == WeatherRepository.Outcome.OFFLINE) {
            Text(stringResource(R.string.weather_offline), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * Active alerts in red (serious) or amber; "no active alerts" only when they were checked recently enough
 * to say so; otherwise "unavailable", never mistaken for none.
 */
@Composable
fun AlertsBlock(status: AlertsStatus, now: Instant, zone: ZoneId = ZoneId.systemDefault()) {
    Column(Modifier.fillMaxWidth().testTag(WEATHER_ALERTS_TAG), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        when (status) {
            is AlertsStatus.Active -> {
                Text(
                    stringResource(R.string.weather_alerts_active, status.alerts.size, ago(status.checkedAt, now)),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (status.alerts.any { it.serious }) MaterialTheme.colorScheme.error else CAUTION_COLOR,
                )
                status.alerts.forEach { AlertRow(it, zone) }
            }
            is AlertsStatus.NoneActive -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Icon(painterResource(R.drawable.ic_check), contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                Text(
                    stringResource(R.string.weather_alerts_none, ago(status.checkedAt, now)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (status.aging) CAUTION_COLOR else MaterialTheme.colorScheme.onSurface,
                )
            }
            is AlertsStatus.Unavailable -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Icon(painterResource(R.drawable.ic_info), contentDescription = null, tint = CAUTION_COLOR, modifier = Modifier.size(18.dp))
                Text(
                    status.lastCheckedAt?.let { stringResource(R.string.weather_alerts_unavailable, ago(it, now)) }
                        ?: stringResource(R.string.weather_alerts_never),
                    style = MaterialTheme.typography.bodyMedium,
                    color = CAUTION_COLOR,
                )
            }
        }
    }
}

/** One alert: its name and end; tap for the NWS's words. */
@Composable
private fun AlertRow(alert: WeatherAlert, zone: ZoneId) {
    var open by rememberSaveable(alert.id) { mutableStateOf(false) }
    val container = if (alert.serious) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.tertiaryContainer
    val content = if (alert.serious) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onTertiaryContainer
    Card(
        Modifier.fillMaxWidth().clickable { open = !open },
        colors = CardDefaults.cardColors(containerColor = container, contentColor = content),
    ) {
        Column(Modifier.padding(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text(alert.event, style = MaterialTheme.typography.titleSmall)
            alert.ends?.let { Text(stringResource(R.string.weather_alert_until, dateTime(it, zone)), style = MaterialTheme.typography.bodySmall) }
            if (open) {
                alert.headline?.let { Text(it, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold) }
                if (alert.description.isNotBlank()) Text(alert.description, style = MaterialTheme.typography.bodySmall)
                alert.instruction?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold) }
                if (alert.area.isNotBlank()) Text(stringResource(R.string.weather_alert_area, alert.area), style = MaterialTheme.typography.labelSmall)
            } else {
                Text(stringResource(R.string.weather_alert_more), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

/** This hour: temperature, feels-like, sky, wind, chance of rain or snow, humidity. */
@Composable
fun NowRow(hour: HourlyForecast) {
    val units = TrailTheme.units
    Column(Modifier.testTag(WEATHER_NOW_TAG)) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Text(units.temperature(hour.temperatureC), style = MaterialTheme.typography.headlineMedium)
            Column {
                Text(hour.summary, style = MaterialTheme.typography.bodyMedium)
                if ((hour.feelsLikeC - hour.temperatureC).let { kotlin.math.abs(it) } >= 1.0) {
                    Text(stringResource(R.string.weather_feels_like, units.temperature(hour.feelsLikeC)), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        val details = listOfNotNull(
            hour.windKmh?.let { stringResource(R.string.weather_wind, listOfNotNull(hour.windDirection, units.windSpeed(it).toString()).joinToString(" ")) },
            hour.precipitationChance?.let { stringResource(R.string.weather_precip, it) },
            hour.humidity?.let { stringResource(R.string.weather_humidity, it) },
        )
        if (details.isNotEmpty()) Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The next hours, side by side: time, temperature and chance of rain or snow. */
@Composable
private fun HourlyStrip(hours: List<HourlyForecast>, zone: ZoneId) {
    if (hours.size < 2) return
    val units = TrailTheme.units
    val format = remember(zone) {
        DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(Locale.getDefault(), "j")).withZone(zone)
    }
    Text(stringResource(R.string.weather_next_hours), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    LazyRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        items(hours, key = { it.start.toEpochMilli() }) { h ->
            Column(Modifier.width(48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(format.format(h.start), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(units.temperature(h.temperatureC), style = MaterialTheme.typography.bodyMedium)
                Text(
                    h.precipitationChance?.let { "$it%" } ?: "",
                    style = MaterialTheme.typography.labelSmall,
                    color = if ((h.precipitationChance ?: 0) >= RAIN_LIKELY) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Sunrise, sunset and the daylight left, worked out on the phone: no signal needed. */
@Composable
fun SunRow(point: GeoPoint, now: Instant, zone: ZoneId = ZoneId.systemDefault()) {
    // The day where the point is: sunrise there, as the clocks there show it.
    val today = now.atZone(zone).toLocalDate()
    val sun = remember((point.latitude * 10).roundToInt(), (point.longitude * 10).roundToInt(), today) { SunTimes.of(point, today) }
    val units = TrailTheme.units
    Column(Modifier.testTag(WEATHER_SUN_TAG)) {
        when {
            sun.allDay == true -> Text(stringResource(R.string.weather_polar_day), style = MaterialTheme.typography.bodyMedium)
            sun.allDay == false -> Text(stringResource(R.string.weather_polar_night), style = MaterialTheme.typography.bodyMedium)
            else -> {
                val rise = sun.sunrise ?: return@Column
                val set = sun.sunset ?: return@Column
                Text(stringResource(R.string.weather_sun, time(rise, zone), time(set, zone)), style = MaterialTheme.typography.bodyMedium)
                val left = sun.daylightLeft(now)
                val dusk = sun.dusk
                when {
                    left != null && left > Duration.ZERO && now.isAfter(rise) -> Text(
                        stringResource(R.string.weather_daylight_left, units.duration(left.seconds)) +
                            (dusk?.let { " · " + stringResource(R.string.weather_dusk, time(it, zone)) } ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (left < LOW_DAYLIGHT) CAUTION_COLOR else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    dusk != null && now.isAfter(set) && now.isBefore(dusk) -> Text(
                        stringResource(R.string.weather_after_sunset, time(dusk, zone)),
                        style = MaterialTheme.typography.bodySmall,
                        color = CAUTION_COLOR,
                    )
                    now.isAfter(set) -> Text(stringResource(R.string.weather_dark), style = MaterialTheme.typography.bodySmall, color = CAUTION_COLOR)
                }
            }
        }
    }
}

/**
 * How dark the sky is here (Session M3: a band estimated from satellite night light, when the phone has the
 * year's bands) and the moon tonight: how much is lit and when it rises or sets before dawn. Offline.
 */
@Composable
fun NightSkyRow(point: GeoPoint, now: Instant, zone: ZoneId = ZoneId.systemDefault()) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val today = now.atZone(zone).toLocalDate()
    // Before today's sunrise, "tonight" is the night already under way.
    val night = remember((point.latitude * 10).roundToInt(), (point.longitude * 10).roundToInt(), today) {
        val sunrise = SunTimes.of(point, today).sunrise
        if (sunrise != null && now.isBefore(sunrise)) today.minusDays(1) else today
    }
    val moon = remember((point.latitude * 10).roundToInt(), (point.longitude * 10).roundToInt(), night) {
        com.jamesellette.trailmaster.core.model.MoonTonight.of(point, night, zone)
    }
    val sky by androidx.compose.runtime.produceState<Pair<com.jamesellette.trailmaster.core.model.SkyBand, Int>?>(null, point.latitude, point.longitude) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val repo = dagger.hilt.android.EntryPointAccessors.fromApplication(
                    context.applicationContext, com.jamesellette.trailmaster.core.data.offline.TileNetworkEntryPoint::class.java,
                ).nightSky()
                val grid = repo.grid() ?: run {
                    repo.refresh()
                    repo.grid()
                }
                grid?.band(point.latitude, point.longitude)?.let { it to grid.year }
            }.getOrNull()
        }
    }
    Column(Modifier.testTag(WEATHER_NIGHT_SKY_TAG)) {
        sky?.let { (band, year) ->
            Text(stringResource(R.string.night_sky_row, stringResource(skyBandName(band))), style = MaterialTheme.typography.bodyMedium)
            Text(
                stringResource(R.string.night_sky_estimate, year),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(moonText(moon, zone), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun moonText(moon: com.jamesellette.trailmaster.core.model.MoonTonight, zone: ZoneId): String {
    val lit = stringResource(R.string.moon_lit, (moon.illumination * 100).roundToInt(), stringResource(moonPhaseName(moon.phase)))
    val rises = moon.rises
    val sets = moon.sets
    val when_ = when {
        rises != null && sets != null && rises.isBefore(sets) -> stringResource(R.string.moon_rises_sets, time(rises, zone), time(sets, zone))
        rises != null && sets != null -> stringResource(R.string.moon_sets_rises, time(sets, zone), time(rises, zone))
        sets != null -> stringResource(R.string.moon_sets, time(sets, zone))
        rises != null -> stringResource(R.string.moon_rises, time(rises, zone))
        moon.upAtDusk -> stringResource(R.string.moon_up_all_night)
        else -> stringResource(R.string.moon_down_all_night)
    }
    return "$lit · $when_"
}

@androidx.annotation.StringRes
fun skyBandName(band: com.jamesellette.trailmaster.core.model.SkyBand): Int = when (band) {
    com.jamesellette.trailmaster.core.model.SkyBand.VERY_DARK -> R.string.sky_band_very_dark
    com.jamesellette.trailmaster.core.model.SkyBand.DARK -> R.string.sky_band_dark
    com.jamesellette.trailmaster.core.model.SkyBand.RURAL -> R.string.sky_band_rural
    com.jamesellette.trailmaster.core.model.SkyBand.SUBURBAN -> R.string.sky_band_suburban
    com.jamesellette.trailmaster.core.model.SkyBand.CITY -> R.string.sky_band_city
}

@androidx.annotation.StringRes
private fun moonPhaseName(phase: com.jamesellette.trailmaster.core.model.MoonPhase): Int = when (phase) {
    com.jamesellette.trailmaster.core.model.MoonPhase.NEW -> R.string.moon_new
    com.jamesellette.trailmaster.core.model.MoonPhase.WAXING_CRESCENT -> R.string.moon_waxing_crescent
    com.jamesellette.trailmaster.core.model.MoonPhase.FIRST_QUARTER -> R.string.moon_first_quarter
    com.jamesellette.trailmaster.core.model.MoonPhase.WAXING_GIBBOUS -> R.string.moon_waxing_gibbous
    com.jamesellette.trailmaster.core.model.MoonPhase.FULL -> R.string.moon_full
    com.jamesellette.trailmaster.core.model.MoonPhase.WANING_GIBBOUS -> R.string.moon_waning_gibbous
    com.jamesellette.trailmaster.core.model.MoonPhase.LAST_QUARTER -> R.string.moon_last_quarter
    com.jamesellette.trailmaster.core.model.MoonPhase.WANING_CRESCENT -> R.string.moon_waning_crescent
}

const val WEATHER_NIGHT_SKY_TAG = "weather-night-sky"

/** Today's UV index: the EPA's forecast for the ZIP code, or else a clear-sky estimate, labelled as such. */
@Composable
fun UvRow(uv: UvReading) {
    val level = stringResource(uvLevelName(uv.level))
    Text(
        if (uv.source == UvSource.EPA) stringResource(R.string.weather_uv_epa, uv.index, level)
        else stringResource(R.string.weather_uv_estimate, uv.index, level),
        style = MaterialTheme.typography.bodyMedium,
        color = if (uv.level >= UvLevel.HIGH) CAUTION_COLOR else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.testTag(WEATHER_UV_TAG),
    )
}

/** The saved EPA value if it's for [today], else the phone's clear-sky estimate. */
fun uvFor(report: WeatherReport?, point: GeoPoint, today: LocalDate, elevationMeters: Double?): UvReading =
    report?.uv?.takeIf { it.date == today }
        ?: UvReading(UvEstimate.clearSkyPeak(point, today, elevationMeters ?: 0.0), today, UvSource.CLEAR_SKY_ESTIMATE)

/** "Watch for": rattlesnakes, bears, poison ivy and the like, reported near the trail in season. */
@Composable
private fun WatchForBlock(items: List<WatchFor>) {
    Column(Modifier.testTag(WEATHER_WATCH_TAG), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Text(stringResource(R.string.weather_watch_title), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        items.forEach { w ->
            Text(stringResource(R.string.weather_watch_row, stringResource(watchName(w.kind)), w.observations), style = MaterialTheme.typography.bodyMedium)
        }
        Text(stringResource(R.string.weather_watch_note), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The time now, updated each minute, for ages and daylight left. */
@Composable
fun rememberNow(): Instant {
    val now by produceState(Instant.now()) {
        while (true) {
            delay(60_000)
            value = Instant.now()
        }
    }
    return now
}

/** The place's time zone if the NWS gave one, else the phone's. */
fun zoneOf(report: WeatherReport?): ZoneId =
    report?.timeZone?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneId.systemDefault()

/** "Times are local to the trail (MST)", when that's not the phone's time. */
@Composable
fun LocalTimeNote(zone: ZoneId, now: Instant) {
    val phone = ZoneId.systemDefault()
    if (zone.rules.getOffset(now) == phone.rules.getOffset(now)) return
    val name = DateTimeFormatter.ofPattern("zzz", LocalConfiguration.current.locales[0]).withZone(zone).format(now)
    Text(stringResource(R.string.weather_local_times, name), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun time(at: Instant, zone: ZoneId): String =
    DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withZone(zone).format(at)

private fun dateTime(at: Instant, zone: ZoneId): String =
    DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEjmm")).withZone(zone).format(at)

fun uvLevelName(level: UvLevel): Int = when (level) {
    UvLevel.LOW -> R.string.weather_uv_low
    UvLevel.MODERATE -> R.string.weather_uv_moderate
    UvLevel.HIGH -> R.string.weather_uv_high
    UvLevel.VERY_HIGH -> R.string.weather_uv_very_high
    UvLevel.EXTREME -> R.string.weather_uv_extreme
}

internal fun watchName(kind: WatchKind): Int = when (kind) {
    WatchKind.RATTLESNAKES -> R.string.watch_rattlesnakes
    WatchKind.COPPERHEADS_AND_COTTONMOUTHS -> R.string.watch_copperheads
    WatchKind.CORAL_SNAKES -> R.string.watch_coral_snakes
    WatchKind.BLACK_BEARS -> R.string.watch_black_bears
    WatchKind.GRIZZLY_BEARS -> R.string.watch_grizzly_bears
    WatchKind.MOUNTAIN_LIONS -> R.string.watch_mountain_lions
    WatchKind.MOOSE -> R.string.watch_moose
    WatchKind.BISON -> R.string.watch_bison
    WatchKind.POISON_IVY -> R.string.watch_poison_ivy
    WatchKind.POISON_OAK -> R.string.watch_poison_oak
    WatchKind.POISON_SUMAC -> R.string.watch_poison_sumac
    WatchKind.BARK_SCORPIONS -> R.string.watch_bark_scorpions
    WatchKind.WIDOW_SPIDERS -> R.string.watch_widow_spiders
    WatchKind.TICKS -> R.string.watch_ticks
}

private const val HOURS_SHOWN = 24
private const val RAIN_LIKELY = 40
private val LOW_DAYLIGHT: Duration = Duration.ofHours(2)
