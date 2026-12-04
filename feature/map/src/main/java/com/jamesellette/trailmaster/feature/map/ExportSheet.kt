/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.core.content.FileProvider
import com.jamesellette.trailmaster.core.interop.GeoFormat
import com.jamesellette.trailmaster.core.ui.component.BottomSheetBody
import com.jamesellette.trailmaster.core.ui.component.TrailMasterBottomSheet
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TouchTarget
import java.io.File
import kotlinx.coroutines.launch

const val EXPORT_SHEET_TAG = "export:sheet"
fun exportFormatTag(format: GeoFormat) = "export:${format.name}"

@get:StringRes
private val GeoFormat.label: Int
    get() = when (this) {
        GeoFormat.GPX -> R.string.export_gpx
        GeoFormat.KML -> R.string.export_kml
        GeoFormat.KMZ -> R.string.export_kmz
        GeoFormat.GEOJSON -> R.string.export_geojson
        GeoFormat.FIT -> R.string.export_fit
        GeoFormat.TCX -> R.string.export_tcx
    }

@get:StringRes
private val GeoFormat.hint: Int
    get() = when (this) {
        GeoFormat.GPX -> R.string.export_gpx_hint
        GeoFormat.KML -> R.string.export_kml_hint
        GeoFormat.KMZ -> R.string.export_kmz_hint
        GeoFormat.GEOJSON -> R.string.export_geojson_hint
        GeoFormat.FIT -> R.string.export_fit_hint
        GeoFormat.TCX -> R.string.export_tcx_hint
    }

/**
 * Pick a format, then the file goes to Android's share sheet (another app, email, Drive, "Save to
 * Files"). [write] makes the file; null means there's nothing to export.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportSheet(
    title: String,
    onDismiss: () -> Unit,
    /** FIT and TCX too: for a recording (Session 19A). Routes, trails and places have no times for them. */
    activity: Boolean = false,
    write: suspend (GeoFormat) -> File?,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    TrailMasterBottomSheet(onDismissRequest = onDismiss) {
        BottomSheetBody(title = stringResource(R.string.export_title, title)) {
            Column(Modifier.testTag(EXPORT_SHEET_TAG), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                (if (activity) GeoFormat.EXPORTABLE else GeoFormat.FOR_ROUTES).forEach { format ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = TouchTarget.min)
                            .clickable(enabled = !busy) {
                                busy = true
                                scope.launch {
                                    val file = runCatching { write(format) }.getOrNull()
                                    busy = false
                                    if (file == null) {
                                        Toast.makeText(context, R.string.export_failed, Toast.LENGTH_SHORT).show()
                                    } else {
                                        shareFile(context, file, format.mimeType)
                                        onDismiss()
                                    }
                                }
                            }
                            .padding(vertical = Spacing.s)
                            .testTag(exportFormatTag(format)),
                    ) {
                        Text(stringResource(format.label), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(format.hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/** Shares [file] through the app's FileProvider (`<package>.files`, see the app's file_paths.xml). */
fun shareFile(context: Context, file: File, mimeType: String) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_TITLE, file.name)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    try {
        context.startActivity(Intent.createChooser(send, file.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, R.string.export_failed, Toast.LENGTH_SHORT).show()
    }
}
