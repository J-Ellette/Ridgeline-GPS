/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.wear

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.foundation.pager.HorizontalPager
import androidx.wear.compose.foundation.pager.rememberPagerState
import androidx.wear.compose.material3.AlertDialog
import androidx.wear.compose.material3.AlertDialogDefaults
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.ColorScheme
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.HorizontalPagerScaffold
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import com.jamesellette.trailmaster.core.model.Compass
import com.jamesellette.trailmaster.core.model.MarkerKind
import com.jamesellette.trailmaster.core.model.UnitFormatter
import com.jamesellette.trailmaster.core.watch.WatchAction
import com.jamesellette.trailmaster.core.watch.WatchAlert
import com.jamesellette.trailmaster.core.watch.WatchAlertKind
import com.jamesellette.trailmaster.core.watch.WatchCommand
import com.jamesellette.trailmaster.core.watch.WatchGps
import com.jamesellette.trailmaster.core.watch.WatchGuidance
import com.jamesellette.trailmaster.core.watch.WatchHike
import com.jamesellette.trailmaster.core.watch.WatchState
import kotlin.math.roundToInt

/** The phone app's dark colours. */
private val Colors = ColorScheme(
    primary = Color(0xFF9AD4A1),
    onPrimary = Color(0xFF00391B),
    primaryContainer = Color(0xFF13522A),
    onPrimaryContainer = Color(0xFFB6F0BC),
    surfaceContainerLow = Color(0xFF1A1F1A),
    surfaceContainer = Color(0xFF262D26),
    surfaceContainerHigh = Color(0xFF333B33),
    onSurface = Color(0xFFE2E3DD),
    onSurfaceVariant = Color(0xFFC1C9BF),
    outline = Color(0xFF8B938A),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
)

@Composable
fun WatchTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = Colors, content = content)

/** What the buttons do. */
class WatchActions(
    val send: (WatchCommand) -> Unit,
    val lookAgain: () -> Unit,
    val allowHeartRate: () -> Unit,
    val dismissAlert: () -> Unit,
)

private enum class Page { CONTROLS, NUMBERS, FOLLOW, MAP, COMPASS }

@Composable
fun WatchScreen(
    view: HikeView,
    alert: WatchAlert?,
    stale: Boolean,
    ambient: Boolean,
    busy: Boolean,
    notice: String?,
    heartRateAllowed: Boolean,
    actions: WatchActions,
) {
    WatchTheme {
        AppScaffold {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                when {
                    ambient && view.hiking -> Dimmed(view, stale)
                    view.hiking -> Hike(view, stale, busy, heartRateAllowed, actions)
                    else -> Start(view, busy, actions)
                }
                if (alert != null && !ambient) AlertOver(alert, actions.dismissAlert)
                else if (notice != null && !ambient) NoticeOver(notice)
            }
        }
    }
}

// --- Before a hike ---

@Composable
private fun Start(view: HikeView, busy: Boolean, actions: WatchActions) {
    val list = rememberTransformingLazyColumnState()
    ScreenScaffold(scrollState = list) { padding ->
        TransformingLazyColumn(state = list, contentPadding = padding) {
            item { ListHeader { Text(stringResource(R.string.app_name)) } }
            item {
                Text(
                    stringResource(
                        when (view.phone) {
                            PhoneStatus.LOOKING -> R.string.looking
                            PhoneStatus.READY -> R.string.ready
                            PhoneStatus.OUT_OF_REACH -> R.string.out_of_reach
                            PhoneStatus.NO_APP -> R.string.no_phone_app
                        },
                    ),
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                )
            }
            item {
                if (view.phone == PhoneStatus.READY) {
                    Wide(stringResource(if (busy) R.string.starting else R.string.start), enabled = !busy, main = true) { actions.send(WatchCommand(WatchAction.START)) }
                } else if (view.phone != PhoneStatus.LOOKING) {
                    Wide(stringResource(R.string.try_again), enabled = !busy, onClick = actions.lookAgain)
                }
            }
        }
    }
}

// --- During a hike ---

@Composable
private fun Hike(view: HikeView, stale: Boolean, busy: Boolean, heartRateAllowed: Boolean, actions: WatchActions) {
    val pages = if (view.state.following != null) Page.entries else Page.entries - Page.FOLLOW
    val pager = rememberPagerState(initialPage = 1) { pages.size }
    var stopping by remember { mutableStateOf(false) }
    var marking by rememberSaveable { mutableStateOf(false) }

    HorizontalPagerScaffold(pagerState = pager) {
        HorizontalPager(state = pager, key = { pages.getOrNull(it) ?: it }) { index ->
            when (pages.getOrNull(index)) {
                Page.CONTROLS -> Controls(view.state, busy, heartRateAllowed, actions, onStop = { stopping = true }, onMarker = { marking = true })
                Page.NUMBERS -> Numbers(view, stale)
                Page.FOLLOW -> view.state.following?.let { Follow(it, view.state, on = pager.currentPage == index) }
                Page.MAP -> MapPage(view, on = pager.currentPage == index)
                Page.COMPASS -> CompassPage(view.state, on = pager.currentPage == index)
                null -> Unit
            }
        }
    }

    AlertDialog(
        visible = stopping,
        onDismissRequest = { stopping = false },
        title = { Text(stringResource(R.string.stop_question), textAlign = TextAlign.Center) },
        confirmButton = {
            AlertDialogDefaults.ConfirmButton(onClick = {
                stopping = false
                actions.send(WatchCommand(WatchAction.STOP))
            })
        },
        dismissButton = { AlertDialogDefaults.DismissButton(onClick = { stopping = false }) },
    )
    AlertDialog(
        visible = marking,
        onDismissRequest = { marking = false },
        title = { Text(stringResource(R.string.marker_here), textAlign = TextAlign.Center) },
    ) {
        items(MARKERS.size) { i ->
            val (kind, name) = MARKERS[i]
            val label = stringResource(name)
            Wide(label) {
                marking = false
                actions.send(WatchCommand(WatchAction.MARKER, markerKind = kind.name, markerLabel = label))
            }
        }
    }
}

private val MARKERS = listOf(
    MarkerKind.NOTE to R.string.marker_note,
    MarkerKind.CHECK_ON_RETURN to R.string.marker_check_on_return,
    MarkerKind.WATER_DRY to R.string.marker_water_dry,
    MarkerKind.CAR_PARKED to R.string.marker_car_parked,
)

@Composable
private fun Controls(state: WatchState, busy: Boolean, heartRateAllowed: Boolean, actions: WatchActions, onStop: () -> Unit, onMarker: () -> Unit) {
    val list = rememberTransformingLazyColumnState()
    val paused = state.hike == WatchHike.PAUSED
    ScreenScaffold(scrollState = list) { padding ->
        TransformingLazyColumn(state = list, contentPadding = padding) {
            item { ListHeader { Text(stringResource(if (paused) R.string.paused else R.string.recording)) } }
            item {
                Wide(stringResource(if (paused) R.string.resume else R.string.pause), enabled = !busy, main = true) {
                    actions.send(WatchCommand(if (paused) WatchAction.RESUME else WatchAction.PAUSE))
                }
            }
            item { Wide(stringResource(R.string.marker), enabled = !busy, onClick = onMarker) }
            item {
                if (state.following == null) {
                    Wide(stringResource(R.string.return_to_start), enabled = !busy) { actions.send(WatchCommand(WatchAction.RETURN_TO_START)) }
                } else {
                    Wide(stringResource(R.string.stop_following), enabled = !busy) { actions.send(WatchCommand(WatchAction.STOP_FOLLOWING)) }
                }
            }
            if (!heartRateAllowed) item { Wide(stringResource(R.string.allow_heart_rate), onClick = actions.allowHeartRate) }
            item { Wide(stringResource(R.string.stop), enabled = !busy, onClick = onStop) }
        }
    }
}

@Composable
private fun Numbers(view: HikeView, stale: Boolean) {
    val state = view.state
    val units = remember(state.units) { UnitFormatter(state.units) }
    Centred {
        Warning(state, stale)
        val distance = units.distance(state.distanceMeters)
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(distance.value, style = MaterialTheme.typography.numeralLarge, color = MaterialTheme.colorScheme.primary)
            Text(distance.unit, Modifier.padding(bottom = 6.dp), style = MaterialTheme.typography.titleMedium)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Stat(stringResource(R.string.moving), units.clock(state.movingMillis / 1000))
            Stat(stringResource(R.string.climb), units.elevation(state.ascentMeters).toString())
        }
        Spacer(Modifier.height(4.dp))
        Stat(stringResource(R.string.heart_rate), view.heartRate?.toString() ?: stringResource(R.string.none))
    }
}

/** The line being followed: how far off it, or what's next and what's left. */
@Composable
private fun Follow(g: WatchGuidance, state: WatchState, on: Boolean) {
    val units = remember(state.units) { UnitFormatter(state.units) }
    Centred {
        Text(g.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        val nextMeters = g.nextMeters
        val turn = g.turn
        val turnMeters = g.turnMeters
        when {
            g.arrived -> Text(stringResource(R.string.arrived), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
            g.offRoute -> {
                Text(stringResource(R.string.off_route), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.error)
                WayArrow(g, state, on, MaterialTheme.colorScheme.error)
                Text(stringResource(R.string.off_by, units.distance(g.offMeters).toString()), style = MaterialTheme.typography.bodyMedium)
            }
            turn != null && turnMeters != null && turnMeters <= TURN_SHOWN_METERS -> {
                Arrow(g.turnDegrees ?: 0f, MaterialTheme.colorScheme.primary)
                val what = turn.replaceFirstChar { it.titlecase() }
                Text(if (turnMeters <= AT_METERS) what else stringResource(R.string.in_distance, what, units.distance(turnMeters).toString()), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            }
            else -> {
                WayArrow(g, state, on, MaterialTheme.colorScheme.primary)
                val name = g.nextName
                if (name != null && nextMeters != null) {
                    Text(stringResource(R.string.in_distance, name, units.distance(nextMeters).toString()), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        val left = g.remainingMeters
        if (left != null && !g.arrived) {
            val distance = stringResource(R.string.left, units.distance(left).toString())
            Text(g.remainingSeconds?.let { stringResource(R.string.left_time, distance, units.duration(it)) } ?: distance, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
        }
    }
}

/** An arrow the way to walk, turning with the watch; nothing without a bearing or a compass. */
@Composable
private fun WayArrow(g: WatchGuidance, state: WatchState, on: Boolean, color: Color) {
    val bearing = g.bearing ?: return
    val heading = trueHeading(state, on) ?: return
    Arrow(Compass.difference(heading, bearing).toFloat(), color)
}

@Composable
private fun trueHeading(state: WatchState, on: Boolean): Double? =
    rememberMagneticHeading(LocalContext.current, on)?.let { Compass.magneticToTrue(it, state.declination ?: 0.0) }

@Composable
private fun Arrow(degrees: Float, color: Color) {
    val described = stringResource(R.string.way, "${degrees.roundToInt()}°")
    Canvas(Modifier.size(52.dp).semantics { contentDescription = described }) { rotate(degrees) { arrow(color) } }
}

private fun DrawScope.arrow(color: Color) {
    val path = Path().apply {
        moveTo(size.width / 2, size.height * 0.05f)
        lineTo(size.width * 0.85f, size.height * 0.9f)
        lineTo(size.width / 2, size.height * 0.7f)
        lineTo(size.width * 0.15f, size.height * 0.9f)
        close()
    }
    drawPath(path, color)
}

@Composable
private fun CompassPage(state: WatchState, on: Boolean) {
    val heading = trueHeading(state, on)
    val units = remember(state.units) { UnitFormatter(state.units) }
    val bearing = state.following?.bearing
    val ring = MaterialTheme.colorScheme.outline
    val north = MaterialTheme.colorScheme.error
    val way = MaterialTheme.colorScheme.primary
    // No clock here: it would cover north.
    ScreenScaffold(timeText = {}) {
        if (heading != null) {
            // Marks round the edge: north in red, the way to go in green.
            Canvas(Modifier.fillMaxSize().padding(4.dp)) {
                for (tick in 0 until 360 step 30) {
                    rotate((tick - heading).toFloat()) {
                        val length = if (tick == 0) 16.dp.toPx() else 7.dp.toPx()
                        drawLine(if (tick == 0) north else ring, Offset(size.width / 2, 0f), Offset(size.width / 2, length), strokeWidth = if (tick == 0) 6.dp.toPx() else 2.dp.toPx())
                    }
                }
                if (bearing != null) {
                    rotate((bearing - heading).toFloat()) { drawCircle(way, 7.dp.toPx(), Offset(size.width / 2, 12.dp.toPx())) }
                }
            }
        }
        Centred {
            if (heading == null) {
                Text(stringResource(R.string.no_compass), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            } else {
                val declination = state.declination
                val magnetic = state.magneticNorth && declination != null
                val shown = if (magnetic && declination != null) Compass.trueToMagnetic(heading, declination) else heading
                Text(
                    stringResource(if (magnetic) R.string.heading_magnetic else R.string.heading, shown.roundToInt() % 360, Compass.point(heading)),
                    style = MaterialTheme.typography.numeralSmall,
                )
            }
            state.altitudeMeters?.let { Text(stringResource(R.string.elevation, units.elevation(it).toString()), style = MaterialTheme.typography.bodySmall) }
            Text(state.coordinates ?: stringResource(R.string.no_position), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
        }
    }
}

// --- Over the top, and dimmed ---

/** Off route, or a turn: the whole screen, until it's tapped or has been up long enough. */
@Composable
private fun AlertOver(alert: WatchAlert, onDismiss: () -> Unit) {
    val off = alert.kind == WatchAlertKind.OFF_ROUTE
    val background = if (off) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer
    val colour = if (off) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer
    Box(Modifier.fillMaxSize().background(background).clickable(onClick = onDismiss)) {
        Centred {
            alert.turnDegrees?.let { Arrow(it, colour) }
            Text(alert.title, style = MaterialTheme.typography.titleLarge, color = colour, textAlign = TextAlign.Center)
            Text(alert.text, style = MaterialTheme.typography.bodyMedium, color = colour, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun NoticeOver(text: String) {
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Centred { Text(text, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center) }
    }
}

/** Wrist down: a few thin figures on black, updated now and then. */
@Composable
private fun Dimmed(view: HikeView, stale: Boolean) {
    val state = view.state
    val units = remember(state.units) { UnitFormatter(state.units) }
    Centred {
        Warning(state, stale)
        Text(units.distance(state.distanceMeters).toString(), style = MaterialTheme.typography.displayMedium, color = Color.White)
        val g = state.following
        val left = g?.remainingMeters
        when {
            g?.offRoute == true -> Text(stringResource(R.string.off_route), style = MaterialTheme.typography.titleMedium, color = Color.White)
            left != null -> Text(stringResource(R.string.left, units.distance(left).toString()), style = MaterialTheme.typography.titleMedium, color = Color.LightGray)
            else -> Text(units.duration(state.movingMillis / 1000), style = MaterialTheme.typography.titleMedium, color = Color.LightGray)
        }
    }
}

// --- Pieces ---

@Composable
private fun Centred(content: @Composable () -> Unit) {
    // Scrolls when large text doesn't fit.
    Box(Modifier.fillMaxSize().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) { content() }
    }
}

/** The one thing wrong with the numbers, if anything is. */
@Composable
private fun Warning(state: WatchState, stale: Boolean) {
    val text = when {
        stale -> R.string.stale
        state.hike == WatchHike.PAUSED -> R.string.paused
        state.gps == WatchGps.OFF -> R.string.gps_off
        state.gps == WatchGps.NONE -> R.string.gps_none
        state.gps == WatchGps.POOR -> R.string.gps_poor
        else -> return
    }
    Text(stringResource(text), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
}

@Composable
private fun Stat(label: String, value: String, style: TextStyle = MaterialTheme.typography.titleMedium) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = style)
    }
}

@Composable
private fun Wide(label: String, enabled: Boolean = true, main: Boolean = false, onClick: () -> Unit) {
    if (main) {
        Button(onClick, Modifier.fillMaxWidth(), enabled = enabled) { Text(label, Modifier.fillMaxWidth(), textAlign = TextAlign.Center) }
    } else {
        FilledTonalButton(onClick, Modifier.fillMaxWidth(), enabled = enabled) { Text(label, Modifier.fillMaxWidth(), textAlign = TextAlign.Center) }
    }
}

/** The next turn takes over the page from this far. */
private const val TURN_SHOWN_METERS = 500.0
private const val AT_METERS = 25.0
