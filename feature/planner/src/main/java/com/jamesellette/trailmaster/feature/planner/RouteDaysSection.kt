/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.planner

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AssistChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.jamesellette.trailmaster.core.model.HikingPace
import com.jamesellette.trailmaster.core.model.PoiCategory
import com.jamesellette.trailmaster.core.model.RouteStats
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme

const val DAYS_SECTION_TAG = "route:days"
fun splitDaysTag(count: Int) = "route:days:split:$count"
fun dayCardTag(index: Int) = "route:day:$index"
fun stopCandidateTag(index: Int) = "route:days:stop:$index"
const val DAYS_CLEAR_TAG = "route:days:clear"

/**
 * A route's days (Session 17A): split it evenly or end days at campsites, shelters and lodging near
 * the line; each day shows its distance, climb, time, night stop and water. Tapping a day shows it on
 * the map and in the stats above.
 */
@Composable
internal fun RouteDaysSection(
    state: DaysState,
    pace: HikingPace,
    onSplit: (Int) -> Unit,
    onEndAt: (StopCandidate) -> Unit,
    onJoin: (Int) -> Unit,
    onClear: () -> Unit,
    onSelect: (Int?) -> Unit,
    onShareDay: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val units = TrailTheme.units
    var showStops by rememberSaveable { mutableStateOf(false) }
    Column(modifier.testTag(DAYS_SECTION_TAG), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        Text(stringResource(R.string.days_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        if (state.days.isEmpty()) {
            Text(stringResource(R.string.days_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            (2..5).forEach { n ->
                AssistChip(onClick = { onSplit(n) }, label = { Text(pluralStringResource(R.plurals.days_split, n, n)) }, modifier = Modifier.testTag(splitDaysTag(n)))
            }
            if (state.days.isNotEmpty()) {
                AssistChip(onClick = onClear, label = { Text(stringResource(R.string.days_clear)) }, modifier = Modifier.testTag(DAYS_CLEAR_TAG))
            }
        }
        state.days.forEachIndexed { i, info ->
            val d = info.day
            val selected = state.selected == i
            val (up, _) = info.profile?.let { it.ascentMeters to it.descentMeters } ?: (0.0 to 0.0)
            val time = info.profile?.let { RouteStats.movingTime(it, pace) } ?: RouteStats.movingTime(d.lengthMeters, pace)
            OutlinedCard(
                onClick = { onSelect(if (selected) null else i) },
                border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth().testTag(dayCardTag(i)),
            ) {
                Column(Modifier.padding(Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    val custom = d.stage.name.takeUnless { it == "Day ${d.number}" }
                    Text(
                        if (custom != null) stringResource(R.string.day_heading_named, d.number, custom) else stringResource(R.string.day_heading, d.number),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        stringResource(R.string.day_stats, units.distance(d.lengthMeters).toString(), units.elevation(up).toString(), units.duration(time.seconds)),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (i < state.days.lastIndex) {
                        Text(
                            info.overnight?.let { stringResource(R.string.day_night, it.name.ifBlank { stopKind(it.category) }, stopKind(it.category)) }
                                ?: stringResource(R.string.day_night_none),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (info.tides.isNotEmpty()) {
                        // Session D01: the day's tide zones; the tide card below gives each day's windows.
                        Text(
                            stringResource(
                                R.string.day_tides,
                                info.tides.joinToString("; ") { "${it.name} (${com.jamesellette.trailmaster.feature.map.heightText(it.belowFeet, units.unitSystem)})" },
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = com.jamesellette.trailmaster.feature.map.CAUTION_COLOR,
                        )
                    }
                    Text(
                        if (info.water.isEmpty()) stringResource(R.string.day_water_none)
                        else pluralStringResource(
                            R.plurals.day_water, info.water.size, info.water.size,
                            info.water.take(3).joinToString(", ") { (_, at) -> units.distance(at).toString() },
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (info.water.isEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        TextButton(onClick = { onShareDay(i) }) { Text(stringResource(R.string.day_share)) }
                        if (i < state.days.lastIndex) TextButton(onClick = { onJoin(i) }) { Text(stringResource(R.string.day_join)) }
                    }
                }
            }
        }
        if (state.candidates.isNotEmpty()) {
            TextButton(onClick = { showStops = !showStops }) {
                Text(pluralStringResource(if (showStops) R.plurals.days_stops_hide else R.plurals.days_stops_show, state.candidates.size, state.candidates.size))
            }
            if (showStops) {
                state.candidates.forEachIndexed { i, c ->
                    Column(
                        Modifier.fillMaxWidth().clickable { onEndAt(c) }.padding(vertical = Spacing.xs).testTag(stopCandidateTag(i)),
                    ) {
                        Text(c.poi.name.ifBlank { stopKind(c.poi.category) }, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            stringResource(R.string.days_stop_where, stopKind(c.poi.category), units.distance(c.alongMeters).toString(), units.distance(c.offMeters).toString()),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        } else {
            Text(stringResource(R.string.days_no_stops), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun stopKind(category: PoiCategory): String = stringResource(
    when (category) {
        PoiCategory.SHELTER -> R.string.stop_shelter
        PoiCategory.LODGING -> R.string.stop_lodging
        else -> R.string.stop_campsite
    },
)
