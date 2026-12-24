/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
@file:OptIn(ExperimentalMaterial3Api::class)

package com.jamesellette.trailmaster.feature.firstaid

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Looper
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.NearbyHelp
import com.jamesellette.trailmaster.core.ui.component.copyCoordinates
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import com.jamesellette.trailmaster.feature.map.PoiIcon
import com.jamesellette.trailmaster.feature.map.label
import java.util.Locale
import kotlin.math.roundToInt

const val FIRST_AID_SCREEN_TAG = "firstaid:screen"
const val FIRST_AID_CALL_TAG = "firstaid:call"

/**
 * First aid (Session 23B): call for help, say where you are, find the nearest help, and short guides.
 * Everything here works without signal except the call itself (and 112/911 often work on any network).
 */
@Composable
fun FirstAidScreen(onBack: () -> Unit, initialGuide: String? = null, onSurvivalGuide: () -> Unit = {}, viewModel: FirstAidViewModel = hiltViewModel()) {
    val context = LocalContext.current
    var open by rememberSaveable(initialGuide) { mutableStateOf(initialGuide) }
    val guide = GUIDES.firstOrNull { it.id == open }
    BackHandler(enabled = guide != null) { if (initialGuide != null) onBack() else open = null }

    RememberFix(context, viewModel::onFix)
    val fix by viewModel.fix.collectAsStateWithLifecycle()
    val help by viewModel.help.collectAsStateWithLifecycle()

    Scaffold(
        modifier = Modifier.testTag(FIRST_AID_SCREEN_TAG),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(guide?.title ?: R.string.first_aid_title)) },
                navigationIcon = {
                    IconButton(onClick = { if (guide != null && initialGuide == null) open = null else onBack() }) {
                        Icon(painterResource(com.jamesellette.trailmaster.feature.map.R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.first_aid_back))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(Spacing.l),
            verticalArrangement = Arrangement.spacedBy(Spacing.m),
        ) {
            CallButton(viewModel.emergencyNumber)
            if (guide != null) {
                GuideDetail(guide)
            } else {
                WhereYouAre(fix)
                com.jamesellette.trailmaster.core.ui.SosTextButton {
                    fix?.let { com.jamesellette.trailmaster.core.ui.SosPosition(it.point, it.accuracyMeters, it.atMillis) }
                }
                NearestHelp(fix, help)
                TextButton(onClick = onSurvivalGuide) {
                    Text(stringResource(R.string.first_aid_survival))
                }
                Heading(stringResource(R.string.first_aid_guides))
                GUIDES.forEach { g -> GuideRow(g) { open = g.id } }
            }
            Text(
                stringResource(R.string.first_aid_notice),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun CallButton(number: String) {
    val context = LocalContext.current
    Button(
        onClick = { dial(context, number) },
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).testTag(FIRST_AID_CALL_TAG),
    ) {
        Text(stringResource(R.string.first_aid_call, number), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun WhereYouAre(fix: Fix?) {
    val context = LocalContext.current
    Heading(stringResource(R.string.first_aid_where))
    if (fix == null) {
        Text(stringResource(R.string.first_aid_no_fix), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val text = TrailTheme.coordinates(fix.point)
    Text(text, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
    val decimal = "%.5f, %.5f".format(Locale.ROOT, fix.point.latitude, fix.point.longitude)
    if (decimal != text) Text(decimal, style = MaterialTheme.typography.bodyLarge)
    val details = buildList {
        fix.accuracyMeters?.let { add(stringResource(R.string.first_aid_accuracy, TrailTheme.units.distance(it.toDouble()).toString())) }
        fix.point.elevationMeters?.let { add(stringResource(R.string.first_aid_elevation, TrailTheme.units.elevation(it).toString())) }
        val minutes = ((System.currentTimeMillis() - fix.atMillis) / 60_000).toInt()
        if (minutes >= 1) add(stringResource(R.string.first_aid_fix_age, minutes))
    }
    if (details.isNotEmpty()) Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val shareText = stringResource(R.string.first_aid_share_text, text, decimal, mapLink(fix.point))
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        OutlinedButton(onClick = { copyCoordinates(context, "$text ($decimal)") }) { Text(stringResource(R.string.first_aid_copy)) }
        OutlinedButton(onClick = { share(context, shareText) }) { Text(stringResource(R.string.first_aid_share)) }
    }
}

@Composable
private fun NearestHelp(fix: Fix?, help: List<NearbyHelp>?) {
    Heading(stringResource(R.string.first_aid_nearest))
    when {
        fix == null -> return
        help == null -> Text(stringResource(R.string.first_aid_searching), style = MaterialTheme.typography.bodyMedium)
        help.isEmpty() -> Text(stringResource(R.string.first_aid_none_near), style = MaterialTheme.typography.bodyMedium)
        else -> {
            help.forEach { HelpRow(it) }
            Text(stringResource(R.string.first_aid_nearest_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun HelpRow(help: NearbyHelp) {
    val context = LocalContext.current
    val kind = stringResource(help.poi.category.label)
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            PoiIcon(help.poi.category)
            Column(Modifier.weight(1f)) {
                Text(help.poi.name.ifBlank { kind }, style = MaterialTheme.typography.titleSmall)
                Text(
                    stringResource(R.string.first_aid_help_line, kind, TrailTheme.units.distance(help.distanceMeters).toString()),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            TextButton(onClick = { directions(context, help.poi.point, help.poi.name) }) { Text(stringResource(R.string.first_aid_directions)) }
            help.phone?.let { phone ->
                TextButton(onClick = { dial(context, phone) }) { Text(stringResource(R.string.first_aid_call_place, phone)) }
            }
        }
        HorizontalDivider()
    }
}

@Composable
private fun GuideRow(guide: Guide, onOpen: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(vertical = Spacing.s)) {
        Text(stringResource(guide.title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(guide.summary), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun GuideDetail(guide: Guide) {
    Text(stringResource(guide.summary), style = MaterialTheme.typography.titleMedium)
    Heading(stringResource(R.string.first_aid_call_if), color = MaterialTheme.colorScheme.error)
    stringArrayResource(guide.call).forEach { Bullet("•", it) }
    Heading(stringResource(R.string.first_aid_steps))
    stringArrayResource(guide.steps).forEachIndexed { i, step -> Bullet("${i + 1}.", step) }
    val dont = stringArrayResource(guide.dont)
    if (dont.isNotEmpty()) {
        Heading(stringResource(R.string.first_aid_dont))
        dont.forEach { Bullet("•", it) }
    }
}

@Composable
private fun Heading(text: String, color: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface) {
    Text(text, style = MaterialTheme.typography.titleLarge, color = color, modifier = Modifier.padding(top = Spacing.s).semantics { heading() })
}

@Composable
private fun Bullet(mark: String, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        Text(mark, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
        Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
    }
}

/** Last known position at once, then GPS (or network) every few seconds while the screen is open. */
@SuppressLint("MissingPermission")
@Composable
private fun RememberFix(context: Context, onFix: (Fix) -> Unit) {
    val allowed = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val manager = remember { context.getSystemService(LocationManager::class.java) }
    DisposableEffect(allowed) {
        if (!allowed || manager == null) return@DisposableEffect onDispose { }
        manager.getProviders(true).mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }?.let { onFix(it.toFix()) }
        val listener = LocationListener { onFix(it.toFix()) }
        listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).filter { manager.isProviderEnabled(it) }.forEach {
            runCatching { manager.requestLocationUpdates(it, 3_000L, 5f, listener, Looper.getMainLooper()) }
        }
        onDispose { manager.removeUpdates(listener) }
    }
}

private fun Location.toFix() = Fix(
    GeoPoint(latitude, longitude, if (hasAltitude()) altitude else null),
    if (hasAccuracy()) accuracy else null,
    time,
)

/** Opens the dialler with [number] filled in; the user presses call. Needs no permission. */
private fun dial(context: Context, number: String) {
    val digits = number.filter { it.isDigit() || it == '+' }
    runCatching { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$digits")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

private fun share(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** A maps app's directions to [point]; falls back to the web map when no app takes geo: links. */
private fun directions(context: Context, point: GeoPoint, name: String) {
    val q = "${point.latitude},${point.longitude}" + if (name.isBlank()) "" else "(${Uri.encode(name)})"
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=$q")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(mapLink(point))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}

private fun mapLink(point: GeoPoint): String {
    val lat = (point.latitude * 1e5).roundToInt() / 1e5
    val lon = (point.longitude * 1e5).roundToInt() / 1e5
    return "https://www.openstreetmap.org/?mlat=$lat&mlon=$lon#map=16/$lat/$lon"
}
