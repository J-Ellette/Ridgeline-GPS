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
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.TideContext
import com.jamesellette.trailmaster.core.model.TideHarmonics
import com.jamesellette.trailmaster.core.model.TideOffsets
import com.jamesellette.trailmaster.core.model.TideSection
import com.jamesellette.trailmaster.core.model.TideStation
import com.jamesellette.trailmaster.core.model.TideStations
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.GZIPInputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.OkHttpClient

/** Reading the tide file (tides/v1 on our map host, made by tools/mapbuild/tides.py) and the sections asset. */
object TideFile {
    const val FORMAT = "ridgeline-tides"
    const val SECTIONS_FORMAT = "ridgeline-tide-sections"

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull ?: throw IOException("No $k")
    private fun JsonObject.d(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull ?: throw IOException("No $k")
    private fun JsonObject.i(k: String) = (this[k] as? JsonPrimitive)?.intOrNull ?: throw IOException("No $k")
    private fun JsonObject.arr(k: String) = this[k] as? JsonArray ?: throw IOException("No $k")

    /** The stations from the gzipped file; refuses another format or a later version. */
    fun read(data: ByteArray): TideStations {
        val text = GZIPInputStream(data.inputStream()).use { it.readBytes() }.toString(Charsets.UTF_8)
        val o = Json.parseToJsonElement(text) as JsonObject
        require(o.s("format") == FORMAT) { "Not a tide file" }
        require(o.i("format_version") == 1) { "Unknown tide file version" }
        val names = o.arr("constituents").map { (it as JsonPrimitive).content }
        val refs = o.arr("stations").map { e ->
            val s = e as JsonObject
            val amps = s.arr("a").map { (it as JsonPrimitive).doubleOrNull ?: 0.0 }
            val phases = s.arr("p").map { (it as JsonPrimitive).doubleOrNull ?: 0.0 }
            if (amps.size != names.size || phases.size != names.size) throw IOException("Station ${s.s("id")} has the wrong count")
            TideStation(
                s.s("id"), s.s("name"), s.s("state"), GeoPoint(s.d("lat"), s.d("lon")), s.s("zone"),
                harmonics = TideHarmonics(
                    s.d("z0"), names, amps.map { it / 1000.0 }.toDoubleArray(), phases.map { it / 10.0 }.toDoubleArray(),
                ),
            )
        }
        val subs = o.arr("subordinate").mapNotNull { e ->
            val s = e as JsonObject
            runCatching {
                TideStation(
                    s.s("id"), s.s("name"), s.s("state"), GeoPoint(s.d("lat"), s.d("lon")), s.s("zone"),
                    offsets = TideOffsets(s.s("ref"), s.i("th"), s.i("tl"), s.d("hh"), s.d("hl"), ratio = s.s("adj") == "R"),
                )
            }.getOrNull()
        }
        return TideStations(LocalDate.parse(o.s("date")), refs + subs)
    }

    /** The hand-picked tide-limited sections (assets/tides/sections.json). */
    fun sections(text: String): List<TideSection> {
        val o = Json.parseToJsonElement(text) as JsonObject
        require(o.s("format") == SECTIONS_FORMAT) { "Not a sections file" }
        return o.arr("sections").map { e ->
            val s = e as JsonObject
            TideSection(
                id = s.s("id"), name = s.s("name"), area = s.s("area"), where = s.s("where"), belowFeet = s.d("below_ft"),
                stationId = s.s("station"), source = s.s("source"), url = s.s("url"),
                line = s.arr("line").map { p -> (p as JsonArray).let { GeoPoint((it[1] as JsonPrimitive).doubleOrNull!!, (it[0] as JsonPrimitive).doubleOrNull!!) } },
                note = (s["note"] as? JsonPrimitive)?.contentOrNull,
                mph = (s["mph"] as? JsonPrimitive)?.doubleOrNull,
            )
        }
    }
}

/** The tide stations on the phone (Session D01): tides/v1/ on our map host, checked once a month. */
class TidesFiles(dir: File, baseUrl: String, http: OkHttpClient, now: () -> Long = System::currentTimeMillis) :
    GridFiles<TideStations>(dir, baseUrl, http, KIND, now) {
    companion object {
        val KIND = GridKind(TideFile.FORMAT, "tides/v1/manifest.json", "tides.json.gz", Duration.ofDays(30), TideFile::read) { it.date }
    }
}

/**
 * Tides for the rest of the app (Session D01): the stations' constants (fetched once and kept, so tides work
 * offline for any day) and the hand-picked tide-limited sections shipped with the app.
 */
@Singleton
class TideRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    network: TileNetwork,
    private val clock: Clock,
) {
    private val files = TidesFiles(File(context.filesDir, "tides"), BuildConfig.MAP_BASE_URL, network.downloadClient, clock::millis)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlight = AtomicBoolean(false)

    val sections: List<TideSection> by lazy {
        runCatching { TideFile.sections(context.assets.open(SECTIONS_ASSET).use { it.readBytes() }.toString(Charsets.UTF_8)) }
            .getOrDefault(emptyList())
    }

    /** The stations on the phone, or null if the file hasn't come yet. No network. */
    fun stations(): TideStations? = files.grid()

    suspend fun refresh(): Boolean = files.refresh()

    /** [refresh] without waiting, one at a time. */
    fun refreshInBackground() {
        if (!inFlight.compareAndSet(false, true)) return
        scope.launch {
            try {
                files.refresh()
            } finally {
                inFlight.set(false)
            }
        }
    }

    /**
     * What the route warnings need for [date] (today in [zone] by default). Asks for the file in the background
     * when the phone has none, so it's there next time.
     */
    suspend fun context(zone: ZoneId = ZoneId.systemDefault(), date: LocalDate = LocalDate.now(clock.withZone(zone))): TideContext =
        withContext(Dispatchers.IO) {
            // The first read parses the whole file: off the main thread.
            val stations = stations()
            if (stations == null) refreshInBackground()
            TideContext(sections, stations, date)
        }

    companion object {
        const val SECTIONS_ASSET = "tides/sections.json"
    }
}
