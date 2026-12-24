/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.trails

import androidx.compose.foundation.lazy.items
import com.jamesellette.trailmaster.feature.map.mileText
import com.jamesellette.trailmaster.feature.map.label
import com.jamesellette.trailmaster.core.model.TrailMiles
import com.jamesellette.trailmaster.core.model.RouteAlternate
import com.jamesellette.trailmaster.core.model.ResupplyTown
import com.jamesellette.trailmaster.core.model.PoiCategory
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.clickable
import com.jamesellette.trailmaster.feature.map.ElevationProfileCard
import com.jamesellette.trailmaster.feature.map.LoadedProfile
import com.jamesellette.trailmaster.feature.map.ProfileState
import com.jamesellette.trailmaster.feature.map.PROFILE_CHART_TAG
import com.jamesellette.trailmaster.feature.map.ExportSheet
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.RouteStage
import com.jamesellette.trailmaster.core.model.UnitSystem
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import com.jamesellette.trailmaster.feature.map.RoutePreviewMap
import java.text.NumberFormat
import kotlin.math.roundToInt
import com.jamesellette.trailmaster.feature.map.R as MapR

const val ROUTE_SCREEN_TAG = "screen:route"
const val ROUTE_REVERSE_TAG = "route:reverse"
const val ROUTE_PROFILE_TITLE_TAG = "route:profile:title"
const val ROUTE_PROGRESS_TAG = "route:progress"

fun routeStageTag(number: Int) = "route:stage:$number"

/** What a stage's buttons ask the app to do. */
data class StageFlyover(val routeId: String, val fromMeters: Double, val toMeters: Double, val reversed: Boolean, val focus: GeoPoint)

/**
 * A long-distance route: its line, length and climb, the whole walk's profile, and its stages
 * (the sections to start with), which can be split, joined and walked either way.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LongDistanceScreen(
    onBack: () -> Unit,
    onOpenTrail: (String) -> Unit,
    onFlyover: (StageFlyover) -> Unit,
    /** The stage's corridor is in the offline draft: open the download screen. */
    onDownload: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: LongDistanceViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val title = (state as? LongDistanceState.Loaded)?.plan?.route?.name.orEmpty()
    Scaffold(
        modifier = modifier.testTag(ROUTE_SCREEN_TAG),
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(MapR.drawable.ic_arrow_back), contentDescription = stringResource(R.string.trail_back))
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (val s = state) {
                LongDistanceState.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                LongDistanceState.Missing -> Text(
                    stringResource(R.string.route_missing),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.align(Alignment.Center).padding(Spacing.xl),
                )
                is LongDistanceState.Loaded -> RoutePage(s.plan, viewModel, onOpenTrail, onFlyover, onDownload)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RoutePage(
    plan: RoutePlanState,
    viewModel: LongDistanceViewModel,
    onOpenTrail: (String) -> Unit,
    onFlyover: (StageFlyover) -> Unit,
    onDownload: () -> Unit,
) {
    val route = plan.route
    val units = TrailTheme.units
    val layers by viewModel.layers.collectAsStateWithLifecycle()
    val selected by viewModel.selectedStage.collectAsStateWithLifecycle()
    val stageWater by viewModel.stageWater.collectAsStateWithLifecycle()
    val installed by viewModel.installedSectionTrails.collectAsStateWithLifecycle(emptySet())
    val walkedProgress by viewModel.progress.collectAsStateWithLifecycle()
    var cursor by remember(plan, selected) { mutableStateOf<GeoPoint?>(null) }
    var exportStage by remember { mutableStateOf<RouteStage?>(null) }
    exportStage?.let { s ->
        val name = s.sectionName?.let { "${route.name}: $it" } ?: "${route.name}: stage ${s.number}"
        ExportSheet(title = name, onDismiss = { exportStage = null }) { format -> viewModel.export(plan, s, name, format) }
    }
    val stage = selected?.let { plan.stages.getOrNull(it - 1) }
    val line = remember(route) { route.sections.flatMap { it.geometry } }
    val stageLine = remember(plan, stage) { stage?.let { viewModel.stageLine(plan, it) } }
    val focus = stageLine?.let { BoundingBox.of(it) } ?: route.bounds
    val walkLine = if (plan.plan.reversed) line.asReversed() else line
    val waterRoute = remember(route, plan.plan.reversed) {
        val parts = route.sections.map { com.jamesellette.trailmaster.core.model.WaterRoutePart(it.geometry, it.lengthMeters) }
        com.jamesellette.trailmaster.core.model.WaterRoute(parts).let { if (plan.plan.reversed) it.reversed() else it }
    }
    val waterStages = plan.stages.map { s ->
        com.jamesellette.trailmaster.core.model.WaterStage(s.sectionName ?: stringResource(R.string.route_stage_title, s.number), s.fromMeters, s.toMeters)
    }
    // Trail miles show only once calibrated to landmark miles: evenly stretched ones can be ~30 mi off
    // guidebook miles (Session 17C), so until then stages show distance walked.
    val miles = route.miles?.takeIf { !it.approximate }
    var shownAlternate by remember(route) { mutableStateOf<Int?>(null) }
    // Along the route (its own direction) for a distance along the walk, and back.
    fun forwardOf(walked: Double) = if (plan.plan.reversed) route.lengthMeters - walked else walked
    // Shows trail mile [mile] on the map and picks the stage it's in.
    fun goToMile(mile: Double) {
        val m = miles ?: return
        val forward = m.metersAt(mile).coerceIn(0.0, route.lengthMeters)
        cursor = route.profile.at(forward)?.point
        val walked = forwardOf(forward)
        plan.stages.firstOrNull { walked >= it.fromMeters && walked <= it.toMeters }?.let { viewModel.select(it.number) }
    }
    LaunchedEffect(route.id) { viewModel.startMile?.let { goToMile(it) } }
    // Towns and alternates within the picked stage, or all of them.
    val (rangeFrom, rangeTo) = stage?.let { s -> listOf(forwardOf(s.fromMeters), forwardOf(s.toMeters)).sorted().let { it[0] to it[1] } } ?: (0.0 to route.lengthMeters)
    val towns = route.towns.filter { it.alongMeters in rangeFrom..rangeTo }.let { if (plan.plan.reversed) it.asReversed() else it }
    val alternates = route.alternates.filter { it.toMeters >= rangeFrom && it.fromMeters <= rangeTo }

    LazyColumn(Modifier.fillMaxSize()) {
        item {
            RoutePreviewMap(
                line = line,
                // A picked alternate (Session 17C) takes the map's focus, with a little of the route either side.
                focus = shownAlternate?.let { i -> route.alternates.getOrNull(i) }?.let { alt -> BoundingBox.of(alt.geometry) } ?: focus,
                focusEnds = (stageLine ?: walkLine).takeIf { it.size >= 2 }?.let { it.first() to it.last() },
                cursor = cursor,
                layers = layers,
                modifier = Modifier.fillMaxWidth().height(240.dp),
                extraLines = route.alternates.mapIndexed { i, a -> a.geometry to if (i == shownAlternate) SHOWN_ALTERNATE_COLOR else ALTERNATE_COLOR },
                extraMarkers = towns.map { it.point to TOWN_COLOR },
            )
        }
        item {
            Column(Modifier.padding(horizontal = Spacing.l, vertical = Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text(route.name, style = MaterialTheme.typography.headlineSmall)
                route.officialName?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    stringResource(R.string.route_summary, units.distance(route.lengthMeters).toString(), units.elevation(route.ascentMeters).toString()),
                    style = MaterialTheme.typography.titleMedium,
                )
                route.agencyMatch?.let {
                    Text(
                        stringResource(R.string.route_agency, (it * 100).roundToInt()),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
                    Text(
                        stringResource(routeDirectionLabel(walkLine, plan.plan.reversed)),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    FilledTonalButton(onClick = viewModel::reverse, modifier = Modifier.testTag(ROUTE_REVERSE_TAG)) {
                        Text(stringResource(R.string.route_reverse))
                    }
                }
                walkedProgress?.takeIf { it.walkedMeters > 0.0 }?.let { p ->
                    Column(Modifier.testTag(ROUTE_PROGRESS_TAG), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                        Text(
                            stringResource(R.string.route_progress, (p.share * 100).roundToInt(), route.name),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        androidx.compose.material3.LinearProgressIndicator(progress = { p.share.toFloat() }, modifier = Modifier.fillMaxWidth())
                        Text(
                            stringResource(R.string.route_progress_sections, p.partsDone, p.parts, units.distance(p.walkedMeters).toString()),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (miles != null) GoToMile(approximate = miles.approximate, credit = miles.credit, onGo = ::goToMile)
                // Session D06: the opening of the route's Wikipedia article, with the article and licence.
                route.wikipedia?.let { com.jamesellette.trailmaster.core.ui.component.WikiSummaryBlock(it) }
            }
        }
        item {
            Section(
                if (stage != null) stringResource(R.string.route_profile_stage, stage.number) else stringResource(R.string.trail_profile),
            ) {
                Column(Modifier.testTag(ROUTE_PROFILE_TITLE_TAG)) {
                    if (stage != null) {
                        TextButton(onClick = { viewModel.select(null) }) { Text(stringResource(R.string.route_whole)) }
                    }
                    // The whole route's climb is in the header (measured every 25 m); a stage shows its own.
                    LoadedProfile(
                        profile = stage?.profile ?: plan.walk,
                        climb = stage?.let { it.ascentMeters to it.descentMeters },
                        onCursor = { point ->
                            // The profile's distances are along the walk (from the stage's start, if one is picked).
                            cursor = point?.let {
                                val walked = (stage?.fromMeters ?: 0.0) + it.distanceMeters
                                val forward = if (plan.plan.reversed) route.lengthMeters - walked else walked
                                route.profile.at(forward)?.point
                            }
                        },
                    )
                }
            }
        }
        item {
            com.jamesellette.trailmaster.feature.map.WaterIntelligenceCard(
                route = waterRoute,
                profile = plan.walk,
                stages = waterStages,
                modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.xs),
            )
        }
        item {
            Section(stringResource(R.string.route_stages)) {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    Text(pluralStringResource(R.plurals.route_stage_count, plan.stages.size, plan.stages.size), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.route_stages_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (plan.plan.cuts != null) {
                        TextButton(onClick = viewModel::resetStages) { Text(stringResource(R.string.route_stages_reset)) }
                    }
                }
            }
        }
        itemsIndexed(plan.stages, key = { _, s -> "${plan.plan.reversed}:${s.fromMeters}" }) { i, s ->
            val sectionTrail = s.sectionName?.let { name -> route.sections.firstOrNull { it.name == name }?.trailId }
            StageCard(
                trailMiles = miles?.let { m -> m.mileAt(forwardOf(s.fromMeters)) to m.mileAt(forwardOf(s.toMeters)) },
                approximateMiles = miles?.approximate ?: true,
                stage = s,
                selected = selected == s.number,
                isLast = i == plan.stages.lastIndex,
                units = units.unitSystem,
                canOpenSection = sectionTrail != null && sectionTrail in installed,
                onSelect = { viewModel.select(if (selected == s.number) null else s.number) },
                onSplit = { viewModel.splitInHalf(s.number) },
                onMerge = { viewModel.mergeWithNext(s.number) },
                onFlyover = {
                    val (from, to) = viewModel.forward(plan, s)
                    val mid = route.profile.at((from + to) / 2)?.point ?: route.bounds.center
                    onFlyover(StageFlyover(route.id, from, to, plan.plan.reversed, mid))
                },
                onDownload = {
                    val name = s.sectionName?.let { "${route.name}: $it" } ?: "${route.name}: stage ${s.number}"
                    if (viewModel.prepareDownload(plan, s, name)) onDownload()
                },
                onOpenSection = { sectionTrail?.let(onOpenTrail) },
                onExport = { exportStage = s },
                water = if (selected == s.number) stageWater else emptyList(),
            )
        }
        if (route.towns.isNotEmpty()) {
            item {
                Section(stage?.let { stringResource(R.string.route_towns_stage, it.number) } ?: stringResource(R.string.route_towns)) {
                    Text(stringResource(R.string.route_towns_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            items(towns, key = { "town:${it.id}" }) { town ->
                TownRow(town, miles, walkedMeters = forwardOf(town.alongMeters), onClick = { cursor = town.point })
            }
        }
        if (alternates.isNotEmpty()) {
            item { Section(stringResource(R.string.route_alternates)) {} }
            itemsIndexed(alternates, key = { _, a -> "alt:${a.trailId}" }) { _, alt ->
                val index = route.alternates.indexOf(alt)
                AlternateRow(alt, miles, shown = shownAlternate == index, onClick = {
                    shownAlternate = if (shownAlternate == index) null else index
                    cursor = alt.geometry.getOrNull(alt.geometry.size / 2)
                })
            }
        }
        item {
            Text(
                stringResource(R.string.route_credit),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(Spacing.l),
            )
        }
        item { Spacer(Spacing.xxl) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StageCard(
    trailMiles: Pair<Double, Double>?,
    approximateMiles: Boolean,
    stage: RouteStage,
    selected: Boolean,
    isLast: Boolean,
    units: UnitSystem,
    canOpenSection: Boolean,
    onSelect: () -> Unit,
    onSplit: () -> Unit,
    onMerge: () -> Unit,
    onFlyover: () -> Unit,
    onDownload: () -> Unit,
    onOpenSection: () -> Unit,
    onExport: () -> Unit,
    water: List<com.jamesellette.trailmaster.core.model.WaterNear> = emptyList(),
) {
    val formatter = TrailTheme.units
    val perUnit = if (units == UnitSystem.IMPERIAL) 1609.344 else 1000.0
    val number = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1; minimumFractionDigits = 1 }
    Card(
        onClick = onSelect,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.l, vertical = Spacing.xs)
            .testTag(routeStageTag(stage.number)),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(Modifier.padding(Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text(
                stage.sectionName?.let { stringResource(R.string.route_stage_title_named, stage.number, it) }
                    ?: stringResource(R.string.route_stage_title, stage.number),
                style = MaterialTheme.typography.titleMedium,
            )
            // The route's own trail miles when the routes file has them (Session 17C), else distance walked.
            Text(
                trailMiles?.let { (a, b) ->
                    stringResource(if (approximateMiles) R.string.route_stage_trail_miles_approx else R.string.route_stage_trail_miles, number.format(a), number.format(b))
                } ?: stringResource(
                    if (units == UnitSystem.IMPERIAL) R.string.route_stage_range else R.string.route_stage_range_km,
                    number.format(stage.fromMeters / perUnit),
                    number.format(stage.toMeters / perUnit),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                stringResource(
                    R.string.route_stage_stats,
                    formatter.distance(stage.lengthMeters).toString(),
                    formatter.elevation(stage.ascentMeters).toString(),
                    formatter.elevation(stage.descentMeters).toString(),
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            // Session 23F: what hikers saw at the water on this stage.
            if (selected && water.isNotEmpty()) {
                Text(stringResource(R.string.route_stage_water), style = MaterialTheme.typography.titleSmall)
                water.take(8).forEach { w ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        Text(
                            stringResource(R.string.route_stage_water_row, w.poi.name.ifBlank { stringResource(w.poi.category.label) }, formatter.distance(w.alongMeters).toString()),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        com.jamesellette.trailmaster.feature.map.WaterBadge(w.report)
                    }
                }
            }
            if (selected) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    AssistChip(onClick = onSplit, label = { Text(stringResource(R.string.route_stage_split)) })
                    if (!isLast) AssistChip(onClick = onMerge, label = { Text(stringResource(R.string.route_stage_merge)) })
                    AssistChip(onClick = onFlyover, label = { Text(stringResource(R.string.route_stage_flyover)) })
                    AssistChip(onClick = onDownload, label = { Text(stringResource(R.string.route_stage_download)) })
                    AssistChip(onClick = onExport, label = { Text(stringResource(R.string.trail_export)) })
                    if (canOpenSection) AssistChip(onClick = onOpenSection, label = { Text(stringResource(R.string.route_stage_open_section)) })
                }
            }
        }
    }
}

/** Alternates on the route's map, and the one picked from the list (Session 17C). */
private const val ALTERNATE_COLOR = "#7B1FA2"
private const val SHOWN_ALTERNATE_COLOR = "#FF6D00"
private const val TOWN_COLOR = "#1565C0"
const val GO_TO_MILE_TAG = "route:go-to-mile"
const val MILES_CREDIT_TAG = "route:miles-credit"

/** "Go to mile": a trail mile from a guidebook or water report, shown on the map. */
@Composable
private fun GoToMile(approximate: Boolean, credit: String?, onGo: (Double) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        OutlinedTextField(
            value = text,
            onValueChange = { v -> text = v.filter { it.isDigit() || it == '.' }.take(7) },
            label = { Text(stringResource(R.string.route_go_to_mile)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.weight(1f).testTag(GO_TO_MILE_TAG),
        )
        TextButton(onClick = { text.toDoubleOrNull()?.let(onGo) }, enabled = text.toDoubleOrNull() != null) { Text(stringResource(R.string.route_go)) }
    }
    if (approximate) {
        Text(stringResource(R.string.route_miles_approx), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    // The landmark miles' source, which their licence asks us to credit (the PCTA's, CC BY 4.0).
    credit?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag(MILES_CREDIT_TAG)) }
}

/** A resupply town: its trail mile, how far off trail, and the services there. */
@Composable
private fun TownRow(town: ResupplyTown, miles: TrailMiles?, walkedMeters: Double, onClick: () -> Unit) {
    val units = TrailTheme.units
    Column(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = Spacing.l, vertical = Spacing.s),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        val mile = miles?.let { mileText(it.mileAt(town.alongMeters)) }
        Text(
            mile?.let { stringResource(if (miles.approximate) R.string.route_town_title_approx else R.string.route_town_title, it, town.name) }
                ?: stringResource(R.string.route_town_title_walked, units.distance(walkedMeters).toString(), town.name),
            style = MaterialTheme.typography.titleSmall,
        )
        Text(
            stringResource(R.string.route_town_off, units.distance(town.offMeters).toString()),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val labels = town.services.map { serviceLabel(it.category) }
        Text(
            town.services.mapIndexed { i, s -> labels[i] + " " + units.distance(s.metersFromTown).toString() }.joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
        )
        (town.services + town.extraServices).forEach { service ->
            if (service.details.keys.any { it in setOf("opening_hours", "showers", "shower", "laundry") }) {
                Text(service.name.ifBlank { serviceLabel(service.category) }, style = MaterialTheme.typography.titleSmall)
                if (service in town.extraServices) {
                    Text(units.distance(service.metersFromTown).toString(), style = MaterialTheme.typography.bodySmall)
                }
                com.jamesellette.trailmaster.feature.map.ShopDetails(service.details)
            } else if (service in town.extraServices) {
                Text(service.name.ifBlank { serviceLabel(service.category) } + " · " + units.distance(service.metersFromTown), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun serviceLabel(category: PoiCategory): String = stringResource(category.label)

/** An alternate line: its name, length and where it leaves and rejoins the route. */
@Composable
private fun AlternateRow(alt: RouteAlternate, miles: TrailMiles?, shown: Boolean, onClick: () -> Unit) {
    val units = TrailTheme.units
    Column(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = Spacing.l, vertical = Spacing.s),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Text(alt.name, style = MaterialTheme.typography.titleSmall, color = if (shown) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
        Text(
            miles?.let { m -> stringResource(R.string.route_alternate_where, units.distance(alt.lengthMeters).toString(), mileText(m.mileAt(alt.fromMeters)), mileText(m.mileAt(alt.toMeters))) }
                ?: units.distance(alt.lengthMeters).toString(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
