/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.ui

import android.content.Intent
import android.net.Uri
import android.util.AtomicFile
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.UnitSystem
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import java.io.File
import java.io.FileNotFoundException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ceil

data class SosPosition(val point: GeoPoint, val accuracyMeters: Float?, val atMillis: Long)

internal fun recipients(input: String): List<String>? {
    val numbers = input.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }
        .map { it.replace(Regex("[ ()-]"), "") }.distinct().toList()
    return numbers.takeIf { values -> values.all { it.matches(Regex("[+]?[0-9]{7,15}")) } }
}

internal fun sosDraft(position: SosPosition?, now: Long, units: UnitSystem, zone: ZoneId): String {
    if (position == null || position.atMillis <= 0 || position.atMillis > now + 60_000)
        return "I need help. My location is unavailable. Please contact me. Sent from Ridgeline GPS."
    val lat = "%.5f".format(Locale.ROOT, position.point.latitude)
    val lon = "%.5f".format(Locale.ROOT, position.point.longitude)
    val time = DateTimeFormatter.ofPattern("MMM d HH:mm z", Locale.US).withZone(zone)
        .format(Instant.ofEpochMilli(position.atMillis))
    val accuracy = position.accuracyMeters?.takeIf { it.isFinite() && it > 0 }?.let {
        if (units == UnitSystem.METRIC) " (±${ceil(it.toDouble()).toInt()} m)"
        else " (±${ceil(it / 0.3048).toInt()} ft)"
    }.orEmpty()
    val label = if (now - position.atMillis >= 60_000) "Last known position" else "My position"
    return "I need help. $label at $time: $lat, $lon$accuracy. " +
        "https://www.openstreetmap.org/?mlat=$lat&mlon=$lon Sent from Ridgeline GPS."
}

private fun AtomicFile.loadNumbers() = try { readFully().decodeToString() } catch (_: FileNotFoundException) { "" }

@Composable
fun SosContacts() {
    val context = LocalContext.current
    val file = remember(context) { AtomicFile(File(context.noBackupFilesDir, "sos-numbers")) }
    var editing by remember { mutableStateOf<String?>(null) }
    TextButton(onClick = {
        runCatching { file.loadNumbers() }.onSuccess { editing = it }.onFailure {
            Toast.makeText(context, R.string.sos_save_failed, Toast.LENGTH_LONG).show()
        }
    }, modifier = Modifier.padding(horizontal = Spacing.m)) { Text(stringResource(R.string.sos_contacts)) }
    val text = editing ?: return
    val numbers = recipients(text)
    AlertDialog(
        onDismissRequest = { editing = null },
        title = { Text(stringResource(R.string.sos_contacts)) },
        text = {
            Column {
                Text(stringResource(R.string.sos_contacts_detail))
                OutlinedTextField(value = text, onValueChange = { editing = it }, maxLines = 5,
                    label = { Text(stringResource(R.string.sos_numbers)) }, isError = numbers == null)
                if (numbers == null) Text(stringResource(R.string.sos_invalid), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(enabled = numbers != null, onClick = {
                runCatching {
                    val bytes = requireNotNull(numbers).joinToString("\n").encodeToByteArray()
                    val stream = file.startWrite()
                    try {
                        stream.write(bytes)
                        file.finishWrite(stream)
                    } catch (e: Exception) {
                        file.failWrite(stream)
                        throw e
                    }
                }.onSuccess { editing = null }.onFailure {
                    Toast.makeText(context, R.string.sos_save_failed, Toast.LENGTH_LONG).show()
                }
            }) { Text(stringResource(R.string.sos_save)) }
        },
        dismissButton = { TextButton(onClick = { editing = null }) { Text(stringResource(R.string.sos_cancel)) } },
    )
}

@Composable
fun SosTextButton(position: () -> SosPosition?) {
    val context = LocalContext.current
    val units = TrailTheme.units.unitSystem
    Column {
        OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = {
            // Never send directly. Only validated numbers enter the URI, and the user reviews the draft.
            val numbers = runCatching {
                recipients(AtomicFile(File(context.noBackupFilesDir, "sos-numbers")).loadNumbers())
            }.getOrNull().orEmpty()
            val fix = runCatching { position() }.getOrNull()
            val body = sosDraft(fix, System.currentTimeMillis(), units, ZoneId.systemDefault())
            val compose = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + numbers.joinToString(";")))
                .putExtra("sms_body", body)
            runCatching { context.startActivity(compose) }.onFailure {
                Toast.makeText(context, R.string.sos_failed, Toast.LENGTH_LONG).show()
            }
        }) { Text(stringResource(R.string.sos_open)) }
        Text(stringResource(R.string.sos_about), style = MaterialTheme.typography.bodySmall)
    }
}
