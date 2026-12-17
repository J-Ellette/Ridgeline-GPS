/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.jamesellette.trailmaster.core.data.hazards.FireRulesRepository
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.model.FireRestriction
import com.jamesellette.trailmaster.core.model.FireRulesHere
import com.jamesellette.trailmaster.core.model.FireStage
import com.jamesellette.trailmaster.core.model.Feed
import com.jamesellette.trailmaster.core.model.Freshness
import com.jamesellette.trailmaster.core.model.FreshnessLevel
import com.jamesellette.trailmaster.core.model.GeoPoint
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

const val FIRE_RULES_TAG = "fire_rules"

/** How many orders are listed before "and N more". */
private const val MAX_LISTED = 4

/**
 * Fire restrictions at a place or along a line (Session X6), as the agencies publish them: each order with its
 * stage, unit, dates and a link to the order; sources that list none here; sources that couldn't be checked; and,
 * where no source speaks for the place, the honest "check with the land manager". Never says a fire is allowed.
 * [landManager] names who manages the land when the page knows it (a trail's land manager).
 */
@Composable
fun FireRulesRows(here: FireRulesHere?, modifier: Modifier = Modifier, landManager: String? = null, title: Boolean = true) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier.testTag(FIRE_RULES_TAG), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        if (title) Text(stringResource(R.string.fire_rules_title), style = MaterialTheme.typography.titleSmall)
        if (here == null) {
            Text(stringResource(R.string.fire_rules_no_file), style = MaterialTheme.typography.bodyMedium)
            return@Column
        }
        here.restrictions.take(MAX_LISTED).forEach { Restriction(it) }
        if (here.restrictions.size > MAX_LISTED) {
            Text(stringResource(R.string.fire_rules_more, here.restrictions.size - MAX_LISTED), style = MaterialTheme.typography.bodySmall, color = muted)
        }
        if (here.noneFrom.isNotEmpty()) {
            val res = LocalContext.current.resources
            val names = here.noneFrom.joinToString(", ") { s -> s.updated?.let { "${s.name} (${res.getString(R.string.fire_rules_updated, day(it))})" } ?: s.name }
            Text(
                stringResource(if (here.restrictions.isEmpty()) R.string.fire_rules_none_listed else R.string.fire_rules_none_listed_also, names),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        here.failed.forEach { s ->
            Text(
                s.lastGoodCheck?.let { stringResource(R.string.fire_rules_failed, s.name, dayTime(it)) } ?: stringResource(R.string.fire_rules_failed_never, s.name),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        when {
            !here.covered -> Text(
                landManager?.let { stringResource(R.string.fire_rules_no_source_named, it) } ?: stringResource(R.string.fire_rules_no_source),
                style = MaterialTheme.typography.bodyMedium,
            )
            here.restrictions.isEmpty() -> Text(stringResource(R.string.fire_rules_can_change), style = MaterialTheme.typography.bodySmall, color = muted)
        }
        // Past the feed's expiry (30 hours; the job runs every 4), the footer says the list may be out of date.
        val old = Freshness.of(Feed.FIRE_RULES, here.asOf, Instant.now()).level == FreshnessLevel.EXPIRED
        Text(
            stringResource(if (old) R.string.fire_rules_checked_old else R.string.fire_rules_checked, dayTime(here.asOf)),
            style = MaterialTheme.typography.bodySmall,
            color = if (old) MaterialTheme.colorScheme.error else muted,
        )
    }
}

@Composable
private fun Restriction(r: FireRestriction) {
    val uri = LocalUriHandler.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val strong = r.stage.rank >= FireStage.STAGE_2.rank
    val a = r.area
    Column {
        Text(
            listOfNotNull(stringResource(stageName(r.stage)), a.unit).joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (strong) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
        stageMeaning(r.stage)?.let { Text(stringResource(it), style = MaterialTheme.typography.bodyMedium) }
        a.what?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 4, overflow = TextOverflow.Ellipsis) }
        a.where?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 3, overflow = TextOverflow.Ellipsis) }
        // The source's own last edit beside its name: a layer untouched since summer says so.
        val name = r.source.updated?.let { stringResource(R.string.fire_rules_source_updated, r.source.name, day(it)) } ?: r.source.name
        val from = when {
            a.since != null && a.until != null -> stringResource(R.string.fire_rules_from_dates, name, day(a.since!!), day(a.until!!))
            a.since != null -> stringResource(R.string.fire_rules_from_since, name, day(a.since!!))
            else -> stringResource(R.string.fire_rules_from, name)
        }
        Text(from, style = MaterialTheme.typography.bodySmall, color = muted)
        a.link?.let { link ->
            TextButton(onClick = { runCatching { uri.openUri(link) } }) {
                Text(stringResource(if (a.title != null) R.string.fire_rules_open_named else R.string.fire_rules_open, a.title ?: ""))
            }
        }
    }
}

/**
 * Fire restrictions at [point] from the phone's file, for a campsite's sheet and the Guardian screen: fetches the
 * file once if the phone has none.
 */
@Composable
fun FireRulesAt(point: GeoPoint, modifier: Modifier = Modifier, title: Boolean = true) {
    val context = LocalContext.current
    val here by produceState<Pair<Boolean, FireRulesHere?>>(false to null, point) {
        val repo = fireRulesRepository(context)
        value = false to null
        val cached = withContext(Dispatchers.IO) { repo.at(point) }
        if (cached != null) value = true to cached
        repo.refresh()
        value = true to withContext(Dispatchers.IO) { repo.at(point) }
    }
    if (here.first) FireRulesRows(here.second, modifier, title = title)
}

internal fun fireRulesRepository(context: android.content.Context): FireRulesRepository =
    dagger.hilt.android.EntryPointAccessors.fromApplication(
        context.applicationContext, com.jamesellette.trailmaster.core.data.offline.TileNetworkEntryPoint::class.java,
    ).fireRules()

fun stageName(stage: FireStage): Int = when (stage) {
    FireStage.CLOSURE -> R.string.fire_stage_closure
    FireStage.STAGE_2 -> R.string.fire_stage_2
    FireStage.STAGE_1 -> R.string.fire_stage_1
    FireStage.OTHER -> R.string.fire_stage_other
    FireStage.YEAR_ROUND -> R.string.fire_stage_year_round
    FireStage.NONE -> R.string.fire_stage_none
}

/** What the stage usually means, in plain words; each order has the details and its exemptions. */
private fun stageMeaning(stage: FireStage): Int? = when (stage) {
    FireStage.CLOSURE -> R.string.fire_stage_closure_means
    FireStage.STAGE_2 -> R.string.fire_stage_2_means
    FireStage.STAGE_1 -> R.string.fire_stage_1_means
    FireStage.YEAR_ROUND -> R.string.fire_stage_year_round_means
    else -> null
}

private fun day(d: LocalDate): String = DateTimeFormatter.ofPattern("MMM d", Locale.getDefault()).format(d)

private fun dayTime(at: Instant): String =
    DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.getDefault()).withZone(ZoneId.systemDefault()).format(at)

const val FIRE_RULES_SHEET_TAG = "fire-rules-sheet"

/** A tap on the Fire restrictions overlay (Session X6): everything the file says at that spot. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun FireRulesSheet(point: GeoPoint, onDismiss: () -> Unit) {
    com.jamesellette.trailmaster.core.ui.component.TrailMasterBottomSheet(onDismissRequest = onDismiss) {
        com.jamesellette.trailmaster.core.ui.component.BottomSheetBody(title = stringResource(R.string.fire_rules_title)) {
            Column(Modifier.testTag(FIRE_RULES_SHEET_TAG), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                FireRulesAt(point, title = false)
                Text(stringResource(R.string.attribution_fire_rules_title), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** GeoJSON for the Fire restrictions overlay: an area per order in effect, coloured by stage; "none" areas outlined. */
internal object FireRulesGeoJson {
    const val CLOSURE = "#7F0000"
    const val STAGE_2 = "#D32F2F"
    const val STAGE_1 = "#F57C00"
    const val OTHER = "#FBC02D"
    const val YEAR_ROUND = "#8D6E63"
    const val NONE_OUTLINE = "#607D8B"

    fun of(rules: com.jamesellette.trailmaster.core.model.FireRules, today: LocalDate): String = buildString {
        append("""{"type":"FeatureCollection","features":[""")
        // Lowest first, so a closure draws over the Stage 1 area around it.
        val areas = rules.areas.withIndex().filter { it.value.inEffect(today) }.sortedBy { it.value.stage.rank }
        areas.forEachIndexed { n, (i, a) ->
            if (n > 0) append(',')
            append("""{"type":"Feature","properties":{"id":"r$i"""")
            val color = when (a.stage) {
                FireStage.CLOSURE -> CLOSURE
                FireStage.STAGE_2 -> STAGE_2
                FireStage.STAGE_1 -> STAGE_1
                FireStage.OTHER -> OTHER
                FireStage.YEAR_ROUND -> YEAR_ROUND
                FireStage.NONE -> null
            }
            if (color != null) append(""","fill":"$color","outline":"$color","outlineWidth":1.5""")
            else append(""","outline":"$NONE_OUTLINE","outlineWidth":0.8""")
            append("""},"geometry":{"type":"MultiPolygon","coordinates":[""")
            a.polygons().forEachIndexed { k, polygon ->
                if (k > 0) append(',')
                append('[')
                polygon.forEachIndexed { index, r ->
                    if (index > 0) append(',')
                    append('[')
                    for (p in r.indices step 2) {
                        if (p > 0) append(',')
                        append('[').append(r[p]).append(',').append(r[p + 1]).append(']')
                    }
                    append(",[").append(r[0]).append(',').append(r[1]).append("]]")
                }
                append(']')
            }
            append("]}}")
        }
        append("]}")
    }
}
