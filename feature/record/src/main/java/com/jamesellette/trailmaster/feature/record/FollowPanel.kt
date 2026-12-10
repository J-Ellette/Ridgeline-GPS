/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.record

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jamesellette.trailmaster.core.data.recording.RecorderState
import com.jamesellette.trailmaster.core.model.Compass
import com.jamesellette.trailmaster.core.model.CoordinateParser
import com.jamesellette.trailmaster.core.model.Coordinates
import com.jamesellette.trailmaster.core.model.FollowKind
import com.jamesellette.trailmaster.core.model.FollowTarget
import com.jamesellette.trailmaster.core.model.GapNote
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.Guidance
import com.jamesellette.trailmaster.core.model.Retrace
import com.jamesellette.trailmaster.core.model.TrackGap
import com.jamesellette.trailmaster.core.model.NamedPoint
import com.jamesellette.trailmaster.core.ui.theme.LocalCoordinateFormat
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.model.NorthReference
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

const val FOLLOW_CARD_TAG = "record:follow"
const val FOLLOW_ROUTE_TAG = "record:follow-route"
const val FOLLOW_RETURN_TAG = "record:follow-return"
const val FOLLOW_POINT_TAG = "record:follow-point"
const val FOLLOW_STOP_TAG = "record:follow-stop"
const val FOLLOW_GAP_TAG = "record:follow-gap"
const val FOLLOW_OFF_ROUTE_TAG = "record:off-route"
const val SHARE_POSITION_TAG = "record:share-position"

/**
 * Follow mode on the Record tab (Session 20A): progress along the line, what's left, the time to finish
 * and ETA, the next waypoint, and when off route an arrow back to the line. Without a target, the
 * buttons to pick one.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FollowSection(s: RecorderState.Active, viewModel: RecordViewModel, north: NorthReference) {
    val following by viewModel.following.collectAsStateWithLifecycle()
    val guidance by viewModel.guidance.collectAsStateWithLifecycle()
    var picking by rememberSaveable { mutableStateOf(false) }
    var goingTo by rememberSaveable { mutableStateOf(false) }
    val startName = stringResource(R.string.follow_start_name)
    val target = following
    if (target == null) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            OutlinedButton(onClick = { picking = true }, modifier = Modifier.testTag(FOLLOW_ROUTE_TAG)) { Text(stringResource(R.string.follow_route)) }
            OutlinedButton(
                onClick = { viewModel.returnToStart(startName) },
                enabled = s.stats.distanceMeters >= MIN_RETURN_METERS,
                modifier = Modifier.testTag(FOLLOW_RETURN_TAG),
            ) { Text(stringResource(R.string.follow_return)) }
            OutlinedButton(onClick = { goingTo = true }, modifier = Modifier.testTag(FOLLOW_POINT_TAG)) { Text(stringResource(R.string.follow_point)) }
        }
    } else {
        // The guidance belongs to this target once it's been worked out from a position.
        FollowCard(target, guidance?.takeIf { it.target == target || target.kind == FollowKind.RETURN }, north, viewModel, onStop = viewModel::stopFollowing)
    }
    if (picking) FollowPicker(viewModel, onDismiss = { picking = false })
    if (goingTo) GoToPicker(viewModel, onDismiss = { goingTo = false })
}

@Composable
private fun FollowCard(target: FollowTarget, g: Guidance?, north: NorthReference, viewModel: RecordViewModel, onStop: () -> Unit) {
    val units = TrailTheme.units
    val profile by viewModel.profileAhead.collectAsStateWithLifecycle()
    // Following your track back (Session 23H): its gaps, and where the hiker is against them.
    val gapNote = rememberGapNote(viewModel, target, g)
    val off = g?.offRoute == true && gapNote !is GapNote.Inside
    Card(
        Modifier.fillMaxWidth().testTag(FOLLOW_CARD_TAG),
        colors = if (off) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer) else CardDefaults.cardColors(),
    ) {
        Column(Modifier.padding(Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Text(
                stringResource(
                    when (target.kind) {
                        FollowKind.POINT -> R.string.follow_heading_to
                        FollowKind.RETURN -> R.string.follow_returning
                        else -> R.string.follow_following
                    },
                    target.name,
                ),
                style = MaterialTheme.typography.titleMedium,
            )
            if (g == null) {
                Text(stringResource(R.string.follow_waiting), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                when {
                    g.arrived -> Text(stringResource(R.string.follow_arrived), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    off -> OffRoute(g, north)
                    target.kind == FollowKind.POINT -> PointerTo(g, north)
                }
                if (!g.arrived) gapNote?.let { GapRow(it) }
                // Session 20B: the next junction and difficult section, while on the line.
                if (!off && !g.arrived && target.kind != FollowKind.POINT) {
                    CueRow(g, viewModel)
                    SectionRow(g, viewModel)
                }
                LinearProgressIndicator(progress = { g.progress }, modifier = Modifier.fillMaxWidth())
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    Figure(stringResource(R.string.follow_left), units.distance(g.remainingMeters).toString())
                    if (target.kind != FollowKind.POINT) Figure(stringResource(R.string.follow_done), units.distance(g.alongMeters).toString())
                    Figure(stringResource(R.string.follow_to_finish), g.remainingTime?.let { units.duration(it.seconds) } ?: "--")
                    Figure(stringResource(R.string.follow_eta), g.eta?.let { clockTime(it) } ?: "--")
                }
                val next = g.next
                if (next != null && target.kind != FollowKind.POINT && g.nextMeters != null) {
                    Text(
                        stringResource(R.string.follow_next, next.name.ifBlank { stringResource(R.string.follow_finish) }, units.distance(g.nextMeters!!).toString()),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                // The elevation ahead, by default (Session 20B).
                val p = profile
                if (p != null && target.kind != FollowKind.POINT && !g.arrived) ProfileAhead(p, g.alongMeters)
            }
            TextButton(onClick = onStop, modifier = Modifier.testTag(FOLLOW_STOP_TAG)) { Text(stringResource(R.string.follow_stop)) }
        }
    }
}

/** "Off route: the line is 120 m west", with an arrow that turns with the phone. */
@Composable
private fun OffRoute(g: Guidance, north: NorthReference) {
    val units = TrailTheme.units
    val bearing = g.bearingDegrees
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m), modifier = Modifier.testTag(FOLLOW_OFF_ROUTE_TAG)) {
        bearing?.let { WayArrow(it, g.nearest) }
        Column {
            Text(stringResource(R.string.follow_off_route), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
            Text(
                if (bearing != null) stringResource(R.string.follow_line_is, units.distance(g.offMeters).toString(), bearingText(bearing, g.nearest, north))
                else stringResource(R.string.follow_line_is_near, units.distance(g.offMeters).toString()),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/** Heading for a point: the arrow, and the bearing and distance. */
@Composable
private fun PointerTo(g: Guidance, north: NorthReference) {
    val units = TrailTheme.units
    val bearing = g.bearingDegrees ?: return
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
        WayArrow(bearing, g.nearest)
        Text(stringResource(R.string.follow_point_is, units.distance(g.remainingMeters).toString(), bearingText(bearing, g.nearest, north)), style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun bearingText(trueBearing: Double, at: GeoPoint, north: NorthReference): String {
    // In the chosen north, like the Record tab's heading (Session 18B).
    val declination = remember(at.latitude.roundToInt(), at.longitude.roundToInt()) { declinationAt(at) }
    val shown = Compass.shown(trueBearing, north, declination)
    val mark = stringResource(if (north == NorthReference.MAGNETIC) R.string.record_heading_magnetic else R.string.record_heading_true)
    return "${shown.roundToInt() % 360}°$mark ${Compass.point(trueBearing)}"
}

/**
 * An arrow towards [trueBearing]. With a compass it points the way relative to the phone (held flat, top
 * forward); without one it's drawn against north, with "N" marked.
 */
@Composable
private fun WayArrow(trueBearing: Double, at: GeoPoint) {
    val context = LocalContext.current
    val reading = rememberCompassReading(context)
    val declination = remember(at.latitude.roundToInt(), at.longitude.roundToInt()) { declinationAt(at) }
    val phoneTrue = reading.magneticHeading?.let { Compass.magneticToTrue(it, declination) }
    val angle = (trueBearing - (phoneTrue ?: 0.0)).toFloat()
    val color = MaterialTheme.colorScheme.error
    val described = stringResource(R.string.follow_arrow, "${trueBearing.roundToInt() % 360}°")
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.semantics { contentDescription = described }) {
        Canvas(Modifier.size(56.dp)) {
            rotate(angle) {
                val w = size.width
                val h = size.height
                val path = Path().apply {
                    moveTo(w / 2, 0f)
                    lineTo(w * 0.85f, h * 0.9f)
                    lineTo(w / 2, h * 0.7f)
                    lineTo(w * 0.15f, h * 0.9f)
                    close()
                }
                drawPath(path, color)
                drawCircle(color.copy(alpha = 0.15f), radius = w / 2, center = Offset(w / 2, h / 2))
            }
        }
        if (phoneTrue == null) Text(stringResource(R.string.follow_arrow_north), style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun Figure(label: String, value: String) {
    Column(Modifier.width(96.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium)
    }
}

private fun clockTime(at: Instant): String = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withZone(ZoneId.systemDefault()).format(at)

/** Saved routes and trails on the Wishlist or Done list. */
@Composable
private fun FollowPicker(viewModel: RecordViewModel, onDismiss: () -> Unit) {
    val choices by viewModel.followChoices.collectAsStateWithLifecycle()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.follow_route_title)) },
        text = {
            if (choices.isEmpty()) {
                Text(stringResource(R.string.follow_route_none))
            } else {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(choices, key = { "${it.kind}:${it.id}" }) { c ->
                        Column(Modifier.fillMaxWidth().clickable { viewModel.follow(c); onDismiss() }.padding(vertical = Spacing.m)) {
                            Text(c.name, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                stringResource(if (c.kind == FollowKind.ROUTE) R.string.follow_kind_route else R.string.follow_kind_trail),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.follow_cancel)) } },
    )
}

/** Head for a point: typed coordinates, this hike's markers, saved places, waypoints, or what's nearby. */
@Composable
private fun GoToPicker(viewModel: RecordViewModel, onDismiss: () -> Unit) {
    val choices by viewModel.pointChoices.collectAsStateWithLifecycle()
    val nearby by viewModel.nearbyPoints.collectAsStateWithLifecycle()
    val units = TrailTheme.units
    var typed by rememberSaveable { mutableStateOf("") }
    val parsed = remember(typed) { CoordinateParser.parse(typed) }
    val typedName = stringResource(R.string.follow_typed_name)
    LaunchedEffect(Unit) { viewModel.loadNearby() }
    fun go(p: NamedPoint) {
        viewModel.goTo(p)
        onDismiss()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.follow_point_title)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 480.dp)) {
                item {
                    OutlinedTextField(
                        value = typed,
                        onValueChange = { typed = it },
                        label = { Text(stringResource(R.string.follow_coordinates)) },
                        placeholder = { Text("39.9985, -105.2931") },
                        supportingText = {
                            Text(
                                when {
                                    typed.isBlank() -> stringResource(R.string.follow_coordinates_hint)
                                    parsed == null -> stringResource(R.string.follow_coordinates_bad)
                                    else -> Coordinates.decimal(parsed)
                                },
                            )
                        },
                        isError = typed.isNotBlank() && parsed == null,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("record:goto-coordinates"),
                    )
                    TextButton(onClick = { parsed?.let { go(NamedPoint(typedName.format(Locale.getDefault(), Coordinates.decimal(it)), it)) } }, enabled = parsed != null) {
                        Text(stringResource(R.string.follow_go_there))
                    }
                }
                if (choices.isNotEmpty()) item { Heading(stringResource(R.string.follow_point_saved)) }
                items(choices) { p -> PointRow(p.name, null) { go(p) } }
                if (nearby.isNotEmpty()) item { Heading(stringResource(R.string.follow_point_nearby)) }
                items(nearby) { (p, d) -> PointRow(p.name, units.distance(d).toString()) { go(p) } }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.follow_cancel)) } },
    )
}

@Composable
private fun Heading(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = Spacing.m, bottom = Spacing.xs))
}

@Composable
private fun PointRow(name: String, detail: String?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = Spacing.s), verticalAlignment = Alignment.CenterVertically) {
        Text(name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

/**
 * "Share my position" (Session 20A): the current or last known position, its time and accuracy, in the
 * chosen format and in decimal degrees, with a map link. Plain text, so it goes by SMS without data.
 */
@Composable
internal fun SharePositionButton(viewModel: RecordViewModel, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val format = LocalCoordinateFormat.current
    var none by remember { mutableStateOf(false) }
    OutlinedButton(
        onClick = {
            scope.launch {
                val at = viewModel.lastPosition()
                if (at == null) {
                    none = true
                } else {
                    sharePosition(context, at.point, at.time, at.accuracyMeters, Coordinates.format(at.point, format))
                }
            }
        },
        modifier = modifier.testTag(SHARE_POSITION_TAG),
    ) { Text(stringResource(R.string.share_position)) }
    if (none) Text(stringResource(R.string.share_position_none), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
}

private fun sharePosition(context: Context, point: GeoPoint, time: Instant, accuracy: Float?, formatted: String) {
    val decimal = Coordinates.decimal(point)
    val accuracyText = accuracy?.let { context.getString(R.string.share_position_accuracy, it.roundToInt()) }.orEmpty()
    val text = context.getString(
        R.string.share_position_text,
        clockTime(time) + " " + DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withZone(ZoneId.systemDefault()).format(time),
        accuracyText,
        if (formatted == decimal) decimal else "$formatted\n$decimal",
        "https://www.google.com/maps/search/?api=1&query=${"%.6f,%.6f".format(Locale.ROOT, point.latitude, point.longitude)}",
    )
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, context.getString(R.string.share_position)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** "Follow my track back" needs some track to walk back along. */
private const val MIN_RETURN_METERS = 50.0

/** The followed line's gaps (only following your track back has any), and what to say about them here. */
@Composable
private fun rememberGapNote(viewModel: RecordViewModel, target: FollowTarget, g: Guidance?): GapNote? {
    val line by viewModel.followLine.collectAsStateWithLifecycle()
    val gaps: List<TrackGap> = line?.takeIf { it.target.kind == target.kind && it.target.id == target.id }?.gaps.orEmpty()
    if (gaps.isEmpty() || g == null) return null
    return Retrace.noteAt(gaps, g.alongMeters)
}

/**
 * A gap in your own track (Session 23H): nothing was recorded there (a pause walked on from, or lost GPS),
 * so the line across it is straight and only a guess. Shown on the way to it and while in it.
 */
@Composable
private fun GapRow(note: GapNote) {
    val units = TrailTheme.units
    val text = when (note) {
        is GapNote.Inside -> stringResource(R.string.follow_gap_inside, units.distance(note.gap.meters).toString(), units.distance(note.leftMeters).toString())
        is GapNote.Ahead -> stringResource(R.string.follow_gap_ahead, units.distance(note.inMeters).toString(), units.distance(note.gap.meters).toString())
    }
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = if (note is GapNote.Inside) FontWeight.SemiBold else null,
        color = MaterialTheme.colorScheme.tertiary,
        modifier = Modifier.testTag(FOLLOW_GAP_TAG),
    )
}

/**
 * The next thing to know while following (Session 23C2), for the stats sheet's smaller heights: off route
 * with its arrow, the way to a point, or the next junction cue or named place. [oneLine] gives a single
 * line of text for the Map only bar. Nothing when nothing is being followed.
 */
@Composable
internal fun FollowCue(viewModel: RecordViewModel, north: NorthReference, oneLine: Boolean, modifier: Modifier = Modifier) {
    val following by viewModel.following.collectAsStateWithLifecycle()
    val guidance by viewModel.guidance.collectAsStateWithLifecycle()
    val target = following ?: return
    val g = guidance?.takeIf { it.target == target || target.kind == FollowKind.RETURN }
    val units = TrailTheme.units
    val gapNote = rememberGapNote(viewModel, target, g)
    val nextLine = g?.let { gg ->
        val next = gg.next
        val meters = gg.nextMeters
        if (next != null && meters != null && target.kind != FollowKind.POINT) {
            stringResource(R.string.follow_next, next.name.ifBlank { stringResource(R.string.follow_finish) }, units.distance(meters).toString())
        } else null
    }
    if (oneLine) {
        val off = g?.offRoute == true && gapNote !is GapNote.Inside
        val text = when {
            g == null -> stringResource(R.string.follow_waiting)
            g.arrived -> stringResource(R.string.follow_arrived)
            gapNote is GapNote.Inside -> stringResource(R.string.follow_gap_short, units.distance(gapNote.leftMeters).toString())
            off -> stringResource(R.string.follow_off_route_short, units.distance(g.offMeters).toString())
            target.kind == FollowKind.POINT -> g.bearingDegrees?.let { b ->
                stringResource(R.string.follow_point_is, units.distance(g.remainingMeters).toString(), bearingText(b, g.nearest, north))
            } ?: stringResource(R.string.follow_left_short, units.distance(g.remainingMeters).toString())
            else -> viewModel.cueWords(g, units) ?: nextLine ?: stringResource(R.string.follow_left_short, units.distance(g.remainingMeters).toString())
        }
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (off) FontWeight.Bold else null,
            color = if (off) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = modifier,
        )
        return
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        when {
            g == null -> Text(stringResource(R.string.follow_waiting), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            g.arrived -> Text(stringResource(R.string.follow_arrived), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            gapNote is GapNote.Inside -> GapRow(gapNote)
            g.offRoute -> OffRoute(g, north)
            target.kind == FollowKind.POINT -> PointerTo(g, north)
            else -> {
                gapNote?.let { GapRow(it) }
                CueRow(g, viewModel)
                nextLine?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            }
        }
    }
}
