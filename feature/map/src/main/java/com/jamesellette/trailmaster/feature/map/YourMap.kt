/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.navigation.LastPosition
import com.jamesellette.trailmaster.core.data.repository.EntitlementRepository
import com.jamesellette.trailmaster.core.data.repository.RecordingRepository
import com.jamesellette.trailmaster.core.data.repository.TrailRepository
import com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository
import com.jamesellette.trailmaster.core.data.story.HikeLine
import com.jamesellette.trailmaster.core.data.story.RegionProgress
import com.jamesellette.trailmaster.core.data.story.TrailProgressRepository
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.HikeTotals
import com.jamesellette.trailmaster.core.model.LayerSelection
import com.jamesellette.trailmaster.core.model.MapLayers
import com.jamesellette.trailmaster.core.model.NotYetHiked
import com.jamesellette.trailmaster.core.model.SavedList
import com.jamesellette.trailmaster.core.model.Trail
import com.jamesellette.trailmaster.core.model.TrailProgress
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

const val YOUR_MAP_TAG = "screen:your-map"
const val YOUR_MAP_BEEN_TAG = "your-map:been"
const val YOUR_MAP_NOT_YET_TAG = "your-map:not-yet"

enum class YourMapMode { BEEN, NOT_YET }

/** Your map's heat layers as GeoJSON, and the box around every hike. */
data class HeatData(val points: String, val lines: String, val box: BoundingBox?)

/** Trails near the hiker never walked, nearest first; [from] is where "near" was measured. */
data class NotYetState(val from: GeoPoint?, val trails: List<Pair<Trail, Double>>, val loading: Boolean = false)

/**
 * Your map (Session 23G): every hike as a heatmap with the trails done, the lifetime totals, and the trails
 * nearby not hiked yet. Built on the phone from the hiker's own recordings; it works offline and never leaves
 * the phone (unless the hiker backs up their hikes).
 */
@HiltViewModel
class YourMapViewModel @Inject constructor(
    private val progress: TrailProgressRepository,
    recordings: RecordingRepository,
    private val trails: TrailRepository,
    private val lastPosition: LastPosition,
    preferences: UserPreferencesRepository,
    entitlements: EntitlementRepository,
) : ViewModel() {
    val mode = MutableStateFlow(YourMapMode.BEEN)

    /** Every hike as the heatmap's points and lines (GeoJSON), and the box around them; null while loading. */
    private val _heat = MutableStateFlow<HeatData?>(null)
    val heat: StateFlow<HeatData?> = _heat.asStateFlow()

    val totals: StateFlow<HikeTotals> = recordings.observeRecordings().map { HikeTotals.of(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HikeTotals())

    val allProgress: StateFlow<Map<String, TrailProgress>> = progress.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val regions: StateFlow<List<RegionProgress>> = progress.observeRegions().map { list -> list.filter { it.total > 0 } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** The Done list (Session 12A): trails finished by a hike, and any marked done by hand. */
    val done: StateFlow<List<Trail>> = trails.observeSavedTrails(SavedList.DONE)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _notYet = MutableStateFlow(NotYetState(null, emptyList(), loading = true))
    val notYet: StateFlow<NotYetState> = _notYet.asStateFlow()

    val layers: StateFlow<LayerSelection?> = combine(preferences.preferences, entitlements.tier) { prefs, tier ->
        prefs.mapLayers.allowedFor(tier)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        viewModelScope.launch {
            // Hikes not counted yet (imported, or finished just now) first, so the numbers are current.
            runCatching { progress.countNew() }
            val lines = runCatching { progress.allHikeLines() }.getOrDefault(emptyList())
            _heat.value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                val (points, segs) = heatGeoJson(lines)
                HeatData(points, segs, BoundingBox.of(lines.flatMap { l -> l.segments.flatten() }))
            }
        }
        viewModelScope.launch { findNotYet(null) }
    }

    /** Trails within reach of [around] (or the hiker's last position) never hiked. */
    fun findNotYet(around: GeoPoint?) {
        viewModelScope.launch {
            _notYet.value = _notYet.value.copy(loading = true)
            val from = around ?: runCatching { lastPosition.latest()?.point }.getOrNull()
            if (from == null) {
                _notYet.value = NotYetState(null, emptyList())
                return@launch
            }
            val d = NotYetHiked.NEAR_METERS / 111_000.0
            val box = BoundingBox(from.latitude - d, from.longitude - d * 1.4, from.latitude + d, from.longitude + d * 1.4)
            val nearby = runCatching { trails.trailsInArea(box, limit = 3_000).first() }.getOrDefault(emptyList())
            val progressNow = runCatching { progress.observeAll().first() }.getOrDefault(emptyMap())
            _notYet.value = NotYetState(from, NotYetHiked.of(nearby, progressNow, from))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun YourMapScreen(onBack: () -> Unit, onOpenTrail: (String) -> Unit, viewModel: YourMapViewModel = hiltViewModel()) {
    val mode by viewModel.mode.collectAsStateWithLifecycle()
    val heat by viewModel.heat.collectAsStateWithLifecycle()
    val totals by viewModel.totals.collectAsStateWithLifecycle()
    val regions by viewModel.regions.collectAsStateWithLifecycle()
    val done by viewModel.done.collectAsStateWithLifecycle()
    val notYet by viewModel.notYet.collectAsStateWithLifecycle()
    val layers by viewModel.layers.collectAsStateWithLifecycle()
    val units = TrailTheme.units
    Scaffold(
        modifier = Modifier.testTag(YOUR_MAP_TAG),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.your_map_title)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.your_map_back)) } },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Spacing.l, vertical = Spacing.s), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                FilterChip(mode == YourMapMode.BEEN, onClick = { viewModel.mode.value = YourMapMode.BEEN }, label = { Text(stringResource(R.string.your_map_been)) }, modifier = Modifier.testTag(YOUR_MAP_BEEN_TAG))
                FilterChip(mode == YourMapMode.NOT_YET, onClick = { viewModel.mode.value = YourMapMode.NOT_YET }, label = { Text(stringResource(R.string.your_map_not_yet)) }, modifier = Modifier.testTag(YOUR_MAP_NOT_YET_TAG))
            }
            Box(Modifier.fillMaxWidth().weight(1f)) {
                YourMapView(
                    heat = heat,
                    trails = if (mode == YourMapMode.BEEN) done.map { it to DONE_COLOR } else notYet.trails.map { it.first to NOT_YET_COLOR },
                    here = notYet.from.takeIf { mode == YourMapMode.NOT_YET },
                    layers = layers,
                    onOpenTrail = onOpenTrail,
                    modifier = Modifier.fillMaxSize(),
                )
                if (heat == null) CircularProgressIndicator(Modifier.align(Alignment.Center))
            }
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(Spacing.l),
                verticalArrangement = Arrangement.spacedBy(Spacing.s),
            ) {
                if (mode == YourMapMode.BEEN) {
                    item {
                        Text(stringResource(R.string.your_map_lifetime), style = MaterialTheme.typography.titleMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s), modifier = Modifier.padding(top = Spacing.s)) {
                            Figure(stringResource(R.string.your_map_hikes), "${totals.hikes}")
                            Figure(stringResource(R.string.your_map_distance), units.distance(totals.distanceMeters).toString())
                            Figure(stringResource(R.string.your_map_climb), units.elevation(totals.climbMeters).toString())
                            Figure(stringResource(R.string.your_map_time), units.duration(totals.movingMillis / 1000))
                            Figure(stringResource(R.string.your_map_trails_done), "${done.size}")
                        }
                    }
                    if (regions.isNotEmpty()) {
                        item { Text(stringResource(R.string.your_map_by_area), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = Spacing.m)) }
                        items(regions, key = { it.code }) { r ->
                            Text(stringResource(R.string.your_map_area_row, r.name, r.done, r.total), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    item {
                        Text(stringResource(R.string.your_map_private), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = Spacing.m))
                    }
                } else {
                    when {
                        notYet.loading -> item { CircularProgressIndicator() }
                        notYet.from == null -> item { Text(stringResource(R.string.your_map_no_position)) }
                        notYet.trails.isEmpty() -> item { Text(stringResource(R.string.your_map_none_left)) }
                        else -> {
                            item { Text(stringResource(R.string.your_map_not_yet_intro, units.distance(NotYetHiked.NEAR_METERS).toString()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            items(notYet.trails, key = { it.first.id }) { (trail, meters) ->
                                Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { onOpenTrail(trail.id) }.padding(vertical = Spacing.xs)) {
                                    Text(trail.name.ifBlank { stringResource(R.string.your_map_unnamed) }, style = MaterialTheme.typography.bodyLarge)
                                    Text(
                                        stringResource(R.string.your_map_trail_row, units.distance(meters).toString(), units.distance(trail.lengthMeters).toString()),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Figure(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium)
    }
}

private const val DONE_COLOR = "#2E7D32"
private const val NOT_YET_COLOR = "#FF6D00"

/** The map of Your map: the heatmap of every hike, [trails] in their colours (tap to open), and where [here] is. */
@Composable
private fun YourMapView(
    heat: HeatData?,
    trails: List<Pair<Trail, String>>,
    here: GeoPoint?,
    layers: LayerSelection?,
    onOpenTrail: (String) -> Unit,
    modifier: Modifier,
) {
    val controller = rememberTrailMapController()
    val style = controller.style
    val density = LocalDensity.current
    val appearance = TrailTheme.appearance
    val styleJson = MapStyle.json(
        backgroundColor = "#%06X".format(0xFFFFFF and MaterialTheme.colorScheme.surfaceContainer.toArgb()),
        casingColor = "#FFFFFF",
        units = TrailTheme.units.unitSystem,
        palette = OutdoorsPalette.of(appearance.dark, appearance.highContrast),
        heat = true,
    )
    val trailJson = remember(trails) { trailsGeoJson(trails) }
    val frame = remember(heat?.box, trails, here) {
        BoundingBox.of(trails.flatMap { it.first.geometry } + listOfNotNull(here)) ?: heat?.box
    }
    LaunchedEffect(layers, style) {
        val selection = layers ?: return@LaunchedEffect
        if (style != null) controller.applyLayers(selection.copy(overlayIds = selection.overlayIds - MapLayers.HISTORIC.id))
    }
    LaunchedEffect(heat, style) { if (style != null && heat != null) controller.setHeatGeoJson(heat.points, heat.lines) }
    LaunchedEffect(trailJson, style) { if (style != null) controller.setSelectedGeoJson(trailJson) }
    LaunchedEffect(here, style) {
        if (style != null) controller.setMarkersGeoJson(recordingMarkersGeoJson(emptyList(), here, "#1565C0"))
    }
    LaunchedEffect(frame, style) {
        val f = frame ?: return@LaunchedEffect
        if (style != null) controller.showBounds(f, with(density) { 32.dp.roundToPx() })
    }
    val slop = with(density) { 16.dp.toPx() }
    TrailMap(
        controller = controller,
        styleJson = styleJson,
        initialCamera = null,
        onCameraIdle = {},
        onTap = { p -> controller.trailAt(p, slop)?.let { id -> onOpenTrail(id); true } ?: false },
        modifier = modifier,
    )
}

/** Every hike as heat points, and as lines for close up. */
internal fun heatGeoJson(lines: List<HikeLine>): Pair<String, String> {
    val points = StringBuilder("""{"type":"FeatureCollection","features":[{"type":"Feature","properties":{},"geometry":{"type":"MultiPoint","coordinates":[""")
    var first = true
    for (l in lines) for (seg in l.segments) for (p in seg) {
        if (!first) points.append(',')
        first = false
        points.append('[').append(p.longitude).append(',').append(p.latitude).append(']')
    }
    points.append("]}}]}")
    val segs = StringBuilder("""{"type":"FeatureCollection","features":[{"type":"Feature","properties":{},"geometry":{"type":"MultiLineString","coordinates":[""")
    first = true
    for (l in lines) for (seg in l.segments) {
        if (seg.size < 2) continue
        if (!first) segs.append(',')
        first = false
        segs.append('[')
        seg.forEachIndexed { i, p -> if (i > 0) segs.append(','); segs.append('[').append(p.longitude).append(',').append(p.latitude).append(']') }
        segs.append(']')
    }
    segs.append("]}}]}")
    return points.toString() to segs.toString()
}

private fun trailsGeoJson(trails: List<Pair<Trail, String>>): String = buildString {
    append("""{"type":"FeatureCollection","features":[""")
    var first = true
    for ((t, color) in trails) {
        for (line in listOf(t.geometry) + t.branches) {
            if (line.size < 2) continue
            if (!first) append(',')
            first = false
            append("""{"type":"Feature","properties":{"id":""").append(jsonString(t.id)).append(""","color":""").append(jsonString(color))
            append("""},"geometry":{"type":"LineString","coordinates":[""")
            line.forEachIndexed { i, p -> if (i > 0) append(','); append('[').append(p.longitude).append(',').append(p.latitude).append(']') }
            append("]}}")
        }
    }
    append("]}")
}
