/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.trails

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.repository.EntitlementRepository
import com.jamesellette.trailmaster.core.data.repository.TrailRepository
import com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository
import com.jamesellette.trailmaster.core.model.AccessTier
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.Difficulty
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.SavedList
import com.jamesellette.trailmaster.core.model.TodayCheck
import com.jamesellette.trailmaster.core.model.TodayVerdict
import com.jamesellette.trailmaster.core.model.Trail
import com.jamesellette.trailmaster.core.model.distanceMeters
import com.jamesellette.trailmaster.core.ui.component.labelRes
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import com.jamesellette.trailmaster.feature.map.ProOnlyCard
import com.jamesellette.trailmaster.feature.map.TodayAge
import com.jamesellette.trailmaster.feature.map.TodayChecks
import com.jamesellette.trailmaster.feature.map.TodayVerdictText
import com.jamesellette.trailmaster.feature.map.reasonsLine
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.jamesellette.trailmaster.feature.map.R as MapR

const val GOOD_TODAY_SCREEN_TAG = "screen:good-today"
fun goodTodayRowTag(id: String) = "good-today:$id"

/** A trail on the list, why it's there, and its check once worked out. */
data class TodayRow(val trail: Trail, val saved: Boolean, val awayMeters: Double?, val check: TodayCheck? = null)

data class GoodTodayState(
    val loading: Boolean = true,
    val rows: List<TodayRow> = emptyList(),
    /** Refreshing the data: how many trails are done of how many. */
    val refreshing: Pair<Int, Int>? = null,
    val noPosition: Boolean = false,
)

/** Free members see this many of the best trails today; the full list is Pro (owner, Dec 12). */
const val GOOD_TODAY_FREE_ROWS = 3

/** Best first: "Looks good today", then "Check first", then not enough data; nearer first within each. */
fun rankToday(rows: List<TodayRow>): List<TodayRow> =
    rows.sortedWith(compareBy<TodayRow>({ (it.check?.verdict ?: TodayVerdict.NOT_ENOUGH).ordinal }, { it.awayMeters ?: Double.MAX_VALUE }))

/**
 * "Good today" (Session 23H): saved trails and the nearest ones, best first. Free shows the
 * [GOOD_TODAY_FREE_ROWS] best; the whole list and Refresh are Pro. Each trail gets "Looks good today", "Check
 * first" or "Not enough data yet". Worked out from what's saved first, so it shows offline, then each
 * trail's data is refreshed one at a time while there's a signal.
 */
@HiltViewModel
class GoodTodayListViewModel @Inject constructor(
    private val trails: TrailRepository,
    private val preferences: UserPreferencesRepository,
    private val checks: TodayChecks,
    entitlements: EntitlementRepository,
    @param:ApplicationContext private val context: Context,
) : ViewModel() {
    private val _state = MutableStateFlow(GoodTodayState())
    val state: StateFlow<GoodTodayState> = _state.asStateFlow()

    val pro: StateFlow<Boolean> = entitlements.tier.map { it == AccessTier.PRO }
        .stateIn(viewModelScope, SharingStarted.Eagerly, entitlements.tier.value == AccessTier.PRO)

    val hardest: StateFlow<Difficulty?> = preferences.preferences.map { it.hardestDifficulty }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private var job: Job? = null

    /** Each trail's highest point, once measured: snow at stations far above it doesn't count against it. */
    private val highest = HashMap<String, Double>()

    init {
        viewModelScope.launch {
            // Free members get the top few, worked out the same way; becoming Pro works it out again.
            pro.collect { load(refresh = true) }
        }
        viewModelScope.launch {
            preferences.preferences.map { it.hardestDifficulty }.distinctUntilChanged().collect { if (!_state.value.loading) load(refresh = false) }
        }
    }

    fun setHardest(d: Difficulty?) {
        viewModelScope.launch { preferences.setHardestDifficulty(d) }
    }

    fun refresh() = load(refresh = true)

    private fun load(refresh: Boolean) {
        job?.cancel()
        job = viewModelScope.launch {
            val here = lastKnown()
            val saved = (trails.observeSavedTrails(SavedList.WISHLIST).first() + trails.observeSavedTrails(SavedList.DONE).first()).distinctBy { it.id }
            val near = here?.let { p ->
                val box = BoundingBox((p.latitude - NEAR_DEGREES).coerceAtLeast(-90.0), (p.longitude - NEAR_DEGREES).coerceAtLeast(-180.0), (p.latitude + NEAR_DEGREES).coerceAtMost(90.0), (p.longitude + NEAR_DEGREES).coerceAtMost(180.0))
                runCatching { trails.find(area = box, near = p, limit = NEARBY).first() }.getOrDefault(emptyList())
            }.orEmpty()
            val savedIds = saved.map { it.id }.toSet()
            val rows = (saved.take(MAX_SAVED).map { TodayRow(it, true, here?.let { p -> distanceMeters(p, it.start) }) } +
                near.filter { it.id !in savedIds }.map { TodayRow(it, false, here?.let { p -> distanceMeters(p, it.start) }) })
                .filter { it.trail.geometry.size >= 2 }
            val hardest = preferences.preferences.first().hardestDifficulty
            // Offline first: what's saved on the phone.
            val offline = rows.map { r -> r.copy(check = runCatching { checks.check(r.trail.geometry, r.trail.difficulty, hardest, highest[r.trail.id], branches = r.trail.branches, overnight = com.jamesellette.trailmaster.core.model.GoodToday.overnight(r.trail)) }.getOrNull()) }
            _state.value = GoodTodayState(loading = false, rows = offline, noPosition = here == null)
            if (!refresh) return@launch
            offline.forEachIndexed { i, r ->
                _state.update { it.copy(refreshing = i to offline.size) }
                val high = highest[r.trail.id] ?: runCatching { com.jamesellette.trailmaster.feature.map.terrain.TrailElevation.profile(context, r.trail.geometry)?.maxElevation }.getOrNull()
                if (high != null) highest[r.trail.id] = high
                val fresh = runCatching { checks.check(r.trail.geometry, r.trail.difficulty, hardest, high, refresh = true, branches = r.trail.branches, overnight = com.jamesellette.trailmaster.core.model.GoodToday.overnight(r.trail)) }.getOrNull() ?: return@forEachIndexed
                _state.update { s -> s.copy(rows = s.rows.map { if (it.trail.id == r.trail.id) it.copy(check = fresh) else it }) }
            }
            _state.update { it.copy(refreshing = null) }
        }
    }

    @SuppressLint("MissingPermission")
    private fun lastKnown(): GeoPoint? {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!granted) return null
        val lm = context.getSystemService(LocationManager::class.java) ?: return null
        return lm.getProviders(true).mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }?.let { GeoPoint(it.latitude, it.longitude) }
    }

    private companion object {
        /** About 30 km around the hiker. */
        const val NEAR_DEGREES = 0.3
        const val NEARBY = 10
        const val MAX_SAVED = 25
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun GoodTodayScreen(onBack: () -> Unit, onOpenTrail: (String) -> Unit, viewModel: GoodTodayListViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val pro by viewModel.pro.collectAsStateWithLifecycle()
    val hardest by viewModel.hardest.collectAsStateWithLifecycle()
    Scaffold(
        modifier = Modifier.testTag(GOOD_TODAY_SCREEN_TAG),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(MapR.string.good_today_title)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(painterResource(MapR.drawable.ic_arrow_back), contentDescription = stringResource(R.string.good_today_back)) } },
                actions = { if (pro) TextButton(onClick = viewModel::refresh, enabled = state.refreshing == null) { Text(stringResource(R.string.good_today_refresh)) } },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            item {
                Column(Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    Text(stringResource(R.string.good_today_hardest), style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        FilterChip(selected = hardest == null, onClick = { viewModel.setHardest(null) }, label = { Text(stringResource(R.string.good_today_any)) })
                        Difficulty.entries.forEach { d ->
                            FilterChip(selected = hardest == d, onClick = { viewModel.setHardest(d) }, label = { Text(stringResource(d.labelRes)) })
                        }
                    }
                    state.refreshing?.let { (done, of) ->
                        Text(stringResource(R.string.good_today_refreshing, done + 1, of), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        LinearProgressIndicator(progress = { if (of == 0) 0f else done.toFloat() / of }, modifier = Modifier.fillMaxWidth())
                    }
                    Text(stringResource(MapR.string.good_today_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (state.loading) item { Hint(stringResource(MapR.string.good_today_working)) }
            else if (state.rows.isEmpty()) item { Hint(stringResource(if (state.noPosition) R.string.good_today_empty_no_position else R.string.good_today_empty)) }
            if (pro) {
                val (saved, near) = rankToday(state.rows).partition { it.saved }
                if (saved.isNotEmpty()) item { Heading(stringResource(R.string.good_today_saved)) }
                items(saved, key = { "s" + it.trail.id }) { TodayTrailRow(it, onOpenTrail) }
                if (near.isNotEmpty()) item { Heading(stringResource(R.string.good_today_near)) }
                items(near, key = { "n" + it.trail.id }) { TodayTrailRow(it, onOpenTrail) }
            } else if (state.rows.isNotEmpty()) {
                // Free: the best few, then what Pro adds.
                val ranked = rankToday(state.rows)
                item { Heading(stringResource(R.string.good_today_best)) }
                items(ranked.take(GOOD_TODAY_FREE_ROWS), key = { "b" + it.trail.id }) { TodayTrailRow(it, onOpenTrail) }
                item {
                    val more = ranked.size - GOOD_TODAY_FREE_ROWS
                    ProOnlyCard(
                        stringResource(MapR.string.good_today_title),
                        if (more > 0) pluralStringResource(R.plurals.good_today_more_pro, more, more) else stringResource(R.string.good_today_list_pro),
                        Modifier.padding(Spacing.l),
                    )
                }
            }
            if (!state.loading && state.noPosition && state.rows.isNotEmpty()) item { Hint(stringResource(R.string.good_today_empty_no_position)) }
        }
    }
}

@Composable
private fun TodayTrailRow(row: TodayRow, onOpen: (String) -> Unit) {
    val units = TrailTheme.units
    Column(
        Modifier.fillMaxWidth().clickable { onOpen(row.trail.id) }.padding(horizontal = Spacing.l, vertical = Spacing.s).testTag(goodTodayRowTag(row.trail.id)),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(row.trail.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            row.awayMeters?.takeIf { !row.saved || it < 200_000 }?.let {
                Text(stringResource(R.string.good_today_away, units.distance(it).toString()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val c = row.check
        if (c == null) {
            Text(stringResource(MapR.string.good_today_not_enough), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            TodayVerdictText(c)
            if (c.reasons.isNotEmpty()) Text(reasonsLine(c), style = MaterialTheme.typography.bodySmall)
            if (c.verdict != TodayVerdict.NOT_ENOUGH) TodayAge(c)
        }
    }
    HorizontalDivider()
}

@Composable
private fun Heading(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = Spacing.l, end = Spacing.l, top = Spacing.m, bottom = Spacing.xs))
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(Spacing.l))
}

