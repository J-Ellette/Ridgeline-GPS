/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import java.io.File
import com.jamesellette.trailmaster.core.data.usermaps.UserMap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.material3.TextButton
import androidx.compose.material3.Switch
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.AlertDialog
import android.text.format.Formatter
import android.graphics.BitmapFactory
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.jamesellette.trailmaster.core.model.AccessTier
import com.jamesellette.trailmaster.core.model.CellCarriers
import com.jamesellette.trailmaster.core.model.LayerSelection
import com.jamesellette.trailmaster.core.model.MapLayer
import com.jamesellette.trailmaster.core.model.MapLayers
import com.jamesellette.trailmaster.core.ui.component.BottomSheetBody
import com.jamesellette.trailmaster.core.ui.component.TrailMasterBottomSheet
import com.jamesellette.trailmaster.core.ui.theme.Spacing

fun layerTag(id: String) = "layer:$id"

/** How a registry layer is presented: name, one-line description, preview and full credit. */
internal data class LayerUi(
    @StringRes val name: Int,
    @StringRes val description: Int,
    @DrawableRes val preview: Int,
    @StringRes val creditTitle: Int,
    @StringRes val creditBody: Int,
    /** Where the full licence or source list lives, with its link label. */
    val creditLink: Pair<String, Int>? = null,
)

internal const val TERRAIN_SOURCES_URL = "https://github.com/tilezen/joerd/blob/master/docs/attribution.md"

internal val MapLayer.ui: LayerUi
    get() = when (id) {
        MapLayers.OUTDOORS.id -> LayerUi(
            R.string.layer_outdoors_name, R.string.layer_outdoors_description, R.drawable.map_layer_preview_outdoors,
            R.string.attribution_outdoors_title, R.string.attribution_outdoors_body,
            "https://www.openstreetmap.org/copyright" to R.string.attribution_osm_link,
        )
        MapLayers.WINTER.id -> LayerUi(
            R.string.layer_winter_name, R.string.layer_winter_description, R.drawable.map_layer_preview_winter,
            R.string.attribution_outdoors_title, R.string.attribution_outdoors_body,
            "https://www.openstreetmap.org/copyright" to R.string.attribution_osm_link,
        )
        MapLayers.TOPO.id -> LayerUi(
            R.string.layer_topo_name, R.string.layer_topo_description, R.drawable.map_layer_preview_usgs_topo,
            R.string.attribution_usgs_title, R.string.attribution_usgs_body,
        )
        MapLayers.AERIAL.id -> LayerUi(
            R.string.layer_aerial_name, R.string.layer_aerial_description, R.drawable.map_layer_preview_naip_aerial,
            R.string.attribution_aerial_title, R.string.attribution_aerial_body,
        )
        MapLayers.HISTORIC.id -> LayerUi(
            R.string.layer_historic_name, R.string.layer_historic_description, R.drawable.map_layer_preview_historic,
            R.string.attribution_historic_title, R.string.attribution_historic_body,
        )
        MapLayers.HILLSHADE.id -> LayerUi(
            R.string.layer_hillshade_name, R.string.layer_hillshade_description, R.drawable.map_layer_preview_hillshade,
            R.string.attribution_hillshade_title, R.string.attribution_hillshade_body,
        )
        MapLayers.SLOPE.id -> LayerUi(
            R.string.layer_slope_name, R.string.layer_slope_description, R.drawable.map_layer_preview_slope,
            R.string.attribution_terrain_title, R.string.attribution_terrain_body,
            TERRAIN_SOURCES_URL to R.string.attribution_terrain_link,
        )
        MapLayers.PUBLIC_LANDS.id -> LayerUi(
            R.string.layer_public_lands_name, R.string.layer_public_lands_description, R.drawable.map_layer_preview_padus_public_lands,
            R.string.attribution_padus_title, R.string.attribution_padus_body,
        )
        MapLayers.BURNS.id -> LayerUi(
            R.string.layer_burns_name, R.string.layer_burns_description, R.drawable.map_layer_preview_burns,
            R.string.attribution_mtbs_title, R.string.attribution_mtbs_body,
            "https://www.mtbs.gov/" to R.string.attribution_open_source,
        )
        MapLayers.COVERAGE.id -> LayerUi(
            R.string.layer_coverage_name, R.string.layer_coverage_description, R.drawable.map_layer_preview_coverage,
            R.string.attribution_coverage_title, R.string.attribution_coverage_body,
            "https://broadbandmap.fcc.gov/" to R.string.attribution_open_source,
        )
        MapLayers.EASEMENTS.id -> LayerUi(
            R.string.layer_easements_name, R.string.layer_easements_description, R.drawable.map_layer_preview_easements,
            R.string.attribution_easements_title, R.string.attribution_easements_body,
            "https://data.fs.usda.gov/geodata/edw/mapland.php" to R.string.attribution_open_source,
        )
        MapLayers.FS_ROADS.id -> LayerUi(
            R.string.layer_fs_roads_name, R.string.layer_fs_roads_description, R.drawable.map_layer_preview_fs_roads,
            R.string.attribution_fs_roads_title, R.string.attribution_fs_roads_body,
            "https://data.fs.usda.gov/geodata/edw/datasets.php" to R.string.attribution_open_source,
        )
        MapLayers.NIGHT_SKY.id -> LayerUi(
            R.string.layer_night_sky_name, R.string.layer_night_sky_description, R.drawable.map_layer_preview_night_sky,
            R.string.attribution_black_marble_title, R.string.attribution_black_marble_body,
            "https://blackmarble.gsfc.nasa.gov/" to R.string.attribution_open_source,
        )
        MapLayers.SNOW_COVER.id -> LayerUi(
            R.string.layer_snow_cover_name, R.string.layer_snow_cover_description, R.drawable.map_layer_preview_snow_cover,
            R.string.attribution_gibs_title, R.string.attribution_gibs_body,
            "https://earthdata.nasa.gov/gibs" to R.string.attribution_open_source,
        )
        MapLayers.SNOW_DEPTH.id -> LayerUi(
            R.string.layer_snow_depth_name, R.string.layer_snow_depth_description, R.drawable.map_layer_preview_snow_depth,
            R.string.attribution_nohrsc_title, R.string.attribution_nohrsc_body,
            "https://www.nohrsc.noaa.gov/" to R.string.attribution_open_source,
        )
        MapLayers.RADAR.id -> LayerUi(
            R.string.layer_radar_name, R.string.layer_radar_description, R.drawable.map_layer_preview_radar,
            R.string.attribution_mrms_title, R.string.attribution_mrms_body,
        )
        MapLayers.AVALANCHE.id -> LayerUi(
            R.string.layer_avalanche_name, R.string.layer_avalanche_description, R.drawable.map_layer_preview_avalanche,
            R.string.attribution_avalanche_title, R.string.attribution_avalanche_body,
            "https://avalanche.org/" to R.string.attribution_open_source,
        )
        MapLayers.FIRES.id -> LayerUi(
            R.string.layer_fires_name, R.string.layer_fires_description, R.drawable.map_layer_preview_fires,
            R.string.attribution_nifc_title, R.string.attribution_nifc_body,
            "https://data-nifc.opendata.arcgis.com/" to R.string.attribution_open_source,
        )
        MapLayers.FIRE_RULES.id -> LayerUi(
            R.string.layer_fire_rules_name, R.string.layer_fire_rules_description, R.drawable.map_layer_preview_fire_rules,
            R.string.attribution_fire_rules_title, R.string.attribution_fire_rules_body,
        )
        MapLayers.EARTHQUAKES.id -> LayerUi(
            R.string.layer_quakes_name, R.string.layer_quakes_description, R.drawable.map_layer_preview_quakes,
            R.string.attribution_quakes_title, R.string.attribution_quakes_body,
            "https://earthquake.usgs.gov/earthquakes/feed/v1.0/geojson.php" to R.string.attribution_open_source,
        )
        MapLayers.HOTSPOTS.id -> LayerUi(
            R.string.layer_hotspots_name, R.string.layer_hotspots_description, R.drawable.map_layer_preview_hotspots,
            R.string.attribution_firms_title, R.string.attribution_firms_body,
            "https://firms.modaps.eosdis.nasa.gov/" to R.string.attribution_open_source,
        )
        MapLayers.AIR_QUALITY.id -> LayerUi(
            R.string.layer_air_name, R.string.layer_air_description, R.drawable.map_layer_preview_air,
            R.string.attribution_airnow_title, R.string.attribution_airnow_body,
            "https://www.airnow.gov/" to R.string.attribution_open_source,
        )
        MapLayers.TRAILS.id -> LayerUi(
            R.string.layer_trails_name, R.string.layer_trails_description, R.drawable.map_layer_preview_trails,
            R.string.attribution_osm_title, R.string.attribution_osm_body,
            "https://www.openstreetmap.org/copyright" to R.string.attribution_osm_link,
        )
        MapLayers.GRID.id -> LayerUi(
            R.string.layer_grid_name, R.string.layer_grid_description, R.drawable.map_layer_preview_grid,
            R.string.attribution_grid_title, R.string.attribution_grid_body,
        )
        else -> error("No UI for layer $id")
    }

/** A layer's name: the user's name for a map they added, else ours. */
@Composable
internal fun layerName(layer: MapLayer): String = layer.userName ?: stringResource(layer.ui.name)

@Composable
private fun layerDescription(layer: MapLayer): String =
    if (layer.isUserMap) stringResource(R.string.layer_user_description) else stringResource(layer.ui.description)

/** The "Your maps" part of the layer switcher (Session 14B): MBTiles maps the user added. */
internal class UserMapControls(
    val maps: List<UserMap>,
    val preview: (String) -> File?,
    val adding: Boolean,
    val onAdd: () -> Unit,
    val onRemove: (UserMap) -> Unit,
    val onSetOverlay: (UserMap, Boolean) -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LayerPickerSheet(
    selection: LayerSelection,
    onSelectBase: (String) -> Unit,
    onToggleOverlay: (String) -> Unit,
    onDismiss: () -> Unit,
    tier: AccessTier = AccessTier.FREE,
    userMaps: UserMapControls? = null,
    onCarrier: (String?) -> Unit = {},
) {
    // Maps added or removed while the sheet is open appear at once.
    val registered by MapLayers.userMaps.collectAsState()
    val preview: (String) -> File? = userMaps?.preview ?: { null }
    TrailMasterBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        BottomSheetBody(title = stringResource(R.string.map_layers_title), modifier = Modifier.verticalScroll(rememberScrollState())) {
            SectionTitle(stringResource(R.string.map_layers_base))
            LayerRow(MapLayers.bases) { layer ->
                LayerTile(
                    layer = layer,
                    preview = preview,
                    selected = layer.id == selection.baseId,
                    locked = !layer.availableTo(tier),
                    modifier = Modifier.selectable(
                        selected = layer.id == selection.baseId,
                        enabled = layer.availableTo(tier),
                        role = Role.RadioButton,
                        onClick = { onSelectBase(layer.id) },
                    ),
                )
            }
            SectionTitle(stringResource(R.string.map_layers_overlays))
            LayerRow(MapLayers.overlays) { layer ->
                LayerTile(
                    layer = layer,
                    preview = preview,
                    selected = layer.id in selection.overlayIds,
                    locked = !layer.availableTo(tier),
                    modifier = Modifier.toggleable(
                        value = layer.id in selection.overlayIds,
                        enabled = layer.availableTo(tier),
                        role = Role.Checkbox,
                        onValueChange = { onToggleOverlay(layer.id) },
                    ),
                )
            }
            if (MapLayers.COVERAGE.id in selection.overlayIds) {
                SectionTitle(stringResource(R.string.layer_coverage_carrier))
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    CellCarriers.ids.forEach { carrier ->
                        androidx.compose.material3.FilterChip(
                            selected = selection.carrier == carrier,
                            onClick = { onCarrier(carrier) },
                            label = { Text(CellCarriers.name(carrier).orEmpty()) },
                            modifier = Modifier.testTag("carrier:$carrier"),
                        )
                    }
                }
                Text(stringResource(R.string.layer_coverage_claim), style = MaterialTheme.typography.bodySmall)
            }
            // What the selected layers are, in a sentence each.
            selection.layers.forEach { layer ->
                Text(
                    text = layerName(layer) + " — " + layerDescription(layer) +
                        (layer.bands.getOrNull(1)?.let { " " + stringResource(R.string.map_layers_scale_aware, it.showFromZoom.toInt()) } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (userMaps != null) {
                key(registered) { UserMapsSection(userMaps) }
            }
        }
    }
}

@Composable
private fun UserMapsSection(controls: UserMapControls) {
    val context = LocalContext.current
    var removing by remember { mutableStateOf<UserMap?>(null) }
    SectionTitle(stringResource(R.string.map_layers_your_maps))
    Text(
        stringResource(R.string.map_layers_your_maps_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    controls.maps.forEach { map ->
        Row(
            Modifier.fillMaxWidth().testTag("usermap:${map.id}"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.s),
        ) {
            Column(Modifier.weight(1f)) {
                Text(map.name, style = MaterialTheme.typography.bodyLarge)
                Text(
                    stringResource(R.string.user_map_details, map.minZoom, map.maxZoom, Formatter.formatShortFileSize(context, map.bytes)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(stringResource(R.string.user_map_overlay), style = MaterialTheme.typography.labelMedium)
            Switch(checked = map.overlay, onCheckedChange = { controls.onSetOverlay(map, it) })
            IconButton(onClick = { removing = map }) {
                Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.user_map_remove, map.name))
            }
        }
    }
    OutlinedButton(onClick = controls.onAdd, enabled = !controls.adding, modifier = Modifier.testTag(ADD_USER_MAP_TAG)) {
        Text(stringResource(if (controls.adding) R.string.user_map_adding else R.string.map_layers_add_map))
    }
    removing?.let { map ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(stringResource(R.string.user_map_remove_title, map.name)) },
            text = { Text(stringResource(R.string.user_map_remove_body)) },
            confirmButton = {
                TextButton(onClick = {
                    controls.onRemove(map)
                    removing = null
                }) { Text(stringResource(R.string.user_map_remove_confirm)) }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(stringResource(R.string.user_map_cancel)) } },
        )
    }
}

const val ADD_USER_MAP_TAG = "add-user-map"

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
}

/** Three tiles to a row, so base maps and overlays line up in one grid. */
@Composable
private fun LayerRow(layers: List<MapLayer>, tile: @Composable (MapLayer) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        layers.chunked(TILES_PER_ROW).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.m), modifier = Modifier.fillMaxWidth()) {
                row.forEach { Box(Modifier.weight(1f)) { tile(it) } }
                repeat(TILES_PER_ROW - row.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
}

private const val TILES_PER_ROW = 3

@Composable
private fun LayerTile(
    layer: MapLayer,
    selected: Boolean,
    locked: Boolean = false,
    preview: (String) -> File? = { null },
    modifier: Modifier = Modifier,
) {
    val shape = MaterialTheme.shapes.medium
    Column(
        modifier = modifier.testTag(layerTag(layer.id)).padding(vertical = Spacing.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Box {
            val userPreview = if (layer.isUserMap) {
                val file = preview(layer.id)
                remember(file) { file?.let { BitmapFactory.decodeFile(it.path)?.asImageBitmap() } }
            } else {
                null
            }
            Image(
                painter = when {
                    userPreview != null -> BitmapPainter(userPreview)
                    layer.isUserMap -> painterResource(R.drawable.map_layer_preview_usgs_topo)
                    else -> painterResource(layer.ui.preview)
                },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(shape)
                    .border(
                        if (selected) BorderStroke(3.dp, MaterialTheme.colorScheme.primary)
                        else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        shape,
                    ),
            )
            if (selected) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.align(Alignment.TopEnd).padding(Spacing.xs),
                ) {
                    Icon(painterResource(R.drawable.ic_check), contentDescription = null, modifier = Modifier.padding(2.dp).size(16.dp))
                }
            }
        }
        Text(
            if (locked) stringResource(R.string.map_layer_locked, layerName(layer)) else layerName(layer),
            style = MaterialTheme.typography.labelLarge,
            color = when {
                locked -> MaterialTheme.colorScheme.onSurfaceVariant
                selected -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onSurface
            },
            textAlign = TextAlign.Center,
        )
    }
}
