/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.historic

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.Confidence
import com.jamesellette.trailmaster.core.model.HistoricCategory
import com.jamesellette.trailmaster.core.model.HistoricJourney
import com.jamesellette.trailmaster.core.model.HistoricJourneys
import com.jamesellette.trailmaster.core.model.HistoricSection
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import com.jamesellette.trailmaster.feature.map.HistoricJourneyMap
import com.jamesellette.trailmaster.feature.map.HistoricMap

const val HISTORIC_SCREEN_TAG = "historic:list"
const val JOURNEY_SCREEN_TAG = "historic:journey"
const val JOURNEY_LOCKED_TAG = "historic:journey-locked"
const val WALK_BUTTON_TAG = "historic:walk"
const val JOURNEY_PROGRESS_TAG = "historic:progress"
const val JOURNEY_CLIMB_TAG = "historic:climb"
const val JOURNEY_MAP_BUTTON_TAG = "historic:open-map"
const val JOURNEY_THEN_TAG = "historic:then-and-now"
const val JOURNEY_HOW_TAG = "historic:how-they-did-it"
const val JOURNEY_LIVE_MAP_TAG = "historic:live-map"
const val JOURNEY_OLD_MAPS_TAG = "historic:old-maps"

private val HISTORIC_INK = Color(0xFF7B4B2A)

@StringRes
fun HistoricCategory.label(): Int = when (this) {
    HistoricCategory.JOHN_MUIR -> R.string.category_john_muir
    HistoricCategory.APPALACHIAN -> R.string.category_appalachian
    HistoricCategory.ROCKIES -> R.string.category_rockies
    HistoricCategory.CALIFORNIA -> R.string.category_california
    HistoricCategory.PACIFIC_NORTHWEST -> R.string.category_pacific_northwest
    HistoricCategory.SOUTHWEST -> R.string.category_southwest
    HistoricCategory.ALASKA -> R.string.category_alaska
    HistoricCategory.OVERLAND -> R.string.category_overland
    HistoricCategory.EXPLORATION -> R.string.category_exploration
    HistoricCategory.PLAINS -> R.string.category_plains
    HistoricCategory.SOUTH -> R.string.category_south
    HistoricCategory.HAWAII -> R.string.category_hawaii
    HistoricCategory.CAMPING -> R.string.category_camping
    HistoricCategory.ROUTES -> R.string.category_routes
    HistoricCategory.PERIODICALS -> R.string.category_periodicals
}

@StringRes
private fun TravelMethod.label(): Int = when (this) {
    TravelMethod.FOOT -> R.string.method_foot
    TravelMethod.HORSEBACK -> R.string.method_horseback
    TravelMethod.MULE -> R.string.method_mule
    TravelMethod.BOAT -> R.string.method_boat
    TravelMethod.WAGON -> R.string.method_wagon
    TravelMethod.SLED -> R.string.method_sled
}

@StringRes
private fun Confidence.label(): Int = when (this) {
    Confidence.VERIFIED -> R.string.confidence_tier_verified
    Confidence.HIGH -> R.string.confidence_tier_high
    Confidence.RECONSTRUCTED -> R.string.confidence_tier_reconstructed
    Confidence.APPROXIMATE -> R.string.confidence_tier_approximate
}

@Composable
private fun BackButton(onBack: () -> Unit) {
    IconButton(onClick = onBack) {
        Icon(painterResource(com.jamesellette.trailmaster.feature.map.R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.historic_back))
    }
}

/** The collection (Session 23C): journeys under the categories of `Historic_trails.md`, searchable and filtered by how they went. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoricScreen(onBack: () -> Unit, onOpenJourney: (String) -> Unit, viewModel: HistoricListViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    Scaffold(
        modifier = Modifier.testTag(HISTORIC_SCREEN_TAG),
        topBar = { TopAppBar(title = { Text(stringResource(R.string.historic_title)) }, navigationIcon = { BackButton(onBack) }) },
    ) { padding ->
        LazyColumn(
            Modifier.padding(padding).fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(Spacing.l),
            verticalArrangement = Arrangement.spacedBy(Spacing.s),
        ) {
            item { Text(stringResource(R.string.historic_intro), style = MaterialTheme.typography.bodyMedium) }
            item {
                OutlinedTextField(
                    value = state.query,
                    onValueChange = viewModel::setQuery,
                    label = { Text(stringResource(R.string.historic_search)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    FilterChip(selected = state.method == null, onClick = { viewModel.setMethod(null) }, label = { Text(stringResource(R.string.historic_all_methods)) })
                    state.methods.forEach { m ->
                        FilterChip(selected = state.method == m, onClick = { viewModel.setMethod(if (state.method == m) null else m) }, label = { Text(stringResource(m.label())) })
                    }
                }
            }
            when {
                state.loading -> item { CircularProgressIndicator(Modifier.padding(Spacing.l)) }
                state.all.isEmpty() -> item { Text(stringResource(R.string.historic_none)) }
                state.groups.isEmpty() -> item { Text(stringResource(R.string.historic_none_match)) }
            }
            state.groups.forEach { (category, journeys) ->
                item(key = "h-${category.name}") {
                    Text(
                        stringResource(category.label()),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(top = Spacing.m),
                    )
                }
                items(journeys, key = { "${category.name}-${it.id}" }) { j -> JourneyRow(j) { onOpenJourney(j.id) } }
            }
        }
    }
}

@Composable
private fun JourneyRow(journey: HistoricJourney, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column(Modifier.padding(Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text(
                if (journey.pro) stringResource(R.string.historic_pro_title, journey.title) else journey.title,
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                stringResource(R.string.historic_by, journey.book, journey.author, journey.published),
                style = MaterialTheme.typography.bodySmall,
                fontStyle = FontStyle.Italic,
            )
            Text(
                stringResource(R.string.historic_row_detail, journey.travelled, journey.method, TrailTheme.units.distance(journey.lengthMeters).toString()),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** A journey's page (Session 23C): its map, story stops, how sure the line is, its source and how to walk it today. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JourneyScreen(onBack: () -> Unit, onOpenRoute: (Long) -> Unit, viewModel: JourneyViewModel = hiltViewModel()) {
    val state by viewModel.journey.collectAsStateWithLifecycle()
    val journey = (state as? JourneyState.Loaded)?.journey
    val pro by viewModel.pro.collectAsStateWithLifecycle()
    // The live map (Session 23G) takes the whole screen; back returns to the page.
    var mapOpen by rememberSaveable { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(enabled = mapOpen) { mapOpen = false }
    Scaffold(
        modifier = Modifier.testTag(JOURNEY_SCREEN_TAG),
        topBar = {
            TopAppBar(
                title = { Text(journey?.title ?: stringResource(R.string.historic_title), maxLines = 1) },
                navigationIcon = { BackButton(if (mapOpen) ({ mapOpen = false }) else onBack) },
            )
        },
    ) { padding ->
        when (state) {
            JourneyState.Loading -> CircularProgressIndicator(Modifier.padding(padding).padding(Spacing.l))
            JourneyState.Missing -> Text(stringResource(R.string.historic_missing), Modifier.padding(padding).padding(Spacing.l))
            is JourneyState.Loaded -> if (journey!!.pro && !pro) {
                LockedJourneyPage(journey, Modifier.padding(padding))
            } else if (mapOpen) {
                JourneyLiveMap(journey!!, viewModel, Modifier.padding(padding))
            } else {
                JourneyPage(journey!!, viewModel, onOpenRoute, onOpenMap = { mapOpen = true }, Modifier.padding(padding))
            }
        }
    }
}

/** A Pro journey (Version 2) on a Free account: what it is, and that it comes with Pro. */
@Composable
private fun LockedJourneyPage(journey: HistoricJourney, modifier: Modifier) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Spacing.l).testTag(JOURNEY_LOCKED_TAG),
        verticalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        Text(
            stringResource(R.string.journey_facts, journey.travelled, journey.method, TrailTheme.units.distance(journey.lengthMeters).toString()),
            style = MaterialTheme.typography.labelLarge,
        )
        Text(
            stringResource(R.string.historic_by, journey.book, journey.author, journey.published),
            style = MaterialTheme.typography.bodySmall,
            fontStyle = FontStyle.Italic,
        )
        Text(journey.summary, style = MaterialTheme.typography.bodyMedium)
        com.jamesellette.trailmaster.feature.map.ProOnlyCard(
            title = journey.title,
            text = stringResource(R.string.journey_pro_text, journey.stops.size),
        )
    }
}

/** The journey on a map to pan and zoom, with the old topo maps to compare (Session 23G). */
@Composable
private fun JourneyLiveMap(journey: HistoricJourney, viewModel: JourneyViewModel, modifier: Modifier) {
    val layers by viewModel.layers.collectAsStateWithLifecycle()
    val sheets by viewModel.sheets.collectAsStateWithLifecycle()
    var compare by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(compare) { if (compare) viewModel.loadSheets() }
    val number = remember(journey) { journey.stops.withIndex().associate { (i, s) -> s.id to i + 1 } }
    val focus = remember(journey) { journey.bounds ?: BoundingBox.of(journey.line) ?: BoundingBox(24.5, -125.0, 49.5, -66.9) }
    androidx.compose.foundation.layout.Box(modifier.fillMaxSize()) {
        HistoricJourneyMap(
            segments = journey.mapLines(),
            stops = journey.stops.mapNotNull { s -> s.point?.let { it to number.getValue(s.id).toString() } },
            focus = focus,
            layers = layers,
            compare = compare,
            sheets = sheets,
            modifier = Modifier.fillMaxSize().testTag(JOURNEY_LIVE_MAP_TAG),
        )
        FilterChip(
            selected = compare,
            onClick = { compare = !compare },
            label = { Text(stringResource(R.string.journey_old_maps)) },
            colors = androidx.compose.material3.FilterChipDefaults.filterChipColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
            modifier = Modifier.align(Alignment.BottomCenter).padding(Spacing.l).testTag(JOURNEY_OLD_MAPS_TAG),
        )
    }
}

@Composable
private fun JourneyPage(journey: HistoricJourney, viewModel: JourneyViewModel, onOpenRoute: (Long) -> Unit, onOpenMap: () -> Unit, modifier: Modifier) {
    val layers by viewModel.layers.collectAsStateWithLifecycle()
    var cursor by remember { mutableStateOf<com.jamesellette.trailmaster.core.model.GeoPoint?>(null) }
    var sectionName by rememberSaveable { mutableStateOf<String?>(null) }
    var stopId by rememberSaveable { mutableStateOf<String?>(null) }
    val section = journey.sections.firstOrNull { it.name == sectionName }
    val segments = remember(journey, section) { if (section == null) journey.segments else HistoricJourneys.segments(journey, section) }
    val number = remember(journey) { journey.stops.withIndex().associate { (i, s) -> s.id to i + 1 } }
    val focus = remember(journey, segments) {
        BoundingBox.of(segments.flatMap { it.line }) ?: journey.bounds ?: BoundingBox(24.5, -125.0, 49.5, -66.9)
    }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
        HistoricMap(
            segments = journey.mapLines(),
            stops = journey.stops.mapNotNull { s -> s.point?.let { it to number.getValue(s.id).toString() } },
            focus = focus,
            layers = layers,
            highlight = cursor ?: stopId?.let(journey::stop)?.point,
            modifier = Modifier.fillMaxWidth().height(280.dp),
        )
        Column(Modifier.padding(horizontal = Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
            androidx.compose.material3.OutlinedButton(onClick = onOpenMap, modifier = Modifier.testTag(JOURNEY_MAP_BUTTON_TAG)) {
                Text(stringResource(R.string.journey_open_map))
            }
            Text(
                stringResource(R.string.journey_facts, journey.travelled, journey.method, TrailTheme.units.distance(journey.lengthMeters).toString()),
                style = MaterialTheme.typography.labelLarge,
            )
            Text(journey.categories.map { stringResource(it.label()) }.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = HISTORIC_INK)
            Text(journey.summary, style = MaterialTheme.typography.bodyMedium)
            if (journey.context.isNotBlank()) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                    Column(Modifier.padding(Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                        Text(stringResource(R.string.journey_context), style = MaterialTheme.typography.titleSmall)
                        Text(journey.context, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (journey.thenLines.isNotEmpty()) ThenAndNowCard(journey)
            if (journey.sections.isNotEmpty()) Sections(journey.sections, sectionName) { sectionName = it }
            ProgressCard(journey, viewModel)
            WalkTodayCard(journey, viewModel, onOpenRoute)
            ClimbCard(viewModel) { cursor = it }
            Heading(R.string.journey_stops)
            journey.stops.forEach { stop ->
                StopRow(
                    number = number.getValue(stop.id),
                    stop = stop,
                    selected = stop.id == stopId,
                    onClick = { if (stop.point != null) stopId = if (stopId == stop.id) null else stop.id },
                )
            }
            if (journey.how.isNotEmpty()) HowTheyDidItCard(journey)
            ConfidenceLegend(journey)
            SourceCard(journey)
            Text(stringResource(R.string.history_not_advice), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            androidx.compose.foundation.layout.Spacer(Modifier.height(Spacing.l))
        }
    }
}

/** How much of the journey this phone's hikes have walked (Session 23G). */
@Composable
private fun ProgressCard(journey: HistoricJourney, viewModel: JourneyViewModel) {
    val progress by viewModel.progress.collectAsStateWithLifecycle()
    val p = progress ?: return
    val units = TrailTheme.units
    Card(Modifier.fillMaxWidth().testTag(JOURNEY_PROGRESS_TAG), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text(stringResource(R.string.journey_progress_title), style = MaterialTheme.typography.titleMedium)
            if (p.whole.walkedMeters <= 0.0) {
                Text(stringResource(R.string.journey_progress_none), style = MaterialTheme.typography.bodyMedium)
            } else {
                Text(
                    stringResource(R.string.journey_progress_walked, units.distance(p.whole.walkedMeters).toString(), units.distance(p.whole.totalMeters).toString(), journey.title),
                    style = MaterialTheme.typography.bodyMedium,
                )
                androidx.compose.material3.LinearProgressIndicator(progress = { p.whole.share.toFloat() }, modifier = Modifier.fillMaxWidth())
                if (p.sections > 0) Text(stringResource(R.string.journey_progress_sections, p.sectionsDone, p.sections), style = MaterialTheme.typography.bodySmall)
            }
            Text(stringResource(R.string.journey_progress_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** The historic line's climb and elevation profile (Session 23G). */
@Composable
private fun ClimbCard(viewModel: JourneyViewModel, onCursor: (com.jamesellette.trailmaster.core.model.GeoPoint?) -> Unit) {
    val profile by viewModel.profile.collectAsStateWithLifecycle()
    Heading(R.string.journey_climb_title)
    Column(Modifier.fillMaxWidth().testTag(JOURNEY_CLIMB_TAG), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        when (val p = profile) {
            JourneyProfile.Loading -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                CircularProgressIndicator(Modifier.width(20.dp).height(20.dp), strokeWidth = 2.dp)
                Text(stringResource(R.string.journey_climb_loading), style = MaterialTheme.typography.bodySmall)
            }
            JourneyProfile.Unavailable -> {
                Text(stringResource(R.string.journey_climb_unavailable), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { viewModel.measureProfile() }) { Text(stringResource(R.string.journey_climb_retry)) }
            }
            is JourneyProfile.Loaded -> {
                com.jamesellette.trailmaster.feature.map.LoadedProfile(
                    profile = p.profile,
                    onCursor = { onCursor(it?.point) },
                    climb = if (p.climbCounted) p.profile.ascentMeters to p.profile.descentMeters else null,
                )
                if (!p.climbCounted) Text(stringResource(R.string.journey_climb_coarse), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(R.string.journey_climb_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun Heading(@StringRes text: Int) {
    Text(stringResource(text), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = Spacing.s))
}

@Composable
private fun Sections(sections: List<HistoricSection>, selected: String?, onSelect: (String?) -> Unit) {
    Heading(R.string.journey_sections)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        FilterChip(selected = selected == null, onClick = { onSelect(null) }, label = { Text(stringResource(R.string.journey_whole)) })
        sections.forEach { s -> FilterChip(selected = selected == s.name, onClick = { onSelect(s.name) }, label = { Text(s.name) }) }
    }
}

@Composable
private fun StopRow(number: Int, stop: com.jamesellette.trailmaster.core.model.StoryStop, selected: Boolean, onClick: () -> Unit) {
    val label = stringResource(R.string.journey_show_on_map, stop.name)
    Card(
        Modifier.fillMaxWidth().clickable(enabled = stop.point != null, onClickLabel = label, onClick = onClick),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(Modifier.padding(Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text("$number. ${stop.date} · ${stop.name}", style = MaterialTheme.typography.titleSmall)
            Text("“${stop.passage}”", style = MaterialTheme.typography.bodyMedium, fontStyle = FontStyle.Italic)
            Text(stringResource(R.string.journey_stop_source, stop.chapter), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                if (stop.point == null) stringResource(R.string.journey_stop_unplaced, stop.placed) else stop.placed,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun WalkTodayCard(journey: HistoricJourney, viewModel: JourneyViewModel, onOpenRoute: (Long) -> Unit) {
    val walk by viewModel.walk.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val straightText = (walk as? WalkState.Saved)?.let { stringResource(R.string.walk_straight, it.straightLegs) }
    LaunchedEffect(walk) {
        val saved = walk as? WalkState.Saved ?: return@LaunchedEffect
        if (saved.straightLegs > 0) Toast.makeText(context, straightText, Toast.LENGTH_LONG).show()
        viewModel.walkHandled()
        onOpenRoute(saved.routeId)
    }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            val today = journey.walkToday
            Text(stringResource(R.string.walk_title), style = MaterialTheme.typography.titleMedium)
            Text(today.name, style = MaterialTheme.typography.titleSmall)
            Text(today.note, style = MaterialTheme.typography.bodySmall)
            if (today.differs.isNotBlank()) {
                Text(stringResource(R.string.walk_differs), style = MaterialTheme.typography.labelLarge)
                Text(today.differs, style = MaterialTheme.typography.bodySmall)
            }
            Text(stringResource(R.string.walk_line_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            when (walk) {
                WalkState.Working, WalkState.Downloading -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    CircularProgressIndicator(Modifier.width(20.dp).height(20.dp), strokeWidth = 2.dp)
                    Text(stringResource(if (walk == WalkState.Downloading) R.string.walk_downloading else R.string.walk_working))
                }
                else -> {
                    if (walk == WalkState.Offline) Text(stringResource(R.string.walk_offline), color = MaterialTheme.colorScheme.error)
                    if (walk == WalkState.Failed) Text(stringResource(R.string.walk_failed), color = MaterialTheme.colorScheme.error)
                    Button(onClick = viewModel::makeWalkRoute, modifier = Modifier.testTag(WALK_BUTTON_TAG)) { Text(stringResource(R.string.walk_make)) }
                }
            }
        }
    }
}

@Composable
private fun ConfidenceLegend(journey: HistoricJourney) {
    Heading(R.string.confidence_title)
    val used = journey.segments.map { it.confidence }.toSet()
    listOf(
        Confidence.VERIFIED to R.string.confidence_verified,
        Confidence.HIGH to R.string.confidence_high,
        Confidence.RECONSTRUCTED to R.string.confidence_reconstructed,
        Confidence.APPROXIMATE to R.string.confidence_approximate,
    ).filter { it.first in used }.forEach { (tier, text) ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
            TierSample(tier)
            Text(stringResource(text), style = MaterialTheme.typography.bodySmall)
        }
    }
    var open by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { open = !open }) { Text(stringResource(R.string.confidence_segments)) }
    if (open) {
        journey.segments.forEach { seg ->
            Column(Modifier.padding(bottom = Spacing.s)) {
                Text(
                    stringResource(R.string.confidence_segment, journey.stop(seg.fromStop)?.name.orEmpty(), journey.stop(seg.toStop)?.name.orEmpty()) +
                        " · " + stringResource(seg.confidence.label()),
                    style = MaterialTheme.typography.labelLarge,
                )
                Text(seg.why, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** A short piece of line drawn as the map draws [tier]: solid, dashed or dotted. */
@Composable
private fun TierSample(tier: Confidence) {
    Canvas(Modifier.width(40.dp).height(12.dp)) {
        val y = size.height / 2
        val w = 4.dp.toPx()
        val effect = when (tier) {
            Confidence.VERIFIED, Confidence.HIGH -> null
            Confidence.RECONSTRUCTED -> PathEffect.dashPathEffect(floatArrayOf(2.5f * w, 1.5f * w))
            Confidence.APPROXIMATE -> PathEffect.dashPathEffect(floatArrayOf(0f, 2f * w))
        }
        drawLine(
            HISTORIC_INK, Offset(w, y), Offset(size.width - w, y), strokeWidth = w,
            cap = if (tier == Confidence.RECONSTRUCTED) StrokeCap.Butt else StrokeCap.Round, pathEffect = effect,
        )
    }
}

/** The journey's line by tier, then its "then" lines (Session H07) in their own look. */
private fun HistoricJourney.mapLines(): List<Pair<List<com.jamesellette.trailmaster.core.model.GeoPoint>, String>> =
    segments.map { it.line to it.confidence.code } +
        thenLines.flatMap { t -> t.lines.map { it to com.jamesellette.trailmaster.core.model.ThenLine.TIER } }

/** What the dashed blue lines are (Session H07): each with where it comes from. */
@Composable
private fun ThenAndNowCard(journey: HistoricJourney) {
    Card(modifier = Modifier.testTag(JOURNEY_THEN_TAG)) {
        Column(Modifier.padding(Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text(stringResource(R.string.journey_then_now), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.journey_then_now_key), style = MaterialTheme.typography.bodySmall)
            journey.thenLines.forEach { t ->
                Text(t.name, style = MaterialTheme.typography.labelLarge, color = androidx.compose.ui.graphics.Color(0xFF2F7FB8))
                Text(t.note, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** "How they did it" (Session H13): passages from the period camping manuals, marked as history. */
@Composable
private fun HowTheyDidItCard(journey: HistoricJourney) {
    Card(
        modifier = Modifier.testTag(JOURNEY_HOW_TAG),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Text(stringResource(R.string.journey_how), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.journey_how_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            journey.how.forEach { h ->
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    Text(h.about, style = MaterialTheme.typography.labelLarge)
                    Text("“${h.passage}”", style = MaterialTheme.typography.bodyMedium, fontStyle = FontStyle.Italic)
                    Text(
                        stringResource(R.string.journey_how_source, h.author, h.book, h.published, h.chapter),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun SourceCard(journey: HistoricJourney) {
    val context = LocalContext.current
    HorizontalDivider()
    Heading(R.string.source_title)
    Text(stringResource(R.string.source_book, journey.book, journey.author, journey.published), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    Text(stringResource(R.string.source_edition, journey.edition), style = MaterialTheme.typography.bodySmall)
    Text(stringResource(R.string.source_public_domain, journey.publicDomain), style = MaterialTheme.typography.bodySmall)
    if (journey.url.isNotBlank()) {
        TextButton(onClick = {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(journey.url)))
            } catch (e: ActivityNotFoundException) {
                // No browser.
            }
        }) { Text(stringResource(R.string.source_open)) }
    }
}
