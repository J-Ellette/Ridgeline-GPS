/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.profile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import com.jamesellette.trailmaster.core.model.BodyStats
import com.jamesellette.trailmaster.core.model.Sex
import com.jamesellette.trailmaster.core.model.UserPreferences
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TouchTarget
import java.time.Year
import kotlin.math.roundToInt

const val BIRTH_YEAR_TAG = "profile:birth-year"
const val SEX_TAG = "profile:sex"
const val HEIGHT_TAG = "profile:height"
private const val CM_PER_INCH = 2.54

/**
 * Birth year, sex and height (Session 22B), above weight and max heart rate. Kept on the phone; copied to
 * the account only with "Back up my body stats" on the Account screen.
 */
@Composable
internal fun BodyStatsRows(
    prefs: UserPreferences,
    imperial: Boolean,
    onBirthYear: (Int?) -> Unit,
    onSex: (Sex?) -> Unit,
    onHeight: (Double?) -> Unit,
) {
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    val none = stringResource(R.string.body_not_set)
    StatRow(
        stringResource(R.string.body_birth_year),
        prefs.birthYear?.let { y -> BodyStats(birthYear = y).age(Year.now().value)?.let { stringResource(R.string.body_birth_year_value, y, it) } ?: y.toString() } ?: none,
        BIRTH_YEAR_TAG,
    ) { editing = "year" }
    StatRow(stringResource(R.string.body_sex), prefs.sex?.let { stringResource(sexLabel(it)) } ?: none, SEX_TAG) { editing = "sex" }
    StatRow(stringResource(R.string.body_height), prefs.heightCm?.let { heightText(it, imperial) } ?: none, HEIGHT_TAG) { editing = "height" }
    when (editing) {
        "year" -> NumberDialog(
            title = stringResource(R.string.body_birth_year),
            initial = prefs.birthYear?.toString().orEmpty(),
            valid = { it in 1900..Year.now().value },
            suffix = null,
            onSave = onBirthYear,
            onDismiss = { editing = null },
        )
        "sex" -> SexDialog(prefs.sex, onSave = onSex, onDismiss = { editing = null })
        "height" -> HeightDialog(prefs.heightCm, imperial, onSave = onHeight, onDismiss = { editing = null })
    }
}

@Composable
private fun StatRow(label: String, value: String, tag: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = TouchTarget.large)
            .clickable(onClick = onClick)
            .testTag(tag)
            .padding(horizontal = Spacing.l),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun sexLabel(sex: Sex) = when (sex) {
    Sex.FEMALE -> R.string.body_sex_female
    Sex.MALE -> R.string.body_sex_male
    Sex.OTHER -> R.string.body_sex_other
}

@Composable
private fun heightText(cm: Double, imperial: Boolean): String = if (imperial) {
    val inches = (cm / CM_PER_INCH).roundToInt()
    stringResource(R.string.body_height_ft_in, inches / 12, inches % 12)
} else {
    stringResource(R.string.body_height_cm, cm.roundToInt())
}

@Composable
private fun NumberDialog(title: String, initial: String, valid: (Int) -> Boolean, suffix: String?, onSave: (Int?) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(initial) }
    val value = text.trim().toIntOrNull()
    val ok = text.isBlank() || (value != null && valid(value))
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Text(stringResource(R.string.body_why), style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.filter(Char::isDigit).take(4) },
                    singleLine = true,
                    suffix = suffix?.let { { Text(it) } },
                    isError = !ok,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            }
        },
        confirmButton = { TextButton(enabled = ok, onClick = { onSave(value); onDismiss() }) { Text(stringResource(R.string.settings_weight_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_weight_cancel)) } },
    )
}

@Composable
private fun SexDialog(current: Sex?, onSave: (Sex?) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.body_sex)) },
        text = {
            Column(Modifier.selectableGroup()) {
                Text(stringResource(R.string.body_why), style = MaterialTheme.typography.bodyMedium)
                (Sex.entries + listOf<Sex?>(null)).forEach { option ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = TouchTarget.min)
                            .selectable(selected = current == option, role = Role.RadioButton) { onSave(option); onDismiss() },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.m),
                    ) {
                        RadioButton(selected = current == option, onClick = null)
                        Text(option?.let { stringResource(sexLabel(it)) } ?: stringResource(R.string.body_sex_unsaid))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_weight_cancel)) } },
    )
}

@Composable
private fun HeightDialog(cm: Double?, imperial: Boolean, onSave: (Double?) -> Unit, onDismiss: () -> Unit) {
    val inches = cm?.let { (it / CM_PER_INCH).roundToInt() }
    var feet by rememberSaveable { mutableStateOf(inches?.let { (it / 12).toString() }.orEmpty()) }
    var inch by rememberSaveable { mutableStateOf(inches?.let { (it % 12).toString() }.orEmpty()) }
    var centimetres by rememberSaveable { mutableStateOf(cm?.roundToInt()?.toString().orEmpty()) }
    val value: Double? = if (imperial) {
        val f = feet.toIntOrNull()
        val i = inch.toIntOrNull() ?: 0
        f?.let { (it * 12 + i) * CM_PER_INCH }
    } else {
        centimetres.toIntOrNull()?.toDouble()
    }
    val blank = if (imperial) feet.isBlank() && inch.isBlank() else centimetres.isBlank()
    val ok = blank || (value != null && value in BodyStats.HEIGHTS_CM && (!imperial || (inch.toIntOrNull() ?: 0) < 12))
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.body_height)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Text(stringResource(R.string.body_why), style = MaterialTheme.typography.bodyMedium)
                if (imperial) {
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        OutlinedTextField(
                            value = feet, onValueChange = { feet = it.filter(Char::isDigit).take(1) }, singleLine = true,
                            suffix = { Text("ft") }, isError = !ok, modifier = Modifier.weight(1f),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        )
                        OutlinedTextField(
                            value = inch, onValueChange = { inch = it.filter(Char::isDigit).take(2) }, singleLine = true,
                            suffix = { Text("in") }, isError = !ok, modifier = Modifier.weight(1f),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        )
                    }
                } else {
                    OutlinedTextField(
                        value = centimetres, onValueChange = { centimetres = it.filter(Char::isDigit).take(3) }, singleLine = true,
                        suffix = { Text("cm") }, isError = !ok,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                }
            }
        },
        confirmButton = { TextButton(enabled = ok, onClick = { onSave(if (blank) null else value); onDismiss() }) { Text(stringResource(R.string.settings_weight_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_weight_cancel)) } },
    )
}
