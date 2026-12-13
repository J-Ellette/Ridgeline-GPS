/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.planner

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.navigation.OfflineReadiness
import com.jamesellette.trailmaster.core.data.repository.EntitlementRepository
import com.jamesellette.trailmaster.core.data.repository.PoiRepository
import com.jamesellette.trailmaster.core.data.repository.RouteRepository
import com.jamesellette.trailmaster.core.data.repository.TrailRepository
import com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository
import com.jamesellette.trailmaster.core.model.AccessTier
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.CompareItem
import com.jamesellette.trailmaster.core.model.CompareRow
import com.jamesellette.trailmaster.core.model.ElevationProfile
import com.jamesellette.trailmaster.core.model.HikingPace
import com.jamesellette.trailmaster.core.model.ItemKind
import com.jamesellette.trailmaster.core.model.ItemRef
import com.jamesellette.trailmaster.core.model.PoiGroup
import com.jamesellette.trailmaster.core.model.ReadinessKind
import com.jamesellette.trailmaster.core.model.RouteComparison
import com.jamesellette.trailmaster.core.model.RouteDrafts
import com.jamesellette.trailmaster.core.model.RouteHazard
import com.jamesellette.trailmaster.core.model.RouteStats
import com.jamesellette.trailmaster.core.model.RouteWarnings
import com.jamesellette.trailmaster.core.model.TrailForm
import com.jamesellette.trailmaster.core.model.alongLine
import com.jamesellette.trailmaster.core.model.distanceMeters
import com.jamesellette.trailmaster.core.model.form
import com.jamesellette.trailmaster.core.model.hikeAscentMeters
import com.jamesellette.trailmaster.core.model.hikeLengthMeters
import com.jamesellette.trailmaster.core.ui.component.labelRes
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import com.jamesellette.trailmaster.feature.map.ProOnlyCard
import com.jamesellette.trailmaster.feature.map.SummaryRow
import com.jamesellette.trailmaster.feature.map.TodayChecks
import com.jamesellette.trailmaster.feature.map.rememberNow
import com.jamesellette.trailmaster.feature.map.terrain.TrailElevation
import com.jamesellette.trailmaster.feature.map.warns
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.jamesellette.trailmaster.feature.map.R as MapR

const val COMPARE_SCREEN_TAG = "screen:compare"
const val COMPARE_TABLE_TAG = "compare:table"
fun compareCellTag(row: CompareRow, index: Int) = "compare:${row.name.lowercase()}:$index"

/** Routes and trails to compare, in the navigation argument: `ROUTE:12,TRAIL:r345`. */
object CompareRefs {
    fun encode(refs: List<ItemRef>): String = refs.joinToString(",") { "${it.kind.name}:${it.id}" }

    fun decode(text: String): List<ItemRef> = text.split(',').mapNotNull { part ->
        val i = part.indexOf(':')
        if (i <= 0) return@mapNotNull null
        val kind = ItemKind.entries.firstOrNull { it.name == part.substring(0, i) } ?: return@mapNotNull null
        ItemRef(kind, part.substring(i + 1)).takeIf { kind == ItemKind.ROUTE || kind == ItemKind.TRAIL }
    }.distinct().take(RouteComparison.MAX_ITEMS)

    /** Compare offers itself for 2 to 4 routes and trails, and nothing else. */
    fun canCompare(refs: Collection<ItemRef>): Boolean =
        refs.size in RouteComparison.MIN_ITEMS..RouteComparison.MAX_ITEMS && refs.all { it.kind == ItemKind.ROUTE || it.kind == ItemKind.TRAIL }
}

/** Free members compare this many side by side; 3 or 4 is Pro (owner, Dec 12). */
const val COMPARE_FREE_ITEMS = 2

/**
 * Compare routes (Session 23H): 2 to 4 saved routes or trails side by side; Free compares 2, Pro up to 4. The figures saved with
 * each show at once; the elevation (steepest grade and time), what's along them, the conditions summary and
 * the downloads are worked out on the phone after, one item at a time.
 */
@HiltViewModel
class CompareViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val routes: RouteRepository,
    private val trails: TrailRepository,
    private val pois: PoiRepository,
    private val readiness: OfflineReadiness,
    private val checks: TodayChecks,
    preferences: UserPreferencesRepository,
    entitlements: EntitlementRepository,
    @param:ApplicationContext private val context: Context,
) : ViewModel() {
    private val refs = CompareRefs.decode(savedState.get<String>(REFS_KEY).orEmpty())
    private val _items = MutableStateFlow<List<CompareItem>>(emptyList())
    val items: StateFlow<List<CompareItem>> = _items.asStateFlow()

    val pro: StateFlow<Boolean> = entitlements.tier.map { it == AccessTier.PRO }
        .stateIn(viewModelScope, SharingStarted.Eagerly, entitlements.tier.value == AccessTier.PRO)

    private val pace: StateFlow<HikingPace> = preferences.preferences.map { it.hikingPace }
        .stateIn(viewModelScope, SharingStarted.Eagerly, HikingPace.AVERAGE)

    init {
        viewModelScope.launch {
            _items.value = refs.mapNotNull { load(it) }
            _items.value.indices.forEach { i -> fill(i) }
        }
    }

    private suspend fun load(ref: ItemRef): CompareItem? = when (ref.kind) {
        ItemKind.ROUTE -> ref.id.toLongOrNull()?.let { routes.observeRoute(it).first() }?.let { r ->
            val line = r.geometry.ifEmpty { r.waypoints.sortedBy { it.order }.map { it.point } }
            val draft = RouteDrafts.of(r)
            val scrambles = runCatching {
                RouteWarnings.find(draft, null, emptyList())
                    .filter { it.hazard == RouteHazard.SCRAMBLE || it.hazard == RouteHazard.VIA_FERRATA }
                    .sumOf { it.toMeters - it.fromMeters }
            }.getOrNull()
            CompareItem(ref, r.name, line, r.distanceMeters.takeIf { it > 0 } ?: length(line), r.ascentMeters, r.descentMeters, scrambleMeters = scrambles)
        }
        ItemKind.TRAIL -> trails.observeTrail(ref.id).first()?.let { t ->
            // As the trail page shows it: a loop once round, anything else there and back.
            val descent = if (t.form == TrailForm.LOOP) t.descentMeters else t.ascentMeters + t.descentMeters
            CompareItem(ref, t.name, t.geometry, t.hikeLengthMeters, t.hikeAscentMeters, descent, difficulty = t.difficulty)
        }
        else -> null
    }

    /** The slower figures for item [i], each shown as soon as it's known. */
    private suspend fun fill(i: Int) {
        val item = _items.value.getOrNull(i) ?: return
        val line = item.line
        if (line.size < 2) return
        val outAndBack = item.ref.kind == ItemKind.TRAIL && item.lengthMeters > length(line) * 1.5
        val box = BoundingBox.of(line)
        if (box != null) {
            val pad = 0.004
            val area = BoundingBox(box.south - pad, box.west - pad, box.north + pad, box.east + pad)
            val along = runCatching { pois.poisInArea(area, ALONG).first() }.getOrDefault(emptyList())
                .filter { p -> alongLine(line, p.point)?.let { it.offMeters <= ALONG_METERS } == true }
            update(i) { it.copy(water = along.count { p -> p.category in WATER }, camps = along.count { p -> p.category in CAMPS }) }
        }
        val saved = runCatching { checks.saved(line) }.getOrNull()
        if (saved != null) update(i) { it.copy(summary = saved.summary, warnings = saved.summary.count { l -> l.warns() }) }
        runCatching { readiness.check(line)[ReadinessKind.MAPS]?.coveredShare }.getOrNull()?.let { share -> update(i) { it.copy(downloaded = share) } }
        val profile = runCatching { TrailElevation.profile(context, line) }.getOrNull()
        if (profile != null) {
            val time = RouteStats.movingTime(profile, pace.value).let { if (outAndBack) it.plus(RouteStats.movingTime(profile.reversed(), pace.value)) else it }
            update(i) {
                it.copy(
                    profile = profile,
                    steepestPercent = RouteStats.steepestPercent(profile),
                    movingTime = time,
                    // A route saved without its climb gets it from the profile.
                    ascentMeters = if (it.ascentMeters > 0) it.ascentMeters else profile.ascentMeters,
                    descentMeters = if (it.descentMeters > 0) it.descentMeters else profile.descentMeters,
                )
            }
        } else {
            update(i) { it.copy(movingTime = RouteStats.movingTime(it.lengthMeters, pace.value)) }
        }
    }

    private fun update(i: Int, change: (CompareItem) -> CompareItem) =
        _items.update { list -> list.mapIndexed { j, it -> if (j == i) change(it) else it } }

    private fun length(line: List<com.jamesellette.trailmaster.core.model.GeoPoint>) = line.zipWithNext { a, b -> distanceMeters(a, b) }.sum()

    companion object {
        const val REFS_KEY = "refs"
        private const val ALONG_METERS = 300.0
        private val WATER = PoiGroup.categories(setOf(PoiGroup.WATER))
        private val CAMPS = PoiGroup.categories(setOf(PoiGroup.CAMPING, PoiGroup.SHELTERS))
        private val ALONG = WATER + CAMPS
    }
}

/** Each item's colour, on the chart and over its column. */
private val ITEM_COLORS = listOf(Color(0xFFE65100), Color(0xFF1565C0), Color(0xFF2E7D32), Color(0xFF6A1B9A))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CompareScreen(onBack: () -> Unit, onOpen: (ItemRef) -> Unit, viewModel: CompareViewModel = hiltViewModel()) {
    val all by viewModel.items.collectAsStateWithLifecycle()
    val pro by viewModel.pro.collectAsStateWithLifecycle()
    val items = if (pro) all else all.take(COMPARE_FREE_ITEMS)
    Scaffold(
        modifier = Modifier.testTag(COMPARE_SCREEN_TAG),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.compare_title)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(painterResource(MapR.drawable.ic_arrow_back), contentDescription = stringResource(R.string.compare_back)) } },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = Spacing.xl)) {
            item {
                Column(Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    items.forEachIndexed { i, item ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onOpen(item.ref) }.padding(vertical = Spacing.xs),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Spacing.s),
                        ) {
                            Box(Modifier.size(12.dp).background(ITEM_COLORS[i % ITEM_COLORS.size], CircleShape))
                            Text("${i + 1}. ${item.name}", style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            if (all.size > items.size) {
                item { ProOnlyCard(stringResource(R.string.compare_title), stringResource(R.string.compare_pro), Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s)) }
            }
            item { ProfilesChart(items, Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s)) }
            item { CompareTable(items, Modifier.padding(horizontal = Spacing.s).testTag(COMPARE_TABLE_TAG)) }
            item {
                Text(stringResource(R.string.compare_best_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s))
            }
            item { Text(stringResource(R.string.compare_conditions), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s)) }
            items.forEachIndexed { i, item ->
                item(key = "cond$i") {
                    val now = rememberNow()
                    Column(Modifier.padding(horizontal = Spacing.l, vertical = Spacing.xs), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                        Text("${i + 1}. ${item.name}", style = MaterialTheme.typography.titleSmall, color = ITEM_COLORS[i % ITEM_COLORS.size])
                        val warning = item.summary.filter { it.warns() }
                        when {
                            item.warnings == null -> Text(stringResource(MapR.string.good_today_working), style = MaterialTheme.typography.bodySmall)
                            warning.isEmpty() -> Text(stringResource(R.string.compare_conditions_none), style = MaterialTheme.typography.bodyMedium)
                            else -> warning.forEach { SummaryRow(it, now, onDetail = {}) }
                        }
                    }
                    HorizontalDivider(Modifier.padding(top = Spacing.xs))
                }
            }
        }
    }
}

@Composable
private fun CompareTable(items: List<CompareItem>, modifier: Modifier = Modifier) {
    val units = TrailTheme.units
    Column(modifier) {
        Row(Modifier.fillMaxWidth().padding(vertical = Spacing.xs)) {
            Box(Modifier.weight(LABEL_WEIGHT))
            items.forEachIndexed { i, _ ->
                Text("${i + 1}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = ITEM_COLORS[i % ITEM_COLORS.size], modifier = Modifier.weight(1f))
            }
        }
        HorizontalDivider()
        CompareRow.entries.forEach { row ->
            val best = RouteComparison.best(row, items)
            Row(Modifier.fillMaxWidth().padding(vertical = Spacing.xs), verticalAlignment = Alignment.Top) {
                Text(stringResource(rowLabel(row)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(LABEL_WEIGHT))
                items.forEachIndexed { i, item ->
                    val text = cellText(row, item, units)
                    val isBest = i in best
                    val bestWord = stringResource(R.string.compare_best)
                    Text(
                        if (isBest) "★ $text" else text,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = if (isBest) FontWeight.Bold else null,
                        color = if (isBest) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f).testTag(compareCellTag(row, i)).semantics { if (isBest) contentDescription = "$text, $bestWord" },
                    )
                }
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun cellText(row: CompareRow, item: CompareItem, units: com.jamesellette.trailmaster.core.model.UnitFormatter): String {
    val dash = "…"
    return when (row) {
        CompareRow.DISTANCE -> units.distance(item.lengthMeters).toString()
        CompareRow.CLIMB -> units.elevation(item.ascentMeters).toString()
        CompareRow.DESCENT -> units.elevation(item.descentMeters).toString()
        CompareRow.STEEPEST -> item.steepestPercent?.let { "${it.toInt()}%" } ?: dash
        CompareRow.TIME -> item.movingTime?.let { units.duration(it.seconds) } ?: dash
        CompareRow.SCRAMBLES -> when (val m = item.scrambleMeters) {
            null -> stringResource(R.string.compare_unknown)
            0.0 -> stringResource(R.string.compare_none)
            else -> units.distance(m).toString()
        }
        CompareRow.DIFFICULTY -> item.difficulty?.let { stringResource(it.labelRes) } ?: stringResource(R.string.compare_unknown)
        CompareRow.WATER -> item.water?.toString() ?: dash
        CompareRow.CAMPS -> item.camps?.toString() ?: dash
        CompareRow.CONDITIONS -> when (val w = item.warnings) {
            null -> dash
            0 -> stringResource(R.string.compare_none_known)
            else -> stringResource(R.string.compare_to_check, w)
        }
        CompareRow.DOWNLOADED -> item.downloaded?.let { "${Math.round(it * 100)}%" } ?: dash
    }
}

private fun rowLabel(row: CompareRow) = when (row) {
    CompareRow.DISTANCE -> R.string.compare_row_distance
    CompareRow.CLIMB -> R.string.compare_row_climb
    CompareRow.DESCENT -> R.string.compare_row_descent
    CompareRow.STEEPEST -> R.string.compare_row_steepest
    CompareRow.TIME -> R.string.compare_row_time
    CompareRow.SCRAMBLES -> R.string.compare_row_scrambles
    CompareRow.DIFFICULTY -> R.string.compare_row_difficulty
    CompareRow.WATER -> R.string.compare_row_water
    CompareRow.CAMPS -> R.string.compare_row_camps
    CompareRow.CONDITIONS -> R.string.compare_row_conditions
    CompareRow.DOWNLOADED -> R.string.compare_row_downloaded
}

private const val LABEL_WEIGHT = 1.3f

/** The elevation profiles on one chart, each in its item's colour, on the same distance and height scales. */
@Composable
private fun ProfilesChart(items: List<CompareItem>, modifier: Modifier = Modifier) {
    val profiles: List<Pair<Int, ElevationProfile>> = items.mapIndexedNotNull { i, it -> it.profile?.takeIf { p -> p.points.size >= 2 }?.let { p -> i to p } }
    val units = TrailTheme.units
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Text(stringResource(R.string.compare_profiles), style = MaterialTheme.typography.titleMedium)
        if (profiles.isEmpty()) {
            Text(stringResource(MapR.string.trail_profile_loading), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Column
        }
        val maxLength = profiles.maxOf { it.second.lengthMeters }
        val low = profiles.minOf { it.second.minElevation }
        val high = profiles.maxOf { it.second.maxElevation }
        val grid = MaterialTheme.colorScheme.outlineVariant
        val description = stringResource(R.string.compare_profiles_description, units.elevation(low).toString(), units.elevation(high).toString())
        Canvas(Modifier.fillMaxWidth().height(180.dp).semantics { contentDescription = description }) {
            val span = (high - low).coerceAtLeast(10.0)
            fun x(d: Double) = (d / maxLength * size.width).toFloat()
            fun y(e: Double) = (size.height - (e - low) / span * size.height).toFloat()
            for (k in 0..4) {
                val gy = size.height * k / 4f
                drawLine(grid, Offset(0f, gy), Offset(size.width, gy), strokeWidth = 1f)
            }
            profiles.forEach { (i, p) ->
                val path = Path()
                p.points.forEachIndexed { j, pt -> if (j == 0) path.moveTo(x(pt.distanceMeters), y(pt.elevationMeters)) else path.lineTo(x(pt.distanceMeters), y(pt.elevationMeters)) }
                drawPath(path, ITEM_COLORS[i % ITEM_COLORS.size], style = Stroke(width = 3.dp.toPx()))
            }
        }
        Row(Modifier.fillMaxWidth()) {
            Text(units.elevation(low).toString() + " – " + units.elevation(high).toString(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            Text(units.distance(maxLength).toString(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(stringResource(R.string.compare_profiles_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
