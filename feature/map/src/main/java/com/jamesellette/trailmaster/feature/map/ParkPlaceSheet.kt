/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.jamesellette.trailmaster.core.model.ParkPlaces
import com.jamesellette.trailmaster.core.model.Poi
import com.jamesellette.trailmaster.core.model.PoiCategory
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle

const val PARK_PLACE_TAG = "map:poi:park"

/**
 * Session SP2: what the National Park Service says about a visitor center or campground, read from the
 * copy on the phone, so it works in flight mode. Blank fields are shown as not listed, never as "no".
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun ParkPlaceDetails(poi: Poi, today: LocalDate = LocalDate.now()) {
    val uriHandler = LocalUriHandler.current
    val d = poi.details
    val locale = androidx.compose.ui.platform.LocalLocale.current.platformLocale
    val dates = remember(locale) { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale) }
    Column(Modifier.testTag(PARK_PLACE_TAG), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        d["park_name"]?.let { Text(it, style = MaterialTheme.typography.titleSmall) }
        if (poi.category == PoiCategory.NPS_VISITOR_CENTER) {
            val todayHours = ParkPlaces.hoursOn(poi, today)
            Text(
                stringResource(R.string.park_today, todayHours ?: stringResource(R.string.park_not_listed)),
                style = MaterialTheme.typography.bodyLarge,
            )
            ParkPlaces.weekHours(poi).forEach { week ->
                if (week.name.isNotBlank() && week.name != poi.name) Text(week.name, style = MaterialTheme.typography.labelLarge)
                week.days.forEachIndexed { i, hours ->
                    val day = DayOfWeek.of(i + 1).getDisplayName(TextStyle.SHORT, locale)
                    Text(stringResource(R.string.park_day_hours, day, hours.ifBlank { "—" }), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        val closures = ParkPlaces.closuresAhead(poi, today)
        if (closures.isNotEmpty()) {
            Text(stringResource(R.string.park_closures), style = MaterialTheme.typography.labelLarge)
            closures.forEach { c ->
                val span = if (c.start == c.end) dates.format(c.start) else dates.format(c.start) + " – " + dates.format(c.end)
                Text(stringResource(R.string.park_closure_line, span, c.name, c.hours), style = MaterialTheme.typography.bodyMedium)
            }
        }
        d["phone"]?.let { Text(stringResource(R.string.park_phone, it), style = MaterialTheme.typography.bodyMedium) }
        if (poi.category == PoiCategory.NPS_CAMPGROUND) {
            val notListed = stringResource(R.string.park_not_listed)
            listOf(
                "first_come" to R.string.park_first_come, "reservable" to R.string.park_reservable,
                "water" to R.string.park_water, "toilets" to R.string.park_toilets, "showers" to R.string.park_showers,
                "lockers" to R.string.park_lockers, "cell" to R.string.park_cell,
            ).forEach { (key, label) ->
                Text(stringResource(label, d[key] ?: notListed), style = MaterialTheme.typography.bodyMedium)
            }
            ParkPlaces.fees(poi).forEach { fee ->
                Text(stringResource(R.string.park_fee, fee.cost, fee.title), style = MaterialTheme.typography.bodyMedium)
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            ParkPlaces.pageUrl(poi)?.let { url ->
                OutlinedButton(onClick = { uriHandler.openUri(url) }) { Text(stringResource(R.string.park_page)) }
            }
            val booking = d["booking"]
            booking?.let { url ->
                OutlinedButton(onClick = { uriHandler.openUri(url) }) { Text(stringResource(R.string.park_book)) }
            }
            ParkPlaces.recreationGovId(poi)?.takeIf { booking?.contains("recreation.gov") != true }?.let { id ->
                OutlinedButton(onClick = { uriHandler.openUri("https://www.recreation.gov/camping/campgrounds/$id") }) {
                    Text(stringResource(R.string.ridb_check))
                }
            }
        }
        val collected = d["collected"]?.let { runCatching { dates.format(LocalDate.parse(it)) }.getOrNull() }
        Text(
            if (collected != null) stringResource(R.string.park_check_dated, collected) else stringResource(R.string.park_check),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Every source behind one marker: the park service, and Recreation.gov or OpenStreetMap when matched. */
@Composable
internal fun parkCredit(poi: Poi): String = listOfNotNull(
    stringResource(R.string.park_credit),
    if (ParkPlaces.recreationGovId(poi) != null) stringResource(R.string.ridb_group) else null,
    if (poi.details["osm"] != null) stringResource(R.string.park_credit_osm) else null,
).joinToString(" · ")
