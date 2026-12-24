/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import com.jamesellette.trailmaster.core.data.hazards.TideRepository
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.SectionTide
import com.jamesellette.trailmaster.core.model.TideExtreme
import com.jamesellette.trailmaster.core.model.TideSections
import com.jamesellette.trailmaster.core.model.TideStation
import com.jamesellette.trailmaster.core.model.TideWindow
import com.jamesellette.trailmaster.core.model.Tides
import com.jamesellette.trailmaster.core.model.UnitSystem
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

const val TIDE_CARD_TAG = "tides"
const val TIDE_SECTION_TAG = "tides:section"
const val TIDE_NEXT_DAY_TAG = "tides:next"
const val TIDE_PREV_DAY_TAG = "tides:prev"

/** What the tide card shows for a line on a day. */
private data class TideDay(
    val missing: Boolean,
    val sections: List<SectionTide>,
    /** The nearest station to the line's start, its distance, and the day's highs and lows there. */
    val nearest: Triple<TideStation, Double, List<TideExtreme>>?,
)

/**
 * The tide card on trail and route pages (Session D01): for each hand-picked tide-limited section on [line], when
 * it's passable in daylight on the chosen day ("Passable below 3 ft: 6:10–9:40 am"), with its station; and the
 * day's highs and lows at the nearest station when the line starts by the sea. Worked out on the phone from
 * NOAA's constants, so it works offline once the tide file has come. Shows nothing away from the coast.
 */
@Composable
fun TideCard(line: List<GeoPoint>, modifier: Modifier = Modifier, date: LocalDate? = null, branches: List<List<GeoPoint>> = emptyList()) {
    val start = line.firstOrNull() ?: return
    val context = LocalContext.current
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    val repo = remember {
        dagger.hilt.android.EntryPointAccessors.fromApplication(
            context.applicationContext, com.jamesellette.trailmaster.core.data.offline.TileNetworkEntryPoint::class.java,
        ).tides()
    }
    val onLine = remember(line, branches) { TideSections.onParts(repo.sections, listOf(line) + branches) }
    var offset by rememberSaveable(line.size, start.latitude, start.longitude) { androidx.compose.runtime.mutableIntStateOf(0) }
    val zoneHere = ZoneId.systemDefault()
    val baseDate = date ?: LocalDate.now(zoneHere)
    val day = baseDate.plusDays(offset.toLong())
    val shown by produceState<TideDay?>(null, line, day) {
        value = withContext(Dispatchers.Default) { tideDay(repo, line, onLine.map { it.section }, day) }
    }
    val d = shown ?: return
    if (d.sections.isEmpty() && d.nearest == null && !(d.missing && onLine.isNotEmpty())) return

    Card(
        modifier.fillMaxWidth().testTag(TIDE_CARD_TAG),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            if (onLine.isNotEmpty()) CoastalWarnings(onLine.map { it.section.line })
            Text(stringResource(R.string.tides_title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { offset -= 1 }, enabled = offset > -1, modifier = Modifier.testTag(TIDE_PREV_DAY_TAG)) { Text("‹") }
                Text(
                    DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).format(day),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { offset += 1 }, enabled = offset < MAX_DAYS_AHEAD, modifier = Modifier.testTag(TIDE_NEXT_DAY_TAG)) { Text("›") }
            }
            if (d.missing) {
                Text(stringResource(R.string.tides_missing), style = MaterialTheme.typography.bodySmall, color = CAUTION_COLOR)
            }
            d.sections.forEach { SectionBlock(it) }
            d.nearest?.takeIf { d.sections.none { s -> s.station.id == it.first.id } }?.let { (station, meters, extremes) ->
                StationBlock(station, meters, extremes)
            }
            Text(stringResource(R.string.tides_caution), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.tides_source), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = { uri.openUri("https://github.com/ryan-lang/tides") }) { Text(stringResource(R.string.tides_maths_credit)) }
        }
    }
}

/** Two weeks ahead: past that, plan from NOAA's tables nearer the day. */
private const val MAX_DAYS_AHEAD = 13

private fun tideDay(repo: TideRepository, line: List<GeoPoint>, sections: List<com.jamesellette.trailmaster.core.model.TideSection>, day: LocalDate): TideDay {
    val stations = repo.stations()
    if (stations == null) {
        repo.refreshInBackground()
        return TideDay(missing = true, sections = emptyList(), nearest = null)
    }
    val found = sections.mapNotNull { TideSections.day(stations, it, day) }
    val nearest = TideSections.nearestDay(stations, line.first(), day)?.let { (s, ex) -> Triple(s.first, s.second, ex) }
    return TideDay(false, found, nearest)
}

@Composable
private fun SectionBlock(t: SectionTide) {
    val units = TrailTheme.units
    val height = heightText(t.section.belowFeet, units.unitSystem)
    Column(Modifier.fillMaxWidth().testTag(TIDE_SECTION_TAG), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Text(t.section.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        val usable = t.usable
        if (usable.isNotEmpty()) {
            Text(
                stringResource(R.string.tides_passable, height, usable.joinToString(", ") { windowText(it, t.zone) }),
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            Text(stringResource(R.string.tides_no_window, height), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            // Windows there are, but in the dark or too short to get through.
            val other = t.windows.filter { it.duration >= SectionTide.MIN_WINDOW }
            if (other.isNotEmpty()) {
                Text(
                    stringResource(R.string.tides_other_windows, other.joinToString(", ") { windowText(it, t.zone) }),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        t.section.crossing?.let { c ->
            Text(
                stringResource(R.string.tides_crossing, units.distance(t.section.lengthMeters).toString(), durationText(c), t.section.mph?.let { if (it % 1.0 == 0.0) it.toInt().toString() else it.toString() } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(t.section.where, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        t.section.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Text(
            stringResource(R.string.tides_station, t.station.label, units.distance(t.stationMeters).toString(), zoneName(t.zone, t.date), t.section.source),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ExtremesRow(t.extremes, t.zone)
    }
}

@Composable
private fun StationBlock(station: TideStation, meters: Double, extremes: List<TideExtreme>) {
    val units = TrailTheme.units
    val zone = runCatching { ZoneId.of(station.zone) }.getOrDefault(ZoneId.systemDefault())
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Text(
            stringResource(R.string.tides_nearest, station.label, units.distance(meters).toString(), zoneName(zone, LocalDate.now(zone))),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ExtremesRow(extremes, zone)
    }
}

@Composable
private fun ExtremesRow(extremes: List<TideExtreme>, zone: ZoneId) {
    if (extremes.isEmpty()) return
    val units = TrailTheme.units
    val high = stringResource(R.string.tides_high)
    val low = stringResource(R.string.tides_low)
    Text(
        extremes.joinToString("  ·  ") { e -> "${if (e.high) high else low} ${time(e.time, zone)} ${heightText(e.feet, units.unitSystem, whole = false)}" },
        style = MaterialTheme.typography.bodySmall,
    )
}

/** Feet, as NOAA's tables and the land managers give them; metres too for metric users. */
/** A tide height; [whole] drops a trailing ".0" (for thresholds like "6 ft"), off for predicted highs and lows. */
fun heightText(feet: Double, system: UnitSystem, whole: Boolean = true): String {
    val tenths = "%.1f".format(feet)
    val ft = "${if (whole && tenths.endsWith("0")) tenths.dropLast(2) else tenths} ft"
    return if (system == UnitSystem.METRIC) "${"%.1f".format(feet / Tides.FEET_PER_METER)} m ($ft)" else ft
}

private fun time(at: Instant, zone: ZoneId): String = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withZone(zone).format(at)

internal fun windowText(w: TideWindow, zone: ZoneId): String = "${time(w.start, zone)}–${time(w.end, zone)}"

private fun durationText(d: Duration): String {
    val minutes = (d.toMinutes() / 5.0).roundToInt() * 5
    return if (minutes >= 60) "${minutes / 60} h ${minutes % 60} min".removeSuffix(" 0 min") else "$minutes min"
}

private fun zoneName(zone: ZoneId, date: LocalDate): String =
    DateTimeFormatter.ofPattern("zzzz").withZone(zone).format(date.atTime(12, 0).atZone(zone))

/** Only current warnings belong above the offline predictions, even when browsing another date. */
@Composable
private fun CoastalWarnings(lines: List<List<GeoPoint>>) {
    val context = LocalContext.current
    val browser = androidx.compose.ui.platform.LocalUriHandler.current
    val result by produceState<com.jamesellette.trailmaster.core.data.guardian.GuardianSources.WarningResult?>(null, lines) {
        value = null
        val feeds = dagger.hilt.android.EntryPointAccessors.fromApplication(
            context.applicationContext, com.jamesellette.trailmaster.core.data.offline.TileNetworkEntryPoint::class.java,
        ).guardianFeeds()
        while (true) {
            value = feeds.coastalAlerts(lines)
            kotlinx.coroutines.delay(300_000)
        }
    }
    val now = rememberNow()
    result?.alerts?.filter { it.expires?.isAfter(now) == true && it.ends?.isAfter(now) != false }?.forEach { alert ->
        Text(alert.event, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.titleMedium)
        Text(listOfNotNull(alert.issuer ?: "NWS", alert.headline, alert.areaDescription,
            alert.expires?.let { stringResource(R.string.tides_expires, DateTimeFormatter.ofPattern("MMM d HH:mm z")
                .withZone(ZoneId.systemDefault()).format(it)) }).joinToString("\n"))
    }
    if (result?.incomplete == true) Text(stringResource(R.string.tides_alerts_unavailable))
    TextButton(onClick = { browser.openUri("https://www.tsunami.gov/") }) {
        Text(stringResource(R.string.tides_check_tsunami))
    }
}
