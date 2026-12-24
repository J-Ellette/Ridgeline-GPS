/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import com.jamesellette.trailmaster.core.data.hazards.HazardsRepository
import com.jamesellette.trailmaster.core.model.GeoPoint
import android.widget.Toast
import android.provider.OpenableColumns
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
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
import com.jamesellette.trailmaster.core.model.ExplorePanel
import com.jamesellette.trailmaster.core.model.MapLayers
import com.jamesellette.trailmaster.core.model.Trail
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
const val FIRST_AID_BUTTON_TAG = "map:first-aid"
const val HISTORIC_BUTTON_TAG = "map:historic"
const val HORIZONS_BUTTON_TAG = "map:horizons"
const val TOOLS_PANEL_TAG = "map:panel:tools"
const val PLACES_PANEL_TAG = "map:panel:places"
const val TRAILS_PANEL_TAG = "map:panel:trails"
const val ZOOM_PANEL_TAG = "map:panel:zoom"
const val AREA_FRAME_TAG = "map:area:frame"
const val AREA_CONTINUE_TAG = "map:area:continue"

/** How far in a picked place opens (a town and its trailheads). */
private const val PLACE_ZOOM = 12.5
/** Close enough that the POI shows (POIs appear from zoom 10) with its surroundings. */
private const val POI_SEARCH_ZOOM = 14.0
const val BASEMAP_PATH_TAG = "explore:basemap-path"
const val BASEMAP_PATH_HIKE_TAG = "explore:basemap-path:hike"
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
    /** Generate a Hike from a point (Session 17B): a long-press on the map, or a POI's sheet. */
    onGenerateHike: (GeoPoint) -> Unit = {},
    /** "Plan a hike from here" on a path the trail list doesn't have: where, and the path's line (Session 22B). */
    onHikePath: (GeoPoint, List<GeoPoint>) -> Unit = { at, _ -> onGenerateHike(at) },
    onOpen3D: (CameraSnapshot) -> Unit,
    onDownloadArea: () -> Unit,
    onOpenTrail: (String) -> Unit,
    onOpenRoute: (String) -> Unit,
    /** A "mile 702" search result: the route's page at that trail mile (Session 17C). */
    onOpenRouteAtMile: (String, Double) -> Unit = { id, _ -> onOpenRoute(id) },
    /** First aid (Session 23B): emergency number, position, nearest help and guides. */
    onOpenFirstAid: () -> Unit = {},
    /** Historical Hikes and Treks (Session 23C). */
    onOpenHistoric: () -> Unit = {},
    onOpenHorizons: () -> Unit = {},
    /** Route here (Session 23D): the route editor from [from] (your position, when known) to [to]. */
    onRouteHere: (from: GeoPoint?, to: GeoPoint) -> Unit = { _, _ -> },
    /** A GeoPDF picked under Your maps (Session X2): read, previewed and drawn on the import page. */
    onImportMapFile: (android.net.Uri) -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: ExploreViewModel = hiltViewModel(),
    hazards: HazardsViewModel = hiltViewModel(),
) {
    val selectingArea by viewModel.selectingArea.collectAsStateWithLifecycle()
    val focus by viewModel.focus.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val activity = LocalActivity.current
    // The map lives on across tab switches (LocalExploreMap); a fresh one only where none is provided.
    val retainedMap = LocalExploreMap.current
    val controller = retainedMap?.controller ?: rememberTrailMapController()
    val trails by viewModel.trails.collectAsStateWithLifecycle()
    val fetchingTrails by viewModel.fetchingTrails.collectAsStateWithLifecycle()
    val layers by viewModel.layers.collectAsStateWithLifecycle()
    var access by remember { mutableStateOf(context.locationAccess()) }
    var showAttribution by remember { mutableStateOf(false) }
    var showLayers by remember { mutableStateOf(false) }
    // MBTiles maps (Session 14B): pick a file, then show where it is.
    val userMaps by viewModel.userMaps.collectAsStateWithLifecycle()
    val addingMap by viewModel.addingMap.collectAsStateWithLifecycle()
    val userMapEvent by viewModel.userMapEvents.collectAsStateWithLifecycle()
    val pickMap = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val name = runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            }.getOrNull()
            val pdf = name?.endsWith(".pdf", ignoreCase = true) == true || context.contentResolver.getType(uri) == "application/pdf"
            if (pdf) onImportMapFile(uri) else viewModel.addUserMap(uri, name)
        }
    }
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

    // Live conditions layers (Session 21B): fires and avalanche zones from what's saved, fetched when
    // turned on; avalanche colours re-checked each minute so a forecast past its end stops showing at once.
    val areaLayers by viewModel.areaLayers.collectAsStateWithLifecycle()
    val liveTimes by viewModel.liveTimes.collectAsStateWithLifecycle()
    val overlaysOn = layers?.overlayIds.orEmpty()
    val firesOn = MapLayers.FIRES.id in overlaysOn
    val burnsOn = MapLayers.BURNS.id in overlaysOn
    val easementsOn = MapLayers.EASEMENTS.id in overlaysOn
    val forestRoadsOn = MapLayers.FS_ROADS.id in overlaysOn
    val avalancheOn = MapLayers.AVALANCHE.id in overlaysOn
    val quakesOn = MapLayers.EARTHQUAKES.id in overlaysOn
    var quakeWeek by remember { mutableStateOf<com.jamesellette.trailmaster.core.data.guardian.GuardianSources.Week?>(null) }
    var tappedQuake by remember { mutableStateOf<String?>(null) }
    val hotspotsOn = MapLayers.HOTSPOTS.id in overlaysOn
    val fireRulesOn = MapLayers.FIRE_RULES.id in overlaysOn
    val airOn = MapLayers.AIR_QUALITY.id in overlaysOn
    val radarOn = MapLayers.RADAR.id in overlaysOn
    val now = rememberNow()
    LaunchedEffect(firesOn, avalancheOn, hotspotsOn, airOn) {
        viewModel.refreshAreaLayers(
            buildSet {
                if (firesOn) add(HazardsRepository.National.FIRES)
                if (avalancheOn) add(HazardsRepository.National.AVALANCHE)
                if (hotspotsOn) add(HazardsRepository.National.HOTSPOTS)
                if (airOn) add(HazardsRepository.National.AIR)
            },
        )
    }
    LaunchedEffect(style, quakesOn) {
        if (style == null || !quakesOn) {
            tappedQuake = null
            quakeWeek = null
            return@LaunchedEffect
        }
        val feeds = dagger.hilt.android.EntryPointAccessors.fromApplication(
            context.applicationContext, com.jamesellette.trailmaster.core.data.offline.TileNetworkEntryPoint::class.java,
        ).guardianFeeds()
        suspend fun showWeek(refresh: Boolean) {
            val week = feeds.earthquakeWeek(refresh)
            val json = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                week?.geoJson() ?: """{"type":"FeatureCollection","features":[]}"""
            }
            quakeWeek = week
            controller.setAreaGeoJson(MapLayers.EARTHQUAKES, json)
        }
        showWeek(false)
        while (true) {
            showWeek(true)
            delay(900_000)
        }
    }
    LaunchedEffect(areaLayers.hotspots, style, hotspotsOn, now) {
        if (style != null && hotspotsOn) controller.setAreaGeoJson(MapLayers.HOTSPOTS, ConditionsGeoJson.hotspots(areaLayers.hotspots, now))
    }
    LaunchedEffect(areaLayers.air, style, airOn) {
        if (style != null && airOn) controller.setAreaGeoJson(MapLayers.AIR_QUALITY, ConditionsGeoJson.air(areaLayers.air))
    }
    LaunchedEffect(overlaysOn) { viewModel.loadLiveTimes(overlaysOn) }
    // Fire restrictions (Session X6): from the phone's file, fetched first if there's none; works offline after.
    val rulesDay = now.atZone(java.time.ZoneId.systemDefault()).toLocalDate()
    LaunchedEffect(style, fireRulesOn, rulesDay, now.epochSecond / 3600) {
        if (style == null || !fireRulesOn) return@LaunchedEffect
        val repo = fireRulesRepository(context)
        suspend fun drawRules() {
            val json = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                repo.rules()?.let { FireRulesGeoJson.of(it, rulesDay) }
            }
            json?.let { controller.setAreaGeoJson(MapLayers.FIRE_RULES, it) }
        }
        drawRules()
        if (repo.refresh()) drawRules()
    }
    LaunchedEffect(areaLayers.fires, style, firesOn) {
        if (style != null && firesOn) controller.setAreaGeoJson(MapLayers.FIRES, ConditionsGeoJson.fires(areaLayers.fires))
    }
    LaunchedEffect(areaLayers.zones, style, avalancheOn, now) {
        if (style != null && avalancheOn) controller.setAreaGeoJson(MapLayers.AVALANCHE, ConditionsGeoJson.avalanche(areaLayers.zones, now))
    }
    // Radar plays its frames in a loop, pausing on the newest.
    var radarFrame by remember { mutableStateOf(MapLayers.RADAR_FRAMES - 1) }
    LaunchedEffect(radarOn, style) {
        if (!radarOn || style == null) return@LaunchedEffect
        while (true) {
            for (f in 0 until MapLayers.RADAR_FRAMES) {
                radarFrame = f
                controller.showFrame(MapLayers.RADAR, f)
                delay(if (f == MapLayers.RADAR_FRAMES - 1) RADAR_HOLD_MS else RADAR_FRAME_MS)
            }
        }
    }
    var tappedFire by remember { mutableStateOf<String?>(null) }
    var tappedBurn by remember { mutableStateOf<com.jamesellette.trailmaster.core.model.Burn?>(null) }
    var tappedEasement by remember { mutableStateOf<com.jamesellette.trailmaster.core.model.AccessEasement?>(null) }
    var tappedForestRoad by remember { mutableStateOf<com.jamesellette.trailmaster.core.model.ForestRoad?>(null) }
    var tappedZone by remember { mutableStateOf<String?>(null) }
    var tappedHotspot by remember { mutableStateOf<String?>(null) }
    var tappedAir by remember { mutableStateOf<String?>(null) }
    var tappedFireRules by remember { mutableStateOf<com.jamesellette.trailmaster.core.model.GeoPoint?>(null) }

    // On the Winter map, hiking trails take one colour of their own, so they never read as ski runs (Session 21C).
    val winterMap = layers?.baseId == MapLayers.WINTER.id
    val difficultyHex = Difficulty.entries.associateWith { if (winterMap) WinterStyle.HIKING_TRAIL else it.color.toHex() }
    LaunchedEffect(trails, style, difficultyHex) {
        if (style != null) controller.setTrailsGeoJson(trailsGeoJson(trails) { difficultyHex.getValue(it.difficulty) })
    }

    val filter by viewModel.filter.collectAsStateWithLifecycle()
    val selected by viewModel.selectedTrail.collectAsStateWithLifecycle()
    var showSearch by rememberSaveable { mutableStateOf(false) }
    var showFilters by rememberSaveable { mutableStateOf(false) }
    var showList by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(selected, style, difficultyHex) {
        if (style != null) {
            controller.setSelectedGeoJson(trailsGeoJson(listOfNotNull(selected)) { difficultyHex.getValue(it.difficulty) })
        }
    }
    // Room for the search bar above the compass.
    // Room for the search bar and the POI chips above the compass.
    val compassTop = WindowInsets.statusBars.getTop(density) + with(density) { (48.dp + Spacing.s + 32.dp + Spacing.l).roundToPx() }
    val trailPadding = with(density) { 48.dp.roundToPx() }
    // Clear of the trail card at the bottom and the button column on the right.
    val trailBottom = with(density) { 300.dp.roundToPx() }
    val trailEnd = with(density) { (56.dp + Spacing.l * 2).roundToPx() }
    fun showTrail(trail: Trail) {
        viewModel.select(trail.id)
        controller.showBounds(trail.bounds, trailPadding, trailBottom, trailEnd, compassTop + trailPadding)
    }
    val tapSlop = with(density) { 12.dp.toPx() }

    val units = TrailTheme.units.unitSystem
    val appearance = TrailTheme.appearance
    // Maps the user adds or removes change the style's layers.
    val registeredUserMaps by MapLayers.userMaps.collectAsStateWithLifecycle()
    val styleJson = MapStyle.json(
        layers = remember(registeredUserMaps) { MapLayers.all },
        backgroundColor = MaterialTheme.colorScheme.surfaceContainer.toHex(),
        casingColor = "#FFFFFF",
        units = units,
        palette = OutdoorsPalette.of(appearance.dark, appearance.highContrast),
        pois = true,
    )

    // Hiker POIs: their symbols go into each new style, then the POIs in view.
    val pois by viewModel.pois.collectAsStateWithLifecycle()
    val poiGroups by viewModel.poiGroups.collectAsStateWithLifecycle()
    val hiddenPanels by viewModel.hiddenPanels.collectAsStateWithLifecycle()
    val selectedPoi by viewModel.selectedPoi.collectAsStateWithLifecycle()
    var basemapPath by remember { mutableStateOf<BasemapPath?>(null) }
    val poiIconPx = with(density) { 26.dp.roundToPx() }
    LaunchedEffect(style) { if (style != null) controller.addPoiImages(poiIconPx) }
    LaunchedEffect(userMapEvent) {
        when (val e = userMapEvent) {
            is UserMapEvent.Added -> {
                Toast.makeText(context, resources.getString(R.string.user_map_added, e.map.name), Toast.LENGTH_SHORT).show()
                e.map.bounds?.let { controller.showBounds(it, trailPadding) }
            }
            is UserMapEvent.Failed -> Toast.makeText(context, resources.getString(R.string.user_map_failed, e.message), Toast.LENGTH_LONG).show()
            null -> Unit
        }
        if (userMapEvent != null) viewModel.consumeUserMapEvent()
    }
    LaunchedEffect(pois, style) { if (style != null) controller.setPoisGeoJson(poisGeoJson(pois)) }
    // Hazards hikers reported (Session 23): the long-press menu, the report form and a tapped report.
    val hazardsInView by hazards.inView.collectAsStateWithLifecycle()
    LaunchedEffect(hazardsInView, style) { if (style != null) controller.setHazardsGeoJson(hazardsGeoJson(hazardsInView)) }
    var here by remember { mutableStateOf<GeoPoint?>(null) }
    var spot by remember { mutableStateOf<Spot?>(null) }
    // Save a place (Session 23D): the spot being named.
    var savingPlace by remember { mutableStateOf<GeoPoint?>(null) }
    var reportAt by remember { mutableStateOf<GeoPoint?>(null) }
    var tappedHazard by remember { mutableStateOf<String?>(null) }

    Box(modifier.fillMaxSize().testTag(EXPLORE_SCREEN_TAG)) {
        TrailMap(
            controller = controller,
            styleJson = styleJson,
            initialCamera = restoredCamera,
            retained = retainedMap,
            onCameraIdle = {
                val bounds = controller.visibleBounds()
                controller.snapshot()?.let { viewModel.onCameraIdle(it, bounds) }
                bounds?.let(hazards::onArea)
            },
            compassTopMarginPx = compassTop,
            onTap = { point ->
                // Session 23C4: a tap on the hiker's own dot shows where they are.
                controller.userFix()?.let { fix ->
                    controller.screenPoint(fix.point)?.let { dot ->
                        if (kotlin.math.hypot((dot.x - point.x).toDouble(), (dot.y - point.y).toDouble()) <= tapSlop * 2) {
                            spot = fix
                            return@TrailMap true
                        }
                    }
                }
                controller.hazardAt(point, tapSlop)?.let { id ->
                    tappedHazard = id
                    return@TrailMap true
                }
                when (val hit = controller.poiAt(point, tapSlop)) {
                    is PoiTap.Poi -> {
                        viewModel.select(null)
                        viewModel.selectPoi(hit.id)
                        return@TrailMap true
                    }
                    is PoiTap.Cluster -> {
                        controller.zoomInAt(hit.at, 2.0)
                        return@TrailMap true
                    }
                    null -> Unit
                }
                val id = controller.trailAt(point, tapSlop)
                when {
                    id != null -> viewModel.select(id)
                    selected != null -> viewModel.select(null)
                }
                if (id != null) return@TrailMap true
                // A fire, an avalanche zone (Session 21B), a hotspot or an air quality area (21D); the top one wins.
                val areas = listOfNotNull(
                    MapLayers.AIR_QUALITY.takeIf { airOn },
                    MapLayers.AVALANCHE.takeIf { avalancheOn },
                    MapLayers.FIRE_RULES.takeIf { fireRulesOn },
                    MapLayers.FIRES.takeIf { firesOn },
                    MapLayers.HOTSPOTS.takeIf { hotspotsOn },
                    MapLayers.EARTHQUAKES.takeIf { quakesOn },
                )
                controller.areaAt(point, areas, tapSlop)?.let { (layer, areaId) ->
                    when (layer.id) {
                        MapLayers.FIRES.id -> tappedFire = areaId
                        MapLayers.EARTHQUAKES.id -> tappedQuake = areaId
                        MapLayers.HOTSPOTS.id -> tappedHotspot = areaId
                        MapLayers.AIR_QUALITY.id -> tappedAir = areaId
                        MapLayers.FIRE_RULES.id -> tappedFireRules = controller.geoPoint(point)
                        else -> tappedZone = areaId
                    }
                    return@TrailMap true
                }
                // A public access easement (Session D05): a narrow strip, so the tap slop counts.
                if (easementsOn) {
                    controller.easementAt(point, tapSlop)?.let { easement ->
                        tappedEasement = easement
                        return@TrailMap true
                    }
                }
                // A Forest Service road or trail (Session X1): a thin line, so the tap slop counts.
                if (forestRoadsOn) {
                    controller.forestRoadAt(point, tapSlop)?.let { road ->
                        tappedForestRoad = road
                        return@TrailMap true
                    }
                }
                // A past fire (Session M2), under today's conditions.
                if (burnsOn) {
                    controller.burnAt(point)?.let { burn ->
                        tappedBurn = burn
                        return@TrailMap true
                    }
                }
                // A path the Outdoors map draws but the trail list doesn't have (Session 21B).
                controller.basemapPathAt(point, tapSlop)?.let { at ->
                    basemapPath = at
                    return@TrailMap true
                }
                false
            },
            onLongPress = { p ->
                here = controller.geoPoint(p)
                true
            },
            modifier = Modifier.fillMaxSize(),
        )

        if (!selectingArea) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(horizontal = Spacing.l, vertical = Spacing.s),
                verticalArrangement = Arrangement.spacedBy(Spacing.s),
            ) {
                ExploreSearchBar(
                    filterCount = filter.count,
                    onOpenSearch = {
                        viewModel.setSearchOrigin(controller.userLocation())
                        showSearch = true
                    },
                    onOpenFilters = { showFilters = true },
                    modifier = Modifier.fillMaxWidth(),
                )
                // Where POIs come from is explained in the Offline tab's Trails section, not over the map.
                // Session 23C3: the place chips slide away to a tab, like the tools.
                SlideAwayPanel(
                    hidden = ExplorePanel.PLACES in hiddenPanels,
                    onHidden = { viewModel.setPanelHidden(ExplorePanel.PLACES, it) },
                    showLabel = stringResource(R.string.map_places_show),
                    hideLabel = stringResource(R.string.map_places_hide),
                    tag = PLACES_PANEL_TAG,
                    edgeInset = Spacing.l,
                    // The chips scroll sideways, so only the grip slides the row.
                    dragBody = false,
                ) { PoiChipRow(groups = poiGroups, onToggle = viewModel::togglePoiGroup) }
                if (access == LocationAccess.APPROXIMATE) {
                    PreciseLocationBanner(onEnable = { permissionLauncher.launch(LOCATION_PERMISSIONS) })
                }
            }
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
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(Spacing.l),
            verticalArrangement = Arrangement.spacedBy(Spacing.m),
        ) {
            Row(verticalAlignment = Alignment.Bottom) {
                Column(
                    modifier = Modifier.weight(1f).padding(end = Spacing.l),
                    verticalArrangement = Arrangement.spacedBy(Spacing.s),
                ) {
                    // Session 23C3: the tools moved from the right to a see-through panel on the left that
                    // slides away to a tab, leaving the right edge for the zoom slider.
                    SlideAwayPanel(
                        hidden = ExplorePanel.TOOLS in hiddenPanels,
                        onHidden = { viewModel.setPanelHidden(ExplorePanel.TOOLS, it) },
                        showLabel = stringResource(R.string.map_tools_show),
                        hideLabel = stringResource(R.string.map_tools_hide),
                        tag = TOOLS_PANEL_TAG,
                        edgeInset = Spacing.l,
                    ) {
                        ToolsColumn {
                            SmallFloatingActionButton(
                                onClick = onOpenFirstAid,
                                containerColor = MaterialTheme.colorScheme.errorContainer,
                                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.testTag(FIRST_AID_BUTTON_TAG),
                            ) {
                                Icon(painterResource(R.drawable.ic_first_aid), contentDescription = stringResource(R.string.map_first_aid))
                            }
                            SmallFloatingActionButton(
                                onClick = onOpenHistoric,
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.testTag(HISTORIC_BUTTON_TAG),
                            ) {
                                Icon(painterResource(R.drawable.ic_historic), contentDescription = stringResource(R.string.map_historic))
                            }
                            // Session 24B: peak names over the camera's view.
                            SmallFloatingActionButton(
                                onClick = onOpenHorizons,
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.testTag(HORIZONS_BUTTON_TAG),
                            ) {
                                Icon(painterResource(R.drawable.ic_horizons), contentDescription = stringResource(R.string.map_horizons))
                            }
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
                        }
                    }
                    if (selected == null) {
                        SlideAwayPanel(
                            hidden = ExplorePanel.TRAILS in hiddenPanels,
                            onHidden = { viewModel.setPanelHidden(ExplorePanel.TRAILS, it) },
                            showLabel = stringResource(R.string.map_trails_show),
                            hideLabel = stringResource(R.string.map_trails_hide),
                            tag = TRAILS_PANEL_TAG,
                            edgeInset = Spacing.l,
                        ) { AreaListButton(count = trails.size, onClick = { showList = true }, fetching = fetchingTrails) }
                    }
                    ScaleBar(metersPerDp = controller.metersPerPixel, unitSystem = TrailTheme.units.unitSystem)
                    layers?.let { selection -> LiveLayerLabels(selection, { radarFrame }, liveTimes, areaLayers, now, quakeTime = quakeWeek?.generated) }
                    layers?.let { selection ->
                        AttributionLine(
                            credits = selection.layers.filter { it.id != MapLayers.GRID.id }.map { it.attribution }.distinct(),
                            onClick = { showAttribution = true },
                            modifier = Modifier.testTag(ATTRIBUTION_BUTTON_TAG),
                        )
                    }
                }

                // Center on me stays on its own, always in reach: it's used all the time.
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
            selected?.let { trail ->
                SelectedTrailCard(
                    trail = trail,
                    origin = controller.userLocation(),
                    onShow = { onOpenTrail(trail.id) },
                    onClose = { viewModel.select(null) },
                )
            }
        }

        // The one-thumb zoom slider (Session 23C3) on the right edge.
        // It slides away to the right edge like the left panels (owner, Dec 7).
        SlideAwayPanel(
            hidden = ExplorePanel.ZOOM in hiddenPanels,
            onHidden = { viewModel.setPanelHidden(ExplorePanel.ZOOM, it) },
            showLabel = stringResource(R.string.map_zoom_show),
            hideLabel = stringResource(R.string.map_zoom_hide),
            tag = ZOOM_PANEL_TAG,
            edgeInset = Spacing.m,
            fromRight = true,
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = Spacing.m),
        ) { ZoomSlider(onZoom = { steps, animate -> controller.zoomBy(steps, animate) }) }

        if (showSearch) {
            val query by viewModel.query.collectAsStateWithLifecycle()
            val results by viewModel.searchResults.collectAsStateWithLifecycle()
            val places by viewModel.placeResults.collectAsStateWithLifecycle()
            val routes by viewModel.routeResults.collectAsStateWithLifecycle()
            val poiResults by viewModel.poiSearchResults.collectAsStateWithLifecycle()
            val recent by viewModel.recentSearches.collectAsStateWithLifecycle()
            val trailCount by viewModel.trailCount.collectAsStateWithLifecycle()
            ExploreSearchScreen(
                query = query,
                onQueryChange = viewModel::setQuery,
                trails = results,
                places = places,
                routes = routes,
                pois = poiResults,
                onPoi = { poi ->
                    viewModel.rememberSearch()
                    showSearch = false
                    viewModel.select(null)
                    controller.showPoint(poi.point, POI_SEARCH_ZOOM)
                    viewModel.selectPoi(poi.id)
                },
                onRoute = { route ->
                    viewModel.rememberSearch()
                    showSearch = false
                    route.atMile?.let { onOpenRouteAtMile(route.id, it) } ?: onOpenRoute(route.id)
                },
                recent = recent,
                origin = controller.userLocation(),
                filterCount = filter.count,
                hasTrails = trailCount > 0,
                onTrail = { trail ->
                    viewModel.rememberSearch()
                    showSearch = false
                    showTrail(trail)
                },
                onPlace = { place ->
                    viewModel.rememberSearch()
                    showSearch = false
                    viewModel.select(null)
                    controller.showPoint(place.point, PLACE_ZOOM)
                },
                onOpenFilters = { showFilters = true },
                onClearRecent = viewModel::clearRecentSearches,
                onClose = { showSearch = false },
            )
        }
    }

    if (showFilters) {
        val hasPermitData by viewModel.hasPermitData.collectAsStateWithLifecycle()
        FilterSheet(
            filter = filter,
            hasPermitData = hasPermitData,
            resultCount = trails.size,
            onChange = viewModel::setFilter,
            onDismiss = { showFilters = false },
        )
    }
    here?.let { at ->
        HereSheet(
            onDismiss = { here = null },
            onGenerateHike = {
                here = null
                onGenerateHike(at)
            },
            onReportHazard = {
                here = null
                reportAt = at
            },
            onCoordinates = {
                here = null
                spot = Spot(at)
            },
            onRouteHere = {
                here = null
                onRouteHere(controller.userFix()?.point, at)
            },
            onSavePlace = {
                here = null
                savingPlace = at
            },
        )
    }
    spot?.let { s ->
        LocationSheet(s, onDismiss = { spot = null }, onSave = {
            spot = null
            savingPlace = s.point
        })
    }
    savingPlace?.let { p ->
        SavePlaceDialog(p, onDismiss = { savingPlace = null }, onSaved = { name ->
            Toast.makeText(context, resources.getString(R.string.save_place_saved, name), Toast.LENGTH_SHORT).show()
        })
    }
    reportAt?.let { at -> HazardReportSheet(at, onDismiss = { reportAt = null }, viewModel = hazards) }
    tappedHazard?.let { id -> HazardSheet(id, onDismiss = { tappedHazard = null }, viewModel = hazards) }
    basemapPath?.let { tapped ->
        BasemapPathSheet(
            onDismiss = { basemapPath = null },
            onGenerateHike = {
                basemapPath = null
                if (tapped.line.size >= 2) onHikePath(tapped.at, tapped.line) else onGenerateHike(tapped.at)
            },
        )
    }
    tappedFire?.let { fireId ->
        areaLayers.fires.firstOrNull { it.id == fireId }?.let { fire ->
            FireSheet(fire, areaLayers.firesAt, onDismiss = { tappedFire = null })
        }
    }
    tappedBurn?.let { burn -> BurnSheet(burn, onDismiss = { tappedBurn = null }) }
    tappedEasement?.let { easement -> EasementSheet(easement, onDismiss = { tappedEasement = null }) }
    tappedForestRoad?.let { road -> ForestRoadSheet(road, onDismiss = { tappedForestRoad = null }) }
    tappedQuake?.let { id ->
        quakeWeek?.events?.firstOrNull { it.id == id }?.let { event ->
            QuakeSheet(event, onDismiss = { tappedQuake = null })
        }
    }
    tappedHotspot?.let { id ->
        areaLayers.hotspots.getOrNull(id.removePrefix("h").toIntOrNull() ?: -1)?.let { spot ->
            HotspotSheet(spot, areaLayers.hotspotsAt, onDismiss = { tappedHotspot = null })
        }
    }
    tappedAir?.let { id ->
        areaLayers.air.getOrNull(id.removePrefix("a").toIntOrNull() ?: -1)?.let { area ->
            AirQualitySheet(area, areaLayers.airAt, onDismiss = { tappedAir = null })
        }
    }
    tappedFireRules?.let { at -> FireRulesSheet(at, onDismiss = { tappedFireRules = null }) }
    tappedZone?.let { zoneId ->
        areaLayers.zones.firstOrNull { it.id == zoneId }?.let { zone ->
            AvalancheZoneSheet(zone, areaLayers.avalancheAt, onDismiss = { tappedZone = null })
        }
    }
    selectedPoi?.let { poi ->
        val gauge by viewModel.gauge.collectAsStateWithLifecycle()
        val gaugeLevel by viewModel.gaugeLevel.collectAsStateWithLifecycle()
        val gaugeStatus by viewModel.gaugeStatus.collectAsStateWithLifecycle()
        PoiSheet(
            poi = poi,
            gauge = gauge,
            gaugeStatus = gaugeStatus,
            gaugeLevel = gaugeLevel,
            onRefreshGauge = { viewModel.refreshGauge(poi) },
            onDismiss = { viewModel.selectPoi(null) },
            onGenerateHike = {
                viewModel.selectPoi(null)
                onGenerateHike(poi.point)
            },
        )
    }

    if (showList) {
        TrailListSheet(
            trails = trails,
            origin = controller.userLocation(),
            onTrail = { trail ->
                showList = false
                showTrail(trail)
            },
            onDismiss = { showList = false },
        )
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
            onCarrier = viewModel::selectCarrier,
            userMaps = UserMapControls(
                maps = userMaps,
                preview = viewModel::userMapPreview,
                adding = addingMap,
                onAdd = { pickMap.launch(arrayOf("*/*")) },
                onRemove = viewModel::removeUserMap,
                onSetOverlay = viewModel::setUserMapOverlay,
            ),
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

/**
 * A path on the Outdoors map that isn't in the trail list (Session 21B): unnamed, short, or not yet in this
 * state's trail file. It can still be hiked: the hike generator and the planner route along it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BasemapPathSheet(onDismiss: () -> Unit, onGenerateHike: () -> Unit) {
    TrailMasterBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        BottomSheetBody(title = stringResource(R.string.basemap_path_title), modifier = Modifier.testTag(BASEMAP_PATH_TAG)) {
            Text(stringResource(R.string.basemap_path_body), style = MaterialTheme.typography.bodyMedium)
            FilledTonalButton(onClick = onGenerateHike, modifier = Modifier.testTag(BASEMAP_PATH_HIKE_TAG)) {
                Text(stringResource(R.string.basemap_path_hike))
            }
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
            // Layers that share a source (Outdoors and Winter) are credited once.
            MapLayers.all.distinctBy { if (it.isUserMap) it.id else it.ui.creditTitle to it.ui.creditBody }.forEach { layer ->
                if (layer.isUserMap) {
                    AttributionEntry(layer.userName.orEmpty(), stringResource(R.string.attribution_user_map_body, layer.attribution))
                    return@forEach
                }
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
            AttributionEntry(stringResource(R.string.attribution_maplibre_title), stringResource(R.string.attribution_maplibre_body)) {
                TextButton(onClick = { uriHandler.openUri("https://github.com/maplibre/maplibre-native") }) { Text(stringResource(R.string.attribution_maplibre_link)) }
                TextButton(onClick = { uriHandler.openUri("https://github.com/maplibre/maplibre-gl-js") }) { Text(stringResource(R.string.attribution_maplibre_gl_link)) }
                TextButton(onClick = { uriHandler.openUri("https://github.com/notofonts/latin-greek-cyrillic") }) { Text(stringResource(R.string.attribution_noto_link)) }
            }
            // Session D04: shops and urgent care OSM lacks come from Overture Maps Places.
            AttributionEntry(stringResource(R.string.attribution_overture_title), stringResource(R.string.attribution_overture_body)) {
                TextButton(onClick = { uriHandler.openUri("https://docs.overturemaps.org/attribution/") }) { Text(stringResource(R.string.attribution_overture_link)) }
            }
            // Session D06: summaries on peaks, towns, trails and long-distance routes.
            AttributionEntry(stringResource(R.string.attribution_wikipedia_title), stringResource(R.string.attribution_wikipedia_body)) {
                TextButton(onClick = { uriHandler.openUri("https://creativecommons.org/licenses/by-sa/4.0/") }) { Text(stringResource(R.string.attribution_wikipedia_link)) }
            }
            AttributionEntry(stringResource(R.string.attribution_brouter_title), stringResource(R.string.attribution_brouter_body)) {
                TextButton(onClick = { uriHandler.openUri("https://github.com/abrensch/brouter") }) { Text(stringResource(R.string.attribution_brouter_link)) }
            }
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

/** Radar: each frame shows this long, and the newest a little longer before the loop starts again. */
private const val RADAR_FRAME_MS = 600L
private const val RADAR_HOLD_MS = 1_800L
