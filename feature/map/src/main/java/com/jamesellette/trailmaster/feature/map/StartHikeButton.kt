/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.jamesellette.trailmaster.core.data.navigation.StartHike
import com.jamesellette.trailmaster.core.model.FollowTarget
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.Readiness
import com.jamesellette.trailmaster.core.model.ReadinessStatus
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import java.util.Locale
import kotlinx.coroutines.launch

const val START_HIKE_TAG = "startHike"
const val START_HIKE_HERE_TAG = "startHike:here"
const val START_HIKE_REVERSED_TAG = "startHike:reversed"
const val START_HIKE_DIRECTIONS_TAG = "startHike:directions"
const val START_HIKE_ANYWAY_TAG = "startHike:anyway"
const val START_HIKE_DOWNLOAD_TAG = "startHike:download"
const val START_HIKE_GO_ANYWAY_TAG = "startHike:notReadyGo"

/**
 * "Start hike" (Session 20A): one tap starts recording and following [target]'s [line]. First (Session
 * 20B) the offline readiness check: if something isn't downloaded, it says what, offers to download the
 * missing parts, and lets the hiker start anyway. Away from the start, it asks too: join the line here,
 * walk it from the other end, or get directions to the start. Then [onStarted] opens the Record tab, which
 * starts the recording.
 */
@Composable
fun StartHikeButton(
    target: FollowTarget,
    line: List<GeoPoint>,
    startHike: StartHike,
    onStarted: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var asking by remember { mutableStateOf<StartHike.Where?>(null) }
    var notReady by remember { mutableStateOf<Readiness?>(null) }
    fun go(t: FollowTarget) {
        asking = null
        scope.launch {
            startHike.begin(t, line)
            onStarted()
        }
    }
    fun whereNext() {
        notReady = null
        scope.launch {
            val w = startHike.where(line)
            if (w == null || w.atStart) go(target) else asking = w
        }
    }
    Button(
        onClick = {
            scope.launch {
                val r = runCatching { startHike.readiness.check(line) }.getOrNull()
                if (r == null || r.ready) whereNext() else notReady = r
            }
        },
        enabled = line.size >= 2,
        modifier = modifier.fillMaxWidth().height(52.dp).testTag(START_HIKE_TAG),
    ) { Text(stringResource(R.string.start_hike), style = MaterialTheme.typography.titleMedium) }

    notReady?.let { r ->
        AlertDialog(
            onDismissRequest = { notReady = null },
            title = { Text(stringResource(R.string.start_hike_not_ready_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    Text(stringResource(R.string.start_hike_not_ready_body))
                    ReadinessRows(r.copy(items = r.items.filter { it.status == ReadinessStatus.PARTIAL || it.status == ReadinessStatus.MISSING }))
                }
            },
            confirmButton = {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    TextButton(
                        onClick = {
                            notReady = null
                            scope.launch {
                                val n = startHike.readiness.downloadMissing(target.name, r, line = line)
                                Toast.makeText(context, if (n > 0) context.getString(R.string.readiness_started, n) else context.getString(R.string.readiness_failed), Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier.testTag(START_HIKE_DOWNLOAD_TAG),
                    ) { Text(stringResource(R.string.readiness_download)) }
                    TextButton(onClick = { whereNext() }, modifier = Modifier.testTag(START_HIKE_GO_ANYWAY_TAG)) { Text(stringResource(R.string.start_hike_anyway)) }
                    TextButton(onClick = { notReady = null }) { Text(stringResource(R.string.start_hike_cancel)) }
                }
            },
        )
    }

    asking?.let { w ->
        val units = TrailTheme.units
        AlertDialog(
            onDismissRequest = { asking = null },
            title = { Text(stringResource(R.string.start_hike_away_title)) },
            text = {
                Text(
                    if (w.onLine) stringResource(R.string.start_hike_on_line, units.distance(w.awayMeters).toString(), units.distance(w.alongMeters).toString())
                    else stringResource(R.string.start_hike_away, units.distance(w.awayMeters).toString()),
                )
            },
            confirmButton = {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    if (w.onLine) {
                        TextButton(onClick = { go(target) }, modifier = Modifier.testTag(START_HIKE_HERE_TAG)) { Text(stringResource(R.string.start_hike_here)) }
                    }
                    if (w.nearEnd) {
                        TextButton(onClick = { go(target.copy(reversed = !target.reversed)) }, modifier = Modifier.testTag(START_HIKE_REVERSED_TAG)) {
                            Text(stringResource(R.string.start_hike_reversed))
                        }
                    }
                    if (!w.onLine) {
                        TextButton(onClick = { asking = null; directions(context, line.first()) }, modifier = Modifier.testTag(START_HIKE_DIRECTIONS_TAG)) {
                            Text(stringResource(R.string.start_hike_directions))
                        }
                        TextButton(onClick = { go(target) }, modifier = Modifier.testTag(START_HIKE_ANYWAY_TAG)) { Text(stringResource(R.string.start_hike_anyway)) }
                    }
                    TextButton(onClick = { asking = null }) { Text(stringResource(R.string.start_hike_cancel)) }
                }
            },
        )
    }
}

/**
 * Driving or walking directions to [to] in the user's maps app (Session 20A, the trailhead approach). The
 * Google Maps directions link opens the Google Maps app where it's installed, a browser otherwise; with
 * neither, a plain geo: link lets any maps app take it.
 */
fun directions(context: Context, to: GeoPoint) {
    val destination = "%.6f,%.6f".format(Locale.ROOT, to.latitude, to.longitude)
    val links = listOf(
        Uri.parse("https://www.google.com/maps/dir/?api=1&destination=$destination"),
        Uri.parse("geo:$destination?q=$destination"),
    )
    for (uri in links) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        } catch (e: ActivityNotFoundException) {
            continue
        }
    }
    Toast.makeText(context, R.string.start_hike_no_maps, Toast.LENGTH_SHORT).show()
}
