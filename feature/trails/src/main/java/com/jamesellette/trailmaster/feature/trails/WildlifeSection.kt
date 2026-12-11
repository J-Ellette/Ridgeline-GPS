/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.trails

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import com.jamesellette.trailmaster.core.model.SpeciesGroup
import com.jamesellette.trailmaster.core.model.TrailSpecies
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TouchTarget
import java.time.Month
import java.time.format.TextStyle
import java.util.Locale

/** How many species show before "Show all". */
private const val FIRST_SHOWN = 10

/** The groups offered as filters, each covering one or more of GBIF's. */
internal enum class WildlifeGroup(@StringRes val label: Int, val groups: Set<SpeciesGroup>) {
    BIRDS(R.string.trail_wildlife_birds, setOf(SpeciesGroup.BIRD)),
    MAMMALS(R.string.trail_wildlife_mammals, setOf(SpeciesGroup.MAMMAL)),
    PLANTS(R.string.trail_wildlife_plants, setOf(SpeciesGroup.PLANT)),
    INSECTS(R.string.trail_wildlife_insects, setOf(SpeciesGroup.INSECT, SpeciesGroup.ARACHNID)),
    REPTILES(R.string.trail_wildlife_reptiles, setOf(SpeciesGroup.REPTILE, SpeciesGroup.AMPHIBIAN)),
    FUNGI(R.string.trail_wildlife_fungi, setOf(SpeciesGroup.FUNGUS)),
    OTHER(R.string.trail_wildlife_other, setOf(SpeciesGroup.FISH, SpeciesGroup.MOLLUSC, SpeciesGroup.OTHER_ANIMAL)),
    ;

    companion object {
        fun of(group: SpeciesGroup): WildlifeGroup = entries.first { group in it.groups }
    }
}

/** Species seen near the trail, filtered by month ("wildflowers in July") and group, most seen first. */
internal fun List<TrailSpecies>.filtered(month: Month?, group: WildlifeGroup?): List<TrailSpecies> =
    filter { (month == null || it.seenIn(month)) && (group == null || WildlifeGroup.of(it.species.group) == group) }

@Composable
internal fun WildlifeSection(species: List<TrailSpecies>) {
    val uriHandler = LocalUriHandler.current
    var month by rememberSaveable { mutableMonth() }
    var group by rememberSaveable { mutableGroup() }
    var showAll by rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    val locale = LocalConfiguration.current.locales[0]

    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        if (species.isEmpty()) {
            Text(stringResource(R.string.trail_wildlife_none), style = MaterialTheme.typography.bodyMedium)
        } else {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                FilterChip(selected = month == null, onClick = { month = null }, label = { Text(stringResource(R.string.trail_wildlife_any_month)) })
                Month.entries.forEach { m ->
                    FilterChip(
                        selected = month == m,
                        onClick = { month = if (month == m) null else m },
                        label = { Text(m.getDisplayName(TextStyle.SHORT, locale)) },
                    )
                }
            }
            val present = WildlifeGroup.entries.filter { g -> species.any { WildlifeGroup.of(it.species.group) == g } }
            if (present.size > 1) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    FilterChip(selected = group == null, onClick = { group = null }, label = { Text(stringResource(R.string.trail_wildlife_all)) })
                    present.forEach { g ->
                        FilterChip(selected = group == g, onClick = { group = if (group == g) null else g }, label = { Text(stringResource(g.label)) })
                    }
                }
            }
            val shown = species.filtered(month, group)
            if (shown.isEmpty()) {
                Text(
                    month?.let { stringResource(R.string.trail_wildlife_none_month, it.getDisplayName(TextStyle.FULL, locale)) }
                        ?: stringResource(R.string.trail_wildlife_none),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            (if (showAll) shown else shown.take(FIRST_SHOWN)).forEach { s ->
                SpeciesRow(s, locale) { uriHandler.openUri(s.species.inaturalistUrl) }
            }
            if (shown.size > FIRST_SHOWN) {
                TextButton(onClick = { showAll = !showAll }) {
                    Text(if (showAll) stringResource(R.string.trail_wildlife_less) else stringResource(R.string.trail_wildlife_more, shown.size))
                }
            }
        }
        Text(
            stringResource(R.string.trail_wildlife_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(
            onClick = { uriHandler.openUri(INATURALIST_UPLOAD) },
            contentPadding = ButtonDefaults.TextButtonWithIconContentPadding,
        ) {
            Text(stringResource(R.string.trail_wildlife_add))
            Spacer(Spacing.s)
            Icon(painterResource(R.drawable.ic_open_in_new), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
        }
    }
}

@Composable
private fun SpeciesRow(item: TrailSpecies, locale: Locale, onOpen: () -> Unit) {
    val name = item.species.displayName
    val sightings = pluralStringResource(R.plurals.trail_wildlife_sightings, item.observations, item.observations)
    val monthNames = item.months.joinToString(", ") { it.getDisplayName(TextStyle.FULL, locale) }
    val openLabel = stringResource(R.string.trail_wildlife_open, name)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = TouchTarget.min)
            .clickable(onClick = onOpen)
            .clearAndSetSemantics {
                contentDescription = (if (name.equals(item.species.scientificName, ignoreCase = true)) name else "$name, ${item.species.scientificName}") + ". $sightings. $monthNames."
                role = Role.Button
                onClick(label = openLabel) { onOpen(); true }
            }
            .padding(vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        Column(Modifier.weight(1f)) {
            // Scientific names in italics, by convention.
            val scientificOnly = item.species.commonName == null || item.species.commonName.equals(item.species.scientificName, ignoreCase = true)
            Text(name, style = MaterialTheme.typography.bodyLarge, fontStyle = if (scientificOnly) FontStyle.Italic else FontStyle.Normal)
            Text(
                if (scientificOnly) sightings else stringResource(R.string.trail_wildlife_row, item.species.scientificName, sightings),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        MonthStrip(item, locale)
    }
}

/** Twelve initials, the months it's been seen in strong. */
@Composable
private fun MonthStrip(item: TrailSpecies, locale: Locale) {
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
        Month.entries.forEach { m ->
            val seen = item.seenIn(m)
            Text(
                m.getDisplayName(TextStyle.NARROW, locale),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (seen) FontWeight.Bold else FontWeight.Normal,
                color = if (seen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
            )
        }
    }
}

private fun mutableMonth() = androidx.compose.runtime.mutableStateOf<Month?>(null)
private fun mutableGroup() = androidx.compose.runtime.mutableStateOf<WildlifeGroup?>(null)

private const val INATURALIST_UPLOAD = "https://www.inaturalist.org/observations/upload"
