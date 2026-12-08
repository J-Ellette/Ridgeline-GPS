/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.jamesellette.trailmaster.core.model.CoordinateFormat
import com.jamesellette.trailmaster.core.model.Coordinates
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.ui.component.BottomSheetBody
import com.jamesellette.trailmaster.core.ui.component.TrailMasterBottomSheet
import com.jamesellette.trailmaster.core.ui.component.copyCoordinates
import com.jamesellette.trailmaster.core.ui.component.labelRes
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme

const val LOCATION_SHEET_TAG = "map:location"
fun locationFormatTag(format: CoordinateFormat) = "map:location:${format.name}"
const val LOCATION_SHARE_TAG = "map:location:share"
const val LOCATION_SAVE_TAG = "map:location:save"

/** A spot to show the coordinates of: the hiker's own position (with the GPS's elevation) or a long-pressed point. */
data class Spot(val point: GeoPoint, val elevationMeters: Double? = null, val mine: Boolean = false)

/**
 * Where a spot is (Session 23C4): its coordinates in all four formats, each copied with a tap, the elevation
 * when the GPS gives one, and Share. Works offline, since it's all worked out on the phone.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocationSheet(spot: Spot, onDismiss: () -> Unit, onSave: (() -> Unit)? = null) {
    val context = LocalContext.current
    val units = TrailTheme.units
    val preferred = TrailTheme.coordinates(spot.point)
    val shareTitle = stringResource(R.string.location_share)
    TrailMasterBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        BottomSheetBody(
            title = stringResource(if (spot.mine) R.string.location_mine else R.string.location_spot),
            modifier = Modifier.testTag(LOCATION_SHEET_TAG),
        ) {
            CoordinateFormat.entries.forEach { format ->
                val text = Coordinates.format(spot.point, format)
                Row(Modifier.fillMaxWidth().testTag(locationFormatTag(format)), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(format.labelRes), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(text, style = MaterialTheme.typography.titleMedium)
                    }
                    TextButton(onClick = { copyCoordinates(context, text) }) { Text(stringResource(R.string.location_copy)) }
                }
            }
            spot.elevationMeters?.let { m ->
                Column {
                    Text(stringResource(R.string.location_elevation), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(stringResource(R.string.location_elevation_gps, units.elevation(m).toString()), style = MaterialTheme.typography.titleMedium)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                FilledTonalButton(
                    onClick = {
                        val geo = "https://www.google.com/maps/search/?api=1&query=%.6f,%.6f".format(java.util.Locale.ROOT, spot.point.latitude, spot.point.longitude)
                        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "$preferred\n$geo")
                        runCatching { context.startActivity(Intent.createChooser(send, shareTitle)) }
                    },
                    modifier = Modifier.testTag(LOCATION_SHARE_TAG),
                ) { Text(shareTitle) }
                // Session 23D: keep the spot among your places.
                onSave?.let { save -> androidx.compose.material3.OutlinedButton(onClick = save, modifier = Modifier.testTag(LOCATION_SAVE_TAG)) { Text(stringResource(R.string.location_save)) } }
            }
        }
    }
}
