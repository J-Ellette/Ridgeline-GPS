package com.jamesellette.trailmaster.feature.map

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Shop hours and amenities kept in trail files; no network request is needed. */
@Composable
fun ShopDetails(details: Map<String, String>, modifier: Modifier = Modifier) {
    val hours = details["opening_hours"]?.takeIf { it.isNotBlank() }
    val showers = details["showers"] ?: details["shower"]
    val laundry = details["laundry"]
    if (hours == null && showers == null && laundry == null) return
    val locale = LocalLocale.current.platformLocale
    val dateFormat = remember(locale) { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale) }
    val collected = details["hours_collected"]?.let { runCatching { dateFormat.format(LocalDate.parse(it)) }.getOrNull() }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        if (hours != null) {
            Text(stringResource(R.string.shop_hours, hours), style = MaterialTheme.typography.bodyMedium)
            if (collected != null) Text(stringResource(R.string.shop_hours_collected, collected), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.shop_holiday_hours), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        showers?.let { Text(stringResource(R.string.shop_showers, amenity(it)), style = MaterialTheme.typography.bodyMedium) }
        laundry?.let { Text(stringResource(R.string.shop_laundry, amenity(it)), style = MaterialTheme.typography.bodyMedium) }
    }
}

@Composable
private fun amenity(value: String): String = when (value.lowercase()) {
    "yes" -> stringResource(R.string.shop_yes)
    "no" -> stringResource(R.string.shop_no)
    else -> value
}
