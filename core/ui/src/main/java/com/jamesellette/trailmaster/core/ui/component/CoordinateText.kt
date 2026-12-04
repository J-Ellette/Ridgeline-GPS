/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.ui.component

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import com.jamesellette.trailmaster.core.model.CoordinateFormat
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.ui.R
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme

@get:StringRes
val CoordinateFormat.labelRes: Int
    get() = when (this) {
        CoordinateFormat.DECIMAL -> R.string.coordinates_decimal
        CoordinateFormat.DMS -> R.string.coordinates_dms
        CoordinateFormat.UTM -> R.string.coordinates_utm
        CoordinateFormat.MGRS -> R.string.coordinates_mgrs
    }

/** A point in the chosen coordinate format (Session 18B); tap to copy it. */
@Composable
fun CoordinateText(point: GeoPoint, modifier: Modifier = Modifier, style: TextStyle = LocalTextStyle.current) {
    val context = LocalContext.current
    val text = TrailTheme.coordinates(point)
    val copyLabel = stringResource(R.string.coordinates_copy)
    Text(
        text,
        style = style,
        modifier = modifier
            .clickable { copyCoordinates(context, text) }
            .semantics { onClick(label = copyLabel) { copyCoordinates(context, text); true } },
    )
}

/** Copies [text]; Android 13 and later confirm a copy themselves, older versions get a toast. */
fun copyCoordinates(context: Context, text: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.coordinates_clip_label), text))
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        Toast.makeText(context, context.getString(R.string.coordinates_copied, text), Toast.LENGTH_SHORT).show()
    }
}
