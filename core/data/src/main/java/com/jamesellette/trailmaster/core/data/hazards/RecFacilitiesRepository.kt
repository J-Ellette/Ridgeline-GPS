/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.hazards

import android.content.Context
import com.jamesellette.trailmaster.core.data.offline.TileNetwork
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.RecFacilities
import com.jamesellette.trailmaster.core.model.RecFacility
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject

/**
 * Recreation.gov campgrounds and permit offices near a trail's start, from the RIDB API through our Worker
 * (it holds the key and caches). Saved per spot so the trail page shows them offline. Only the trail's start
 * is sent, never the hiker's position.
 */
@Singleton
class RecFacilitiesRepository internal constructor(
    private val dir: File,
    private val fetch: (String) -> String?,
    private val clock: Clock,
) {
    @Inject constructor(@ApplicationContext context: Context, network: TileNetwork, clock: Clock) : this(
        File(context.filesDir, "hazards/rec-facilities"),
        { url ->
            network.downloadClient.newCall(Request.Builder().url(url).build()).execute().use { r ->
                if (r.isSuccessful) r.body?.string() else null
            }
        },
        clock,
    )

    /** What's saved for [point], if anything. */
    suspend fun saved(point: GeoPoint): RecFacilities? = withContext(Dispatchers.IO) {
        val f = file(point)
        if (!f.exists()) return@withContext null
        runCatching { parse(JSONObject(f.readText()), Instant.ofEpochMilli(f.lastModified())) }.getOrNull()
    }

    /** Fetches when the saved copy is older than [maxAge] (or missing); returns what's saved after. */
    suspend fun refresh(point: GeoPoint, maxAge: Duration = MAX_AGE): RecFacilities? = withContext(Dispatchers.IO) {
        val f = file(point)
        val fresh = f.exists() && Duration.between(Instant.ofEpochMilli(f.lastModified()), clock.instant()) < maxAge
        if (!fresh) {
            val (lat, lon) = rounded(point)
            val body = runCatching { fetch("$BASE?lat=$lat&lon=$lon") }.getOrNull()
            if (body != null && runCatching { parse(JSONObject(body), clock.instant()) }.isSuccess) {
                f.parentFile?.mkdirs()
                f.writeText(body)
                f.setLastModified(clock.millis())
            }
        }
        saved(point)
    }

    private fun file(point: GeoPoint): File {
        val (lat, lon) = rounded(point)
        return File(dir, "${lat}_$lon.json")
    }

    private fun rounded(p: GeoPoint) =
        String.format(Locale.US, "%.3f", p.latitude) to String.format(Locale.US, "%.3f", p.longitude)

    internal companion object {
        const val BASE = "https://share.ridgelinegps.com/api/ridb/facilities"
        val MAX_AGE: Duration = Duration.ofDays(1)

        fun parse(o: JSONObject, fetchedAt: Instant): RecFacilities {
            val list = o.optJSONArray("facilities")
            val facilities = (0 until (list?.length() ?: 0)).mapNotNull { i ->
                val f = list!!.optJSONObject(i) ?: return@mapNotNull null
                val url = f.optString("url").takeIf { it.startsWith("https://") } ?: return@mapNotNull null
                val name = f.optString("name").trim().ifEmpty { return@mapNotNull null }
                RecFacility(
                    id = f.optString("id"),
                    name = name,
                    isPermit = f.optString("type") == "permit",
                    distanceKm = f.optDouble("km", 0.0),
                    reservable = f.optBoolean("reservable", false),
                    url = url,
                    phone = f.optString("phone").takeIf { !f.isNull("phone") && it.isNotBlank() },
                )
            }
            return RecFacilities(facilities, fetchedAt)
        }
    }
}
