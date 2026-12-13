/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.planner

import com.jamesellette.trailmaster.core.data.routing.LoopGenerator
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.RouteStats
import com.jamesellette.trailmaster.core.model.UnitSystem
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import com.jamesellette.trailmaster.feature.map.LinesPreviewMap
import com.jamesellette.trailmaster.feature.map.ProOnlyCard
import com.jamesellette.trailmaster.feature.map.ProfileState
import com.jamesellette.trailmaster.feature.map.RouteStatsSection
import com.jamesellette.trailmaster.feature.map.label
import kotlin.math.roundToInt
import com.jamesellette.trailmaster.feature.map.R as MapR

const val GENERATE_HIKE_TAG = "screen:generate-hike"
const val LOOP_SLIDER_TAG = "generate:slider"
const val LOOP_ANOTHER_TAG = "generate:another"
const val LOOP_SAVE_TAG = "generate:save"
const val LOOP_SUMMARY_TAG = "generate:summary"
const val LOOP_LIMIT_TAG = "generate:limit"
fun loopActivityTag(a: LoopActivity) = "generate:activity:${a.name}"

/** Metres in a mile and a kilometre, for the slider's steps. */
private const val MILE = 1609.344
private const val KM = 1000.0

/** "Generate a Hike" (Session 17B): a loop of the length on the slider, from the start. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GenerateHikeScreen(
    onBack: () -> Unit,
    onSaved: (Long) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: GenerateHikeViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val pace by viewModel.pace.collectAsStateWithLifecycle()
    val layers by viewModel.layers.collectAsStateWithLifecycle()
    val units = TrailTheme.units
    val metric = units.unitSystem == UnitSystem.METRIC
    val step = if (metric) KM else MILE
    val (lo, hi) = if (metric) 2f to 40f else 1f to 25f
    var cursor by remember { mutableStateOf<GeoPoint?>(null) }
    var steepness by remember { mutableStateOf(false) }

    LaunchedEffect(state.saved) {
        state.saved?.let {
            viewModel.consumeSaved()
            onSaved(it)
        }
    }

    Scaffold(
        modifier = modifier.testTag(GENERATE_HIKE_TAG),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.generate_title)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(painterResource(MapR.drawable.ic_arrow_back), contentDescription = stringResource(R.string.library_back)) } },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState())) {
            val loop = state.loop
            val start = state.start
            Box {
                val runs = (state.profile as? ProfileState.Loaded)?.takeIf { steepness }?.let { RouteStats.steepness(it.profile) }
                LinesPreviewMap(
                    lines = listOfNotNull(loop?.draft?.line),
                    points = listOfNotNull(start),
                    layers = layers,
                    cursor = cursor,
                    colored = runs?.map { it.points to it.steepness.color },
                    modifier = Modifier.fillMaxWidth().height(300.dp),
                )
                if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.BottomCenter))
            }
            Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                if (state.noStart) {
                    Text(stringResource(R.string.generate_no_start), style = MaterialTheme.typography.bodyLarge)
                    return@Column
                }
                if (state.limitReached && loop == null) {
                    ProOnlyCard(stringResource(R.string.generate_title), stringResource(R.string.generate_limit_pro), Modifier.testTag(LOOP_LIMIT_TAG))
                    return@Column
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    listOf(LoopActivity.HIKING to R.string.generate_hiking, LoopActivity.WALKING to R.string.generate_walking).forEach { (a, label) ->
                        FilterChip(selected = state.activity == a, onClick = { viewModel.setActivity(a) }, label = { Text(stringResource(label)) }, modifier = Modifier.testTag(loopActivityTag(a)))
                    }
                }
                // The slider counts in miles or kilometres, in steps of a half.
                var value by remember(state.lengthMeters, metric) { mutableFloatStateOf((state.lengthMeters / step).toFloat().coerceIn(lo, hi)) }
                Text(
                    stringResource(R.string.generate_length, units.distance(value * step).toString()),
                    style = MaterialTheme.typography.titleMedium,
                )
                Slider(
                    value = value,
                    onValueChange = { value = (it * 2).roundToInt() / 2f },
                    onValueChangeFinished = { viewModel.setLength(value * step.toDouble()) },
                    valueRange = lo..hi,
                    modifier = Modifier.testTag(LOOP_SLIDER_TAG),
                )
                Row(Modifier.fillMaxWidth()) {
                    Text(
                        stringResource(R.string.generate_end, units.distance(lo * step).toString(), units.duration(RouteStats.movingTime(lo * step, pace).seconds)),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f),
                    )
                    Text(
                        stringResource(R.string.generate_end, units.distance(hi * step).toString(), units.duration(RouteStats.movingTime(hi * step, pace).seconds)),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                when {
                    state.missing != null && state.offline -> Text(stringResource(R.string.generate_missing_offline), color = MaterialTheme.colorScheme.error)
                    state.missing != null && !state.failed -> Text(stringResource(R.string.generate_downloading))
                    state.failed -> {
                        Text(stringResource(R.string.generate_failed), color = MaterialTheme.colorScheme.error)
                        OutlinedButton(onClick = viewModel::retry) { Text(stringResource(R.string.generate_retry)) }
                    }
                }
                if (state.busy) {
                    // The loop below (if any) is the last one: say plainly a new one is on its way.
                    Text(
                        stringResource(R.string.generate_building, units.distance(state.lengthMeters).toString()),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (loop != null) {
                    Text(
                        loop.trail?.let { t ->
                            if (t.id == LoopGenerator.TAPPED_PATH_ID) stringResource(R.string.generate_uses_path, units.distance(loop.trailMeters).toString())
                            else stringResource(R.string.generate_uses_trail, t.name, units.distance(loop.trailMeters).toString())
                        } ?: stringResource(R.string.generate_neighbourhood),
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (state.busy) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.testTag(LOOP_SUMMARY_TAG),
                    )
                    if (loop.retraced > 0.05) {
                        Text(
                            stringResource(R.string.generate_retraced, (loop.retraced * 100).roundToInt()),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        OutlinedButton(onClick = viewModel::tryAnother, enabled = !state.busy, modifier = Modifier.testTag(LOOP_ANOTHER_TAG)) { Text(stringResource(R.string.generate_another)) }
                        val name = loop.trail?.takeIf { it.id != LoopGenerator.TAPPED_PATH_ID }
                            ?.let { stringResource(R.string.generate_name_trail, it.name, units.distance(loop.lengthMeters).toString()) }
                            ?: stringResource(R.string.generate_name, units.distance(loop.lengthMeters).toString())
                        Button(onClick = { viewModel.save(name) }, enabled = !state.busy, modifier = Modifier.testTag(LOOP_SAVE_TAG)) { Text(stringResource(R.string.generate_save)) }
                    }
                    Text(stringResource(R.string.generate_save_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    state.freeLeft?.let { left ->
                        Text(
                            pluralStringResource(R.plurals.generate_free_left, left, left, GenerateLimit.FREE_PER_MONTH),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    RouteStatsSection(
                        lengthMeters = loop.lengthMeters,
                        profile = state.profile,
                        pace = pace,
                        onPace = viewModel::setPace,
                        steepnessOn = steepness,
                        onSteepness = { steepness = it },
                        onCursor = { cursor = it?.point },
                        onRetry = viewModel::retry,
                    )
                    Text(stringResource(R.string.generate_pois), style = MaterialTheme.typography.titleSmall)
                    if (state.pois.isEmpty()) {
                        Text(stringResource(R.string.generate_pois_none), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    state.pois.take(30).forEach { (poi, at) ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                            Text(units.distance(at).toString(), style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(0.3f))
                            Text(
                                poi.name.ifBlank { stringResource(poi.category.label) } + if (poi.name.isNotBlank()) " · " + stringResource(poi.category.label) else "",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(0.7f),
                            )
                        }
                    }
                }
            }
        }
    }
}
