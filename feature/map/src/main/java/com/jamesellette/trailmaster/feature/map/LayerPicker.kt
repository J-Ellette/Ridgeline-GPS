/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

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
        MapLayers.TRAILS.id -> LayerUi(
            R.string.layer_trails_name, R.string.layer_trails_description, R.drawable.map_layer_preview_trails,
            R.string.attribution_osm_title, R.string.attribution_osm_body,
            "https://www.openstreetmap.org/copyright" to R.string.attribution_osm_link,
        )
        else -> error("No UI for layer $id")
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LayerPickerSheet(
    selection: LayerSelection,
    onSelectBase: (String) -> Unit,
    onToggleOverlay: (String) -> Unit,
    onDismiss: () -> Unit,
    tier: AccessTier = AccessTier.FREE,
) {
    TrailMasterBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        BottomSheetBody(title = stringResource(R.string.map_layers_title), modifier = Modifier.verticalScroll(rememberScrollState())) {
            SectionTitle(stringResource(R.string.map_layers_base))
            LayerRow(MapLayers.bases) { layer ->
                LayerTile(
                    layer = layer,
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
            // What the selected layers are, in a sentence each.
            selection.layers.forEach { layer ->
                Text(
                    text = stringResource(layer.ui.name) + " — " + stringResource(layer.ui.description) +
                        (layer.bands.getOrNull(1)?.let { " " + stringResource(R.string.map_layers_scale_aware, it.showFromZoom.toInt()) } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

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
private fun LayerTile(layer: MapLayer, selected: Boolean, locked: Boolean = false, modifier: Modifier = Modifier) {
    val shape = MaterialTheme.shapes.medium
    Column(
        modifier = modifier.testTag(layerTag(layer.id)).padding(vertical = Spacing.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Box {
            Image(
                painter = painterResource(layer.ui.preview),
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
            if (locked) stringResource(R.string.map_layer_locked, stringResource(layer.ui.name)) else stringResource(layer.ui.name),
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
