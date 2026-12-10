/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration.locator

import com.jamesellette.trailmaster.core.integration.BuildConfig
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject

/** Where the Live Locator backend is (Session 22). Blank in builds without one: trip plans are then hidden. */
data class LocatorConfig(val url: String = BuildConfig.SUPABASE_URL, val key: String = BuildConfig.SUPABASE_KEY) {
    /** The build script only accepts an https URL; tests point it at a local server. */
    val configured: Boolean get() = url.isNotEmpty() && key.isNotEmpty()
}

/** A signed-in user's session with the backend. */
data class Session(
    val accessToken: String,
    val refreshToken: String,
    val expiresAt: Instant,
    val userId: String,
    val email: String?,
    /** The name the sign-in provider knows (Google's), if any. */
    val name: String? = null,
)

/** Why a call failed, as the UI tells it. */
class LocatorException(val reason: Reason, message: String, cause: Throwable? = null) : IOException(message, cause) {
    enum class Reason {
        /** No connection: try again with signal. */
        OFFLINE,

        /** Signed out, or the session ran out and couldn't be renewed. */
        SIGNED_OUT,

        /** The code was wrong or expired. */
        BAD_CODE,

        /** Too many tries or emails: wait a while. */
        RATE_LIMITED,

        /** Not allowed: e.g. live tracking without Pro, or a plan that's already closed. */
        REFUSED,

        /** The server said no for another reason. */
        SERVER,
    }
}

/**
 * The few calls the app makes to Supabase, over plain HTTPS: Supabase Auth (email codes, Google, renewing
 * the session), PostgREST (tables and functions, always as the signed-in user so row-level security
 * applies) and Edge Functions. No Supabase SDK: this is all the app needs of it.
 */
class SupabaseClient(private val config: LocatorConfig, private val http: OkHttpClient) {
    // --- Supabase Auth ----------------------------------------------------------------------------------

    /** Emails a 6-digit sign-in code (creating the account on first use). */
    suspend fun sendEmailCode(email: String) {
        call(post("/auth/v1/otp", JSONObject().put("email", email).put("create_user", true)), auth = true)
    }

    suspend fun verifyEmailCode(email: String, code: String): Session =
        session(call(post("/auth/v1/verify", JSONObject().put("type", "email").put("email", email).put("token", code)), auth = true))

    /** Signs in with a Google ID token from Credential Manager; [nonce] is the raw value whose hash Google signed. */
    suspend fun signInWithGoogle(idToken: String, nonce: String): Session = session(
        call(
            post("/auth/v1/token?grant_type=id_token", JSONObject().put("provider", "google").put("id_token", idToken).put("nonce", nonce)),
            auth = true,
        ),
    )

    suspend fun refresh(refreshToken: String): Session =
        session(call(post("/auth/v1/token?grant_type=refresh_token", JSONObject().put("refresh_token", refreshToken)), auth = true))

    /** Ends this phone's session on the server too, not the other phones' or the website's (W4). Failure doesn't matter: the phone forgets it either way. */
    suspend fun signOut(accessToken: String) {
        runCatching { call(post("/auth/v1/logout?scope=local", JSONObject()).bearer(accessToken), auth = true) }
    }

    /** Deletes the account and everything of it (the delete-account Edge Function). */
    suspend fun deleteAccount(accessToken: String) {
        call(post("/functions/v1/delete-account", JSONObject()).bearer(accessToken))
    }

    // --- PostgREST -----------------------------------------------------------------------------------------

    /** Calls a database function as the user; returns its JSON result (null for a void function). */
    suspend fun rpc(accessToken: String, name: String, args: JSONObject): Any? =
        call(post("/rest/v1/rpc/$name", args).bearer(accessToken))

    /** Calls a database function open to everyone, signed in or not (Session 23: hazards in an area). */
    suspend fun publicRpc(name: String, args: JSONObject): Any? = call(post("/rest/v1/rpc/$name", args))

    /** The address of [name] in a public bucket, for anyone to fetch (Session 23: hazard photos). */
    fun publicObjectUrl(bucket: String, name: String): String = config.url + "/storage/v1/object/public/$bucket/$name"

    /** Inserts [rows] into [table] and returns the inserted rows, or nothing with [returning] false. */
    suspend fun insert(accessToken: String, table: String, rows: JSONArray, returning: String? = "*", ignoreDuplicates: Boolean = false): JSONArray? {
        val prefer = listOfNotNull(
            if (returning != null) "return=representation" else "return=minimal",
            "resolution=ignore-duplicates".takeIf { ignoreDuplicates },
        ).joinToString(",")
        val query = returning?.let { "?select=$it" }.orEmpty()
        val request = Request.Builder()
            .url(config.url + "/rest/v1/$table$query")
            .header("Prefer", prefer)
            .post(rows.toString().toRequestBody(JSON))
            .bearer(accessToken)
        return call(request) as? JSONArray
    }

    /** Reads rows with a PostgREST query string, e.g. "trip_plans?select=*&order=created_at.desc&limit=5". */
    suspend fun select(accessToken: String, query: String): JSONArray =
        call(Request.Builder().url(config.url + "/rest/v1/$query").get().bearer(accessToken)) as? JSONArray ?: JSONArray()

    /** Inserts [row] into [table], or updates the existing row with the same primary key (Session 22B). */
    suspend fun upsert(accessToken: String, table: String, row: JSONObject) {
        val request = Request.Builder()
            .url(config.url + "/rest/v1/$table")
            .header("Prefer", "resolution=merge-duplicates,return=minimal")
            .post(row.toString().toRequestBody(JSON))
            .bearer(accessToken)
        call(request)
    }

    /** Inserts or updates [rows] by primary key in one request, returning the [returning] columns (Session 23E: sync). */
    suspend fun upsertRows(accessToken: String, table: String, rows: JSONArray, returning: String): JSONArray {
        val request = Request.Builder()
            .url(config.url + "/rest/v1/$table?select=$returning")
            .header("Prefer", "resolution=merge-duplicates,return=representation")
            .post(rows.toString().toRequestBody(JSON))
            .bearer(accessToken)
        return call(request) as? JSONArray ?: JSONArray()
    }

    /** Deletes the rows a PostgREST filter picks, e.g. "body_stats?user_id=eq.<id>". */
    suspend fun delete(accessToken: String, query: String) {
        call(Request.Builder().url(config.url + "/rest/v1/$query").delete().bearer(accessToken))
    }

    // --- Storage (Session 22B: the profile picture) -------------------------------------------------------

    /** Stores [bytes] as [name] in [bucket], replacing what's there. */
    suspend fun putObject(accessToken: String, bucket: String, name: String, bytes: ByteArray, type: String) {
        val request = Request.Builder()
            .url(config.url + "/storage/v1/object/$bucket/$name")
            .header("x-upsert", "true")
            .header("Cache-Control", "no-cache")
            .post(bytes.toRequestBody(type.toMediaType()))
            .bearer(accessToken)
        call(request)
    }

    /** An object's bytes, read with the owner's token; null if it isn't there. */
    suspend fun getObject(accessToken: String, bucket: String, name: String): ByteArray? = withContext(Dispatchers.IO) {
        if (!config.configured) throw LocatorException(LocatorException.Reason.SERVER, "Accounts aren't set up in this build")
        val request = Request.Builder()
            .url(config.url + "/storage/v1/object/authenticated/$bucket/$name")
            .header("apikey", config.key)
            .header("User-Agent", USER_AGENT)
            .get()
            .bearer(accessToken)
            .build()
        val response = try {
            http.newCall(request).execute()
        } catch (e: IOException) {
            throw LocatorException(LocatorException.Reason.OFFLINE, "No connection", e)
        }
        response.use {
            when {
                it.isSuccessful -> it.body?.bytes()
                it.code == 400 || it.code == 404 -> null
                else -> read(it, auth = false) as? ByteArray
            }
        }
    }

    suspend fun deleteObject(accessToken: String, bucket: String, name: String) {
        call(
            Request.Builder()
                .url(config.url + "/storage/v1/object/$bucket")
                .delete(JSONObject().put("prefixes", JSONArray().put(name)).toString().toRequestBody(JSON))
                .bearer(accessToken),
        )
    }

    // --- Plumbing ------------------------------------------------------------------------------------------

    private fun post(path: String, body: JSONObject) =
        Request.Builder().url(config.url + path).post(body.toString().toRequestBody(JSON))

    private fun Request.Builder.bearer(token: String) = header("Authorization", "Bearer $token")

    private suspend fun call(builder: Request.Builder, auth: Boolean = false): Any? = withContext(Dispatchers.IO) {
        if (!config.configured) throw LocatorException(LocatorException.Reason.SERVER, "Trip plans aren't set up in this build")
        val request = builder
            .header("apikey", config.key)
            .header("Accept", "application/json")
            .header("User-Agent", USER_AGENT)
            .build()
        val response = try {
            http.newCall(request).execute()
        } catch (e: IOException) {
            throw LocatorException(LocatorException.Reason.OFFLINE, "No connection", e)
        }
        response.use { read(it, auth) }
    }

    private fun read(response: Response, auth: Boolean): Any? {
        val text = response.body?.string().orEmpty()
        if (response.isSuccessful) {
            if (text.isBlank()) return null
            return runCatching { if (text.trimStart().startsWith("[")) JSONArray(text) else JSONObject(text) }
                // A function returning a bare value (true, a number, null).
                .getOrElse { runCatching { JSONArray("[$text]").get(0) }.getOrNull() }
        }
        val error = runCatching { JSONObject(text) }.getOrNull()
        val code = error?.optString("error_code")?.takeIf { it.isNotEmpty() } ?: error?.optString("code").orEmpty()
        val message = error?.optString("msg")?.takeIf { it.isNotEmpty() }
            ?: error?.optString("message")?.takeIf { it.isNotEmpty() }
            ?: error?.optString("error_description")?.takeIf { it.isNotEmpty() }
            ?: "HTTP ${response.code}"
        val reason = when {
            response.code == 429 || code == "over_email_send_rate_limit" || code == "over_request_rate_limit" -> LocatorException.Reason.RATE_LIMITED
            code == "refresh_token_not_found" || code == "refresh_token_already_used" || code == "session_not_found" ||
                code == "user_not_found" || code == "PGRST301" || code == "PGRST303" || response.code == 401 -> LocatorException.Reason.SIGNED_OUT
            code == "otp_expired" || code == "otp_disabled" || (auth && response.code in setOf(400, 403) && message.contains("token", ignoreCase = true)) ->
                LocatorException.Reason.BAD_CODE
            code == "42501" || code == "P0002" || code == "22023" || code == "23514" || response.code == 403 -> LocatorException.Reason.REFUSED
            else -> LocatorException.Reason.SERVER
        }
        throw LocatorException(reason, message)
    }

    private fun session(json: Any?): Session {
        val o = json as? JSONObject ?: throw LocatorException(LocatorException.Reason.SERVER, "No session in the reply")
        val user = o.optJSONObject("user") ?: JSONObject()
        val expiresAt = o.optLong("expires_at", 0L).takeIf { it > 0 }?.let { Instant.ofEpochSecond(it) }
            ?: Instant.now().plusSeconds(o.optLong("expires_in", 3600L))
        return Session(
            accessToken = o.getString("access_token"),
            refreshToken = o.getString("refresh_token"),
            expiresAt = expiresAt,
            userId = user.optString("id"),
            email = user.optString("email").takeIf { it.isNotEmpty() },
            // Google gives the account's name: offered as the profile's display name (Session 22B).
            name = user.optJSONObject("user_metadata")?.let { m ->
                m.optString("full_name").ifEmpty { m.optString("name") }
            }?.takeIf { it.isNotBlank() },
        )
    }

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()
        const val USER_AGENT = "RidgelineGPS/1.0 (Android)"
    }
}
