/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map.terrain

import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.Box
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jamesellette.trailmaster.core.model.GpxRoute
import com.jamesellette.trailmaster.core.model.MapLayers
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import com.jamesellette.trailmaster.feature.map.CameraSnapshot
import com.jamesellette.trailmaster.feature.map.LayerPickerSheet
import com.jamesellette.trailmaster.feature.map.MapStyle
import com.jamesellette.trailmaster.feature.map.OutdoorsPalette
import com.jamesellette.trailmaster.feature.map.R

const val TERRAIN3D_SCREEN_TAG = "screen:terrain3d"
const val FLYOVER_SAMPLE_TAG = "flyover:sample"
const val FLYOVER_PLAY_TAG = "flyover:play"
const val FLYOVER_SPEED_TAG = "flyover:speed"
fun flyoverSpeedTag(speed: Float) = "flyover:speed:${speedText(speed)}"

/** 0.25, 0.5, 1, 2… for the speed chip and menu. */
internal fun speedText(speed: Float): String =
    if (speed == speed.toInt().toFloat()) speed.toInt().toString() else speed.toString().trimEnd('0')
const val FLYOVER_STATUS_TAG = "flyover:status"
const val TERRAIN3D_LAYERS_TAG = "terrain3d:layers"
const val FLYOVER_DOWNLOAD_TAG = "flyover:download"

private val GPX_TYPES = arrayOf("application/gpx+xml", "application/xml", "text/xml", "application/octet-stream")

@Composable
fun Terrain3DScreen(
    initialCamera: CameraSnapshot,
    onBack: () -> Unit,
    onDownloadRoute: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: Terrain3DViewModel = hiltViewModel(),
) {
    val controller = rememberTerrain3DController()
    val layers by viewModel.layers.collectAsStateWithLifecycle()
    val route by viewModel.route.collectAsStateWithLifecycle()
    val speed by viewModel.speed.collectAsStateWithLifecycle()
    var showLayers by remember { mutableStateOf(false) }
    val openGpx = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.loadGpx(uri)
    }

    val background = MaterialTheme.colorScheme.surfaceContainer.toHex()
    val selection = layers ?: MapLayers.DEFAULT_SELECTION
    val units = TrailTheme.units.unitSystem
    val palette = TrailTheme.appearance.let { OutdoorsPalette.of(it.dark, it.highContrast) }
    val styleJson = remember(selection, background, units, palette) {
        MapStyle.json(
            backgroundColor = background, casingColor = "#FFFFFF", selection = selection, terrain = true, units = units, palette = palette,
        )
    }

    // Send the route once both it and the map are ready.
    val loaded = (route as? FlyoverRoute.Loaded)?.route
    LaunchedEffect(loaded, controller.isMapLoaded) {
        if (!controller.isMapLoaded) return@LaunchedEffect
        if (loaded != null) controller.setRoute(loaded.points) else controller.clearRoute()
    }
    LaunchedEffect(speed) { controller.setSpeed(speed) }

    Box(modifier.fillMaxSize().testTag(TERRAIN3D_SCREEN_TAG)) {
        Terrain3DMap(
            controller = controller,
            styleJson = styleJson,
            initialCamera = initialCamera,
            modifier = Modifier.fillMaxSize(),
        )

        if (!controller.isMapLoaded) {
            val loading = stringResource(R.string.terrain3d_loading)
            CircularProgressIndicator(
                modifier = Modifier
                    .align(Alignment.Center)
                    .semantics { contentDescription = loading },
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(Spacing.l),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            SmallFloatingActionButton(onClick = onBack, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.terrain3d_back))
            }
            SmallFloatingActionButton(
                onClick = { showLayers = true },
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.testTag(TERRAIN3D_LAYERS_TAG),
            ) {
                Icon(painterResource(R.drawable.ic_layers), contentDescription = stringResource(R.string.map_layers_open))
            }
        }

        FlyoverPanel(
            route = route,
            controller = controller,
            speed = speed,
            credits = (selection.layers.filter { it.id != MapLayers.GRID.id }.map { it.attribution } + MapLayers.TERRAIN_ATTRIBUTION).distinct(),
            onSample = viewModel::loadSample,
            onOpenGpx = { openGpx.launch(GPX_TYPES) },
            onClose = viewModel::clearRoute,
            onSpeed = viewModel::setSpeed,
            onDownload = { if (viewModel.downloadRoute()) onDownloadRoute() },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(Spacing.l),
        )
    }

    val current = layers
    if (showLayers && current != null) {
        val tier by viewModel.tier.collectAsStateWithLifecycle()
        LayerPickerSheet(
            selection = current,
            onSelectBase = viewModel::selectBase,
            onToggleOverlay = viewModel::toggleOverlay,
            onDismiss = { showLayers = false },
            tier = tier,
        )
    }
}

@Composable
private fun FlyoverPanel(
    route: FlyoverRoute,
    controller: Terrain3DController,
    speed: Float,
    credits: List<String>,
    onSample: () -> Unit,
    onOpenGpx: () -> Unit,
    onClose: () -> Unit,
    onSpeed: (Float) -> Unit,
    onDownload: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            when (route) {
                is FlyoverRoute.Loaded -> {
                    LoadedRoute(route.route, controller, speed, onClose, onSpeed)
                    TextButton(onClick = onDownload, modifier = Modifier.testTag(FLYOVER_DOWNLOAD_TAG)) {
                        Text(stringResource(R.string.flyover_download))
                    }
                }
                FlyoverRoute.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                FlyoverRoute.None, FlyoverRoute.Unreadable -> {
                    Text(stringResource(R.string.flyover_title), style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(if (route == FlyoverRoute.Unreadable) R.string.flyover_gpx_error else R.string.flyover_intro),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (route == FlyoverRoute.Unreadable) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        OutlinedButton(onClick = onSample, modifier = Modifier.testTag(FLYOVER_SAMPLE_TAG)) {
                            Text(stringResource(R.string.flyover_sample))
                        }
                        TextButton(onClick = onOpenGpx) { Text(stringResource(R.string.flyover_open_gpx)) }
                    }
                }
            }
            Text(
                credits.joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun LoadedRoute(
    route: GpxRoute,
    controller: Terrain3DController,
    speed: Float,
    onClose: () -> Unit,
    onSpeed: (Float) -> Unit,
) {
    val units = TrailTheme.units
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                route.name ?: stringResource(R.string.flyover_unnamed),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val length = units.distance(route.lengthMeters).toString()
            Text(
                route.ascentMeters?.let { stringResource(R.string.flyover_route_summary, length, units.elevation(it).toString()) } ?: length,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = onClose) {
            Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.flyover_close))
        }
    }
    val percent = (controller.flyoverProgress * 100).toInt()
    LinearProgressIndicator(progress = { controller.flyoverProgress }, modifier = Modifier.fillMaxWidth())
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
        val (icon, label) = when {
            controller.isFlying -> R.drawable.ic_pause to R.string.flyover_pause
            controller.isFlyoverFinished -> R.drawable.ic_replay to R.string.flyover_replay
            else -> R.drawable.ic_play to R.string.flyover_play
        }
        FilledIconButton(
            onClick = { if (controller.isFlying) controller.pause() else controller.play(speed) },
            enabled = controller.isMapLoaded,
            modifier = Modifier.testTag(FLYOVER_PLAY_TAG),
        ) {
            Icon(painterResource(icon), contentDescription = stringResource(label))
        }
        val speedDescription = stringResource(R.string.flyover_speed, speedText(speed))
        var speedMenu by remember { mutableStateOf(false) }
        Box {
            AssistChip(
                onClick = { speedMenu = true },
                label = { Text(stringResource(R.string.flyover_speed_label, speedText(speed))) },
                modifier = Modifier
                    .testTag(FLYOVER_SPEED_TAG)
                    .semantics { contentDescription = speedDescription },
            )
            DropdownMenu(expanded = speedMenu, onDismissRequest = { speedMenu = false }) {
                Terrain3DViewModel.SPEEDS.forEach { s ->
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.flyover_speed_label, speedText(s))) },
                        onClick = {
                            speedMenu = false
                            onSpeed(s)
                        },
                        modifier = Modifier.testTag(flyoverSpeedTag(s)),
                    )
                }
            }
        }
        Text(
            if (controller.isFlyoverFinished) stringResource(R.string.flyover_finished) else stringResource(R.string.flyover_progress, percent),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.testTag(FLYOVER_STATUS_TAG),
        )
    }
}

private fun Color.toHex(): String = "#%06X".format(0xFFFFFF and toArgb())
