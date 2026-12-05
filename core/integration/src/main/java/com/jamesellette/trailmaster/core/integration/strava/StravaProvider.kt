/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration.strava

import com.jamesellette.trailmaster.core.integration.BuildConfig
import com.jamesellette.trailmaster.core.integration.Capability
import com.jamesellette.trailmaster.core.integration.Credentials
import com.jamesellette.trailmaster.core.integration.IntegrationProvider
import com.jamesellette.trailmaster.core.integration.OutgoingHike
import com.jamesellette.trailmaster.core.integration.ProviderAuthException
import com.jamesellette.trailmaster.core.integration.R
import com.jamesellette.trailmaster.core.integration.SendResult
import com.jamesellette.trailmaster.core.integration.SignInBroker
import com.jamesellette.trailmaster.core.integration.SignInDeclinedException
import com.jamesellette.trailmaster.core.integration.SyncResult
import com.jamesellette.trailmaster.core.integration.TermsCheck
import java.io.IOException
import java.net.URLEncoder
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject

/** Where Strava and our sign-in service are, and our Strava client ID; tests point them at a fake. */
data class StravaConfig(
    val clientId: String = BuildConfig.STRAVA_CLIENT_ID,
    /** Our sign-in service (tools/auth-worker), which holds the client secret. */
    val authBase: String = BuildConfig.AUTH_BASE_URL,
    val apiBase: String = BuildConfig.STRAVA_API_BASE,
    val authorizeUrl: String = "https://www.strava.com/oauth/mobile/authorize",
    /** Between checks on an upload Strava is still reading (it asks for no more than one a second). */
    val pollMillis: Long = 1_500,
    /** Checks before leaving it for the next sync. */
    val polls: Int = 8,
)

/**
 * Strava (Session 19B): finished hikes go up as FIT files, each once. Nothing is read from Strava
 * except whether an upload worked and the activity's ID (for "View on Strava").
 *
 * Signing in uses Strava's mobile OAuth page (the Strava app's own screen when it's installed). The
 * page sends the user back through our sign-in service (auth.ridgelinegps.com/strava/callback), which
 * also swaps the one-time code for tokens: that step needs the client secret, which stays on the server.
 * Access tokens last six hours; they're refreshed through the same service.
 */
class StravaProvider internal constructor(
    private val broker: SignInBroker,
    private val clock: Clock,
    private val config: StravaConfig,
    private val http: OkHttpClient,
) : IntegrationProvider {
    @Inject constructor(broker: SignInBroker, clock: Clock) : this(broker, clock, StravaConfig(), OkHttpClient())

    override val id = ID
    override val name = R.string.strava_name
    override val description = R.string.strava_description
    override val consentText = R.string.strava_consent
    override val consentVersion = 1
    override val capabilities = setOf(Capability.EXPORT_ACTIVITIES)
    override val configured: Boolean get() = config.clientId.isNotBlank()
    override val sendsHikes = true

    override val termsCheck = TermsCheck(
        termsUrl = "https://www.strava.com/legal/api",
        checkedOn = LocalDate.of(2026, 12, 4),
        summary = "API Agreement and API Policy (effective June 1, 2026), brand guidelines (Sept 29, 2025). We only upload the " +
            "user's own hikes (activity:write) and keep only the tokens and the uploaded activity IDs, shown only to that user; " +
            "everything from Strava is deleted on disconnect (Policy 7.4) and access revoked. No charge for it (5.8): Strava is in " +
            "the free version. No AI use, no analytics, no sharing (5.3-5.10). 'View on Strava' link text; the Connect with " +
            "Strava button and 'Compatible with Strava' mark must be Strava's own artwork before release. Needs Strava's review " +
            "to pass 1 athlete (10 after upgrade; more by the Developer Program form).",
    )

    // --- Signing in. ---

    override suspend fun connect(): Credentials {
        check(configured) { "No Strava client ID in this build" }
        val state = broker.newState()
        val url = config.authorizeUrl +
            "?client_id=" + enc(config.clientId) +
            "&redirect_uri=" + enc("${config.authBase}/strava/callback") +
            "&response_type=code&approval_prompt=auto" +
            "&scope=" + enc(SCOPE) +
            "&state=" + enc(state)
        val answer = broker.signIn(url, state)
        answer["error"]?.let { throw SignInDeclinedException("Strava: $it") }
        val code = answer["code"]?.takeIf { it.isNotBlank() } ?: throw SignInDeclinedException("No code")
        // The user can untick "Upload your activities"; without it there's nothing we can do.
        val granted = answer["scope"].orEmpty().split(',', ' ')
        if ("activity:write" !in granted) throw SignInDeclinedException("Upload permission not given")
        return tokens(post("/strava/token", "code" to code))
    }

    override suspend fun disconnect(credentials: Credentials) {
        // Revoking the refresh token ends this app's access; best effort (we forget it either way).
        credentials["refresh_token"]?.let { runCatching { post("/strava/revoke", "token" to it, "token_type_hint" to "refresh_token") } }
    }

    /** Nothing to bring in from Strava; this only refreshes the sign-in if it's due. */
    override suspend fun sync(credentials: Credentials, since: Instant?): SyncResult {
        val fresh = fresh(credentials)
        return SyncResult(emptyList(), fresh.takeIf { it != credentials })
    }

    // --- Sending hikes. ---

    override suspend fun send(credentials: Credentials, hike: OutgoingHike, ref: String?): SendResult {
        var signIn = fresh(credentials)
        val changed = { signIn.takeIf { it != credentials } }
        val uploadId = ref ?: run {
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("file", "${externalId(hike)}.fit", hike.fit.toRequestBody(FIT))
                .addFormDataPart("data_type", "fit")
                .addFormDataPart("name", hike.name.take(MAX_NAME))
                .addFormDataPart("sport_type", "Hike")
                .addFormDataPart("external_id", externalId(hike))
                .build()
            val (json, again) = authorized(signIn) { token -> Request.Builder().url("${config.apiBase}/uploads").header("Authorization", "Bearer $token").post(body).build() }
            signIn = again
            reading(json)?.let { return it.with(changed()) }
            json.optString("id_str").ifBlank { json.optLong("id").takeIf { it > 0 }?.toString() } ?: throw IOException("Strava gave no upload ID")
        }
        repeat(config.polls) { attempt ->
            if (attempt > 0 || ref == null) delay(config.pollMillis)
            val (json, again) = authorized(signIn) { token -> Request.Builder().url("${config.apiBase}/uploads/$uploadId").header("Authorization", "Bearer $token").get().build() }
            signIn = again
            reading(json)?.let { return it.with(changed()) }
        }
        return SendResult.Processing(uploadId, changed())
    }

    override fun linkTo(externalId: String) = "https://www.strava.com/activities/$externalId"

    /** What an upload's status says: done, turned down, or (null) still being read. */
    private fun reading(json: JSONObject): SendResult? {
        val activity = json.optLong("activity_id", 0L)
        if (activity > 0) return SendResult.Sent(activity.toString())
        val error = json.optString("error").takeIf { it.isNotBlank() && it != "null" }
        if (error != null) {
            // Sent before (by us, another phone, or a watch): Strava names the activity it already has.
            DUPLICATE.find(error)?.let { return SendResult.Sent(it.groupValues[1]) }
            return SendResult.Rejected(error.replace(Regex("<[^>]*>"), "").trim().take(300))
        }
        if (json.optString("status").contains("deleted", ignoreCase = true)) return SendResult.Rejected("Deleted on Strava")
        return null
    }

    private fun SendResult.with(credentials: Credentials?): SendResult = when (this) {
        is SendResult.Sent -> copy(credentials = credentials)
        is SendResult.Processing -> copy(credentials = credentials)
        is SendResult.Rejected -> copy(credentials = credentials)
    }

    // --- Tokens. ---

    /** The sign-in, refreshed through our sign-in service if it runs out within ten minutes. */
    private suspend fun fresh(credentials: Credentials): Credentials {
        val expiresAt = credentials["expires_at"]?.toLongOrNull() ?: 0
        if (expiresAt - clock.instant().epochSecond > REFRESH_MARGIN_S) return credentials
        return refresh(credentials)
    }

    private suspend fun refresh(credentials: Credentials): Credentials {
        val token = credentials["refresh_token"] ?: throw ProviderAuthException("No refresh token")
        return tokens(post("/strava/refresh", "refresh_token" to token))
    }

    /** Runs [build] with the access token; on a 401, refreshes once and tries again. */
    private suspend fun authorized(credentials: Credentials, build: (String) -> Request): Pair<JSONObject, Credentials> {
        var signIn = credentials
        repeat(2) { attempt ->
            val token = signIn["access_token"] ?: throw ProviderAuthException("No access token")
            val result = call(build(token)) { response ->
                when {
                    response.code == 401 && attempt == 0 -> null
                    response.code == 401 -> throw ProviderAuthException("Strava refused the sign-in")
                    else -> json(response)
                }
            }
            if (result != null) return result to signIn
            signIn = refresh(signIn)
        }
        throw ProviderAuthException("Strava refused the sign-in")
    }

    private suspend fun post(path: String, vararg fields: Pair<String, String>): JSONObject {
        val form = FormBody.Builder().apply { fields.forEach { (k, v) -> add(k, v) } }.build()
        return call(Request.Builder().url(config.authBase + path).post(form).build()) { response ->
            if (response.code == 401) throw ProviderAuthException("Sign in to Strava again")
            json(response)
        }
    }

    private fun tokens(json: JSONObject) = Credentials(
        mapOf(
            "access_token" to (json.optString("access_token").ifBlank { null } ?: throw IOException("No access token from the sign-in service")),
            "refresh_token" to (json.optString("refresh_token").ifBlank { null } ?: throw IOException("No refresh token from the sign-in service")),
            "expires_at" to json.optLong("expires_at", 0).toString(),
        ),
    )

    private suspend fun <T> call(request: Request, handle: (Response) -> T): T = withContext(Dispatchers.IO) {
        http.newCall(request).execute().use(handle)
    }

    /** A JSON answer; Strava busy or down is [IOException] (tried again later), anything else turned down. */
    private fun json(response: Response): JSONObject {
        val text = response.body?.string().orEmpty()
        if (response.code == 429) throw IOException("Strava rate limit")
        if (response.code >= 500) throw IOException("Strava HTTP ${response.code}")
        val json = runCatching { JSONObject(text) }.getOrElse { if (response.isSuccessful) throw IOException("Strava sent something unreadable") else JSONObject() }
        if (!response.isSuccessful && !json.has("error")) {
            // A 4xx with Strava's fault body: keep its message as the upload's error.
            json.put("error", json.optString("message").ifBlank { "HTTP ${response.code}" })
        }
        return json
    }

    companion object {
        const val ID = "strava"
        private const val SCOPE = "read,activity:write"
        private const val REFRESH_MARGIN_S = 600L
        private const val MAX_NAME = 200
        private val FIT = "application/octet-stream".toMediaType()

        /** "ridgeline-hike-12.fit duplicate of activity 21234316" (or with a link around the ID). */
        private val DUPLICATE = Regex("""duplicate of\D{0,40}?(\d+)""")

        /** Stable per hike, so Strava can tell a resend from a new hike. */
        fun externalId(hike: OutgoingHike) = "ridgeline-hike-${hike.recordingId}"

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    }
}
