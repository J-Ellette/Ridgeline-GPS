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
import com.jamesellette.trailmaster.core.model.ParkAlert
import com.jamesellette.trailmaster.core.model.ParkAlertCategory
import com.jamesellette.trailmaster.core.model.ParkAlerts
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject

/**
 * National Park Service alerts (Session 23F) for trails in national parks: closures, danger and caution, from
 * the NPS API through our Worker (it holds the key and caches). Saved per spot with when they were fetched,
 * so the trail page shows them offline with their age. Only the trail's start is sent, never the hiker's
 * position.
 */
@Singleton
class ParkAlertsRepository internal constructor(
    private val dir: File,
    private val fetch: (String) -> String?,
    private val clock: Clock,
) {
    @Inject constructor(@ApplicationContext context: Context, network: TileNetwork, clock: Clock) : this(
        File(context.filesDir, "hazards/park-alerts"),
        { url ->
            network.downloadClient.newCall(Request.Builder().url(url).build()).execute().use { r ->
                if (r.isSuccessful) r.body?.string() else null
            }
        },
        clock,
    )

    /** What's saved for [point], if anything. */
    suspend fun saved(point: GeoPoint): ParkAlerts? = withContext(Dispatchers.IO) {
        val f = file(point)
        if (!f.exists()) return@withContext null
        runCatching { parse(JSONObject(f.readText()), Instant.ofEpochMilli(f.lastModified())) }.getOrNull()
    }

    /** Fetches when the saved copy is older than [maxAge] (or missing); returns what's saved after. */
    suspend fun refresh(point: GeoPoint, maxAge: Duration = MAX_AGE): ParkAlerts? = withContext(Dispatchers.IO) {
        val f = file(point)
        val fresh = f.exists() && Duration.between(Instant.ofEpochMilli(f.lastModified()), clock.instant()) < maxAge
        if (!fresh) {
            val (lat, lon) = rounded(point)
            val body = runCatching { fetch("$BASE?lat=$lat&lon=$lon") }.getOrNull()
            if (body != null && runCatching { JSONObject(body) }.isSuccess) {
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
        const val BASE = "https://share.ridgelinegps.com/api/nps/alerts"
        val MAX_AGE: Duration = Duration.ofHours(1)
        private val NPS_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss[.S]", Locale.US)

        fun parse(o: JSONObject, fetchedAt: Instant): ParkAlerts {
            val park = o.optJSONObject("park")
            val code = park?.optString("code")?.takeIf { it.isNotEmpty() }
            val name = park?.optString("name")?.takeIf { it.isNotEmpty() }
            val list = o.optJSONArray("alerts")
            val alerts = (0 until (list?.length() ?: 0)).mapNotNull { i ->
                val a = list!!.optJSONObject(i) ?: return@mapNotNull null
                val category = ParkAlertCategory.of(a.optString("category")) ?: return@mapNotNull null
                ParkAlert(
                    id = a.optString("id"),
                    parkCode = code.orEmpty(),
                    parkName = name.orEmpty(),
                    category = category,
                    title = a.optString("title").trim(),
                    description = a.optString("description").trim(),
                    url = a.optString("url").takeIf { !a.isNull("url") && it.startsWith("https://") },
                    // NPS gives local park time without a zone; close enough to say "updated 2 days ago".
                    updated = a.optString("updated").takeIf { !a.isNull("updated") }?.let { t ->
                        runCatching { LocalDateTime.parse(t, NPS_TIME).toInstant(ZoneOffset.UTC) }.getOrNull()
                    },
                )
            }
            return ParkAlerts(code, name, alerts, fetchedAt)
        }
    }
}
