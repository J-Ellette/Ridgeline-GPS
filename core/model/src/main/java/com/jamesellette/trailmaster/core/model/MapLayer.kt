/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * What a user's account unlocks. Ordered: a higher tier includes everything below it. Which
 * features are Pro is decided later (Session 27); licensed layers will need [PRO].
 */
enum class AccessTier { FREE, PRO }

/** A base map replaces the whole picture; overlays draw on top of it and can be combined. */
enum class LayerKind { BASE, OVERLAY }

/** The data licence, which decides what attribution we owe and whether derived data must stay open. */
enum class LayerLicense {
    /** US federal government work: free to use and store; credit is courtesy. */
    PUBLIC_DOMAIN,

    /** Open Database License (OpenStreetMap): credit required, derived databases stay ODbL. */
    ODBL,

    /** Open data that may be used and stored freely with credit to its sources (AWS Terrain Tiles). */
    OPEN_WITH_ATTRIBUTION,

    /** A map file the user added (MBTiles): theirs to use; we show whatever credit it carries. */
    USER_PROVIDED,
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
    /** Measured average tile size, for offline download estimates (Session 8). */
    val typicalTileBytes: Long = 25_000,
    /** Vector tiles (Mapbox Vector Tile), drawn by our own style; raster images otherwise. */
    val vector: Boolean = false,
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
    /** The tier needed to show or download this layer. */
    val requiredTier: AccessTier = AccessTier.FREE,
    /** The name shown for a map the user added; built-in layers are named in the app's strings. */
    val userName: String? = null,
    /** Drawn from GeoJSON the app fetches and keeps (fire perimeters, avalanche zones), not from tiles. */
    val geoJson: Boolean = false,
    /** Live conditions (Session 21B): shown with their time and age, never saved for offline use. */
    val feed: Feed? = null,
    /** Time steps drawn as separate sources and played in turn (radar); `{frame}` in a band's URL is the step. */
    val frames: Int = 1,
) {
    /** A map file the user added (Session 14B), as opposed to one the app ships with. */
    val isUserMap: Boolean get() = license == LayerLicense.USER_PROVIDED

    val isScaleAware: Boolean get() = bands.size > 1

    fun availableTo(tier: AccessTier): Boolean = tier >= requiredTier
}

/** The layers the app ships with. Every source is US government open data or our own. */
object MapLayers {
    private const val NATIONAL_MAP = "https://basemap.nationalmap.gov/arcgis/rest/services"

    /** Our map host answers this reserved host on the device, from the Ridgeline Outdoors archive. */
    const val OUTDOORS_HOST = "outdoors.ridgeline.invalid"

    /**
     * Ridgeline Outdoors: our own vector map built from OpenStreetMap (Sessions 9A–9B), hiker-first,
     * hosted on Cloudflare R2. Tiles stop at zoom 14; vector tiles stay sharp when enlarged beyond.
     */
    val OUTDOORS = MapLayer(
        id = "ridgeline-outdoors",
        kind = LayerKind.BASE,
        bands = listOf(
            TileBand("https://$OUTDOORS_HOST/{z}/{x}/{y}.mvt", maxZoom = 14, typicalTileBytes = 30_000, vector = true),
        ),
        attribution = "© OpenStreetMap contributors",
        license = LayerLicense.ODBL,
        offlineAllowed = true,
    )

    /**
     * Ridgeline Winter (Session 21C): the Outdoors map's own tiles drawn for snow travel, with ski runs, lifts,
     * Nordic, skitour, snowshoe and sled trails, ski areas and winter places. It shares the Outdoors tiles,
     * so a downloaded area shows both.
     */
    val WINTER = MapLayer(
        id = "ridgeline-winter",
        kind = LayerKind.BASE,
        bands = OUTDOORS.bands,
        attribution = "© OpenStreetMap contributors",
        license = LayerLicense.ODBL,
        offlineAllowed = true,
    )

    /** Base maps drawn from the Outdoors tiles (and their elevation, for relief and contours). */
    fun usesOutdoorsTiles(id: String): Boolean = id == OUTDOORS.id || id == WINTER.id

    /** The layer a download stores for [id]: the Winter map is downloaded as the Outdoors tiles it's drawn from. */
    fun downloadedAs(id: String): String = if (id == WINTER.id) OUTDOORS.id else id

    val TOPO = MapLayer(
        id = "usgs-topo",
        kind = LayerKind.BASE,
        bands = listOf(TileBand("$NATIONAL_MAP/USGSTopo/MapServer/tile/{z}/{y}/{x}", maxZoom = 16, typicalTileBytes = 24_000)),
        attribution = "USGS",
        license = LayerLicense.PUBLIC_DOMAIN,
        offlineAllowed = true,
    )

    /** USDA NAIP orthophotos up close (about 60 cm), Landsat-based imagery when zoomed out. */
    val AERIAL = MapLayer(
        id = "naip-aerial",
        kind = LayerKind.BASE,
        bands = listOf(TileBand("$NATIONAL_MAP/USGSImageryOnly/MapServer/tile/{z}/{y}/{x}", maxZoom = 16, typicalTileBytes = 27_000)),
        attribution = "USDA NAIP, USGS",
        license = LayerLicense.PUBLIC_DOMAIN,
        offlineAllowed = true,
    )

    /** USGS shaded relief from 3DEP elevation, laid over the base map to show the shape of the land. */
    val HILLSHADE = MapLayer(
        id = "3dep-hillshade",
        kind = LayerKind.OVERLAY,
        bands = listOf(TileBand("$NATIONAL_MAP/USGSShadedReliefOnly/MapServer/tile/{z}/{y}/{x}", maxZoom = 16, typicalTileBytes = 9_000)),
        attribution = "USGS 3DEP",
        license = LayerLicense.PUBLIC_DOMAIN,
        offlineAllowed = true,
        opacity = 0.35f,
    )

    /**
     * Elevation for slope and 3D: Mapterhorn's open terrain tiles (Terrarium encoding, lossless WebP,
     * 512 px tiles), built from USGS 3DEP (10 m, partly 1 m) in the US and other open national
     * datasets elsewhere. Used to zoom 15 (Mapterhorn goes to 16). Per-source credits:
     * https://mapterhorn.com/attribution
     *
     * Before the Mapterhorn upgrade (see docs/data-upgrade-restore-notes.md) this was the AWS Terrain
     * Tiles set, 256 px PNG, kept below as the restore point.
     */
    const val TERRAIN_DEM_TILES = "https://tiles.mapterhorn.com/{z}/{x}/{y}.webp"
    const val DEM_TILE_SIZE = 512
    const val DEM_MAX_ZOOM = 15
    const val DEM_TYPICAL_TILE_BYTES = 130_000L
    const val TERRAIN_ATTRIBUTION = "Terrain © Mapterhorn (mapterhorn.com/attribution)"

    // Restore point: the elevation source before Mapterhorn.
    // const val TERRAIN_DEM_TILES = "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/{z}/{x}/{y}.png"
    // const val DEM_TYPICAL_TILE_BYTES = 95_000L
    // const val TERRAIN_ATTRIBUTION = "Terrain Tiles (Mapzen, AWS)"
    // (and tileSize 256 in MapStyle.kt; SlopeTiles.elevations required 256 px tiles)

    /** Slope tiles never leave the phone: this reserved `.invalid` host is answered on the device. */
    const val SLOPE_HOST = "slope.ridgeline.invalid"

    /** First zoom with slope shading; zoomed further out, slope bands blur into noise. */
    const val SLOPE_MIN_ZOOM = 10

    /**
     * Slope angle in avalanche bands (27°, 30°, 35°, 45°, 60°), shaded on the phone from the
     * elevation tiles, so it works the same in 2D, in 3D and (later) offline.
     */
    val SLOPE = MapLayer(
        id = "slope-angle",
        kind = LayerKind.OVERLAY,
        bands = listOf(
            TileBand(
                url = "https://$SLOPE_HOST/{z}/{x}/{y}.png",
                minZoom = SLOPE_MIN_ZOOM,
                maxZoom = DEM_MAX_ZOOM,
                showFromZoom = SLOPE_MIN_ZOOM.toDouble(),
            ),
        ),
        attribution = TERRAIN_ATTRIBUTION,
        license = LayerLicense.OPEN_WITH_ATTRIBUTION,
        offlineAllowed = true,
        opacity = 0.5f,
    )

    /** Our map host answers this reserved host on the device, from the historic topo archive. */
    const val HISTORIC_HOST = "historic.ridgeline.invalid"

    /**
     * Historic USGS topo maps (Session 9C): for each place the oldest sheet from before 1960 at a
     * hiking scale, cropped and joined into one overlay. Built by tools/mapbuild/historic.py, hosted on R2.
     */
    val HISTORIC = MapLayer(
        id = "historic-topo",
        kind = LayerKind.OVERLAY,
        bands = listOf(
            TileBand("https://$HISTORIC_HOST/{z}/{x}/{y}.webp", minZoom = 8, maxZoom = 15, typicalTileBytes = 20_000),
        ),
        attribution = "USGS historic topos",
        license = LayerLicense.PUBLIC_DOMAIN,
        offlineAllowed = true,
    )

    /** Our map host answers this reserved host on the device, from the fire history archive. */
    const val BURNS_HOST = "burns.ridgeline.invalid"

    /** The burns overlay's tiles stop here; how far a line runs through each burn is read at this zoom. */
    const val BURNS_MAX_ZOOM = 12

    /** The burns' layer in the tiles, and its fields: name, year, acres, src (MTBS or NIFC). */
    const val BURNS_SOURCE_LAYER = "burns"

    /**
     * Fire history (Session M2): where wildfires have burned since 1984, from MTBS (USGS and USFS) and, for the
     * newest fires, NIFC; vector tiles built by tools/mapbuild/burns.py, hosted on R2. Coloured by years since.
     */
    val BURNS = MapLayer(
        id = "fire-history",
        kind = LayerKind.OVERLAY,
        bands = listOf(
            TileBand("https://$BURNS_HOST/{z}/{x}/{y}.mvt", minZoom = 4, maxZoom = BURNS_MAX_ZOOM, typicalTileBytes = 8_000, vector = true),
        ),
        attribution = "MTBS, NIFC",
        license = LayerLicense.PUBLIC_DOMAIN,
        offlineAllowed = true,
        opacity = 0.4f,
    )

    const val COVERAGE_HOST = "coverage.ridgeline.invalid"
    const val COVERAGE_SOURCE_LAYER = "coverage"
    const val COVERAGE_MAX_ZOOM = 11
    const val COVERAGE_MIN_ZOOM = 4

    /** Carrier-filed mobile broadband coverage (not measured signal). */
    val COVERAGE = MapLayer(
        id = "cell-coverage",
        kind = LayerKind.OVERLAY,
        bands = listOf(TileBand("https://$COVERAGE_HOST/{z}/{x}/{y}.mvt", minZoom = COVERAGE_MIN_ZOOM, maxZoom = COVERAGE_MAX_ZOOM, typicalTileBytes = 6_000, vector = true)),
        attribution = "Map layer based on FCC BDC",
        license = LayerLicense.PUBLIC_DOMAIN,
        offlineAllowed = true,
        opacity = 0.28f,
    )

    /** Our map host answers this reserved host on the device, from the public access easements archive. */
    const val EASEMENTS_HOST = "easements.ridgeline.invalid"

    /** The easements' layer in the tiles, and its fields: agency, unit, name, note (a restriction), use. */
    const val EASEMENTS_SOURCE_LAYER = "easements"

    /**
     * Public access easements (Session D05): where a road or trail to public land crosses private land on a federal
     * easement, from the Forest Service's and the BLM's MAPLand layers; vector tiles built by
     * tools/mapbuild/easements.py, hosted on R2. Kept out of route planning: a published easement isn't a promise.
     */
    val EASEMENTS = MapLayer(
        id = "access-easements",
        kind = LayerKind.OVERLAY,
        bands = listOf(
            TileBand("https://$EASEMENTS_HOST/{z}/{x}/{y}.mvt", minZoom = 8, maxZoom = 14, typicalTileBytes = 2_000, vector = true),
        ),
        attribution = "USFS, BLM",
        license = LayerLicense.PUBLIC_DOMAIN,
        offlineAllowed = true,
    )

    /** Our map host answers this reserved host on the device, from the Forest Service roads and trails archive. */
    const val FS_ROADS_HOST = "fsroads.ridgeline.invalid"

    /** The roads and trails' layer in the tiles, and its fields: kind ("road", "trail"), ref, name, level, surface. */
    const val FS_ROADS_SOURCE_LAYER = "fs"

    /**
     * Forest Service roads and trails (Session X1): National Forest System roads and trails with their numbers as
     * the Forest Service records them, from its public-domain EDW data (the data FSTopo draws them from); vector
     * tiles built by tools/mapbuild/fsroads.py, hosted on R2. Only on national forest land, since that's all it has.
     */
    val FS_ROADS = MapLayer(
        id = "fs-roads",
        kind = LayerKind.OVERLAY,
        bands = listOf(
            TileBand("https://$FS_ROADS_HOST/{z}/{x}/{y}.mvt", minZoom = 9, maxZoom = 14, typicalTileBytes = 6_000, vector = true),
        ),
        attribution = "USFS",
        license = LayerLicense.PUBLIC_DOMAIN,
        offlineAllowed = true,
    )

    /** The phone answers this reserved host with night sky tiles drawn from the year's bands (Session M3). */
    const val NIGHT_SKY_HOST = "nightsky.ridgeline.invalid"

    /**
     * Night sky (Session M3): how dark the sky is, in five bands from city to very dark, estimated from NASA's
     * Black Marble night lights (tools/mapbuild/nightsky.py). Drawn on the phone from a small yearly file, so it
     * works offline once fetched. Lower 48.
     */
    val NIGHT_SKY = MapLayer(
        id = "night-sky",
        kind = LayerKind.OVERLAY,
        bands = listOf(TileBand("https://$NIGHT_SKY_HOST/{z}/{x}/{y}.png", minZoom = 3, maxZoom = 11, typicalTileBytes = 4_000)),
        attribution = "NASA Black Marble",
        license = LayerLicense.PUBLIC_DOMAIN,
        offlineAllowed = false,
        opacity = 0.55f,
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
                typicalTileBytes = 15_000,
            ),
            TileBand(
                url = "$PADUS/PADUS3_0FederalManagementAgencies/MapServer/tile/{z}/{y}/{x}",
                minZoom = PUBLIC_LANDS_DETAIL_ZOOM,
                maxZoom = 16,
                showFromZoom = PUBLIC_LANDS_DETAIL_ZOOM.toDouble(),
                // Mostly empty tiles away from public land.
                typicalTileBytes = 4_000,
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

    /** The phone draws the grid overlay's tiles itself (Session 20B). */
    const val GRID_HOST = "grid.ridgeline.invalid"

    /** First zoom with grid lines (100 km squares); 10 km lines from 9, 1 km from 12 (see [UtmGrid.spacingFor]). */
    const val GRID_MIN_ZOOM = 6

    /**
     * UTM / USNG (MGRS) grid lines (Session 20B), as search-and-rescue teams use: drawn on the phone, so
     * they work anywhere offline and are never downloaded.
     */
    val GRID = MapLayer(
        id = "utm-grid",
        kind = LayerKind.OVERLAY,
        bands = listOf(
            TileBand(
                url = "https://$GRID_HOST/{z}/{x}/{y}.png",
                minZoom = GRID_MIN_ZOOM,
                maxZoom = 18,
                showFromZoom = GRID_MIN_ZOOM.toDouble(),
                typicalTileBytes = 3_000,
            ),
        ),
        attribution = "UTM grid",
        license = LayerLicense.PUBLIC_DOMAIN,
        offlineAllowed = true,
    )

    /**
     * Our map client answers this reserved host on the device (Session 21B) by fetching the live layers
     * (snow, radar) from NASA and NOAA with a cache time that suits each, and the right radar time.
     */
    const val LIVE_HOST = "live.ridgeline.invalid"

    /** NASA GIBS snow cover stops at this zoom (about 500 m pixels): regional, not trail scale. */
    const val SNOW_COVER_MAX_ZOOM = 8

    /** Where the ground was snow-covered yesterday, from VIIRS on NOAA-21 (NASA GIBS). Public domain. */
    val SNOW_COVER = MapLayer(
        id = "satellite-snow-cover",
        kind = LayerKind.OVERLAY,
        bands = listOf(TileBand("https://$LIVE_HOST/snowcover/{z}/{x}/{y}.png", maxZoom = SNOW_COVER_MAX_ZOOM, typicalTileBytes = 6_000)),
        attribution = "NASA GIBS (VIIRS)",
        license = LayerLicense.PUBLIC_DOMAIN,
        offlineAllowed = false,
        opacity = 0.7f,
        feed = Feed.IMAGERY,
    )

    /** Modelled snow depth across the US (NOAA NOHRSC SNODAS, daily, about 1 km). Public domain. */
    val SNOW_DEPTH = MapLayer(
        id = "nohrsc-snow-depth",
        kind = LayerKind.OVERLAY,
        bands = listOf(TileBand("https://$LIVE_HOST/snowdepth/{z}/{x}/{y}.png", minZoom = 3, maxZoom = 12, typicalTileBytes = 8_000)),
        attribution = "NOAA NOHRSC",
        license = LayerLicense.PUBLIC_DOMAIN,
        offlineAllowed = false,
        opacity = 0.65f,
        feed = Feed.SNOTEL,
    )

    /** Radar frames played in turn: the last hour, 10 minutes apart. */
    const val RADAR_FRAMES = 6
    const val RADAR_STEP_MINUTES = 10L

    /** Precipitation radar, the last hour animated (NOAA MRMS via nowCOAST). Public domain. */
    val RADAR = MapLayer(
        id = "mrms-radar",
        kind = LayerKind.OVERLAY,
        bands = listOf(TileBand("https://$LIVE_HOST/radar/{frame}/{z}/{x}/{y}.png", minZoom = 3, maxZoom = 11, typicalTileBytes = 3_000)),
        attribution = "NOAA MRMS",
        license = LayerLicense.PUBLIC_DOMAIN,
        offlineAllowed = false,
        opacity = 0.7f,
        feed = Feed.RADAR,
        frames = RADAR_FRAMES,
    )

    /**
     * Avalanche danger by forecast zone (avalanche.org's public map layer), coloured on the danger scale,
     * with a link to each local avalanche center's forecast. Their terms of use still need confirming.
     */
    val AVALANCHE = MapLayer(
        id = "avalanche-danger",
        kind = LayerKind.OVERLAY,
        bands = emptyList(),
        attribution = "avalanche.org",
        license = LayerLicense.OPEN_WITH_ATTRIBUTION,
        offlineAllowed = false,
        opacity = 0.35f,
        geoJson = true,
        feed = Feed.AVALANCHE,
    )

    /** Active wildfire perimeters (NIFC interagency, WFIGS). Public domain. */
    val FIRES = MapLayer(
        id = "wildfire-perimeters",
        kind = LayerKind.OVERLAY,
        bands = emptyList(),
        attribution = "NIFC",
        license = LayerLicense.PUBLIC_DOMAIN,
        offlineAllowed = false,
        opacity = 0.35f,
        geoJson = true,
        feed = Feed.FIRE,
    )

    /**
     * Fire restrictions and campfire bans (Session X6): the agencies' own orders, from the phone's file
     * (tools/mapbuild/firerules.py), so it works offline once fetched. Where no source publishes, nothing is drawn.
     */
    val FIRE_RULES = MapLayer(
        id = "fire-restrictions",
        kind = LayerKind.OVERLAY,
        bands = emptyList(),
        attribution = "Agency fire restriction orders",
        license = LayerLicense.PUBLIC_DOMAIN,
        offlineAllowed = false,
        opacity = 0.3f,
        geoJson = true,
        feed = Feed.FIRE_RULES,
    )

    /**
     * Fires seen by satellite in about the last day (Session 21D; FIRMS's 24-hour files reach back about 28 hours): NASA FIRMS's VIIRS (375 m) and MODIS (1 km)
     * detections, often before a fire is mapped. Public domain.
     */
    val EARTHQUAKES = MapLayer(
        id = "recent-earthquakes",
        kind = LayerKind.OVERLAY,
        bands = emptyList(),
        attribution = "USGS Earthquake Hazards Program",
        license = LayerLicense.PUBLIC_DOMAIN,
        offlineAllowed = false,
        opacity = 0.85f,
        geoJson = true,
        feed = Feed.EARTHQUAKES,
    )

    val HOTSPOTS = MapLayer(
        id = "fire-hotspots",
        kind = LayerKind.OVERLAY,
        bands = emptyList(),
        attribution = "NASA FIRMS",
        license = LayerLicense.PUBLIC_DOMAIN,
        offlineAllowed = false,
        opacity = 0.9f,
        geoJson = true,
        feed = Feed.HOTSPOTS,
    )

    /**
     * Air quality in the latest hour (Session 21D): AirNow's contours for ozone and PM2.5 combined, on the
     * AQI scale's colours. US EPA, public domain.
     */
    val AIR_QUALITY = MapLayer(
        id = "air-quality",
        kind = LayerKind.OVERLAY,
        bands = emptyList(),
        attribution = "AirNow (US EPA)",
        license = LayerLicense.PUBLIC_DOMAIN,
        offlineAllowed = false,
        opacity = 0.3f,
        geoJson = true,
        feed = Feed.AIR_QUALITY,
    )

    /** Turned on with the Winter map: slope angle and avalanche danger, read together. */
    val WINTER_OVERLAYS: Set<String> get() = setOf(SLOPE.id, AVALANCHE.id)

    /** The live conditions layers (Sessions 21B and 21D), in drawing order. */
    val conditions: List<MapLayer> = listOf(SNOW_COVER, SNOW_DEPTH, AIR_QUALITY, RADAR, AVALANCHE, FIRE_RULES, FIRES, HOTSPOTS, EARTHQUAKES)

    /** Layers the phone draws itself (slope from elevation, the grid): nothing of theirs to download. */
    fun drawnOnPhone(layer: MapLayer): Boolean = layer.id == SLOPE.id || layer.id == GRID.id || layer.id == NIGHT_SKY.id

    /** The layers the app ships with, in drawing order. */
    val builtIn: List<MapLayer> = listOf(OUTDOORS, WINTER, TOPO, AERIAL, HISTORIC, HILLSHADE, SLOPE, PUBLIC_LANDS, FS_ROADS, EASEMENTS, BURNS, COVERAGE, NIGHT_SKY) + conditions + listOf(TRAILS, GRID)

    /** Our host answers this reserved host on the device, from the user's MBTiles files. */
    const val USER_MAPS_HOST = "mbtiles.ridgeline.invalid"

    private val _userMaps = MutableStateFlow<List<MapLayer>>(emptyList())

    /**
     * Maps the user added from MBTiles files (Session 14B). Set by the app when it starts and whenever
     * one is added or removed; screens that build a map style watch it so a new map appears at once.
     */
    val userMaps: StateFlow<List<MapLayer>> = _userMaps.asStateFlow()

    fun setUserMaps(layers: List<MapLayer>) {
        require(layers.all { it.isUserMap }) { "Only user maps can be added" }
        _userMaps.value = layers
    }

    /**
     * Drawing order, bottom to top: the user's base maps after ours, and their overlays above ours
     * (conditions included) but under the trail lines.
     */
    val all: List<MapLayer>
        get() {
            val user = _userMaps.value
            return listOf(OUTDOORS, WINTER, TOPO, AERIAL) + user.filter { it.kind == LayerKind.BASE } +
                listOf(HISTORIC, HILLSHADE, SLOPE, PUBLIC_LANDS, FS_ROADS, EASEMENTS, BURNS, COVERAGE, NIGHT_SKY) + conditions + user.filter { it.kind == LayerKind.OVERLAY } + TRAILS + GRID
        }
    val bases: List<MapLayer> get() = all.filter { it.kind == LayerKind.BASE }
    val overlays: List<MapLayer> get() = all.filter { it.kind == LayerKind.OVERLAY }

    val DEFAULT_SELECTION = LayerSelection(TOPO.id, setOf(TRAILS.id))

    fun byId(id: String): MapLayer? = all.firstOrNull { it.id == id }
}

/** Which base map is shown and which overlays are on. */
data class LayerSelection(val baseId: String, val overlayIds: Set<String>, val carrier: String? = null) {
    /** The selection with unknown ids (e.g. a layer removed in an update) dropped or defaulted. */
    fun sanitized(): LayerSelection = LayerSelection(
        baseId = MapLayers.byId(baseId)?.takeIf { it.kind == LayerKind.BASE }?.id ?: MapLayers.DEFAULT_SELECTION.baseId,
        overlayIds = overlayIds.filterTo(mutableSetOf()) { MapLayers.byId(it)?.kind == LayerKind.OVERLAY },
        carrier = carrier?.takeIf { it in CellCarriers.ids },
    )

    /**
     * The selection limited to what [tier] unlocks: a locked base falls back to the default, locked
     * overlays are left out. The saved choice is kept, so upgrading brings the layers back.
     */
    fun allowedFor(tier: AccessTier, layers: List<MapLayer> = MapLayers.all): LayerSelection {
        fun allowed(id: String) = layers.firstOrNull { it.id == id }?.availableTo(tier) == true
        return LayerSelection(
            baseId = baseId.takeIf { allowed(it) } ?: MapLayers.DEFAULT_SELECTION.baseId,
            overlayIds = overlayIds.filterTo(mutableSetOf()) { allowed(it) },
            carrier = carrier,
        )
    }

    /** Active layers in drawing order. */
    val layers: List<MapLayer>
        get() = MapLayers.all.filter { it.id == baseId || it.id in overlayIds }

    /**
     * The selection with base map [id]. Switching to the Winter map turns on slope angle and avalanche danger
     * (Session 21C), the two things to read with it; they can be turned off again.
     */
    fun withBase(id: String) = if (id == MapLayers.WINTER.id && baseId != id) {
        copy(baseId = id, overlayIds = overlayIds + MapLayers.WINTER_OVERLAYS)
    } else {
        copy(baseId = id)
    }

    fun toggle(overlayId: String) =
        copy(overlayIds = if (overlayId in overlayIds) overlayIds - overlayId else overlayIds + overlayId)
}
