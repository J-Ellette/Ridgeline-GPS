/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.jamesellette.trailmaster.core.data.navigation.OfflineReadiness
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.Readiness
import com.jamesellette.trailmaster.core.model.ReadinessItem
import com.jamesellette.trailmaster.core.model.ReadinessKind
import com.jamesellette.trailmaster.core.model.ReadinessStatus
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import java.time.Instant
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

const val READINESS_TAG = "readiness"
const val READINESS_DOWNLOAD_TAG = "readiness:download"
fun readinessTag(kind: ReadinessKind) = "readiness:${kind.name.lowercase()}"

/** Stretches missing a download, drawn over the line on page maps (Session 20B). */
const val MISSING_DATA_COLOR = "#D97706"

/**
 * "Ready for no signal?" (Session 20B): on route and trail pages, whether the line's corridor has its maps,
 * elevation, routing data and POIs on the phone, checked again whenever the line changes (a route edited)
 * or a download finishes. [onGaps] gets the stretches missing something, for the page's map; one tap
 * downloads them.
 */
@Composable
fun ReadinessCard(
    name: String,
    line: List<GeoPoint>,
    readiness: OfflineReadiness,
    onGaps: (List<List<GeoPoint>>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by produceState<Readiness?>(null, line) {
        if (line.size < 2) return@produceState
        readiness.observe(line).collect { value = it }
    }
    // No line, nothing to check (Session 23C1): without this the card waited for ever.
    if (line.size < 2) return
    val r = state
    // Never spin for ever (Session 23C1): after a few seconds without an answer, say so.
    val slow by produceState(false, line) {
        value = false
        kotlinx.coroutines.delay(CHECK_TIMEOUT_MS)
        value = true
    }
    LaunchedEffect(r) { onGaps(r?.gaps?.map { it.points }.orEmpty()) }
    Card(
        modifier.fillMaxWidth().testTag(READINESS_TAG),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Text(stringResource(R.string.readiness_title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
            if (r == null && slow) {
                Text(stringResource(R.string.readiness_slow), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else if (r == null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.readiness_checking), style = MaterialTheme.typography.bodySmall)
                }
            } else {
                ReadinessRows(r)
                CellCoverageNote(line)
                ReadinessActions(name, line, r, readiness)
            }
        }
    }
}

/** One row per item: ready, partly, missing, or not in the app yet. */
@Composable
fun ReadinessRows(r: Readiness) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        r.items.forEach { item -> ReadinessRow(item) }
    }
}

@Composable
private fun ReadinessRow(item: ReadinessItem) {
    val (icon, tint) = when (item.status) {
        ReadinessStatus.READY -> R.drawable.ic_check to MaterialTheme.colorScheme.primary
        ReadinessStatus.PARTIAL, ReadinessStatus.MISSING -> R.drawable.ic_info to Color(0xFFD97706)
        ReadinessStatus.NOT_APPLICABLE -> null to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(Modifier.fillMaxWidth().testTag(readinessTag(item.kind)), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        if (icon != null) Icon(painterResource(icon), contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
        else Text("–", color = tint, modifier = Modifier.size(18.dp), style = MaterialTheme.typography.bodyMedium)
        Text(stringResource(kindName(item.kind)), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        val fetched = item.fetchedAt
        Text(
            when {
                // Saved data (the forecast): how old it is says more than "on the phone".
                fetched != null -> stringResource(R.string.readiness_fetched, ago(fetched, Instant.now()))
                item.kind == ReadinessKind.WEATHER && item.status == ReadinessStatus.MISSING -> stringResource(R.string.readiness_not_fetched)
                else -> when (item.status) {
                ReadinessStatus.READY -> stringResource(R.string.readiness_ready)
                ReadinessStatus.PARTIAL -> stringResource(R.string.readiness_partial, (item.coveredShare * 100).roundToInt())
                ReadinessStatus.MISSING -> stringResource(R.string.readiness_missing)
                ReadinessStatus.NOT_APPLICABLE -> stringResource(R.string.readiness_not_applicable)
                }
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (item.status == ReadinessStatus.READY) MaterialTheme.colorScheme.onSurface else tint,
        )
    }
}

@Composable
private fun ReadinessActions(name: String, line: List<GeoPoint>, r: Readiness, readiness: OfflineReadiness) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    when {
        r.ready -> Text(stringResource(R.string.readiness_all_set), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        r.downloading > 0 -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Text(stringResource(R.string.readiness_downloading), style = MaterialTheme.typography.bodySmall)
        }
        else -> {
            Text(stringResource(R.string.readiness_gaps_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FilledTonalButton(
                onClick = {
                    scope.launch {
                        val n = readiness.downloadMissing(name, r, line = line)
                        Toast.makeText(context, if (n > 0) resources.getString(R.string.readiness_started, n) else resources.getString(R.string.readiness_failed), Toast.LENGTH_SHORT).show()
                    }
                },
                modifier = Modifier.testTag(READINESS_DOWNLOAD_TAG),
            ) { Text(stringResource(R.string.readiness_download)) }
        }
    }
}

internal fun kindName(kind: ReadinessKind): Int = when (kind) {
    ReadinessKind.MAPS -> R.string.readiness_maps
    ReadinessKind.ELEVATION -> R.string.readiness_elevation
    ReadinessKind.ROUTING -> R.string.readiness_routing
    ReadinessKind.POIS -> R.string.readiness_pois
    ReadinessKind.WEATHER -> R.string.readiness_weather
    ReadinessKind.CLOSURES -> R.string.readiness_closures
}
