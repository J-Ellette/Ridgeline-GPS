/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.trails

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
    val installed by viewModel.installedSectionTrails.collectAsStateWithLifecycle(emptySet())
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
    val northbound = (walkLine.lastOrNull()?.latitude ?: 0.0) >= (walkLine.firstOrNull()?.latitude ?: 0.0)

    LazyColumn(Modifier.fillMaxSize()) {
        item {
            RoutePreviewMap(
                line = line,
                focus = focus,
                focusEnds = (stageLine ?: walkLine).takeIf { it.size >= 2 }?.let { it.first() to it.last() },
                cursor = cursor,
                layers = layers,
                modifier = Modifier.fillMaxWidth().height(240.dp),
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
                        stringResource(if (northbound) R.string.route_northbound else R.string.route_southbound),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    FilledTonalButton(onClick = viewModel::reverse, modifier = Modifier.testTag(ROUTE_REVERSE_TAG)) {
                        Text(stringResource(R.string.route_reverse))
                    }
                }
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
            )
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
            Text(
                stringResource(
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
