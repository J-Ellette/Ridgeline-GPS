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
import java.nio.file.Files
import java.nio.file.StandardCopyOption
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

internal class DeclarationCache(private val file: File, private val bundledText: () -> String) {
    fun read(today: LocalDate, download: (() -> String)? = null): JSONObject {
        fun parse(text: String) = JSONObject(text).also { root ->
            val date = LocalDate.parse(root.getString("date"))
            require(!date.isAfter(today))
            val counties = root.getJSONObject("counties")
            // Validate every county before replacing a usable offline snapshot.
            for (code in counties.keys()) {
                require(code.length == 5 && code.all { it in '0'..'9' })
                val entries = counties.getJSONObject(code)
                require(entries.length() > 0)
                for (id in entries.keys()) {
                    val row = entries.getJSONArray(id)
                    require(id.isNotBlank() && row.length() == 2)
                    require(!LocalDate.parse(row.getString(0)).isAfter(date))
                    require(row.get(1) is String && row.getString(1).isNotBlank())
                }
            }
        }
        val bundled = runCatching { parse(bundledText()) }.getOrNull()
        val cached = runCatching { parse(file.readText()) }.getOrNull()
        val current = listOfNotNull(bundled, cached).maxByOrNull { it.getString("date") }
            ?: JSONObject().put("date", "0001-01-01").put("counties", JSONObject())
        if (download == null || current.getString("date") == today.toString()) return current
        return runCatching {
            val text = download()
            val next = parse(text)
            if (next.getString("date") <= current.getString("date")) return current
            val temp = File(file.parentFile, file.name + ".part")
            temp.writeText(text)
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            next
        }.getOrDefault(current)
    }
}

private object Declarations {
    private var lastAttempt: Long? = null

    @Synchronized
    fun snapshot(context: Context, refresh: Boolean): JSONObject {
        val cache = DeclarationCache(File(context.filesDir, "guardian-declarations.json")) {
            context.assets.open("guardian/declarations.json").bufferedReader().use { it.readText() }
        }
        val today = LocalDate.now(ZoneOffset.UTC)
        val base = BuildConfig.MAP_BASE_URL
        val now = android.os.SystemClock.elapsedRealtime()
        if (!refresh || !base.startsWith("https://") || lastAttempt?.let { now - it < 3600000L } == true)
            return cache.read(today)
        return cache.read(today) {
            lastAttempt = now
            val client = EntryPointAccessors.fromApplication(context, TileNetworkEntryPoint::class.java).tileNetwork().downloadClient
            val request = Request.Builder().url("$base/guardian/v1/declarations.json").build()
            client.newCall(request).execute().use { response ->
                check(response.isSuccessful)
                checkNotNull(response.body).string()
            }
        }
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
