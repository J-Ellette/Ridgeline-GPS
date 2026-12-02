/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.GeoPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** A town, park, peak or address to move the map to. */
data class Place(val name: String, val detail: String, val point: GeoPoint)

/**
 * Place names through Android's own geocoder (the phone's location provider; needs a signal).
 * Trails are searched on the device; this only adds places, so with no signal it quietly finds none.
 */
@Singleton
class PlaceSearch @Inject constructor(@ApplicationContext private val context: Context) {
    private val geocoder by lazy { Geocoder(context, Locale.getDefault()) }

    val available: Boolean get() = Geocoder.isPresent()

    suspend fun find(text: String, max: Int = 5): List<Place> {
        if (!available || text.isBlank()) return emptyList()
        val addresses = withTimeoutOrNull(TIMEOUT_MS) { lookUp(text.trim(), max) }.orEmpty()
        return addresses.mapNotNull { it.toPlace() }.distinctBy { it.name to it.detail }
    }

    private suspend fun lookUp(text: String, max: Int): List<Address> {
        // Prefer the US, where the maps are; the box is a hint, not a limit.
        val (s, w, n, e) = US
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            suspendCancellableCoroutine { cont ->
                geocoder.getFromLocationName(
                    text, max, s, w, n, e,
                    object : Geocoder.GeocodeListener {
                        override fun onGeocode(addresses: MutableList<Address>) = cont.resume(addresses)
                        override fun onError(errorMessage: String?) = cont.resume(emptyList())
                    },
                )
            }
        } else {
            withContext(Dispatchers.IO) {
                @Suppress("DEPRECATION")
                runCatching { geocoder.getFromLocationName(text, max, s, w, n, e) }.getOrNull().orEmpty()
            }
        }
    }

    private fun Address.toPlace(): Place? {
        if (!hasLatitude() || !hasLongitude()) return null
        val name = featureName?.takeIf { it.isNotBlank() && !it.all(Char::isDigit) }
            ?: locality ?: subAdminArea ?: adminArea ?: return null
        val detail = listOfNotNull(locality, adminArea, countryCode?.takeIf { it != "US" })
            .filter { it != name }
            .distinct()
            .joinToString(", ")
        return Place(name, detail, GeoPoint(latitude, longitude))
    }

    private operator fun BoundingBox.component1() = south
    private operator fun BoundingBox.component2() = west
    private operator fun BoundingBox.component3() = north
    private operator fun BoundingBox.component4() = east

    private companion object {
        const val TIMEOUT_MS = 5_000L
        val US = BoundingBox(18.0, -180.0, 72.0, -65.0)
    }
}
