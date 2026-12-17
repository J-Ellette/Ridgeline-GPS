/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.jamesellette.trailmaster.core.data.hazards.HazardsRepository
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.AirAndHotspots
import com.jamesellette.trailmaster.core.model.AqiArea
import com.jamesellette.trailmaster.core.model.AqiCategory
import com.jamesellette.trailmaster.core.model.AvalancheDanger
import com.jamesellette.trailmaster.core.model.AvalancheZone
import com.jamesellette.trailmaster.core.model.Feed
import com.jamesellette.trailmaster.core.model.FireHotspot
import com.jamesellette.trailmaster.core.model.FirePerimeter
import com.jamesellette.trailmaster.core.model.FlowLevel
import com.jamesellette.trailmaster.core.model.FlowNormals
import com.jamesellette.trailmaster.core.model.Freshness
import com.jamesellette.trailmaster.core.model.FreshnessLevel
import com.jamesellette.trailmaster.core.model.LayerSelection
import com.jamesellette.trailmaster.core.model.LiveLayers
import com.jamesellette.trailmaster.core.model.MapLayers
import com.jamesellette.trailmaster.core.model.RouteConditions
import com.jamesellette.trailmaster.core.ui.component.BottomSheetBody
import com.jamesellette.trailmaster.core.ui.component.TrailMasterBottomSheet
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

const val LIVE_LABELS_TAG = "live-layer-labels"
const val FIRE_SHEET_TAG = "fire-sheet"
const val AVALANCHE_SHEET_TAG = "avalanche-sheet"
const val HOTSPOT_SHEET_TAG = "hotspot-sheet"
const val AIR_SHEET_TAG = "air-sheet"
const val CONDITIONS_CARD_TAG = "conditions-card"

private fun timeText(at: Instant, zone: ZoneId = ZoneId.systemDefault()): String =
    DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault()).withZone(zone).format(at)

private fun dateTimeText(at: Instant, zone: ZoneId = ZoneId.systemDefault()): String =
    DateTimeFormatter.ofPattern("EEE MMM d, h:mm a zzz", Locale.getDefault()).withZone(zone).format(at)

private fun dateText(date: LocalDate): String = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(date)

/** The colour for an age: plain while fresh, amber while aging, red once expired. */
@Composable
private fun ageColor(feed: Feed, at: Instant?, now: Instant): Color = when (Freshness.of(feed, at, now).level) {
    FreshnessLevel.FRESH -> MaterialTheme.colorScheme.onSurfaceVariant
    FreshnessLevel.AGING -> CAUTION_COLOR
    FreshnessLevel.EXPIRED, FreshnessLevel.NEVER -> MaterialTheme.colorScheme.error
}

/**
 * The time of each live layer that's on (Session 21B), over the map: the radar frame playing, the date of
 * the satellite picture, and when the fire and avalanche data were fetched.
 */
@Composable
internal fun LiveLayerLabels(
    selection: LayerSelection,
    radarFrame: () -> Int,
    times: ExploreViewModel.LiveTimes,
    areas: ExploreViewModel.AreaLayers,
    now: Instant,
    modifier: Modifier = Modifier,
    quakeTime: Instant? = null,
) {
    val on = selection.overlayIds
    val rows = buildList<Pair<String, Color>> {
        val plain = MaterialTheme.colorScheme.onSurface
        if (MapLayers.RADAR.id in on) add(stringResource(R.string.live_radar_time, timeText(LiveLayers.radarFrameTime(radarFrame(), now))) to plain)
        if (MapLayers.TRUE_COLOR.id in on || MapLayers.SNOW_COVER.id in on) {
            add(stringResource(R.string.live_imagery_date, dateText(LiveLayers.imageryDate(now))) to plain)
        }
        if (MapLayers.SNOW_DEPTH.id in on) times.snowDepth?.let { add(stringResource(R.string.live_snow_depth_time, dateTimeText(it)) to plain) }
        if (MapLayers.FIRES.id in on) add(
            (areas.firesAt?.let { stringResource(R.string.live_fires_age, ago(it, now)) }
                ?: stringResource(R.string.live_not_loaded, stringResource(R.string.layer_fires_name))) to ageColor(Feed.FIRE, areas.firesAt, now),
        )
        if (MapLayers.AVALANCHE.id in on) add(
            (areas.avalancheAt?.let { stringResource(R.string.live_avalanche_age, ago(it, now)) }
                ?: stringResource(R.string.live_not_loaded, stringResource(R.string.layer_avalanche_name))) to ageColor(Feed.AVALANCHE, areas.avalancheAt, now),
        )
        if (MapLayers.EARTHQUAKES.id in on) add(
            (quakeTime?.let { stringResource(R.string.live_quakes_age, ago(it, now)) }
                ?: stringResource(R.string.live_not_loaded, stringResource(R.string.layer_quakes_name))) to
                ageColor(Feed.EARTHQUAKES, quakeTime, now),
        )
        if (MapLayers.HOTSPOTS.id in on) add(
            (areas.hotspotsAt?.let { stringResource(R.string.live_hotspots_age, ago(it, now)) }
                ?: stringResource(R.string.live_not_loaded, stringResource(R.string.layer_hotspots_name))) to ageColor(Feed.HOTSPOTS, areas.hotspotsAt, now),
        )
        if (MapLayers.AIR_QUALITY.id in on) {
            // The hour the contours are for; coloured by when they were fetched.
            val hour = areas.air.mapNotNull { it.observedAt }.maxOrNull()
            add(
                (if (areas.airAt != null && hour != null) stringResource(R.string.live_air_time, timeText(hour))
                else stringResource(R.string.live_not_loaded, stringResource(R.string.layer_air_name))) to ageColor(Feed.AIR_QUALITY, areas.airAt, now),
            )
        }
    }
    if (rows.isEmpty()) return
    Surface(
        modifier = modifier.testTag(LIVE_LABELS_TAG),
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
    ) {
        Column(Modifier.padding(horizontal = Spacing.s, vertical = Spacing.xs)) {
            rows.forEach { (text, color) -> Text(text, style = MaterialTheme.typography.labelSmall, color = color) }
        }
    }
}

/** A wildfire's sheet: its size, containment, when the perimeter was mapped, and where to check closures. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun FireSheet(fire: FirePerimeter, fetchedAt: Instant?, onDismiss: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    val now = rememberNow()
    val number = NumberFormat.getIntegerInstance()
    TrailMasterBottomSheet(onDismissRequest = onDismiss) {
        BottomSheetBody(title = fire.name) {
            Column(Modifier.testTag(FIRE_SHEET_TAG), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                val parts = listOfNotNull(
                    fire.acres?.let { stringResource(R.string.fire_sheet_size, number.format(it)) },
                    fire.containedPercent?.let { stringResource(R.string.fire_sheet_contained, number.format(it)) }
                        ?: stringResource(R.string.fire_sheet_containment_unknown),
                )
                Text(parts.joinToString(" · "), style = MaterialTheme.typography.titleMedium)
                fire.updated?.let {
                    Text(stringResource(R.string.fire_sheet_mapped, ago(it, now)), style = MaterialTheme.typography.bodyMedium)
                }
                fetchedAt?.let {
                    Text(stringResource(R.string.fire_sheet_fetched, ago(it, now)), style = MaterialTheme.typography.bodySmall, color = ageColor(Feed.FIRE, it, now))
                }
                Text(stringResource(R.string.fire_sheet_caution), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = { uriHandler.openUri(INCIWEB_URL) }) { Text(stringResource(R.string.fire_sheet_inciweb)) }
                Text(stringResource(R.string.attribution_nifc_title), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** A past fire's sheet (Session M2): its name, year, size and source, and what a burn can mean on the trail. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun BurnSheet(burn: com.jamesellette.trailmaster.core.model.Burn, onDismiss: () -> Unit) {
    val number = NumberFormat.getIntegerInstance()
    val title = if (burn.name.isBlank()) stringResource(R.string.burn_sheet_unnamed) else stringResource(R.string.burn_sheet_title, burn.name)
    TrailMasterBottomSheet(onDismissRequest = onDismiss) {
        BottomSheetBody(title = title) {
            Column(Modifier.testTag(BURN_SHEET_TAG), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Text(stringResource(R.string.burn_sheet_body, burn.year, number.format(burn.acres), burn.source), style = MaterialTheme.typography.titleMedium)
                val ago = (java.time.LocalDate.now().year - burn.year).coerceAtLeast(0)
                Text(stringResource(R.string.burn_sheet_ago, ago), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.attribution_mtbs_title), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

const val BURN_SHEET_TAG = "burn-sheet"

/** A public access easement's sheet (Session D05): who holds it, the road or trail, and what to check. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun EasementSheet(easement: com.jamesellette.trailmaster.core.model.AccessEasement, onDismiss: () -> Unit) {
    val title = easement.name.ifBlank { stringResource(R.string.easement_sheet_title) }
    TrailMasterBottomSheet(onDismissRequest = onDismiss) {
        BottomSheetBody(title = title) {
            Column(Modifier.testTag(EASEMENT_SHEET_TAG), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                if (easement.name.isNotBlank()) Text(stringResource(R.string.easement_sheet_title), style = MaterialTheme.typography.titleMedium)
                val holder = listOf(easement.agency, easement.unit).filter { it.isNotBlank() }.joinToString(", ")
                if (holder.isNotBlank()) Text(stringResource(R.string.easement_sheet_holder, holder), style = MaterialTheme.typography.bodyMedium)
                if (easement.use.isNotBlank()) Text(stringResource(R.string.easement_sheet_use, easement.use), style = MaterialTheme.typography.bodyMedium)
                if (easement.note.isNotBlank()) Text(stringResource(R.string.easement_sheet_note, easement.note), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.easement_sheet_check), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                Text(stringResource(R.string.attribution_easements_title), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

const val EASEMENT_SHEET_TAG = "easement-sheet"

/** A Forest Service road or trail's sheet (Session X1): its number as signed, its name, and what a road is kept up for. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun ForestRoadSheet(road: com.jamesellette.trailmaster.core.model.ForestRoad, onDismiss: () -> Unit) {
    val title = when {
        road.ref.isNotBlank() -> stringResource(if (road.road) R.string.fs_road_title else R.string.fs_trail_title, road.ref)
        else -> stringResource(if (road.road) R.string.fs_road_unnumbered else R.string.fs_trail_unnumbered)
    }
    TrailMasterBottomSheet(onDismissRequest = onDismiss) {
        BottomSheetBody(title = title) {
            Column(Modifier.testTag(FS_ROAD_SHEET_TAG), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                if (road.name.isNotBlank()) Text(road.name, style = MaterialTheme.typography.titleMedium)
                if (road.level.isNotBlank()) Text(stringResource(R.string.fs_road_level, road.level), style = MaterialTheme.typography.bodyMedium)
                if (road.surface.isNotBlank()) Text(stringResource(R.string.fs_road_surface, road.surface), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(if (road.road) R.string.fs_road_check else R.string.fs_trail_check), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.attribution_fs_roads_title), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

const val FS_ROAD_SHEET_TAG = "fs-road-sheet"

private const val INCIWEB_URL = "https://inciweb.wildfire.gov/"
private const val AIRNOW_URL = "https://www.airnow.gov/"

/** A satellite hotspot's sheet (Session 21D): when and by which satellite it was seen, and what it may be. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun HotspotSheet(spot: FireHotspot, fetchedAt: Instant?, onDismiss: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    val now = rememberNow()
    val number = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }
    TrailMasterBottomSheet(onDismissRequest = onDismiss) {
        BottomSheetBody(title = stringResource(R.string.hotspot_sheet_title)) {
            Column(Modifier.testTag(HOTSPOT_SHEET_TAG), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Text(stringResource(R.string.hotspot_sheet_seen, ago(spot.detectedAt, now), dateTimeText(spot.detectedAt)), style = MaterialTheme.typography.titleMedium)
                val details = listOfNotNull(
                    spot.satellite.takeIf { it.isNotBlank() }?.let { stringResource(R.string.hotspot_sheet_satellite, it) },
                    spot.confidence?.let { stringResource(R.string.hotspot_sheet_confidence, it) },
                    spot.frpMw?.let { stringResource(R.string.hotspot_sheet_power, number.format(it)) },
                )
                if (details.isNotEmpty()) Text(details.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
                fetchedAt?.let {
                    Text(stringResource(R.string.hotspot_sheet_fetched, ago(it, now)), style = MaterialTheme.typography.bodySmall, color = ageColor(Feed.HOTSPOTS, it, now))
                }
                Text(stringResource(R.string.hotspot_sheet_caution), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = { uriHandler.openUri(INCIWEB_URL) }) { Text(stringResource(R.string.fire_sheet_inciweb)) }
                Text(stringResource(R.string.attribution_firms_title), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun aqiName(category: AqiCategory): String = stringResource(
    when (category) {
        AqiCategory.GOOD -> R.string.aqi_good
        AqiCategory.MODERATE -> R.string.aqi_moderate
        AqiCategory.SENSITIVE -> R.string.aqi_sensitive
        AqiCategory.UNHEALTHY -> R.string.aqi_unhealthy
        AqiCategory.VERY_UNHEALTHY -> R.string.aqi_very_unhealthy
        AqiCategory.HAZARDOUS -> R.string.aqi_hazardous
    },
)

@Composable
private fun aqiAdvice(category: AqiCategory): String = stringResource(
    when (category) {
        AqiCategory.GOOD -> R.string.aqi_advice_good
        AqiCategory.MODERATE -> R.string.aqi_advice_moderate
        AqiCategory.SENSITIVE -> R.string.aqi_advice_sensitive
        AqiCategory.UNHEALTHY -> R.string.aqi_advice_unhealthy
        AqiCategory.VERY_UNHEALTHY -> R.string.aqi_advice_very_unhealthy
        AqiCategory.HAZARDOUS -> R.string.aqi_advice_hazardous
    },
)

/** The AQI category as its official colour with its name on it. */
@Composable
private fun AqiChip(category: AqiCategory) {
    Surface(color = hex(category.color), shape = RoundedCornerShape(6.dp)) {
        Text(
            aqiName(category),
            modifier = Modifier.padding(horizontal = Spacing.s, vertical = 2.dp),
            style = MaterialTheme.typography.labelLarge,
            color = hex(category.textColor),
        )
    }
}

/** An air quality area's sheet (Session 21D): the category, its time, and what it means for exertion. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun AirQualitySheet(area: AqiArea, fetchedAt: Instant?, onDismiss: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    val now = rememberNow()
    TrailMasterBottomSheet(onDismissRequest = onDismiss) {
        BottomSheetBody(title = stringResource(R.string.air_sheet_title)) {
            Column(Modifier.testTag(AIR_SHEET_TAG), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                AqiChip(area.category)
                Text(aqiAdvice(area.category), style = MaterialTheme.typography.bodyMedium)
                area.observedAt?.let { Text(stringResource(R.string.air_hour, dateTimeText(it)), style = MaterialTheme.typography.bodySmall) }
                fetchedAt?.let {
                    Text(stringResource(R.string.air_fetched, ago(it, now)), style = MaterialTheme.typography.bodySmall, color = ageColor(Feed.AIR_QUALITY, it, now))
                }
                Text(stringResource(R.string.air_preliminary), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = { uriHandler.openUri(AIRNOW_URL) }) { Text(stringResource(R.string.air_more)) }
                Text(stringResource(R.string.attribution_airnow_title), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun dangerName(danger: AvalancheDanger): String = stringResource(
    when (danger) {
        AvalancheDanger.LOW -> R.string.avalanche_danger_low
        AvalancheDanger.MODERATE -> R.string.avalanche_danger_moderate
        AvalancheDanger.CONSIDERABLE -> R.string.avalanche_danger_considerable
        AvalancheDanger.HIGH -> R.string.avalanche_danger_high
        AvalancheDanger.EXTREME -> R.string.avalanche_danger_extreme
        AvalancheDanger.NO_RATING -> R.string.avalanche_danger_no_rating
        AvalancheDanger.NO_INFORMATION -> R.string.avalanche_danger_no_information
    },
)

private fun hex(color: String): Color = Color(android.graphics.Color.parseColor(color))

/** The danger scale's swatch: its fill (none for no information) and outline. */
@Composable
private fun DangerSwatch(danger: AvalancheDanger) {
    Box(
        Modifier
            .size(22.dp)
            .background(danger.fill?.let(::hex) ?: Color.Transparent, RoundedCornerShape(4.dp))
            .border(if (danger == AvalancheDanger.EXTREME) 3.dp else 1.5.dp, hex(danger.outline), RoundedCornerShape(4.dp)),
    )
}

/**
 * One zone's avalanche forecast, as avalanche.org's display rules require: the zone, its center, the
 * danger (only while the forecast is current), when it was issued and expires, the travel advice, and a
 * link to the full forecast.
 */
@Composable
internal fun AvalancheZoneBlock(zone: AvalancheZone, now: Instant, fetchedAt: Instant?) {
    val uriHandler = LocalUriHandler.current
    val danger = zone.dangerAt(now)
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Text(zone.name, style = MaterialTheme.typography.titleSmall)
        if (zone.center.isNotBlank() && zone.center != zone.name) {
            Text(stringResource(R.string.avalanche_center, zone.center), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            DangerSwatch(danger)
            Text(stringResource(R.string.avalanche_danger_label, dangerName(danger)), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
        zone.validFrom?.let { Text(stringResource(R.string.avalanche_issued, dateTimeText(it)), style = MaterialTheme.typography.bodySmall) }
        zone.validUntil?.let {
            val expired = !now.isBefore(it)
            Text(
                stringResource(if (expired) R.string.avalanche_expired else R.string.avalanche_expires, dateTimeText(it)),
                style = MaterialTheme.typography.bodySmall,
                color = if (expired) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
        }
        when (danger) {
            AvalancheDanger.NO_RATING -> Text(stringResource(R.string.avalanche_no_rating_note), style = MaterialTheme.typography.bodySmall)
            AvalancheDanger.NO_INFORMATION -> Text(stringResource(R.string.avalanche_no_information_note), style = MaterialTheme.typography.bodySmall, color = CAUTION_COLOR)
            else -> zone.travelAdvice?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
        zone.forecastUrl?.let { url ->
            TextButton(onClick = { uriHandler.openUri(url) }) { Text(stringResource(R.string.avalanche_read_forecast)) }
        }
        fetchedAt?.let {
            Text(stringResource(R.string.avalanche_source, ago(it, now)), style = MaterialTheme.typography.labelSmall, color = ageColor(Feed.AVALANCHE, it, now))
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun AvalancheZoneSheet(zone: AvalancheZone, fetchedAt: Instant?, onDismiss: () -> Unit) {
    val now = rememberNow()
    TrailMasterBottomSheet(onDismissRequest = onDismiss) {
        BottomSheetBody(title = stringResource(R.string.conditions_avalanche_title)) {
            Column(Modifier.testTag(AVALANCHE_SHEET_TAG)) { AvalancheZoneBlock(zone, now, fetchedAt) }
        }
    }
}

/** How a gauge compares with normal for the day, coloured when high. */
@Composable
internal fun FlowLevelText(level: FlowLevel, normals: FlowNormals?) {
    val (text, color) = when (level) {
        FlowLevel.MUCH_BELOW -> stringResource(R.string.flow_much_below) to MaterialTheme.colorScheme.onSurface
        FlowLevel.BELOW -> stringResource(R.string.flow_below) to MaterialTheme.colorScheme.onSurface
        FlowLevel.NORMAL -> stringResource(R.string.flow_normal) to MaterialTheme.colorScheme.onSurface
        FlowLevel.ABOVE -> stringResource(R.string.flow_above) to MaterialTheme.colorScheme.onSurface
        FlowLevel.RUNNING_HIGH -> stringResource(R.string.flow_running_high) to CAUTION_COLOR
        FlowLevel.VERY_HIGH -> stringResource(R.string.flow_very_high) to MaterialTheme.colorScheme.error
    }
    Column {
        Text(text, style = MaterialTheme.typography.bodyMedium, fontWeight = if (level >= FlowLevel.RUNNING_HIGH) FontWeight.SemiBold else null, color = color)
        normals?.let { Text(stringResource(R.string.flow_years, it.years), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun FlowLevelShort(level: FlowLevel): Pair<String, Color> = when (level) {
    FlowLevel.MUCH_BELOW -> stringResource(R.string.flow_much_below) to MaterialTheme.colorScheme.onSurface
    FlowLevel.BELOW -> stringResource(R.string.flow_below) to MaterialTheme.colorScheme.onSurface
    FlowLevel.NORMAL -> stringResource(R.string.flow_normal) to MaterialTheme.colorScheme.onSurface
    FlowLevel.ABOVE -> stringResource(R.string.flow_above) to MaterialTheme.colorScheme.onSurface
    FlowLevel.RUNNING_HIGH -> stringResource(R.string.flow_running_high) to CAUTION_COLOR
    FlowLevel.VERY_HIGH -> stringResource(R.string.flow_very_high) to MaterialTheme.colorScheme.error
}

/** "Fetched 20 min ago", in amber once aging and red once expired; "not checked yet" if never. */
@Composable
private fun FeedAge(feed: Feed, at: Instant?, now: Instant) {
    val text = when (Freshness.of(feed, at, now).level) {
        FreshnessLevel.NEVER -> stringResource(R.string.conditions_never)
        FreshnessLevel.FRESH -> stringResource(R.string.conditions_fetched, ago(at!!, now))
        FreshnessLevel.AGING -> stringResource(R.string.conditions_aging, ago(at!!, now))
        FreshnessLevel.EXPIRED -> stringResource(R.string.conditions_expired, ago(at!!, now))
    }
    Text(text, style = MaterialTheme.typography.bodySmall, color = ageColor(feed, at, now))
}

/**
 * The conditions card for a trail or route page: shows what's saved for [line] at once, and updates it when
 * it's over half an hour old and there's signal.
 */
@Composable
fun ConditionsCard(line: List<GeoPoint>, hazards: HazardsRepository, modifier: Modifier = Modifier, landManager: String? = null) {
    if (line.isEmpty()) return
    val changes by hazards.changes.collectAsState()
    var conditions by remember(line) { mutableStateOf<RouteConditions?>(null) }
    LaunchedEffect(line) { hazards.refreshInBackground(line) }
    LaunchedEffect(line, changes) { conditions = runCatching { hazards.conditions(line) }.getOrNull() ?: RouteConditions() }
    ConditionsCard(conditions, modifier, landManager)
}

/**
 * Fire, snow and water along a trail or route (Session 21B): fires near the line, the avalanche forecast
 * for zones it crosses, the nearest SNOTEL stations and the gauges on it, each with its age, so the saved
 * values read as such offline.
 */
@Composable
fun ConditionsCard(conditions: RouteConditions?, modifier: Modifier = Modifier, landManager: String? = null) {
    val units = TrailTheme.units
    val now = rememberNow()
    val number = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }
    Card(
        modifier = modifier.fillMaxWidth().testTag(CONDITIONS_CARD_TAG),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Text(stringResource(R.string.conditions_title), style = MaterialTheme.typography.titleMedium)
            if (conditions == null) {
                Text(stringResource(R.string.conditions_loading), style = MaterialTheme.typography.bodyMedium)
                return@Column
            }
            // Fires.
            Text(stringResource(R.string.layer_fires_name), style = MaterialTheme.typography.titleSmall)
            when {
                conditions.firesFetchedAt == null -> Unit
                conditions.fires.isEmpty() -> Text(
                    stringResource(R.string.conditions_fires_none, units.distance(RouteConditions.FIRE_NEAR_METERS).toString()),
                    style = MaterialTheme.typography.bodyMedium,
                )
                else -> conditions.fires.forEach { near ->
                    val f = near.fire
                    val size = listOfNotNull(
                        f.acres?.let { stringResource(R.string.fire_sheet_size, NumberFormat.getIntegerInstance().format(it)) },
                        f.containedPercent?.let { stringResource(R.string.fire_sheet_contained, NumberFormat.getIntegerInstance().format(it)) },
                    ).joinToString(", ")
                    val close = near.distanceMeters <= RouteConditions.FIRE_WARN_METERS
                    Text(
                        if (near.distanceMeters < 1.0) stringResource(R.string.conditions_fire_on_route, f.name, size)
                        else stringResource(R.string.conditions_fire_row, f.name, units.distance(near.distanceMeters).toString(), size),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (close) FontWeight.SemiBold else null,
                        color = if (close) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            FeedAge(Feed.FIRE, conditions.firesFetchedAt, now)

            // Satellite hotspots (Session 21D): fires seen from space, often before they're mapped.
            Text(stringResource(R.string.layer_hotspots_name), style = MaterialTheme.typography.titleSmall)
            val spots = conditions.hotspots
            when {
                conditions.hotspotsFetchedAt == null -> Unit
                spots == null -> Text(
                    stringResource(R.string.conditions_hotspots_none, units.distance(AirAndHotspots.HOTSPOT_NEAR_METERS).toString()),
                    style = MaterialTheme.typography.bodyMedium,
                )
                else -> {
                    val close = spots.nearestMeters <= RouteConditions.FIRE_WARN_METERS
                    Text(
                        pluralStringResource(
                            R.plurals.conditions_hotspots_row, spots.count, spots.count,
                            units.distance(AirAndHotspots.HOTSPOT_NEAR_METERS).toString(),
                            units.distance(spots.nearestMeters).toString(), ago(spots.latest, now),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (close) FontWeight.SemiBold else null,
                        color = if (close) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            FeedAge(Feed.HOTSPOTS, conditions.hotspotsFetchedAt, now)

            // Fire restrictions (Session X6): the agencies' own orders along the line, from the phone's file.
            FireRulesRows(conditions.fireRules, landManager = landManager)

            // Air quality (Session 21D): the worst along the line now, and the forecast for its areas.
            Text(stringResource(R.string.conditions_air_title), style = MaterialTheme.typography.titleSmall)
            val air = conditions.air
            when {
                conditions.airFetchedAt == null -> Unit
                air == null -> Text(stringResource(R.string.conditions_air_none), style = MaterialTheme.typography.bodyMedium)
                else -> {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        Text(stringResource(R.string.conditions_air_now), style = MaterialTheme.typography.bodyMedium)
                        AqiChip(air.category)
                        air.observedAt?.let { Text(timeText(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    if (air.category.warns) {
                        Text(aqiAdvice(air.category), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            FeedAge(Feed.AIR_QUALITY, conditions.airFetchedAt, now)
            if (conditions.airForecasts.isNotEmpty()) {
                val dayFormat = DateTimeFormatter.ofPattern("EEE MMM d", LocalConfiguration.current.locales[0])
                conditions.airForecasts.forEach { f ->
                    val category = f.category?.let { c -> f.pollutant?.takeIf { c != AqiCategory.GOOD }?.let { stringResource(R.string.conditions_air_pollutant, aqiName(c), it) } ?: aqiName(c) }
                        ?: stringResource(R.string.conditions_air_no_forecast)
                    Text(
                        stringResource(R.string.conditions_air_forecast, dayFormat.format(f.date), f.area, category),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (f.category?.warns == true) FontWeight.SemiBold else null,
                        color = if (f.category?.warns == true) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    )
                    if (f.actionDay) Text(stringResource(R.string.conditions_air_action_day), style = MaterialTheme.typography.bodySmall, color = CAUTION_COLOR)
                }
                FeedAge(Feed.AIR_FORECAST, conditions.airForecastFetchedAt, now)
            } else if (conditions.airForecastFetchedAt != null) {
                // Checked: AirNow forecasts cover cities and some parks, not everywhere.
                Text(stringResource(R.string.conditions_air_no_area_forecast), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(stringResource(R.string.air_preliminary), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            // Avalanche: only where the line crosses a forecast zone.
            if (conditions.avalanche.isNotEmpty()) {
                Text(stringResource(R.string.conditions_avalanche_title), style = MaterialTheme.typography.titleSmall)
                conditions.avalanche.forEach { AvalancheZoneBlock(it, now, conditions.avalancheFetchedAt) }
            }

            // Snow.
            if (conditions.snotel.isNotEmpty()) {
                Text(stringResource(R.string.conditions_snow_title), style = MaterialTheme.typography.titleSmall)
                conditions.snotel.forEach { s ->
                    val values = listOfNotNull(
                        s.snowDepthInches?.let { stringResource(R.string.conditions_snow_depth, number.format(it)) },
                        s.snowWaterInches?.let { stringResource(R.string.conditions_snow_swe, number.format(it)) },
                        s.temperatureF?.let { units.temperature((it - 32) * 5 / 9) },
                        stringResource(R.string.conditions_snow_on, dateText(s.date)),
                    ).joinToString(" · ")
                    val elevation = s.elevationFeet?.let { units.elevation(it * 0.3048).toString() } ?: ""
                    Text(
                        stringResource(R.string.conditions_snow_row, s.name, elevation, units.distance(s.distanceMeters).toString(), values),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                FeedAge(Feed.SNOTEL, conditions.snotelFetchedAt, now)
            }

            // Water.
            if (conditions.gauges.isNotEmpty() || conditions.gaugesFetchedAt != null) {
                Text(stringResource(R.string.conditions_water_title), style = MaterialTheme.typography.titleSmall)
                if (conditions.gauges.isEmpty()) Text(stringResource(R.string.conditions_none_nearby), style = MaterialTheme.typography.bodyMedium)
                conditions.gauges.forEach { g ->
                    val r = g.reading
                    val flow = listOfNotNull(
                        r.dischargeCfs?.let { stringResource(R.string.poi_gauge_flow, number.format(it)) },
                        r.gaugeHeightFeet?.let { stringResource(R.string.poi_gauge_height, number.format(it)) },
                    ).joinToString(" · ")
                    Text(stringResource(R.string.conditions_water_row, r.siteName, flow), style = MaterialTheme.typography.bodyMedium)
                    g.level?.let { level ->
                        val (text, color) = FlowLevelShort(level)
                        Text(text, style = MaterialTheme.typography.bodySmall, color = color)
                    }
                }
                FeedAge(Feed.STREAMFLOW, conditions.gaugesFetchedAt, now)
            }
            Text(stringResource(R.string.conditions_sources), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun QuakeSheet(event: com.jamesellette.trailmaster.core.data.guardian.GuardianSources.Event, onDismiss: () -> Unit) {
    val browser = LocalUriHandler.current
    TrailMasterBottomSheet(onDismissRequest = onDismiss) {
        BottomSheetBody(title = stringResource(R.string.quake_magnitude, event.magnitude)) {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                event.place?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
                Text(dateTimeText(event.occurred))
                event.depth?.let { Text(stringResource(R.string.quake_depth, it)) }
                TextButton(onClick = { browser.openUri(event.url) }) { Text(stringResource(R.string.quake_open)) }
                if (event.tsunami) TextButton(onClick = { browser.openUri("https://www.tsunami.gov/") }) {
                    Text(stringResource(R.string.tides_check_tsunami))
                }
            }
        }
    }
}
