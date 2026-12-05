/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.profile

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.PermissionController
import com.jamesellette.trailmaster.core.integration.health.HealthApp
import com.jamesellette.trailmaster.core.integration.health.HealthCompatibility
import com.jamesellette.trailmaster.core.integration.health.HealthConnect
import com.jamesellette.trailmaster.core.integration.health.Support
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

const val HEALTH_ROUTES_TAG = "health:routes"
const val HEALTH_TABLE_TAG = "health:table"

/** Asks Health Connect for [permissions]; [onResult] gets what was granted. */
@Composable
internal fun rememberHealthPermissions(onResult: (Set<String>) -> Unit) =
    rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract(), onResult)

/**
 * Below the Health Connect switch once it's on (Session 19A): sharing routes (a separate opt-in),
 * Health Connect's own screen to manage or delete data, and which apps share what.
 */
@Composable
internal fun HealthConnectExtras(shareRoutes: Boolean, onShareRoutes: (Boolean) -> Unit, onManage: () -> Unit) {
    val context = LocalContext.current
    val routes = rememberHealthPermissions { granted ->
        val ok = HealthConnect.ROUTE_PERMISSIONS.any { it in granted }
        onShareRoutes(ok)
        if (!ok) Toast.makeText(context, R.string.health_routes_denied, Toast.LENGTH_LONG).show()
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.health_routes), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.health_routes_detail), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(
            checked = shareRoutes,
            onCheckedChange = { on -> if (on) routes.launch(HealthConnect.ROUTE_PERMISSIONS) else onShareRoutes(false) },
            modifier = Modifier.testTag(HEALTH_ROUTES_TAG),
        )
    }
    Text(stringResource(R.string.health_not_medical), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    TextButton(onClick = onManage) { Text(stringResource(R.string.health_manage)) }
}

/** Which fitness apps share what through Health Connect, with when it was checked. */
@Composable
internal fun HealthCompatibilityTable(modifier: Modifier = Modifier) {
    var open by rememberSaveable { mutableStateOf(false) }
    Column(modifier.testTag(HEALTH_TABLE_TAG), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        TextButton(onClick = { open = !open }) {
            Text(stringResource(if (open) R.string.health_table_hide else R.string.health_table_show))
        }
        if (!open) return@Column
        Text(
            stringResource(R.string.health_table_intro, HealthCompatibility.CHECKED.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // Side by side only when there's room for the names beside the five columns; on a phone each
        // app's name gets its own line, with its marks under the column headings.
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth >= NAME_COLUMN + COLUMN * 5
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Row(Modifier.fillMaxWidth()) {
                    if (wide) Spacer(Modifier.weight(1f))
                    listOf(R.string.health_col_workouts, R.string.health_col_heart, R.string.health_col_steps, R.string.health_col_routes, R.string.health_col_reads).forEach {
                        Text(stringResource(it), markModifier(wide).padding(horizontal = 2.dp), style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
                    }
                }
                HealthCompatibility.APPS.forEach { app -> AppRow(app, wide) }
            }
        }
        Text(stringResource(R.string.health_table_key), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun AppRow(app: HealthApp, wide: Boolean) {
    val yes = stringResource(R.string.health_yes)
    val no = stringResource(R.string.health_no)
    val unknown = stringResource(R.string.health_unknown)
    val columns = listOf(R.string.health_col_workouts, R.string.health_col_heart, R.string.health_col_steps, R.string.health_col_routes, R.string.health_col_reads)
        .map { stringResource(it) }
    val values = listOf(app.workouts, app.heartRate, app.steps, app.routes, app.readsOurHikes)
    // Read out as "Samsung Health: workouts yes, heart rate yes, ..." rather than symbols.
    val spoken = app.name + ": " + columns.zip(values).joinToString(", ") { (c, v) -> "$c " + when (v) { Support.YES -> yes; Support.NO -> no; Support.NOT_CONFIRMED -> unknown } }
    val marks: @Composable RowScope.() -> Unit = {
        values.forEach { s -> Text(mark(s), markModifier(wide), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center) }
    }
    if (wide) {
        Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = spoken }, verticalAlignment = Alignment.CenterVertically) {
            Text(app.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            marks()
        }
    } else {
        Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = spoken }.padding(top = Spacing.xs)) {
            Text(app.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Row(Modifier.fillMaxWidth(), content = marks)
        }
    }
}

/** A mark column: a fixed width beside the names, or an even share of a phone's width under them. */
private fun RowScope.markModifier(wide: Boolean): Modifier = if (wide) Modifier.width(COLUMN) else Modifier.weight(1f)

private val COLUMN = 56.dp

/** The narrowest the app names get when they sit beside the columns. */
private val NAME_COLUMN = 140.dp

private fun mark(s: Support) = when (s) {
    Support.YES -> "✓"
    Support.NO -> "✗"
    Support.NOT_CONFIRMED -> "?"
}
