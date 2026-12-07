/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration.locator

import com.jamesellette.trailmaster.core.model.NameSuggestion
import com.jamesellette.trailmaster.core.model.NameSuggestionDraft
import com.jamesellette.trailmaster.core.model.NameSuggestionStatus
import com.jamesellette.trailmaster.core.model.TrailNames
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject

/**
 * Trail name suggestions (Session 22C): "Suggest a name" and "Suggest a name change" on a trail's page.
 * A suggestion only goes to the review queue; the trail's name changes on the phone when an accepted
 * name reaches the trail files.
 */
@Singleton
class TrailNameRepository internal constructor(
    private val client: SupabaseClient,
    private val account: AccountRepository,
) {
    @Inject constructor(account: AccountRepository) : this(SupabaseClient(account.config, OkHttpClient()), account)

    /** Sends [draft] (already checked with [TrailNames.problems]) and, if given, a JPEG of the sign. */
    suspend fun submit(draft: NameSuggestionDraft, photo: ByteArray?) {
        val me = account.account.value ?: throw LocatorException(LocatorException.Reason.SIGNED_OUT, "Sign in first")
        val d = TrailNames.cleaned(draft)
        account.authorized { token ->
            val photoPath = photo?.let {
                val path = "${me.userId}/${UUID.randomUUID()}.jpg"
                client.putObject(token, BUCKET, path, it, "image/jpeg")
                path
            }
            val row = JSONObject()
                .put("trail_id", d.trailId)
                .put("current_name", d.currentName.take(MAX_CURRENT))
                .put("name", d.name)
                .put("source", d.source?.code ?: "other")
                .put("link", d.link.ifEmpty { JSONObject.NULL })
                .put("note", d.note.ifEmpty { JSONObject.NULL })
                .put("photo_path", photoPath ?: JSONObject.NULL)
            try {
                client.insert(token, TABLE, JSONArray().put(row), returning = null)
            } catch (e: LocatorException) {
                // Don't leave a photo behind for a suggestion that wasn't kept.
                photoPath?.let { runCatching { client.deleteObject(token, BUCKET, it) } }
                throw e
            }
        }
    }

    /** What this hiker has sent for [trailId], newest first; empty when signed out. */
    suspend fun mine(trailId: String): List<NameSuggestion> {
        if (account.account.value == null) return emptyList()
        val id = java.net.URLEncoder.encode(trailId, "UTF-8")
        val rows = account.authorized { token ->
            client.select(token, "$TABLE?select=id,trail_id,name,status,created_at&trail_id=eq.$id&order=created_at.desc&limit=10")
        }
        return (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let(::parse) }
    }

    internal companion object {
        const val TABLE = "trail_name_suggestions"
        const val BUCKET = "name-photos"
        private const val MAX_CURRENT = 200

        fun parse(o: JSONObject): NameSuggestion? {
            val id = o.optString("id").takeIf { it.isNotEmpty() } ?: return null
            return NameSuggestion(
                id = id,
                trailId = o.optString("trail_id"),
                name = o.optString("name"),
                status = NameSuggestionStatus.of(o.optString("status")),
                createdAt = runCatching { OffsetDateTime.parse(o.optString("created_at")).toInstant() }.getOrDefault(Instant.EPOCH),
            )
        }
    }
}
