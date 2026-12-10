/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration.locator

import com.jamesellette.trailmaster.core.model.TripReports
import java.io.IOException
import java.net.URLEncoder
import java.time.Instant
import java.time.OffsetDateTime
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/** A Pro trip report page the hiker has shared (Session W2). */
data class SharedReport(val id: String, val title: String, val createdAt: Instant, val photos: Int, val hidden: Boolean) {
    val url: String get() = TripReports.pageLink(id)
}

/**
 * Pro trip report pages (Session W2). The app sends the report and its photos to the share Worker with the
 * hiker's token; the Worker checks Pro (through create_trip_report) and stores them. Listing and deleting
 * go straight to Supabase, where row-level security lets a hiker see and delete only their own.
 */
@Singleton
class TripReportRepository internal constructor(
    private val client: SupabaseClient,
    private val account: AccountRepository,
    private val http: OkHttpClient,
    private val shareBase: String,
) {
    @Inject constructor(account: AccountRepository) : this(
        SupabaseClient(account.config, OkHttpClient()),
        account,
        OkHttpClient.Builder().writeTimeout(2, TimeUnit.MINUTES).readTimeout(1, TimeUnit.MINUTES).build(),
        "https://${TripReports.HOST}",
    )

    val available: Boolean get() = account.available
    val signedIn: Boolean get() = account.account.value != null

    /**
     * Stores [json] (from TripReports.json) and [photos] (JPEGs without EXIF, in the order their numbers
     * say) as a page; returns its address. REFUSED means no Pro, RATE_LIMITED too many today.
     */
    suspend fun publish(json: String, photos: List<ByteArray>): String {
        require(photos.size <= TripReports.MAX_PHOTOS)
        if (!signedIn) throw LocatorException(LocatorException.Reason.SIGNED_OUT, "Sign in first")
        val body = MultipartBody.Builder().setType(MultipartBody.FORM).apply {
            addFormDataPart("report", json)
            photos.forEachIndexed { i, bytes ->
                addFormDataPart("photo${i + 1}", "${i + 1}.jpg", bytes.toRequestBody(JPEG))
            }
        }.build()
        val reply = account.authorized { token ->
            val request = Request.Builder()
                .url("$shareBase/api/reports")
                .header("Authorization", "Bearer $token")
                .header("User-Agent", SupabaseClient.USER_AGENT)
                .post(body)
                .build()
            withContext(Dispatchers.IO) {
                val response = try {
                    http.newCall(request).execute()
                } catch (e: IOException) {
                    throw LocatorException(LocatorException.Reason.OFFLINE, "No connection", e)
                }
                response.use {
                    val text = it.body?.string().orEmpty()
                    val o = runCatching { JSONObject(text) }.getOrNull()
                    if (!it.isSuccessful) {
                        val reason = when (it.code) {
                            401 -> LocatorException.Reason.SIGNED_OUT
                            403 -> LocatorException.Reason.REFUSED
                            429 -> LocatorException.Reason.RATE_LIMITED
                            else -> LocatorException.Reason.SERVER
                        }
                        throw LocatorException(reason, o?.optString("error").orEmpty().ifEmpty { "HTTP ${it.code}" })
                    }
                    o ?: throw LocatorException(LocatorException.Reason.SERVER, "No reply")
                }
            }
        }
        val id = reply.optString("id")
        if (!ID.matches(id)) throw LocatorException(LocatorException.Reason.SERVER, "No id in the reply")
        return TripReports.pageLink(id)
    }

    /** The pages shared from the hike that started at [hikeStart], newest first. */
    suspend fun sharedFrom(hikeStart: Instant): List<SharedReport> {
        if (!signedIn) return emptyList()
        val at = URLEncoder.encode(hikeStart.toString(), Charsets.UTF_8)
        val rows = account.authorized { token ->
            client.select(token, "$TABLE?select=id,title,created_at,photo_count,hidden&hike_started_at=eq.$at&order=created_at.desc")
        }
        return (0 until rows.length()).mapNotNull { i ->
            val o = rows.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id").takeIf { ID.matches(it) } ?: return@mapNotNull null
            SharedReport(
                id = id,
                title = o.optString("title"),
                createdAt = runCatching { OffsetDateTime.parse(o.optString("created_at")).toInstant() }.getOrDefault(Instant.EPOCH),
                photos = o.optInt("photo_count"),
                hidden = o.optBoolean("hidden"),
            )
        }
    }

    /** Takes a page down at once; its photos leave the server within the hour. */
    suspend fun delete(id: String) {
        require(ID.matches(id))
        account.authorized { token -> client.delete(token, "$TABLE?id=eq.$id") }
    }

    internal companion object {
        const val TABLE = "trip_reports"
        val ID = Regex("^[A-Za-z0-9_-]{16}$")
        private val JPEG = "image/jpeg".toMediaType()
    }
}
