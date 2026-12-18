package com.jamesellette.trailmaster.feature.map

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.jamesellette.trailmaster.core.data.BuildConfig
import com.jamesellette.trailmaster.core.data.offline.TileNetworkEntryPoint
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.distanceMeters
import dagger.hilt.android.EntryPointAccessors
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject

internal data class County(val code: String, val name: String)
internal data class Radio(val call: String, val mhz: String, val same: String, val miles: Int, val date: String)

// Census cartographic boundaries. Even/odd crossing handles holes and disjoint islands.
// Skip unrelated rings without allocating all US geometry on a phone.
internal fun countyAt(input: InputStream, point: GeoPoint): County? {
    val x = point.longitude
    val y = point.latitude
    DataInputStream(input.buffered()).use { stream ->
        repeat(stream.readInt()) {
            val west = stream.readDouble()
            val south = stream.readDouble()
            val east = stream.readDouble()
            val north = stream.readDouble()
            val size = stream.readUnsignedShort()
            val length = stream.readInt()
            if (x !in west..east || y !in south..north) {
                check(stream.skipBytes(size + length) == size + length)
            } else {
                val label = ByteArray(size).also(stream::readFully).decodeToString()
                var left = length
                var inside = false
                while (left > 0) {
                    val count = stream.readInt()
                    left -= 4 + 8 * count
                    var ax = 0.0
                    var ay = 0.0
                    repeat(count) { i ->
                        val bx = stream.readInt() / 100000.0
                        val by = stream.readInt() / 100000.0
                        if (i > 0 && (ay > y) != (by > y) && x < (bx-ax) * (y-ay) / (by-ay) + ax) inside = !inside
                        ax = bx
                        ay = by
                    }
                }
                if (inside) return County(label.take(5), label.drop(6))
            }
        }
    }
    return null
}

internal fun radioAt(input: InputStream, county: County, point: GeoPoint): Radio? =
    input.bufferedReader().use { reader ->
        val date = reader.readLine()
        reader.lineSequence().filter { it.startsWith("0" + county.code + "\t") }
            .map { it.split('\t') }
            // Do not assume a partial-county broadcast covers a particular trailhead.
            .filter { it.size == 7 && it[6] == "-" }
            .map { fields -> fields to distanceMeters(point, GeoPoint(fields[3].toDouble(), fields[4].toDouble())) }
            .minByOrNull { it.second }?.let { (f, distance) ->
                Radio(f[1], f[2], f[0], (distance / 1609.344).roundToInt(), date)
            }
    }

private object Declarations {
    private var lastAttempt = 0L

    // No coordinates sent. Keep the last valid national snapshot on download failure.
    @Synchronized
    fun snapshot(context: Context, refresh: Boolean): JSONObject {
        val file = File(context.filesDir, "guardian-declarations.json")
        val today = LocalDate.now(ZoneOffset.UTC)
        fun parse(text: String) = JSONObject(text).also {
            require(!LocalDate.parse(it.getString("date")).isAfter(today))
            it.getJSONObject("counties")
        }
        // A phone with an incorrect clock can predate the packaged snapshot.
        // Keep the radio directory available and hide future declarations.
        val bundled = runCatching {
            context.assets.open("guardian/declarations.json").bufferedReader().use { parse(it.readText()) }
        }.getOrElse { JSONObject().put("date", "0001-01-01").put("counties", JSONObject()) }
        val current = runCatching { parse(file.readText()) }.getOrNull()?.takeIf {
            it.getString("date") >= bundled.getString("date")
        } ?: bundled
        val base = BuildConfig.MAP_BASE_URL
        val now = System.currentTimeMillis()
        if (!refresh || !base.startsWith("https://") || current.getString("date") == today.toString() ||
            now - lastAttempt < 3600000L) return current
        lastAttempt = now
        return runCatching {
            val client = EntryPointAccessors.fromApplication(context, TileNetworkEntryPoint::class.java).tileNetwork().downloadClient
            val request = Request.Builder().url("$base/guardian/v1/declarations.json").build()
            client.newCall(request).execute().use { response ->
                check(response.isSuccessful)
                val text = checkNotNull(response.body).string()
                val next = parse(text)
                if (next.getString("date") <= current.getString("date")) return current
                val temp = File(file.parentFile, file.name + ".part")
                temp.writeText(text)
                check(temp.renameTo(file))
                next
            }
        }.getOrDefault(current)
    }
}

private data class Safety(val county: County, val radio: Radio?, val declarations: JSONObject)

@Composable
internal fun CountySafety(point: GeoPoint) {
    val context = LocalContext.current.applicationContext
    val info by produceState<Safety?>(null, point) {
        value = null
        withContext(Dispatchers.IO) {
            val county = countyAt(context.assets.open("guardian/counties.bin"), point) ?: return@withContext
            val radio = radioAt(context.assets.open("guardian/radio.tsv"), county, point)
            value = Safety(county, radio, Declarations.snapshot(context, false))
            value = Safety(county, radio, Declarations.snapshot(context, true))
        }
    }
    val result = info ?: return
    result.radio?.let { r ->
        Text(stringResource(R.string.guardian_radio, result.county.name, r.call, r.mhz, r.miles, r.same, r.date),
            style = MaterialTheme.typography.bodySmall)
    }
    val rows = result.declarations.optJSONObject("counties")?.optJSONObject(result.county.code) ?: return
    rows.keys().forEach { id ->
        val row = rows.optJSONArray(id) ?: return@forEach
        Text(stringResource(R.string.guardian_fema, result.county.name, row.optString(1), id, row.optString(0),
            result.declarations.getString("date")), style = MaterialTheme.typography.bodySmall)
    }
}
