package com.jamesellette.trailmaster.core.model

/** A base map replaces the whole picture; overlays draw on top of it and can be combined. */
enum class LayerKind { BASE, OVERLAY }

/** The data licence, which decides what attribution we owe and whether derived data must stay open. */
enum class LayerLicense {
    /** US federal government work: free to use and store; credit is courtesy. */
    PUBLIC_DOMAIN,

    /** Open Database License (OpenStreetMap): credit required, derived databases stay ODbL. */
    ODBL,
}

/**
 * Raster tiles for one zoom band of a layer.
 *
 * [url] is a MapLibre template: `{z}/{x}/{y}` for cached tiles, or `{bbox-epsg-3857}` for map
 * servers that draw any area on request. [minZoom]..[maxZoom] is where the server has data
 * (MapLibre enlarges the last zoom beyond that). The band is drawn from [showFromZoom] up to,
 * but not including, [showUntilZoom].
 */
data class TileBand(
    val url: String,
    val minZoom: Int = 0,
    val maxZoom: Int,
    val showFromZoom: Double = 0.0,
    val showUntilZoom: Double? = null,
    val tileSize: Int = 256,
)

/**
 * One entry in the layer switcher.
 *
 * A layer with several [bands] is scale-aware: it switches source at a zoom threshold, e.g. a
 * fast national overview when zoomed out and detailed data up close. A layer with no bands is
 * drawn from our own data.
 */
data class MapLayer(
    val id: String,
    val kind: LayerKind,
    val bands: List<TileBand>,
    /** The short credit shown on the map while the layer is on. */
    val attribution: String,
    val license: LayerLicense,
    /** May be saved for offline use (Session 8): the provider's terms allow storing tiles. */
    val offlineAllowed: Boolean,
    val opacity: Float = 1f,
) {
    val isScaleAware: Boolean get() = bands.size > 1
}

/** The layers the app ships with. Every source is US government open data or our own. */
object MapLayers {
    private const val NATIONAL_MAP = "https://basemap.nationalmap.gov/arcgis/rest/services"

    val TOPO = MapLayer(
        id = "usgs-topo",
        kind = LayerKind.BASE,
        bands = listOf(TileBand("$NATIONAL_MAP/USGSTopo/MapServer/tile/{z}/{y}/{x}", maxZoom = 16)),
        attribution = "USGS",
        license = LayerLicense.PUBLIC_DOMAIN,
        offlineAllowed = true,
    )

    /** USDA NAIP orthophotos up close (about 60 cm), Landsat-based imagery when zoomed out. */
    val AERIAL = MapLayer(
        id = "naip-aerial",
        kind = LayerKind.BASE,
        bands = listOf(TileBand("$NATIONAL_MAP/USGSImageryOnly/MapServer/tile/{z}/{y}/{x}", maxZoom = 16)),
        attribution = "USDA NAIP, USGS",
        license = LayerLicense.PUBLIC_DOMAIN,
        offlineAllowed = true,
    )

    /** USGS shaded relief from 3DEP elevation, laid over the base map to show the shape of the land. */
    val HILLSHADE = MapLayer(
        id = "3dep-hillshade",
        kind = LayerKind.OVERLAY,
        bands = listOf(TileBand("$NATIONAL_MAP/USGSShadedReliefOnly/MapServer/tile/{z}/{y}/{x}", maxZoom = 16)),
        attribution = "USGS 3DEP",
        license = LayerLicense.PUBLIC_DOMAIN,
        offlineAllowed = true,
        opacity = 0.35f,
    )

    /** Zoom at which public lands switch from the national overview to federal detail. */
    const val PUBLIC_LANDS_DETAIL_ZOOM = 8

    private const val PADUS = "https://services.arcgis.com/v01gqwM5QqNysAAi/ArcGIS/rest/services"

    /**
     * Land ownership from USGS PAD-US 3.0, coloured by managing agency (BLM, USFS, NPS, ...).
     * Scale-aware: every owner (federal, state, local, NGO) for the national overview, which USGS
     * pre-draws only to zoom 7, then federal land by agency, pre-drawn to street level, from zoom 8.
     * Both use the same agency colours. State and local land up close needs our own PAD-US tiles.
     */
    val PUBLIC_LANDS = MapLayer(
        id = "padus-public-lands",
        kind = LayerKind.OVERLAY,
        bands = listOf(
            TileBand(
                url = "$PADUS/PADUS3_0Fee_Manager/MapServer/tile/{z}/{y}/{x}",
                maxZoom = PUBLIC_LANDS_DETAIL_ZOOM - 1,
                showUntilZoom = PUBLIC_LANDS_DETAIL_ZOOM.toDouble(),
            ),
            TileBand(
                url = "$PADUS/PADUS3_0FederalManagementAgencies/MapServer/tile/{z}/{y}/{x}",
                minZoom = PUBLIC_LANDS_DETAIL_ZOOM,
                maxZoom = 16,
                showFromZoom = PUBLIC_LANDS_DETAIL_ZOOM.toDouble(),
            ),
        ),
        attribution = "USGS PAD-US",
        license = LayerLicense.PUBLIC_DOMAIN,
        offlineAllowed = true,
        opacity = 0.45f,
    )

    /** Trail lines from the on-device database (OpenStreetMap data, synced from our API in Session 10). */
    val TRAILS = MapLayer(
        id = "trails",
        kind = LayerKind.OVERLAY,
        bands = emptyList(),
        attribution = "© OpenStreetMap contributors",
        license = LayerLicense.ODBL,
        offlineAllowed = true,
    )

    /** Drawing order, bottom to top. */
    val all: List<MapLayer> = listOf(TOPO, AERIAL, HILLSHADE, PUBLIC_LANDS, TRAILS)
    val bases: List<MapLayer> = all.filter { it.kind == LayerKind.BASE }
    val overlays: List<MapLayer> = all.filter { it.kind == LayerKind.OVERLAY }

    val DEFAULT_SELECTION = LayerSelection(TOPO.id, setOf(TRAILS.id))

    fun byId(id: String): MapLayer? = all.firstOrNull { it.id == id }
}

/** Which base map is shown and which overlays are on. */
data class LayerSelection(val baseId: String, val overlayIds: Set<String>) {
    /** The selection with unknown ids (e.g. a layer removed in an update) dropped or defaulted. */
    fun sanitized(): LayerSelection = LayerSelection(
        baseId = MapLayers.byId(baseId)?.takeIf { it.kind == LayerKind.BASE }?.id ?: MapLayers.DEFAULT_SELECTION.baseId,
        overlayIds = overlayIds.filterTo(mutableSetOf()) { MapLayers.byId(it)?.kind == LayerKind.OVERLAY },
    )

    /** Active layers in drawing order. */
    val layers: List<MapLayer>
        get() = MapLayers.all.filter { it.id == baseId || it.id in overlayIds }

    fun withBase(id: String) = copy(baseId = id)

    fun toggle(overlayId: String) =
        copy(overlayIds = if (overlayId in overlayIds) overlayIds - overlayId else overlayIds + overlayId)
}
