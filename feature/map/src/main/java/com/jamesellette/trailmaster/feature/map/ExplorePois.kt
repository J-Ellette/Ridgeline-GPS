/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import androidx.annotation.StringRes
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.jamesellette.trailmaster.core.model.FlowLevel
import com.jamesellette.trailmaster.core.model.FlowNormals
import com.jamesellette.trailmaster.core.model.GaugeReading
import com.jamesellette.trailmaster.core.model.Poi
import com.jamesellette.trailmaster.core.model.PoiCategory
import com.jamesellette.trailmaster.core.model.PoiGroup
import com.jamesellette.trailmaster.core.model.PoiNote
import com.jamesellette.trailmaster.core.ui.component.BottomSheetBody
import com.jamesellette.trailmaster.core.ui.component.TrailMasterBottomSheet
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import java.text.NumberFormat
import java.time.Duration
import java.time.Instant

const val POI_CHIPS_TAG = "map:poi:chips"
const val POI_SHEET_TAG = "map:poi:sheet"
fun poiChipTag(group: PoiGroup) = "map:poi:chip:${group.name}"

@get:StringRes
internal val PoiGroup.label: Int
    get() = when (this) {
        PoiGroup.WATER -> R.string.poi_group_water
        PoiGroup.CAMPING -> R.string.poi_group_camping
        PoiGroup.SHELTERS -> R.string.poi_group_shelters
        PoiGroup.CROSSINGS -> R.string.poi_group_crossings
        PoiGroup.TRAILHEADS -> R.string.poi_group_trailheads
        PoiGroup.VIEWS -> R.string.poi_group_views
        PoiGroup.SERVICES -> R.string.poi_group_services
        PoiGroup.TOWNS -> R.string.poi_group_towns
        PoiGroup.AROUND_TOWN -> R.string.poi_group_around_town
        PoiGroup.WINTER -> R.string.poi_group_winter
        PoiGroup.RECREATION -> R.string.ridb_group
        PoiGroup.EMERGENCY -> R.string.poi_group_emergency
    }

@get:StringRes
val PoiCategory.label: Int
    get() = when (this) {
        PoiCategory.DRINKING_WATER -> R.string.poi_drinking_water
        PoiCategory.SPRING -> R.string.poi_spring
        PoiCategory.BACKCOUNTRY_CAMPSITE -> R.string.poi_campsite
        PoiCategory.SHELTER -> R.string.poi_shelter
        PoiCategory.FIRE_LOOKOUT -> R.string.poi_fire_lookout
        PoiCategory.RANGER_STATION -> R.string.poi_ranger_station
        PoiCategory.TRAILHEAD_PARKING -> R.string.poi_trailhead
        PoiCategory.VIEWPOINT -> R.string.poi_viewpoint
        PoiCategory.PEAK -> R.string.poi_peak
        PoiCategory.RESUPPLY_TOWN -> R.string.poi_town
        PoiCategory.LODGING -> R.string.poi_lodging
        PoiCategory.TOILET -> R.string.poi_toilet
        PoiCategory.STREAM_CROSSING -> R.string.poi_crossing
        PoiCategory.POST_OFFICE -> R.string.poi_post_office
        PoiCategory.GROCERY -> R.string.poi_grocery
        PoiCategory.CONVENIENCE_STORE -> R.string.poi_convenience
        PoiCategory.RESTAURANT -> R.string.poi_restaurant
        PoiCategory.BUS_STOP -> R.string.poi_bus_stop
        PoiCategory.PARK -> R.string.poi_park
        PoiCategory.WARMING_HUT -> R.string.poi_warming_hut
        PoiCategory.YURT -> R.string.poi_yurt
        PoiCategory.SNO_PARK -> R.string.poi_sno_park
        PoiCategory.HOSPITAL -> R.string.poi_hospital
        PoiCategory.URGENT_CARE -> R.string.poi_urgent_care
        PoiCategory.RIDB_CAMPGROUND -> R.string.ridb_campground
        PoiCategory.RIDB_SITE -> R.string.ridb_site
        PoiCategory.RIDB_ENTRANCE -> R.string.ridb_entrance
        PoiCategory.RESCUE_BASE -> R.string.poi_rescue_base
        PoiCategory.WATERFALL -> R.string.poi_waterfall
        PoiCategory.MOUNTAIN_PASS -> R.string.poi_mountain_pass
        PoiCategory.OUTFITTER -> R.string.poi_outfitter
        PoiCategory.GAS_STATION -> R.string.poi_gas_station
        PoiCategory.NPS_VISITOR_CENTER -> R.string.poi_nps_visitor_center
        PoiCategory.NPS_CAMPGROUND -> R.string.poi_nps_campground
    }

/** One chip per POI group, with its symbol, to show or hide that kind of POI on the map. */
@Composable
internal fun PoiChipRow(groups: Set<PoiGroup>, onToggle: (PoiGroup) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.horizontalScroll(rememberScrollState()).testTag(POI_CHIPS_TAG),
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        // Towns, lodging, post offices and groceries are long-distance resupply (Session 17D): they're on
        // the routes' pages, not in the state files, so they get no chip on the map.
        PoiGroup.entries.filter { it != PoiGroup.TOWNS }.forEach { group ->
            FilterChip(
                selected = group in groups,
                onClick = { onToggle(group) },
                label = { Text(stringResource(group.label)) },
                leadingIcon = { PoiIcon(group.categories.first(), size = 18.dp) },
                colors = FilterChipDefaults.filterChipColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.testTag(poiChipTag(group)),
            )
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
/** A POI's details: what it is, how high, the notes that matter (water, food storage, fees) and, for a crossing, the nearest gauge. */
@Composable
internal fun PoiSheet(
    poi: Poi,
    gauge: GaugeReading?,
    gaugeStatus: GaugeStatus,
    onRefreshGauge: () -> Unit,
    onDismiss: () -> Unit,
    onGenerateHike: () -> Unit = {},
    gaugeLevel: Pair<FlowLevel, FlowNormals>? = null,
) {
    val units = TrailTheme.units
    val uriHandler = LocalUriHandler.current
    val crossing = poi.category == PoiCategory.STREAM_CROSSING
    LaunchedEffect(poi.id) { if (crossing) onRefreshGauge() }
    TrailMasterBottomSheet(onDismissRequest = onDismiss) {
        BottomSheetBody(title = poi.name.ifBlank { stringResource(poi.category.label) }) {
            Column(Modifier.testTag(POI_SHEET_TAG), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    PoiIcon(poi.category, size = 28.dp)
                    Text(stringResource(poi.category.label), style = MaterialTheme.typography.titleSmall)
                    poi.point.elevationMeters?.let {
                        Text("· " + units.elevation(it).toString(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                // Session 18B: in the chosen format; tap to copy.
                com.jamesellette.trailmaster.core.ui.component.CoordinateText(
                    poi.point,
                    style = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurfaceVariant),
                )
                if (poi.id.startsWith("ridb:")) {
                    poi.details["agency"]?.takeIf { it.isNotBlank() }?.let { Text(it) }
                    poi.details["url"]?.let { link ->
                        androidx.compose.material3.Button(onClick = { uriHandler.openUri(link) }) {
                            Text(stringResource(R.string.ridb_check))
                        }
                    }
                    Text(stringResource(R.string.ridb_hint), style = MaterialTheme.typography.bodySmall)
                    listOf(
                        "zone" to R.string.ridb_zone, "loop" to R.string.ridb_loop,
                        "people" to R.string.ridb_people, "vehicles" to R.string.ridb_vehicles,
                        "stay" to R.string.ridb_stay, "cost" to R.string.ridb_fee,
                    ).forEach { (key, label) ->
                        poi.details[key]?.takeIf { it.isNotBlank() }?.let { Text(stringResource(label, it)) }
                    }
                }
                // Session SP2: a national park visitor center or campground.
                if (com.jamesellette.trailmaster.core.model.ParkPlaces.isParkPlace(poi)) ParkPlaceDetails(poi)
                if (poi.altNames.isNotEmpty()) {
                    Text(stringResource(R.string.poi_also_called, poi.altNames.joinToString(", ")), style = MaterialTheme.typography.bodyMedium)
                }
                if (poi.description.isNotBlank() && poi.wikipedia?.repeats(poi.description) != true) {
                    Text(poi.description, style = MaterialTheme.typography.bodyMedium)
                }
                PoiNote.of(poi).filterNot { it is PoiNote.OpeningHours }
                    .forEach { note -> Text("• " + noteText(note), style = MaterialTheme.typography.bodyMedium) }
                ShopDetails(poi.details)
                // Session D06: the opening of its Wikipedia article, with the article and licence.
                poi.wikipedia?.let { com.jamesellette.trailmaster.core.ui.component.WikiSummaryBlock(it) }
                // Session 23F: what hikers saw at a spring or tap.
                if (com.jamesellette.trailmaster.core.model.WaterReports.isSource(poi)) WaterSection(poi)
                // Session M3: how dark the sky is at a campsite or shelter, and the moon tonight.
                if (poi.category == PoiCategory.BACKCOUNTRY_CAMPSITE || poi.category == PoiCategory.SHELTER) NightSkyRow(poi.point, Instant.now())
                // Session X6: fire restrictions where you'd camp, from the agencies' own orders.
                if (poi.category == PoiCategory.BACKCOUNTRY_CAMPSITE || poi.category == PoiCategory.SHELTER || poi.category == PoiCategory.RIDB_CAMPGROUND ||
                    poi.category == PoiCategory.NPS_CAMPGROUND) {
                    FireRulesAt(poi.point)
                    CountySafety(poi.point)
                }
                if (crossing) GaugeSection(gauge, gaugeLevel, gaugeStatus, onRefreshGauge) { id -> uriHandler.openUri("https://waterdata.usgs.gov/monitoring-location/${id.removePrefix("USGS-")}/") }
                androidx.compose.material3.OutlinedButton(onClick = onGenerateHike) { Text(stringResource(R.string.poi_generate_hike)) }
                Spacer(Modifier.size(Spacing.xs))
                Text(
                    when {
                        // Session D04: Overture's places name the datasets they came from (Foursquare, Meta, ...).
                        poi.id.startsWith("ridb:") -> stringResource(R.string.ridb_credit)
                        com.jamesellette.trailmaster.core.model.ParkPlaces.isParkPlace(poi) -> parkCredit(poi)
                        poi.fromAllThePlaces -> stringResource(R.string.poi_credit_alltheplaces)
                        poi.enrichedByAllThePlaces && poi.fromOverture -> stringResource(R.string.poi_credit_overture_atp, poi.overtureSources)
                        poi.enrichedByAllThePlaces -> stringResource(R.string.poi_credit_osm_atp)
                        poi.fromOverture && poi.overtureSources.isNotEmpty() -> stringResource(R.string.poi_credit_overture_sources, poi.overtureSources)
                        poi.fromOverture -> stringResource(R.string.poi_credit_overture)
                        poi.fromGnis -> stringResource(R.string.poi_credit_gnis)
                        poi.nameFromGnis -> stringResource(R.string.poi_credit_gnis_name)
                        else -> stringResource(R.string.poi_credit)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun noteText(note: PoiNote): String = when (note) {
    PoiNote.WaterMayBeUnreliable -> stringResource(R.string.poi_note_unreliable)
    PoiNote.TreatWater -> stringResource(R.string.poi_note_treat)
    PoiNote.NotDrinkingWater -> stringResource(R.string.poi_note_not_drinking)
    PoiNote.BearBox -> stringResource(R.string.poi_note_bear_box)
    is PoiNote.FoodStorage -> stringResource(R.string.poi_note_food_storage, note.text)
    is PoiNote.Seasonal -> stringResource(R.string.poi_note_seasonal, note.text)
    is PoiNote.OpeningHours -> stringResource(R.string.poi_note_hours, note.text)
    PoiNote.Fee -> stringResource(R.string.poi_note_fee)
    PoiNote.NoFee -> stringResource(R.string.poi_note_no_fee)
    PoiNote.ReservationNeeded -> stringResource(R.string.poi_note_reservation)
    PoiNote.Backcountry -> stringResource(R.string.poi_note_backcountry)
    is PoiNote.Capacity -> stringResource(R.string.poi_note_capacity, note.text)
    is PoiNote.Prominence -> stringResource(R.string.poi_note_prominence, note.metres)
}

@Composable
private fun GaugeSection(gauge: GaugeReading?, level: Pair<FlowLevel, FlowNormals>?, status: GaugeStatus, onRefresh: () -> Unit, onOpen: (String) -> Unit) {
    val units = TrailTheme.units
    val number = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 2 }
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Text(stringResource(R.string.poi_gauge_title), style = MaterialTheme.typography.titleSmall)
        when {
            gauge != null -> {
                Text(stringResource(R.string.poi_gauge_site, gauge.siteName, units.distance(gauge.distanceMeters).toString()), style = MaterialTheme.typography.bodyMedium)
                val parts = listOfNotNull(
                    gauge.dischargeCfs?.let { stringResource(R.string.poi_gauge_flow, number.format(it)) },
                    gauge.gaugeHeightFeet?.let { stringResource(R.string.poi_gauge_height, number.format(it)) },
                )
                Text(parts.joinToString(" · "), style = MaterialTheme.typography.titleMedium)
                level?.let { (l, normals) -> FlowLevelText(l, normals) }
                val now = Instant.now()
                Text(
                    stringResource(R.string.poi_gauge_when, ago(gauge.observedAt, now), ago(gauge.fetchedAt, now)),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (gauge.isStale(now)) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(stringResource(R.string.poi_gauge_caution), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { onOpen(gauge.siteId) }) { Text(stringResource(R.string.poi_gauge_open)) }
            }
            status == GaugeStatus.Loading -> Text(stringResource(R.string.poi_gauge_loading), style = MaterialTheme.typography.bodyMedium)
            status == GaugeStatus.NoGauge -> Text(stringResource(R.string.poi_gauge_none), style = MaterialTheme.typography.bodyMedium)
            status == GaugeStatus.Offline -> Text(stringResource(R.string.poi_gauge_offline), style = MaterialTheme.typography.bodyMedium)
            else -> Unit
        }
        if (status == GaugeStatus.Offline && gauge != null) {
            Text(stringResource(R.string.poi_gauge_offline_cached), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** "12 min ago": how old saved data is. */
@Composable
internal fun ago(then: Instant, now: Instant): String {
    val minutes = Duration.between(then, now).toMinutes().coerceAtLeast(0)
    return when {
        minutes < 2 -> stringResource(R.string.poi_ago_now)
        minutes < 120 -> stringResource(R.string.poi_ago_minutes, minutes)
        minutes < 48 * 60 -> stringResource(R.string.poi_ago_hours, minutes / 60)
        else -> stringResource(R.string.poi_ago_days, minutes / (24 * 60))
    }
}

/** POIs as GeoJSON points for the clustered POI source. */
internal fun poisGeoJson(pois: List<Poi>): String = buildString {
    append("""{"type":"FeatureCollection","features":[""")
    pois.forEachIndexed { i, p ->
        if (i > 0) append(',')
        append("""{"type":"Feature","properties":{"id":""").append(jsonString(p.id))
        append(""","icon":""").append(jsonString(PoiIcons.imageName(p.category)))
        append(""","name":""").append(jsonString(p.name))
        append("""},"geometry":{"type":"Point","coordinates":[""").append(p.point.longitude).append(',').append(p.point.latitude).append("]}}")
    }
    append("]}")
}
