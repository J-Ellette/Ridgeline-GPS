/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.geometry.Rect
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Button
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jamesellette.trailmaster.core.model.Difficulty
import com.jamesellette.trailmaster.core.model.MapLayers
import com.jamesellette.trailmaster.core.ui.component.BottomSheetBody
import com.jamesellette.trailmaster.core.ui.component.TrailMasterBottomSheet
import com.jamesellette.trailmaster.core.ui.component.color
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import kotlinx.coroutines.delay

const val EXPLORE_SCREEN_TAG = "screen:explore"
const val RECENTER_BUTTON_TAG = "map:recenter"
const val ATTRIBUTION_BUTTON_TAG = "map:attribution"
const val LAYERS_BUTTON_TAG = "map:layers"
const val OPEN_3D_BUTTON_TAG = "map:3d"
const val AREA_FRAME_TAG = "map:area:frame"
const val AREA_CONTINUE_TAG = "map:area:continue"

private val FAB_COLUMN_WIDTH = 56.dp + 16.dp
private const val FIRST_FIX_ATTEMPTS = 20
private const val FIRST_FIX_POLL_MS = 500L

private val LOCATION_PERMISSIONS = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

internal enum class LocationAccess { NONE, APPROXIMATE, PRECISE }

internal fun Context.locationAccess(): LocationAccess = when {
    ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED -> LocationAccess.PRECISE
    ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED -> LocationAccess.APPROXIMATE
    else -> LocationAccess.NONE
}

@Composable
fun ExploreScreen(
    onOpen3D: (CameraSnapshot) -> Unit,
    onDownloadArea: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ExploreViewModel = hiltViewModel(),
) {
    val selectingArea by viewModel.selectingArea.collectAsStateWithLifecycle()
    val focus by viewModel.focus.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = LocalActivity.current
    val controller = rememberTrailMapController()
    val trails by viewModel.trails.collectAsStateWithLifecycle()
    val layers by viewModel.layers.collectAsStateWithLifecycle()
    var access by remember { mutableStateOf(context.locationAccess()) }
    var showAttribution by remember { mutableStateOf(false) }
    var showLayers by remember { mutableStateOf(false) }
    // Where the camera was when this screen opened; null on a fresh start.
    val restoredCamera = remember { viewModel.camera }

    // Permission changes made in system settings apply when the user comes back.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) access = context.locationAccess() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        access = context.locationAccess()
        if (access == LocationAccess.NONE) viewModel.locationDenied = true
    }

    // Ask once, in context: the map is where location matters most.
    LaunchedEffect(Unit) {
        if (access == LocationAccess.NONE && !viewModel.askedForLocation) {
            viewModel.askedForLocation = true
            permissionLauncher.launch(LOCATION_PERMISSIONS)
        }
    }

    val puckColor = MaterialTheme.colorScheme.primary
    val style = controller.style
    LaunchedEffect(access, style) {
        if (access == LocationAccess.NONE || style == null) return@LaunchedEffect
        controller.showLocation(context, puckColor, puckColor)
        if (!viewModel.hasCenteredOnUser && restoredCamera == null) {
            // The first fix can take a few seconds after the puck turns on.
            repeat(FIRST_FIX_ATTEMPTS) {
                if (controller.jumpToLastKnownLocation()) {
                    viewModel.hasCenteredOnUser = true
                    return@LaunchedEffect
                }
                delay(FIRST_FIX_POLL_MS)
            }
        }
    }

    // "Show on map" from the Offline tab.
    val density = LocalDensity.current
    LaunchedEffect(focus, style) {
        val bounds = focus ?: return@LaunchedEffect
        if (style == null) return@LaunchedEffect
        viewModel.hasCenteredOnUser = true
        controller.showBounds(bounds, with(density) { 48.dp.roundToPx() })
        viewModel.consumeFocus()
    }

    // With the historic overlay on, it's shown left of a divider by HistoricCompare, not on the main map.
    val comparing = layers?.overlayIds?.contains(MapLayers.HISTORIC.id) == true
    val historicSheets by viewModel.historicSheets.collectAsStateWithLifecycle()
    LaunchedEffect(comparing) { if (comparing) viewModel.loadHistoricSheets() }

    // Switching layers only changes visibility: no style reload, the camera stays put.
    LaunchedEffect(layers, style) {
        val selection = layers ?: return@LaunchedEffect
        if (style != null) controller.applyLayers(selection.copy(overlayIds = selection.overlayIds - MapLayers.HISTORIC.id))
    }

    val difficultyHex = Difficulty.entries.associateWith { it.color.toHex() }
    LaunchedEffect(trails, style, difficultyHex) {
        if (style != null) controller.setTrailsGeoJson(trailsGeoJson(trails) { difficultyHex.getValue(it.difficulty) })
    }

    val units = TrailTheme.units.unitSystem
    val appearance = TrailTheme.appearance
    val styleJson = MapStyle.json(
        backgroundColor = MaterialTheme.colorScheme.surfaceContainer.toHex(),
        casingColor = "#FFFFFF",
        units = units,
        palette = OutdoorsPalette.of(appearance.dark, appearance.highContrast),
    )

    Box(modifier.fillMaxSize().testTag(EXPLORE_SCREEN_TAG)) {
        TrailMap(
            controller = controller,
            styleJson = styleJson,
            initialCamera = restoredCamera,
            onCameraIdle = {
                controller.snapshot()?.let { viewModel.onCameraIdle(it, controller.visibleBounds()) }
            },
            modifier = Modifier.fillMaxSize(),
        )

        if (access == LocationAccess.APPROXIMATE) {
            PreciseLocationBanner(
                onEnable = { permissionLauncher.launch(LOCATION_PERMISSIONS) },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(Spacing.l),
            )
        }

        if (comparing && style != null && !selectingArea) {
            HistoricCompare(main = controller, sheets = historicSheets, modifier = Modifier.fillMaxSize())
        }

        if (selectingArea) {
            val defaultName = stringResource(R.string.map_area_default_name)
            AreaPicker(
                onCancel = viewModel::cancelAreaSelection,
                onContinue = { frame ->
                    controller.boundsOf(frame.left, frame.top, frame.right, frame.bottom)?.let { bounds ->
                        viewModel.confirmArea(bounds, defaultName)
                        onDownloadArea()
                    }
                },
            )
            return@Box
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(Spacing.l)
                // Keep clear of the button column on the right.
                .padding(end = FAB_COLUMN_WIDTH),
            verticalArrangement = Arrangement.spacedBy(Spacing.s),
        ) {
            ScaleBar(metersPerPixel = controller.metersPerPixel, unitSystem = TrailTheme.units.unitSystem)
            layers?.let { selection ->
                AttributionLine(
                    credits = selection.layers.map { it.attribution }.distinct(),
                    onClick = { showAttribution = true },
                    modifier = Modifier.testTag(ATTRIBUTION_BUTTON_TAG),
                )
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(Spacing.l),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.m),
        ) {
            SmallFloatingActionButton(
                onClick = { showLayers = true },
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.testTag(LAYERS_BUTTON_TAG),
            ) {
                Icon(painterResource(R.drawable.ic_layers), contentDescription = stringResource(R.string.map_layers_open))
            }
            SmallFloatingActionButton(
                onClick = {
                    val camera = controller.snapshot()
                        ?: viewModel.camera
                        ?: CameraSnapshot(MapStyle.DEFAULT_LAT, MapStyle.DEFAULT_LON, MapStyle.DEFAULT_ZOOM)
                    onOpen3D(camera)
                },
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.testTag(OPEN_3D_BUTTON_TAG),
            ) {
                Icon(painterResource(R.drawable.ic_terrain), contentDescription = stringResource(R.string.map_open_3d))
            }
            FloatingActionButton(
                onClick = {
                    when {
                        access != LocationAccess.NONE -> controller.recenter()
                        // Denied before and Android won't ask again: only settings can change it.
                        viewModel.locationDenied && activity != null &&
                            !activity.shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION) ->
                            context.startActivity(
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        else -> permissionLauncher.launch(LOCATION_PERMISSIONS)
                    }
                },
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = if (controller.isTracking) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.testTag(RECENTER_BUTTON_TAG),
            ) {
                val (icon, label) = when {
                    access == LocationAccess.NONE -> R.drawable.ic_location_disabled to R.string.map_location_enable
                    controller.isTracking -> R.drawable.ic_my_location to R.string.map_following
                    else -> R.drawable.ic_location_searching to R.string.map_recenter
                }
                Icon(painterResource(icon), contentDescription = stringResource(label))
            }
        }
    }

    val selection = layers
    if (showLayers && selection != null) {
        val tier by viewModel.tier.collectAsStateWithLifecycle()
        LayerPickerSheet(
            selection = selection,
            onSelectBase = viewModel::selectBase,
            onToggleOverlay = viewModel::toggleOverlay,
            onDismiss = { showLayers = false },
            tier = tier,
        )
    }
    if (showAttribution) {
        AttributionSheet(onDismiss = { showAttribution = false })
    }
}

/**
 * "Pick an area to download": a frame over the map. Move and zoom the map until the area fits
 * the frame; [onContinue] gets the frame's position in the map view, in pixels.
 */
@Composable
private fun BoxScope.AreaPicker(onCancel: () -> Unit, onContinue: (Rect) -> Unit) {
    var frame by remember { mutableStateOf<Rect?>(null) }
    val outline = MaterialTheme.colorScheme.primary
    Box(
        modifier = Modifier
            .matchParentSize()
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(start = Spacing.xl, end = Spacing.xl, top = 72.dp, bottom = 180.dp)
            .border(3.dp, outline, MaterialTheme.shapes.medium)
            .onGloballyPositioned { frame = it.boundsInParent() }
            .testTag(AREA_FRAME_TAG),
    )
    Card(
        modifier = Modifier
            .align(Alignment.TopCenter)
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(horizontal = Spacing.l, vertical = Spacing.s),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Text(
            stringResource(R.string.map_area_hint),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s),
        )
    }
    Row(
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(Spacing.l),
        horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        // Tonal, not outlined: it sits on the busy map and must stay readable.
        FilledTonalButton(onClick = onCancel) { Text(stringResource(R.string.map_area_cancel)) }
        Button(
            onClick = { frame?.let(onContinue) },
            enabled = frame != null,
            modifier = Modifier.testTag(AREA_CONTINUE_TAG),
        ) { Text(stringResource(R.string.map_area_continue)) }
    }
}

@Composable
private fun PreciseLocationBanner(onEnable: () -> Unit, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Row(
            modifier = Modifier.padding(start = Spacing.l, end = Spacing.s, top = Spacing.s, bottom = Spacing.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.map_precise_location_off),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onEnable) { Text(stringResource(R.string.map_precise_location_enable)) }
        }
    }
}

/** The credits for the layers on screen; tapping opens the full list. */
@Composable
private fun AttributionLine(credits: List<String>, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(R.string.map_attribution_open)
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
        modifier = modifier.clickable(onClickLabel = label, role = Role.Button, onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Spacing.s, vertical = Spacing.xxs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            Icon(painterResource(R.drawable.ic_info), contentDescription = null, modifier = Modifier.size(14.dp))
            Text(credits.joinToString(" · "), style = MaterialTheme.typography.labelSmall)
        }
    }
}

/** Credits every layer the app can show, not only the ones on now. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AttributionSheet(onDismiss: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    TrailMasterBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        BottomSheetBody(title = stringResource(R.string.map_attribution_title), modifier = Modifier.verticalScroll(rememberScrollState())) {
            MapLayers.all.forEach { layer ->
                val ui = layer.ui
                val link = ui.creditLink
                if (link != null) {
                    AttributionEntry(stringResource(ui.creditTitle), stringResource(ui.creditBody)) {
                        TextButton(onClick = { uriHandler.openUri(link.first) }) { Text(stringResource(link.second)) }
                    }
                } else {
                    AttributionEntry(stringResource(ui.creditTitle), stringResource(ui.creditBody))
                }
            }
            AttributionEntry(stringResource(R.string.attribution_maplibre_title), stringResource(R.string.attribution_maplibre_body))
        }
    }
}

@Composable
private fun AttributionEntry(title: String, body: String, action: (@Composable () -> Unit)? = null) {
    Column {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        action?.invoke()
    }
}

private fun Color.toHex(): String = "#%06X".format(0xFFFFFF and toArgb())
