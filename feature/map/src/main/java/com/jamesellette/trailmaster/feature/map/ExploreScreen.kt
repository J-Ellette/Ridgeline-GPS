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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jamesellette.trailmaster.core.model.Difficulty
import com.jamesellette.trailmaster.core.ui.component.BottomSheetBody
import com.jamesellette.trailmaster.core.ui.component.TrailMasterBottomSheet
import com.jamesellette.trailmaster.core.ui.component.color
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import kotlinx.coroutines.delay

const val EXPLORE_SCREEN_TAG = "screen:explore"
const val RECENTER_BUTTON_TAG = "map:recenter"
const val ATTRIBUTION_BUTTON_TAG = "map:attribution"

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
    modifier: Modifier = Modifier,
    viewModel: ExploreViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val controller = rememberTrailMapController()
    val trails by viewModel.trails.collectAsStateWithLifecycle()
    var access by remember { mutableStateOf(context.locationAccess()) }
    var showAttribution by remember { mutableStateOf(false) }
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

    val difficultyHex = Difficulty.entries.associateWith { it.color.toHex() }
    LaunchedEffect(trails, style, difficultyHex) {
        if (style != null) controller.setTrailsGeoJson(trailsGeoJson(trails) { difficultyHex.getValue(it.difficulty) })
    }

    val styleJson = MapStyle.json(
        backgroundColor = MaterialTheme.colorScheme.surfaceContainer.toHex(),
        casingColor = "#FFFFFF",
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

        ScaleBar(
            metersPerPixel = controller.metersPerPixel,
            unitSystem = TrailTheme.units.unitSystem,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(Spacing.l),
        )

        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(Spacing.l),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.m),
        ) {
            SmallFloatingActionButton(
                onClick = { showAttribution = true },
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.testTag(ATTRIBUTION_BUTTON_TAG),
            ) {
                Icon(painterResource(R.drawable.ic_info), contentDescription = stringResource(R.string.map_attribution_open))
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

    if (showAttribution) {
        AttributionSheet(onDismiss = { showAttribution = false })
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AttributionSheet(onDismiss: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    TrailMasterBottomSheet(onDismissRequest = onDismiss) {
        BottomSheetBody(title = stringResource(R.string.map_attribution_title)) {
            AttributionEntry(stringResource(R.string.attribution_usgs_title), stringResource(R.string.attribution_usgs_body))
            AttributionEntry(stringResource(R.string.attribution_osm_title), stringResource(R.string.attribution_osm_body)) {
                TextButton(onClick = { uriHandler.openUri("https://www.openstreetmap.org/copyright") }) {
                    Text(stringResource(R.string.attribution_osm_link))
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
