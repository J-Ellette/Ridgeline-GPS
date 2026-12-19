package com.jamesellette.trailmaster.feature.planner

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jamesellette.trailmaster.core.data.navigation.LastPosition
import com.jamesellette.trailmaster.core.data.navigation.TimedPosition
import com.jamesellette.trailmaster.core.data.trails.TrailAutoDownload
import com.jamesellette.trailmaster.core.data.trails.TrailFiles
import com.jamesellette.trailmaster.core.integration.locator.AccountRepository
import com.jamesellette.trailmaster.core.integration.locator.SupabaseClient
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.PolylineCodec
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Instant
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

private const val ENDPOINT = "https://ridgelinegps.com/api/routes/generate"
private const val UPGRADE = "Upgrade to Pro to use this feature"

internal fun recentAiPosition(position: TimedPosition?, now: Instant): GeoPoint? =
    position?.takeIf { it.time.isAfter(now.minusSeconds(3600)) }?.point

@HiltViewModel
class AiRouteViewModel @Inject constructor(
    private val account: AccountRepository,
    private val position: LastPosition,
    private val files: TrailFiles,
) : ViewModel() {
    val owner = account.account
    private val http = OkHttpClient.Builder().followRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(40, TimeUnit.SECONDS).build()
    private val client = SupabaseClient(account.config, http)

    suspend fun enabled(): Boolean = withContext(Dispatchers.IO) {
        http.newCall(Request.Builder().url(ENDPOINT).build()).execute().use {
            it.isSuccessful && JSONObject(checkNotNull(it.body).string()).optBoolean("enabled")
        }
    }

    suspend fun allowance(id: String): Int = account.authorized { token ->
        check(owner.value?.userId == id)
        if (client.rpc(token, "is_pro", JSONObject()) != true) return@authorized -1
        val status = client.rpc(token, "outdoors_remaining", JSONObject()) as JSONObject
        status.getInt("ai_route").also { require(it in 0..5) }
    }

    suspend fun lastCenter() = position.latest()?.point

    suspend fun recentCenter() = recentAiPosition(position.latest(), Instant.now())

    suspend fun stateAt(point: GeoPoint): String? {
        val manifest = files.local() ?: files.refresh() ?: return null
        return TrailAutoDownload.statesAt(manifest.regions, point).firstOrNull()?.code
    }

    suspend fun generate(id: String, state: String, lat: Double, lon: Double, prompt: String): JSONObject {
        val body = JSONObject().put("requestId", UUID.randomUUID().toString()).put("prompt", prompt)
            .put("state", state).put("origin", JSONArray().put(lat).put(lon))
            .toString().toRequestBody("application/json".toMediaType())
        return account.authorized { token ->
            withContext(Dispatchers.IO) {
                check(owner.value?.userId == id)
                val request = Request.Builder().url(ENDPOINT).header("Authorization","Bearer "+token).post(body).build()
                http.newCall(request).execute().use { response ->
                    check(owner.value?.userId == id)
                    if (response.code == 403) return@use JSONObject().put("error", UPGRADE)
                    if (response.code == 429) return@use JSONObject().put("error", "Daily limit reached. Resets at 00:00 UTC.")
                    check(response.isSuccessful)
                    JSONObject(checkNotNull(response.body).string())
                }
            }
        }
    }
}

@Composable
internal fun AiRouteSearch(
    open: (String,String) -> Unit,
    signIn: () -> Unit,
    openTrail: (String) -> Unit,
    vm: AiRouteViewModel = hiltViewModel(),
) {
    val owner by vm.owner.collectAsStateWithLifecycle()
    var visible by remember { mutableStateOf(false) }
    var savedOwner by rememberSaveable { mutableStateOf("") }
    var savedResults by rememberSaveable { mutableStateOf("") }
    FilledTonalButton(
        onClick = { if (owner == null) signIn() else visible = true },
        modifier = Modifier.fillMaxWidth().padding(start = Spacing.l, end = Spacing.l, bottom = Spacing.xs).testTag(PLAN_AI_TAG),
    ) {
        Text(if (owner == null) "Sign in for AI hike planning · Pro" else "Find a hike with AI · Pro")
    }
    if (!visible) return
    val id = owner?.userId ?: return
    key(id) {
        val scope = rememberCoroutineScope()
        val links = LocalUriHandler.current
        var left by remember { mutableStateOf<Int?>(null) }
        var message by remember { mutableStateOf("Checking your allowance…") }
        var region by remember { mutableStateOf("") }
        var center by remember { mutableStateOf("") }
        var prompt by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var results by remember(id) {
            mutableStateOf(if (savedOwner == id) runCatching { JSONArray(savedResults) }.getOrDefault(JSONArray()) else JSONArray())
        }
        suspend fun usePosition(recentOnly: Boolean = false) {
            val point = if (recentOnly) vm.recentCenter() else vm.lastCenter()
            if (point == null) {
                if (!recentOnly) message = "Enter coordinates to choose a search center."
                return
            }
            if (!recentOnly || center.isBlank()) center = "${point.latitude}, ${point.longitude}"
            if (!recentOnly || region.isBlank()) {
                val state = vm.stateAt(point)
                if (state != null && (!recentOnly || region.isBlank())) region = state
            }
        }
        LaunchedEffect(id) {
            try { usePosition(recentOnly = true) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* The center can still be entered manually. */ }
        }
        LaunchedEffect(id) {
            try {
                if (!vm.enabled()) {
                    message = "AI planning is not available yet. Manual planning still works offline."
                    return@LaunchedEffect
                }
                left = vm.allowance(id)
                message = if (left == -1) UPGRADE else ""
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                message = if (results.length() > 0) "AI search needs a connection. You can still open these trails if their state is downloaded."
                    else "AI planning unavailable. Manual planning still works offline."
            }
        }
        AlertDialog(onDismissRequest = { visible = false }, title = { Text("Find a hike · Outdoors Pro") },
            confirmButton = { TextButton(onClick = { visible = false }) { Text("Close") } },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val count = left
                    if (count != null && count >= 0) {
                        Text("$count of 5 AI generations left · Resets at 00:00 UTC")
                        OutlinedTextField(region, { region = it.take(2).uppercase() }, label = { Text("State (CO)") })
                        OutlinedTextField(center, { center = it }, label = { Text("Latitude, longitude") })
                        TextButton(onClick = { scope.launch {
                            try { usePosition() }
                            catch (e: CancellationException) { throw e }
                            catch (_: Exception) { message = "Enter coordinates to choose a search center." }
                        } }) { Text("Use last known position") }
                        OutlinedTextField(prompt, { prompt = it.take(1000) }, label = { Text("Describe your hike") })
                        Text("Ridgeline uses the center to search the selected state. Gemini receives the text you enter. Leave out private details.")
                        val pair = center.split(',').map { it.trim().toDoubleOrNull() }
                        val lat = pair.getOrNull(0)
                        val lon = pair.getOrNull(1)
                        Button(enabled = !busy && count > 0 && region.matches(Regex("[A-Z]{2}")) &&
                            pair.size == 2 && lat != null && lat in -85.0..85.0 && lon != null && lon in -180.0..180.0 && prompt.isNotBlank(),
                            onClick = { scope.launch {
                                busy = true
                                results = JSONArray()
                                message = "Looking up trailheads…"
                                try {
                                    val data = vm.generate(id,region,checkNotNull(lat),checkNotNull(lon),prompt.trim())
                                    results = data.optJSONArray("routes") ?: JSONArray()
                                    savedOwner = id
                                    savedResults = results.toString()
                                    val gaps = data.optJSONArray("gaps") ?: JSONArray()
                                    message = data.optString("error", (0 until gaps.length()).joinToString(" ") { gaps.getString(it) })
                                    if (message.isEmpty() && results.length() == 0) message = "No matches. No generation used."
                                    left = data.optInt("remaining", -1).takeIf { it in 0..5 } ?: vm.allowance(id)
                                } catch (e: CancellationException) { throw e }
                                catch (_: Exception) { left = null; message = "Search unavailable. Reopen to check your allowance." }
                                finally { busy = false }
                            } }) { Text("Find hikes") }
                    }
                    if (message.isNotEmpty()) Text(message)
                    if (results.length() > 0) Text("Trail details open on your phone. Download the state for offline access.")
                    repeat(results.length()) { i ->
                        val row = results.getJSONObject(i)
                        val line = row.getString("geometry")
                        val name = row.getString("name")
                        Text("$name · ${row.getInt("trailheadMeters")} m to trailhead")
                        if (row.has("fireNote")) Text(row.getString("fireNote"))
                        row.optJSONArray("stages")?.let { stages ->
                            repeat(stages.length()) { j ->
                                val stage = stages.getJSONObject(j)
                                Text("Day ${j + 1} · ${stage.getInt("meters")} m")
                                if (stage.has("camp")) {
                                    TextButton(onClick = { links.openUri(stage.getString("url")) }) {
                                        Text("${stage.getString("camp")} · ${stage.getInt("offsetMeters")} m from route")
                                    }
                                }
                            }
                            if (stages.length() > 0) Text("Verify permits, availability and access. Only the trail line opens in the editor.")
                        }
                        TextButton(onClick = {
                            visible = false
                            openTrail(row.getString("id"))
                        }) { Text("Trail details") }
                        Button(onClick = {
                            if (runCatching { PolylineCodec.decodeWithElevation(line).size in 2..1000 }.getOrDefault(false)) {
                                visible = false
                                open(name,line)
                            } else message = "Trail geometry unavailable."
                        }) { Text("Open in editor") }
                    }
                }
            })
    }
}
