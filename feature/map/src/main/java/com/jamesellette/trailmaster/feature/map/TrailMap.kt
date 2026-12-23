/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import android.view.MotionEvent
import android.view.ViewGroup
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PointF
import android.graphics.RectF
import android.view.Gravity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.LoopPlanning
import com.jamesellette.trailmaster.core.model.PoiCategory
import com.jamesellette.trailmaster.core.model.LayerSelection
import com.jamesellette.trailmaster.core.model.MapLayer
import com.jamesellette.trailmaster.core.model.MapLayers
import com.jamesellette.trailmaster.core.model.CellCarriers
import com.jamesellette.trailmaster.feature.map.terrain.MapHttp
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.LocationComponentOptions
import org.maplibre.android.location.OnCameraTrackingChangedListener
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource

/** Compose-side handle on the MapLibre map: camera, location puck and trail data. */
@Stable
class TrailMapController internal constructor() {
    /** The map's view, so an overlay map (historic compare) can hand it touches. */
    internal var view: MapView? = null
    internal var map: MapLibreMap? = null
        private set
    internal var style: Style? by mutableStateOf(null)
        private set

    /** Ground distance of one screen pixel at the map centre; drives the scale bar. */
    var metersPerPixel by mutableDoubleStateOf(0.0)
        private set

    /** The camera is following the user's position. */
    var isTracking by mutableStateOf(false)
        private set

    var isLocationShown by mutableStateOf(false)
        private set

    internal fun attach(map: MapLibreMap, style: Style) {
        this.map = map
        this.style = style
        updateScale()
    }

    internal fun detach() {
        map = null
        style = null
        isLocationShown = false
        isTracking = false
    }

    internal fun updateScale() {
        val map = map ?: return
        metersPerPixel = map.projection.getMetersPerPixelAtLatitude(map.cameraPosition.target?.latitude ?: 0.0)
    }

    /** Shows the puck with a heading arrow. Call only once location permission is granted. */
    @SuppressLint("MissingPermission")
    internal fun showLocation(context: Context, puckColor: Color, accuracyColor: Color) {
        val map = map ?: return
        val style = style ?: return
        val component = map.locationComponent
        if (!component.isLocationComponentActivated) {
            val options = LocationComponentOptions.builder(context)
                .foregroundTintColor(puckColor.toArgb())
                .bearingTintColor(puckColor.toArgb())
                .accuracyColor(accuracyColor.toArgb())
                .accuracyAlpha(0.15f)
                .build()
            component.activateLocationComponent(
                LocationComponentActivationOptions.builder(context, style)
                    .useDefaultLocationEngine(true)
                    .locationComponentOptions(options)
                    .build(),
            )
            component.addOnCameraTrackingChangedListener(object : OnCameraTrackingChangedListener {
                override fun onCameraTrackingDismissed() {
                    isTracking = false
                }

                override fun onCameraTrackingChanged(currentMode: Int) {
                    isTracking = currentMode != CameraMode.NONE && currentMode != CameraMode.NONE_COMPASS && currentMode != CameraMode.NONE_GPS
                }
            })
        }
        component.isLocationComponentEnabled = true
        component.renderMode = RenderMode.COMPASS
        isLocationShown = true
    }

    /** Follows the user, zooming in to walking scale if the map is zoomed out. */
    @SuppressLint("MissingPermission")
    fun recenter() {
        val map = map ?: return
        val component = map.locationComponent
        if (!component.isLocationComponentActivated || !component.isLocationComponentEnabled) return
        // Zoom as part of the mode change: a separate zoom call is ignored while the camera transitions.
        val zoom = if (map.cameraPosition.zoom < MapStyle.LOCATION_ZOOM) MapStyle.LOCATION_ZOOM else null
        component.setCameraMode(CameraMode.TRACKING, 750L, zoom, null, null, null)
    }

    /** Jumps to the user's last known position without following; false if there isn't one yet. */
    @SuppressLint("MissingPermission")
    internal fun jumpToLastKnownLocation(): Boolean {
        val map = map ?: return false
        val component = map.locationComponent
        if (!component.isLocationComponentActivated) return false
        val location = component.lastKnownLocation ?: return false
        map.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(location.latitude, location.longitude), MapStyle.LOCATION_ZOOM))
        return true
    }

    /** The user's last known position, if the puck is on and has a fix. */
    internal fun userLocation(): GeoPoint? {
        val component = map?.locationComponent?.takeIf { it.isLocationComponentActivated } ?: return null
        val location = component.lastKnownLocation ?: return null
        return GeoPoint(location.latitude, location.longitude)
    }

    /** The user's last fix and its GPS elevation, if any (Session 23C4's location sheet). */
    internal fun userFix(): Spot? {
        val component = map?.locationComponent?.takeIf { it.isLocationComponentActivated } ?: return null
        val location = component.lastKnownLocation ?: return null
        return Spot(GeoPoint(location.latitude, location.longitude), location.altitude.takeIf { location.hasAltitude() }, mine = true)
    }

    /** Moves the camera to [point] at [zoom]. */
    internal fun showPoint(point: GeoPoint, zoom: Double) {
        val map = map ?: return
        map.locationComponent.takeIf { it.isLocationComponentActivated }?.cameraMode = CameraMode.NONE
        map.easeCamera(CameraUpdateFactory.newLatLngZoom(LatLng(point.latitude, point.longitude), zoom), 800)
    }

    internal fun snapshot(): CameraSnapshot? {
        val position = map?.cameraPosition ?: return null
        val target = position.target ?: return null
        return CameraSnapshot(target.latitude, target.longitude, position.zoom, position.bearing)
    }

    internal fun visibleBounds(): BoundingBox? {
        val bounds = map?.projection?.visibleRegion?.latLngBounds ?: return null
        val south = bounds.latitudeSouth.coerceIn(-90.0, 90.0)
        val north = bounds.latitudeNorth.coerceIn(-90.0, 90.0)
        val west = bounds.longitudeWest.coerceIn(-180.0, 180.0)
        val east = bounds.longitudeEast.coerceIn(-180.0, 180.0)
        return if (south <= north && west <= east) BoundingBox(south, west, north, east) else null
    }

    /** Shows the selected base and overlays and hides the rest, without reloading the style. */
    internal fun applyLayers(selection: LayerSelection) {
        val style = style ?: return
        MapLayers.all.forEach { layer ->
            val visible = layer.id == selection.baseId || layer.id in selection.overlayIds
            val visibility = PropertyFactory.visibility(if (visible) Property.VISIBLE else Property.NONE)
            if (layer.id == MapLayers.COVERAGE.id) {
                CellCarriers.ids.forEach { carrier ->
                    style.getLayer(MapStyle.coverageId(carrier))?.setProperties(
                        PropertyFactory.visibility(if (visible && selection.carrier == carrier) Property.VISIBLE else Property.NONE),
                    )
                }
            } else {
                MapStyle.styleLayerIds(layer).forEach { style.getLayer(it)?.setProperties(visibility) }
            }
        }
    }

    /** The area under a rectangle on screen (pixels in the map view), e.g. the "pick an area" frame. */
    internal fun boundsOf(left: Float, top: Float, right: Float, bottom: Float): BoundingBox? {
        val projection = map?.projection ?: return null
        val corners = listOf(PointF(left, top), PointF(right, top), PointF(left, bottom), PointF(right, bottom))
            .map { projection.fromScreenLocation(it) }
        val south = corners.minOf { it.latitude }.coerceIn(-85.0, 85.0)
        val north = corners.maxOf { it.latitude }.coerceIn(-85.0, 85.0)
        val west = corners.minOf { it.longitude }.coerceIn(-180.0, 180.0)
        val east = corners.maxOf { it.longitude }.coerceIn(-180.0, 180.0)
        return if (south < north && west < east) BoundingBox(south, west, north, east) else null
    }

    /** Moves the camera to show [bounds] with [paddingPx] around it. */
    internal fun showBounds(bounds: BoundingBox, paddingPx: Int, bottomPx: Int = paddingPx, endPx: Int = paddingPx, topPx: Int = paddingPx) {
        val map = map ?: return
        val latLngBounds = LatLngBounds.Builder()
            .include(LatLng(bounds.south, bounds.west))
            .include(LatLng(bounds.north, bounds.east))
            .build()
        map.locationComponent.takeIf { it.isLocationComponentActivated }?.cameraMode = CameraMode.NONE
        map.easeCamera(CameraUpdateFactory.newLatLngBounds(latLngBounds, paddingPx, topPx, endPx, bottomPx), 800)
    }

    /** The data of a GeoJSON layer (fire perimeters, avalanche zones; Session 21B). */
    internal fun setAreaGeoJson(layer: MapLayer, json: String) {
        style?.getSourceAs<GeoJsonSource>(MapStyle.geoJsonSource(layer))?.setGeoJson(json)
    }

    /** Shows frame [frame] of an animated layer (radar) and hides the others. */
    internal fun showFrame(layer: MapLayer, frame: Int) {
        val style = style ?: return
        layer.bands.indices.forEach { band ->
            for (f in 0 until layer.frames) {
                style.getLayer(MapStyle.rasterId(layer, band, f))
                    ?.setProperties(PropertyFactory.rasterOpacity(if (f == frame) layer.opacity else 0f))
            }
        }
    }

    /**
     * The `id` of the area (fire perimeter, avalanche zone, air quality) or hotspot drawn under [point], and
     * which layer it's on. Hotspots are small dots, so they're found within [slop] pixels.
     */
    internal fun areaAt(point: PointF, layers: List<MapLayer>, slop: Float = 1f): Pair<MapLayer, String>? {
        val map = map ?: return null
        // The top layer first: a tap on a fire inside an avalanche zone is about the fire.
        for (layer in layers.reversed()) {
            val r = if (layer.id == MapLayers.HOTSPOTS.id || layer.id == MapLayers.EARTHQUAKES.id) slop else 1f
            val box = RectF(point.x - r, point.y - r, point.x + r, point.y + r)
            val id = map.queryRenderedFeatures(box, "${layer.id}-fill")
                .firstNotNullOfOrNull { runCatching { it.getStringProperty("id") }.getOrNull() } ?: continue
            return layer to id
        }
        return null
    }

    /** The newest burn (Session M2) the fire history overlay draws under [point], or null. */
    internal fun burnAt(point: PointF): com.jamesellette.trailmaster.core.model.Burn? {
        val map = map ?: return null
        val box = RectF(point.x - 1f, point.y - 1f, point.x + 1f, point.y + 1f)
        return map.queryRenderedFeatures(box, "${MapLayers.BURNS.id}-fill").mapNotNull { f ->
            runCatching {
                val year = f.getNumberProperty("year")?.toInt() ?: return@runCatching null
                com.jamesellette.trailmaster.core.model.Burn(
                    name = f.getStringProperty("name").orEmpty(),
                    year = year,
                    acres = f.getNumberProperty("acres")?.toLong() ?: 0L,
                    source = f.getStringProperty("src").orEmpty(),
                )
            }.getOrNull()
        }.maxByOrNull { it.year }
    }

    /** The public access easement (Session D05) the easements overlay draws under [point], or null. */
    internal fun easementAt(point: PointF, slop: Float): com.jamesellette.trailmaster.core.model.AccessEasement? {
        val map = map ?: return null
        val box = RectF(point.x - slop, point.y - slop, point.x + slop, point.y + slop)
        val ids = arrayOf("${MapLayers.EASEMENTS.id}-line", "${MapLayers.EASEMENTS.id}-fill")
        return map.queryRenderedFeatures(box, *ids).firstNotNullOfOrNull { f ->
            runCatching {
                com.jamesellette.trailmaster.core.model.AccessEasement(
                    agency = f.getStringProperty("agency").orEmpty(),
                    unit = f.getStringProperty("unit").orEmpty(),
                    name = f.getStringProperty("name").orEmpty(),
                    note = f.getStringProperty("note").orEmpty(),
                    use = f.getStringProperty("use").orEmpty(),
                )
            }.getOrNull()
        }
    }

    /** The Forest Service road or trail (Session X1) the forest roads overlay draws under [point], or null. */
    internal fun forestRoadAt(point: PointF, slop: Float): com.jamesellette.trailmaster.core.model.ForestRoad? {
        val map = map ?: return null
        val box = RectF(point.x - slop, point.y - slop, point.x + slop, point.y + slop)
        val ids = arrayOf("${MapLayers.FS_ROADS.id}-trail", "${MapLayers.FS_ROADS.id}-road", "${MapLayers.FS_ROADS.id}-rough")
        return map.queryRenderedFeatures(box, *ids).firstNotNullOfOrNull { f ->
            runCatching {
                com.jamesellette.trailmaster.core.model.ForestRoad(
                    road = f.getStringProperty("kind") != "trail",
                    ref = f.getStringProperty("ref").orEmpty(),
                    name = f.getStringProperty("name").orEmpty(),
                    level = f.getStringProperty("level").orEmpty(),
                    surface = f.getStringProperty("surface").orEmpty(),
                )
            }.getOrNull()
        }
    }

    internal fun setTrailsGeoJson(json: String) {
        style?.getSourceAs<GeoJsonSource>(MapStyle.TRAILS_SOURCE)?.setGeoJson(json)
    }

    internal fun setSelectedGeoJson(json: String) {
        style?.getSourceAs<GeoJsonSource>(MapStyle.SELECTED_SOURCE)?.setGeoJson(json)
    }

    /** The route editor's legs and waypoints (Session 15). */
    fun setEditorGeoJson(legs: String, points: String) {
        style?.getSourceAs<GeoJsonSource>(MapStyle.EDIT_LEG_SOURCE)?.setGeoJson(legs)
        style?.getSourceAs<GeoJsonSource>(MapStyle.EDIT_POINT_SOURCE)?.setGeoJson(points)
    }

    /** Where [point] is on screen, in pixels; null before the map is ready. */
    fun screenPoint(point: GeoPoint): PointF? = map?.projection?.toScreenLocation(LatLng(point.latitude, point.longitude))

    /** The place under screen pixel [at]; null before the map is ready. */
    fun geoPoint(at: PointF): GeoPoint? = map?.projection?.fromScreenLocation(at)?.let { GeoPoint(it.latitude, it.longitude) }

    /** Moves the camera to show [bounds] with [paddingPx] around it (public for other screens). */
    fun fitBounds(bounds: BoundingBox, paddingPx: Int) = showBounds(bounds, paddingPx)

    internal fun setPoisGeoJson(json: String) {
        style?.getSourceAs<GeoJsonSource>(MapStyle.POI_SOURCE)?.setGeoJson(json)
    }

    /** Adds the POI symbols to the style (once per style load). */
    internal fun addPoiImages(sizePx: Int) {
        val style = style ?: return
        PoiCategory.entries.forEach { category ->
            val name = PoiIcons.imageName(category)
            if (style.getImage(name) == null) style.addImage(name, PoiIcons.bitmap(category, sizePx))
        }
    }

    /** What's under a tap on the POI layer: a POI's ID, or a cluster to zoom into. */
    internal fun poiAt(point: PointF, slopPx: Float): PoiTap? {
        val map = map ?: return null
        val box = RectF(point.x - slopPx, point.y - slopPx, point.x + slopPx, point.y + slopPx)
        val feature = map.queryRenderedFeatures(box, MapStyle.POI_LAYER, MapStyle.POI_CLUSTER_LAYER).firstOrNull() ?: return null
        val geometry = feature.geometry() as? org.maplibre.geojson.Point
        return when {
            feature.hasProperty("point_count") && geometry != null -> PoiTap.Cluster(GeoPoint(geometry.latitude(), geometry.longitude()))
            feature.hasProperty("id") -> PoiTap.Poi(feature.getStringProperty("id"))
            else -> null
        }
    }

    /** Reported hazards (Session 23), as made by [hazardsGeoJson]. */
    internal fun setHistoricGeoJson(json: String) {
        style?.getSourceAs<GeoJsonSource>(MapStyle.HISTORIC_SOURCE)?.setGeoJson(json)
    }

    internal fun setHazardsGeoJson(json: String) {
        style?.getSourceAs<GeoJsonSource>(MapStyle.HAZARD_SOURCE)?.setGeoJson(json)
    }

    /** The ID of the hazard under a tap, within a finger's width; null if none. */
    internal fun hazardAt(point: PointF, slopPx: Float): String? {
        val map = map ?: return null
        val box = RectF(point.x - slopPx, point.y - slopPx, point.x + slopPx, point.y + slopPx)
        return map.queryRenderedFeatures(box, MapStyle.HAZARD_LAYER, MapStyle.HAZARD_MARK_LAYER)
            .firstNotNullOfOrNull { runCatching { it.getStringProperty("id") }.getOrNull() }
    }

    /** Zooms in on [point] by [steps] levels (opening a cluster). */
    /**
     * Zooms by [steps] about the middle of the map, or about the user while following them (Session 23C3's
     * zoom slider). [animate] for a tap; without it, for the slider's continuous zoom.
     */
    fun zoomBy(steps: Double, animate: Boolean = false) {
        val map = map ?: return
        val zoom = (map.cameraPosition.zoom + steps).coerceIn(map.minZoomLevel, map.maxZoomLevel)
        val update = CameraUpdateFactory.zoomTo(zoom)
        if (animate) map.easeCamera(update, 250) else map.moveCamera(update)
    }

    internal fun zoomInAt(point: GeoPoint, steps: Double) {
        val map = map ?: return
        map.easeCamera(CameraUpdateFactory.newLatLngZoom(LatLng(point.latitude, point.longitude), map.cameraPosition.zoom + steps), 500)
    }

    /** Follow mode's line and the dashed way back to it (Session 20A). */
    internal fun setFollowGeoJson(json: String) {
        style?.getSourceAs<GeoJsonSource>(MapStyle.FOLLOW_SOURCE)?.setGeoJson(json)
    }

    /** Your map's heat points and hike lines (Session 23G). */
    internal fun setHeatGeoJson(points: String, lines: String) {
        style?.getSourceAs<GeoJsonSource>(MapStyle.HEAT_SOURCE)?.setGeoJson(points)
        style?.getSourceAs<GeoJsonSource>(MapStyle.HEAT_LINES_SOURCE)?.setGeoJson(lines)
    }

    internal fun setMarkersGeoJson(json: String) {
        style?.getSourceAs<GeoJsonSource>(MapStyle.MARKER_SOURCE)?.setGeoJson(json)
    }

    /** The id of the trail line drawn under [point] (screen pixels), within a finger's width; null if none. */
    internal fun trailAt(point: PointF, slopPx: Float): String? {
        val map = map ?: return null
        val box = RectF(point.x - slopPx, point.y - slopPx, point.x + slopPx, point.y + slopPx)
        val layers = arrayOf(MapStyle.SELECTED_LAYER, MapStyle.TRAILS_LAYER, MapStyle.TRAILS_CASING_LAYER)
        return map.queryRenderedFeatures(box, *layers)
            .firstNotNullOfOrNull { runCatching { it.getStringProperty("id") }.getOrNull() }
    }

    /**
     * Whether a path drawn by the Outdoors map (not the trail list) is under [point] (Session 21B): an
     * unnamed or short path the trail files leave out. Where on the map it is, or null.
     */
    internal fun basemapPathAt(point: PointF, slopPx: Float): BasemapPath? {
        val map = map ?: return null
        val layers = style?.layers?.map { it.id }?.filter { id -> BASEMAP_PATH_SUFFIXES.any { id.endsWith(it) } }.orEmpty()
        if (layers.isEmpty()) return null
        val box = RectF(point.x - slopPx, point.y - slopPx, point.x + slopPx, point.y + slopPx)
        val hit = map.queryRenderedFeatures(box, *layers.toTypedArray())
        if (hit.isEmpty()) return null
        val at = geoPoint(point) ?: return null
        // Session 22B: the path's whole line on screen, for "Plan a hike from here" to follow. Tiles cut it
        // into pieces: the same feature's pieces elsewhere in view are joined to the tapped one.
        val ids = hit.mapNotNull { it.id() }.toSet()
        val view = RectF(0f, 0f, map.width, map.height).takeIf { it.width() > 0 && it.height() > 0 }
        val pieces = (if (ids.isNotEmpty() && view != null) map.queryRenderedFeatures(view, *layers.toTypedArray()).filter { it.id() in ids } else hit)
            .flatMap { lines(it.geometry()) }
        return BasemapPath(at, LoopPlanning.stitch(pieces, at))
    }
}

@Composable
fun rememberTrailMapController(): TrailMapController = remember { TrailMapController() }

/** What a [TrailMap]'s listeners call: kept current from the latest composition. */
internal class TrailMapCallbacks {
    var onTap: ((PointF) -> Boolean)? = null
    var onLongPress: ((PointF) -> Boolean)? = null
    var drag: MapDragHandler? = null
    var onCameraIdle: () -> Unit = {}
}

/**
 * A map that outlives its screen: the Explore tab's, so coming back to the tab shows the map as it was
 * instead of building a new one (a new map view, the whole style parsed again, every tile reloaded).
 * Made once for the activity by [rememberRetainedTrailMap] and destroyed with it.
 *
 * Its view stays in the window the whole time, in [RetainedTrailMapHost] under the app's screens, and is
 * only stopped while its screen is away. Taking a map view out of the window ends its drawing thread and
 * drops everything on the GPU, so coming back drew the map from nothing (black, then empty, then about
 * 1.2 s to fill in on the emulator, Dec 15); left in, it keeps all of that and draws nothing.
 */
@Stable
class RetainedTrailMap internal constructor() {
    val controller = TrailMapController()
    internal var mapView: MapView? by mutableStateOf(null)
    private var shownState by mutableStateOf(false)
    /** Whether the screen that shows this map is the current one: the map runs only then. */
    internal var shown: Boolean
        get() = shownState
        set(value) {
            if (shownState == value) return
            shownState = value
            onShownChanged?.invoke()
        }
    internal var onShownChanged: (() -> Unit)? = null
    /** The style the map has loaded, so the same one isn't loaded again. */
    internal var loadedStyle: String? = null
    internal val callbacks = TrailMapCallbacks()

    internal fun destroy() {
        val view = mapView ?: return
        mapView = null
        loadedStyle = null
        controller.detach()
        (view.parent as? ViewGroup)?.removeView(view)
        view.onDestroy()
    }
}

/** The Explore tab's map, provided by the app around its screens; null where there's none (tests). */
val LocalExploreMap = staticCompositionLocalOf<RetainedTrailMap?> { null }

@Composable
fun rememberRetainedTrailMap(): RetainedTrailMap {
    val retained = remember { RetainedTrailMap() }
    DisposableEffect(retained) { onDispose { retained.destroy() } }
    return retained
}

/**
 * Where a [RetainedTrailMap]'s view lives: put it under the app's screens, filling the same area, with
 * [shown] true while the screen that uses the map is the current one. That screen draws over the map
 * with a see-through background; for any other, the map is covered with the background colour (a faint
 * map at 88% was tried, Dec 15; the owner chose a plain background), and stopped as well as paused: paused alone, the location dot's
 * compass arrow still had it drawing all the time (about 75% of a CPU on the emulator, Dec 15); stopped,
 * the dot turns off its sensors. The map runs only while it's shown and the activity is in front.
 */
/** How much of the background colour covers the map behind other screens: 1 hides it, lower shows more. */
private const val COVER_ALPHA = 1f

@Composable
fun RetainedTrailMapHost(retained: RetainedTrailMap, shown: Boolean, modifier: Modifier = Modifier) {
    SideEffect { retained.shown = shown }
    val mapView = retained.mapView ?: return
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, mapView) {
        var started = false
        var resumed = false
        var activityStarted = false
        var activityResumed = false
        fun sync() {
            val start = activityStarted && retained.shown
            val resume = activityResumed && retained.shown
            if (start && !started) { mapView.onStart(); started = true }
            if (resume && !resumed) { mapView.onResume(); resumed = true }
            if (!resume && resumed) { mapView.onPause(); resumed = false }
            if (!start && started) { mapView.onStop(); started = false }
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> activityStarted = true
                Lifecycle.Event.ON_RESUME -> activityResumed = true
                Lifecycle.Event.ON_PAUSE -> activityResumed = false
                Lifecycle.Event.ON_STOP -> activityStarted = false
                else -> return@LifecycleEventObserver
            }
            sync()
        }
        retained.onShownChanged = ::sync
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            retained.onShownChanged = null
            // Unless the activity is closing and the map has been destroyed already.
            if (retained.mapView === mapView) {
                if (resumed) mapView.onPause()
                if (started) mapView.onStop()
            }
        }
    }
    // Covered, not hidden: hiding the view would drop its drawing surface, and coming back then showed a
    // frame or two of Explore's buttons with no map under them. Kept, the surface still holds the last
    // picture of the map, so Explore is whole at once.
    Box(modifier) {
        AndroidView(factory = { mapView.also { (it.parent as? ViewGroup)?.removeView(it) } }, modifier = Modifier.fillMaxSize())
        if (!shown) Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background.copy(alpha = COVER_ALPHA)))
    }
}

/**
 * A MapLibre [MapView] in Compose, tied to the screen's lifecycle.
 * [onCameraIdle] runs after every pan or zoom settles.
 */
@Composable
fun TrailMap(
    controller: TrailMapController,
    styleJson: String,
    initialCamera: CameraSnapshot?,
    onCameraIdle: () -> Unit,
    modifier: Modifier = Modifier,
    compassTopMarginPx: Int = 0,
    /** A tap on the map, in screen pixels; return true if it was used. */
    onTap: ((PointF) -> Boolean)? = null,
    /** A long press on the map, in screen pixels; return true if it was used. */
    onLongPress: ((PointF) -> Boolean)? = null,
    /** Lets a screen drag things on the map (the route editor's waypoints) instead of panning. */
    drag: MapDragHandler? = null,
    /**
     * Draw into a TextureView instead of a SurfaceView, with a see-through background: needed for a
     * map layered over another and clipped (the historic compare). Costs a little performance.
     */
    overlay: Boolean = false,
    /**
     * Keep the map when this screen goes away, to show it again as it was ([RetainedTrailMap]).
     * [controller] must then be the retained map's own.
     */
    retained: RetainedTrailMap? = null,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    // The map's listeners are added once per map, so they call through this, kept up to date.
    val callbacks = retained?.callbacks ?: remember { TrailMapCallbacks() }
    SideEffect {
        callbacks.onTap = onTap
        callbacks.onLongPress = onLongPress
        callbacks.drag = drag
        callbacks.onCameraIdle = onCameraIdle
    }
    val mapView = remember(retained) {
        retained?.mapView ?: run {
            MapLibre.getInstance(context)
            // Slope tiles and the shared tile cache come from our own HTTP client.
            MapHttp.installInMapLibre(context)
            val options = MapLibreMapOptions.createFromAttributes(context)
                .textureMode(overlay)
                .translucentTextureSurface(overlay)
            MapView(context, options).apply { onCreate(null) }
        }.also { retained?.mapView = it }
    }

    LaunchedEffect(mapView, styleJson) {
        mapView.getMapAsync { map ->
            map.setMinZoomPreference(MapStyle.MIN_ZOOM)
            map.setMaxZoomPreference(MapStyle.MAX_ZOOM)
            map.uiSettings.apply {
                isAttributionEnabled = false // our own attribution sheet credits every source
                isLogoEnabled = false
                isCompassEnabled = !overlay
                if (overlay) setAllGesturesEnabled(false)
                compassGravity = Gravity.TOP or Gravity.END
                val margin = with(density) { 16.dp.roundToPx() }
                setCompassMargins(margin, compassTopMarginPx + margin, margin, margin)
                isRotateGesturesEnabled = true
                // Two-finger drag tilts the flat map; the 3D screen has real terrain.
                isTiltGesturesEnabled = true
            }
            if (controller.map == null) {
                val start = initialCamera ?: CameraSnapshot(MapStyle.DEFAULT_LAT, MapStyle.DEFAULT_LON, MapStyle.DEFAULT_ZOOM)
                map.cameraPosition = CameraPosition.Builder()
                    .target(LatLng(start.lat, start.lon))
                    .zoom(start.zoom)
                    .bearing(start.bearing)
                    .build()
                map.addOnCameraMoveListener { controller.updateScale() }
                map.addOnMapClickListener { latLng -> callbacks.onTap?.invoke(map.projection.toScreenLocation(latLng)) ?: false }
                map.addOnMapLongClickListener { latLng -> callbacks.onLongPress?.invoke(map.projection.toScreenLocation(latLng)) ?: false }
                map.addOnCameraIdleListener {
                    controller.updateScale()
                    callbacks.onCameraIdle()
                }
            }
            // A retained map coming back with the style it already has keeps it, layers and all.
            if (retained != null && retained.loadedStyle == styleJson && controller.style != null) return@getMapAsync
            map.setStyle(Style.Builder().fromJson(styleJson)) { style ->
                retained?.loadedStyle = styleJson
                controller.attach(map, style)
            }
        }
    }

    // A retained map's host runs it (RetainedTrailMapHost); a map of its own follows this screen.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    if (retained == null) DisposableEffect(lifecycle, mapView) {
        var started = false
        var resumed = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> if (!started) { mapView.onStart(); started = true }
                Lifecycle.Event.ON_RESUME -> if (!resumed) { mapView.onResume(); resumed = true }
                Lifecycle.Event.ON_PAUSE -> if (resumed) { mapView.onPause(); resumed = false }
                Lifecycle.Event.ON_STOP -> if (started) { mapView.onStop(); started = false }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            if (resumed) mapView.onPause()
            if (started) mapView.onStop()
            controller.detach()
            mapView.onDestroy()
        }
    }

    // A drag that starts on something the screen wants to move (a waypoint) moves it; anything else pans.
    DisposableEffect(mapView) {
        var dragging = false
        @Suppress("ClickableViewAccessibility")
        mapView.setOnTouchListener { _, event ->
            val handler = callbacks.drag ?: return@setOnTouchListener false
            val p = PointF(event.x, event.y)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragging = event.pointerCount == 1 && handler.start(p)
                    dragging
                }
                MotionEvent.ACTION_MOVE -> {
                    if (dragging) handler.move(p)
                    dragging
                }
                MotionEvent.ACTION_UP -> {
                    if (dragging) handler.end(p)
                    dragging.also { dragging = false }
                }
                MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                    if (dragging) handler.cancel()
                    dragging.also { dragging = false }
                }
                else -> dragging
            }
        }
        onDispose { mapView.setOnTouchListener(null) }
    }

    DisposableEffect(controller, mapView) {
        controller.view = mapView
        onDispose { if (controller.view === mapView) controller.view = null }
    }

    // A retained map is drawn by its host, under this screen; this screen's own overlays go on top.
    if (retained == null) AndroidView(factory = { mapView }, modifier = modifier)
}

/**
 * Moves something on the map with a finger. [start] gets the first touch and says whether to take the
 * drag (true) or let the map pan (false); [move] and [end] follow, in screen pixels.
 */
interface MapDragHandler {
    fun start(at: PointF): Boolean
    fun move(to: PointF)
    fun end(at: PointF)
    fun cancel()
}

/** A tap on the POI layer. */
internal sealed interface PoiTap {
    data class Poi(val id: String) : PoiTap
    data class Cluster(val at: GeoPoint) : PoiTap
}

/** The Outdoors map's path lines (OutdoorsStyle): "<layer>-trail" and "<layer>-trail-faint". */
private val BASEMAP_PATH_SUFFIXES = listOf("-trail", "-trail-faint")

/** A path on the Outdoors map that isn't in the trail list: where it was tapped, and its line in view. */
data class BasemapPath(val at: GeoPoint, val line: List<GeoPoint>)

/** The lines of a rendered feature's geometry, as points. */
private fun lines(geometry: org.maplibre.geojson.Geometry?): List<List<GeoPoint>> = when (geometry) {
    is org.maplibre.geojson.LineString -> listOf(geometry.coordinates().map { GeoPoint(it.latitude(), it.longitude()) })
    is org.maplibre.geojson.MultiLineString -> geometry.coordinates().map { line -> line.map { GeoPoint(it.latitude(), it.longitude()) } }
    else -> emptyList()
}
