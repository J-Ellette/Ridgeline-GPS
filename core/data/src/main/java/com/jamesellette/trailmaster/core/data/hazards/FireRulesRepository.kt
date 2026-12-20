/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.hazards

import android.content.Context
import com.jamesellette.trailmaster.core.data.BuildConfig
import com.jamesellette.trailmaster.core.data.offline.TileNetwork
import com.jamesellette.trailmaster.core.model.FireRuleArea
import com.jamesellette.trailmaster.core.model.FireRuleSource
import com.jamesellette.trailmaster.core.model.FireRules
import com.jamesellette.trailmaster.core.model.FireRulesHere
import com.jamesellette.trailmaster.core.model.FireStage
import com.jamesellette.trailmaster.core.model.GeoPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.zip.GZIPInputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient

/** Reading the fire restrictions file (firerules/v1 on our map host, made by tools/mapbuild/firerules.py). */
object FireRulesFile {
    const val FORMAT = "ridgeline-firerules"

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull ?: throw IOException("No $k")
    private fun JsonObject.opt(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    private fun JsonObject.arr(k: String) = this[k] as? JsonArray ?: throw IOException("No $k")
    private fun day(s: String?) = s?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    /** The file's sources and areas; refuses another format or a later version. */
    fun read(data: ByteArray): FireRules {
        val text = GZIPInputStream(data.inputStream()).use { it.readBytes() }.toString(Charsets.UTF_8)
        val o = Json.parseToJsonElement(text) as JsonObject
        require(o.s("format") == FORMAT) { "Not a fire restrictions file" }
        require((o["format_version"] as? JsonPrimitive)?.intOrNull == 1) { "Unknown fire restrictions file version" }
        val sources = o.arr("sources").map { e ->
            val s = e as JsonObject
            FireRuleSource(
                id = s.s("id"), name = s.s("name"), owner = s.s("owner"), covers = s.s("covers"),
                stateLandsOnly = s.opt("lands") == "nonfederal", url = s.s("url"), updated = day(s.opt("updated")),
                ok = (s["ok"] as? JsonPrimitive)?.booleanOrNull ?: false,
                lastGoodCheck = s.opt("checked")?.let { runCatching { Instant.parse(it) }.getOrNull() },
            )
        }
        val areas = o.arr("areas").map { e ->
            val a = e as JsonObject
            val box = a.arr("bbox").map { (it as JsonPrimitive).doubleOrNull ?: throw IOException("Bad bbox") }
            if (box.size != 4) throw IOException("Bad bbox")
            FireRuleArea(
                source = a.s("src"), stage = FireStage.of(a.s("stage")), title = a.opt("title"), what = a.opt("what"),
                where = a.opt("where"), unit = a.opt("unit"), since = day(a.opt("since")), until = day(a.opt("until")),
                link = a.opt("link")?.takeIf { it.startsWith("https://") || it.startsWith("http://") },
                west = box[0], south = box[1], east = box[2], north = box[3],
                rings = a.arr("rings").map { r -> unpack(r as JsonArray) },
            )
        }
        return FireRules(Instant.parse(o.s("version")), sources, areas)
    }

    /** Whole 1e-5 degrees, each point after the first as the change from the one before, to lon, lat degrees. */
    private fun unpack(r: JsonArray): DoubleArray {
        if (r.size < 6 || r.size % 2 != 0) throw IOException("Bad ring")
        val out = DoubleArray(r.size)
        var x = 0L
        var y = 0L
        var i = 0
        while (i + 1 < r.size) {
            x += (r[i] as JsonPrimitive).longOrNull ?: throw IOException("Bad ring")
            y += (r[i + 1] as JsonPrimitive).longOrNull ?: throw IOException("Bad ring")
            out[i] = x / 1e5
            out[i + 1] = y / 1e5
            i += 2
        }
        return out
    }
}

/** The fire restrictions file on the phone: firerules/v1/ on our map host, whose manifest is asked every 2 hours. */
class FireRulesFiles(dir: File, baseUrl: String, http: OkHttpClient, now: () -> Long = System::currentTimeMillis) :
    GridFiles<FireRules>(dir, baseUrl, http, KIND, now) {
    companion object {
        val CHECK_EVERY: Duration = Duration.ofHours(2)
        /** As the manifest writes it: "2026-12-17T15:29:33Z". */
        private val STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC)

        val KIND = GridKind(
            FireRulesFile.FORMAT, "firerules/v1/manifest.json", "firerules.json.gz", CHECK_EVERY, FireRulesFile::read,
            version = { STAMP.format(it.version) },
        ) { it.version.atZone(ZoneOffset.UTC).toLocalDate() }
    }
}

/**
 * Fire restrictions for the rest of the app (Session X6): trail, route and campsite pages, Good Today, the
 * Guardian screen and the Fire restrictions overlay. Works offline from the last file fetched; answers say how old.
 */
@Singleton
class FireRulesRepository @Inject constructor(
    @ApplicationContext context: Context,
    network: TileNetwork,
    private val clock: Clock,
) {
    private val files = FireRulesFiles(File(context.filesDir, "firerules"), BuildConfig.MAP_BASE_URL, network.downloadClient, clock::millis)

    /** The file on the phone, or null if none yet. No network. */
    fun rules(): FireRules? = files.grid()

    /** What's known at [p] today, or null with no file on the phone. */
    fun at(p: GeoPoint): FireRulesHere? = rules()?.at(p, LocalDate.now(clock), files.hostChecked())

    /** What's known along [line] today, or null with no file on the phone. */
    fun along(line: List<GeoPoint>): FireRulesHere? =
        if (line.isEmpty()) null else rules()?.along(line, LocalDate.now(clock), files.hostChecked())

    suspend fun refresh(): Boolean = files.refresh()
}
