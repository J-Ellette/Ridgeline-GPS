/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration.locator

import android.content.Context
import com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository
import com.jamesellette.trailmaster.core.model.BodyStats
import com.jamesellette.trailmaster.core.model.Sex
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import org.json.JSONObject

/** The account's plan (Session 22B): Free, Pro until a date, or Pro for good. */
enum class PlanLevel { FREE, PRO, LIFETIME }

data class Plan(val level: PlanLevel = PlanLevel.FREE, val until: Instant? = null)

/** The signed-in hiker's profile, as last read from the server or saved here. */
data class Profile(
    val displayName: String = "",
    val bio: String = "",
    /** The picture on this phone, or null. */
    val picture: File? = null,
    /** Changes whenever the picture does, so the UI reloads it. */
    val pictureVersion: Long = 0,
    val plan: Plan = Plan(),
)

/**
 * The account's profile (Session 22B): display name, picture and bio, the plan level, and the body stats
 * when the hiker has switched on "Back up to my account".
 *
 * A copy is kept on the phone (outside backups, like the sign-in) so the Profile tab shows it offline. It's
 * removed on sign-out; the body stats, which belong to the phone, stay.
 */
@Singleton
class ProfileRepository internal constructor(
    private val client: SupabaseClient,
    private val account: AccountRepository,
    private val preferences: UserPreferencesRepository,
    private val dir: File,
    private val clock: Clock,
) {
    @Inject constructor(
        @ApplicationContext context: Context,
        account: AccountRepository,
        preferences: UserPreferencesRepository,
        clock: Clock,
    ) : this(SupabaseClient(account.config, OkHttpClient()), account, preferences, File(context.noBackupFilesDir, "account"), clock)

    private val lock = Mutex()
    private val cacheFile = File(dir, "profile.json")
    private val pictureFile = File(dir, "picture.jpg")
    private val _profile = MutableStateFlow(load())

    /** Null when signed out (or before the first read after signing in). */
    val profile: StateFlow<Profile?> = _profile.asStateFlow()

    /** Reads the profile, plan and synced body stats from the server. The first read after sign-in fills in Google's name. */
    suspend fun refresh() = lock.withLock {
        val me = account.account.value ?: return@withLock
        // The plan first and on its own, so a failed profile read can't hide Pro.
        val planRow = account.authorized { token ->
            client.select(token, "entitlements?select=pro_until&user_id=eq.${me.userId}").optJSONObject(0)
        }
        publish((_profile.value ?: Profile(displayName = me.name.orEmpty().take(MAX_NAME))).copy(plan = plan(planRow?.optText("pro_until"))))
        val (row, picture) = account.authorized { token ->
            val row = client.select(token, "profiles?select=display_name,bio,avatar_path&user_id=eq.${me.userId}").optJSONObject(0)
            val path = row?.optString("avatar_path")?.takeIf { row.has("avatar_path") && !row.isNull("avatar_path") && it.isNotEmpty() }
            row to path?.let { client.getObject(token, BUCKET, it) }
        }
        if (picture != null) writePicture(picture) else pictureFile.delete()
        val profile = Profile(
            displayName = row?.optText("display_name") ?: me.name.orEmpty().take(MAX_NAME),
            bio = row?.optText("bio").orEmpty(),
            picture = pictureFile.takeIf { it.exists() },
            pictureVersion = if (pictureFile.exists()) pictureFile.lastModified() else 0,
            plan = plan(planRow?.optText("pro_until")),
        )
        publish(profile)
        syncBodyStatsLocked()
    }

    /** Saves the display name and bio. */
    suspend fun save(displayName: String, bio: String) = lock.withLock {
        val name = displayName.trim().take(MAX_NAME)
        val about = bio.trim().take(MAX_BIO)
        account.authorized { token ->
            client.upsert(token, "profiles", JSONObject().put("display_name", name).put("bio", about).put("updated_at", clock.instant().toString()))
        }
        publish((_profile.value ?: Profile()).copy(displayName = name, bio = about))
    }

    /** Stores [jpeg] (a square the app has already made small) as the picture. */
    suspend fun setPicture(jpeg: ByteArray) = lock.withLock {
        val me = account.account.value ?: throw LocatorException(LocatorException.Reason.SIGNED_OUT, "Not signed in")
        val path = "${me.userId}/$PICTURE_NAME"
        account.authorized { token ->
            client.putObject(token, BUCKET, path, jpeg, "image/jpeg")
            client.upsert(token, "profiles", JSONObject().put("avatar_path", path).put("updated_at", clock.instant().toString()))
        }
        writePicture(jpeg)
        publish((_profile.value ?: Profile()).copy(picture = pictureFile, pictureVersion = pictureFile.lastModified()))
    }

    suspend fun removePicture() = lock.withLock {
        val me = account.account.value ?: throw LocatorException(LocatorException.Reason.SIGNED_OUT, "Not signed in")
        account.authorized { token ->
            client.upsert(token, "profiles", JSONObject().put("avatar_path", JSONObject.NULL).put("updated_at", clock.instant().toString()))
            client.deleteObject(token, BUCKET, "${me.userId}/$PICTURE_NAME")
        }
        pictureFile.delete()
        publish((_profile.value ?: Profile()).copy(picture = null, pictureVersion = 0))
    }

    // --- Body stats ---------------------------------------------------------------------------------------

    /**
     * Switches "Back up to my account" on (copying the newer of the phone's and the account's stats to the
     * other) or off (deleting the account's copy first; if that fails, the switch stays on).
     */
    suspend fun setBodyStatsSync(on: Boolean) = lock.withLock {
        val me = account.account.value ?: throw LocatorException(LocatorException.Reason.SIGNED_OUT, "Not signed in")
        if (on) {
            preferences.setBodyStatsSync(true)
            syncBodyStatsLocked()
        } else {
            account.authorized { token -> client.delete(token, "body_stats?user_id=eq.${me.userId}") }
            preferences.setBodyStatsSync(false)
        }
    }

    /** After a body stat changes on the phone: copies it to the account if syncing is on. Offline, the next refresh does it. */
    suspend fun bodyStatsChanged() = lock.withLock {
        if (account.account.value == null || !preferences.preferences.first().bodyStatsSync) return@withLock
        runCatching { pushBodyStats() }
    }

    private suspend fun syncBodyStatsLocked() {
        val me = account.account.value ?: return
        val prefs = preferences.preferences.first()
        val server = account.authorized { token ->
            client.select(token, "body_stats?select=*&user_id=eq.${me.userId}").optJSONObject(0)
        }
        val local = prefs.bodyStats
        when {
            server == null -> if (prefs.bodyStatsSync && !local.isEmpty) pushBodyStats()
            // Synced from another phone, and nothing entered here: take them and keep syncing.
            !prefs.bodyStatsSync -> if (local.isEmpty) {
                preferences.setBodyStats(bodyStats(server), updatedAt(server))
                preferences.setBodyStatsSync(true)
            }
            (updatedAt(server) ?: 0) > (prefs.bodyStatsChangedAt ?: 0) -> preferences.setBodyStats(bodyStats(server), updatedAt(server))
            else -> pushBodyStats()
        }
    }

    private suspend fun pushBodyStats() {
        val prefs = preferences.preferences.first()
        val s = prefs.bodyStats
        val changed = Instant.ofEpochMilli(prefs.bodyStatsChangedAt ?: clock.millis())
        val row = JSONObject()
            .put("birth_year", s.birthYear ?: JSONObject.NULL)
            .put("sex", s.sex?.name?.lowercase() ?: JSONObject.NULL)
            .put("height_cm", s.heightCm?.let { Math.round(it * 10) / 10.0 } ?: JSONObject.NULL)
            .put("weight_kg", s.weightKg?.let { Math.round(it * 10) / 10.0 } ?: JSONObject.NULL)
            .put("max_heart_rate", s.maxHeartRate ?: JSONObject.NULL)
            .put("updated_at", changed.toString())
        account.authorized { token -> client.upsert(token, "body_stats", row) }
    }

    // --- Signed out, or the account deleted ---------------------------------------------------------------

    /** Forgets the profile on this phone (sign-out). The body stats stay; syncing them stops. */
    suspend fun clear() = lock.withLock {
        cacheFile.delete()
        pictureFile.delete()
        _profile.value = null
        preferences.setBodyStatsSync(false)
    }

    // --- Plumbing -----------------------------------------------------------------------------------------

    private fun plan(proUntil: String?): Plan = when {
        proUntil == null -> Plan()
        proUntil == "infinity" -> Plan(PlanLevel.LIFETIME)
        else -> runCatching { OffsetDateTime.parse(proUntil).toInstant() }.getOrNull()
            ?.takeIf { it.isAfter(clock.instant()) }
            ?.let { Plan(PlanLevel.PRO, it) } ?: Plan()
    }

    private fun publish(profile: Profile) {
        _profile.value = profile
        runCatching {
            dir.mkdirs()
            cacheFile.writeText(
                JSONObject()
                    .put("display_name", profile.displayName)
                    .put("bio", profile.bio)
                    .put("plan", profile.plan.level.name)
                    .put("until", profile.plan.until?.toString() ?: JSONObject.NULL)
                    .toString(),
            )
        }
    }

    private fun writePicture(jpeg: ByteArray) {
        dir.mkdirs()
        val part = File(dir, "picture.part")
        part.writeBytes(jpeg)
        part.renameTo(pictureFile)
    }

    private fun load(): Profile? {
        if (account.account.value == null) return null
        val json = runCatching { JSONObject(cacheFile.readText()) }.getOrNull() ?: return null
        return Profile(
            displayName = json.optString("display_name"),
            bio = json.optString("bio"),
            picture = pictureFile.takeIf { it.exists() },
            pictureVersion = if (pictureFile.exists()) pictureFile.lastModified() else 0,
            plan = Plan(
                runCatching { PlanLevel.valueOf(json.optString("plan")) }.getOrDefault(PlanLevel.FREE),
                json.optText("until")?.let { runCatching { Instant.parse(it) }.getOrNull() },
            ),
        )
    }

    private fun bodyStats(row: JSONObject) = BodyStats(
        birthYear = row.optIntOrNull("birth_year"),
        sex = row.optText("sex")?.let { v -> Sex.entries.firstOrNull { it.name.equals(v, ignoreCase = true) } },
        heightCm = row.optDoubleOrNull("height_cm"),
        weightKg = row.optDoubleOrNull("weight_kg"),
        maxHeartRate = row.optIntOrNull("max_heart_rate"),
    )

    private fun updatedAt(row: JSONObject): Long? =
        row.optText("updated_at")?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() }

    companion object {
        const val MAX_NAME = 50
        const val MAX_BIO = 300
        private const val BUCKET = "avatars"
        private const val PICTURE_NAME = "avatar.jpg"
    }
}

private fun JSONObject.optText(key: String): String? = if (has(key) && !isNull(key)) optString(key).takeIf { it.isNotEmpty() } else null
private fun JSONObject.optIntOrNull(key: String): Int? = if (has(key) && !isNull(key)) optInt(key) else null
private fun JSONObject.optDoubleOrNull(key: String): Double? = if (has(key) && !isNull(key)) optDouble(key).takeIf { !it.isNaN() } else null
