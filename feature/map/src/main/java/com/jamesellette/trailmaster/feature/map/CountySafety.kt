package com.jamesellette.trailmaster.feature.map

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.jamesellette.trailmaster.core.model.LoopPlanning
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
internal fun countyAt(input: InputStream, point: GeoPoint): County? =
    countiesAt(input, listOf(point)).single()

// Read each county geometry at most once, even when a trail crosses it repeatedly.
internal fun countiesAt(input: InputStream, points: List<GeoPoint>): List<County?> {
    val matches = MutableList<County?>(points.size) { null }
    val candidates = IntArray(points.size)
    val inside = BooleanArray(points.size)
    var remaining = points.size
    DataInputStream(input.buffered()).use { stream ->
        repeat(stream.readInt()) {
            if (remaining == 0) return matches
            val west = stream.readDouble()
            val south = stream.readDouble()
            val east = stream.readDouble()
            val north = stream.readDouble()
            val size = stream.readUnsignedShort()
            val length = stream.readInt()
            var count = 0
            for (i in points.indices) {
                val point = points[i]
                if (matches[i] == null && point.longitude in west..east && point.latitude in south..north) {
                    candidates[count++] = i
                }
            }
            if (count == 0) {
                check(stream.skipBytes(size + length) == size + length)
                return@repeat
            }
            val label = ByteArray(size).also(stream::readFully).decodeToString()
            var left = length
            while (left > 0) {
                val vertices = stream.readInt()
                left -= 4 + 8 * vertices
                var ax = 0.0
                var ay = 0.0
                repeat(vertices) { vertex ->
                    val bx = stream.readInt() / 100000.0
                    val by = stream.readInt() / 100000.0
                    if (vertex > 0) for (k in 0 until count) {
                        val i = candidates[k]
                        val y = points[i].latitude
                        if ((ay > y) != (by > y) && points[i].longitude < (bx-ax) * (y-ay) / (by-ay) + ax)
                            inside[i] = !inside[i]
                    }
                    ax = bx
                    ay = by
                }
            }
            val county = County(label.take(5), label.drop(6))
            for (k in 0 until count) {
                val i = candidates[k]
                if (inside[i]) {
                    matches[i] = county
                    remaining--
                }
            }
        }
    }
    return matches
}

// Bounded sampling, including each segment's endpoints where space permits.
// Never interpolate between disconnected GPX segments.
internal fun countySamples(lines: List<List<GeoPoint>>): List<GeoPoint> {
    val parts = lines.filter { it.isNotEmpty() }
    val limit = 256
    if (parts.size > limit / 2) {
        val ends = parts.flatMap { listOf(it.first(), it.last()) }
        return List(limit) { ends[it * (ends.size - 1) / (limit - 1)] }.distinct()
    }
    val lengths = parts.map { line ->
        (1 until line.size).sumOf { distanceMeters(line[it-1], line[it]) }
    }
    val slots = limit - parts.size * 2
    val step = if (slots == 0) Double.POSITIVE_INFINITY else maxOf(2000.0, lengths.sum() / slots)
    val result = linkedSetOf<GeoPoint>()
    var remainingSamples = slots
    for (line in parts) {
        result.add(line.first())
        var walked = 0.0
        var next = step
        for (i in 1 until line.size) {
            val a = line[i-1]
            val b = line[i]
            val distance = distanceMeters(a, b)
            while (remainingSamples > 0 && next < walked + distance) {
                remainingSamples--
                result.add(LoopPlanning.destination(a, next - walked, LoopPlanning.bearing(a, b)))
                next += step
            }
            walked += distance
        }
        result.add(line.last())
    }
    return result.toList()
}

internal fun radioAt(input: InputStream, county: County, point: GeoPoint): Radio? =
    radiosAt(input, mapOf(county to point))[county]

private fun radiosAt(input: InputStream, places: Map<County, GeoPoint>): Map<County, Radio> {
    val lookup = places.keys.associateBy { "0" + it.code }
    val nearest = mutableMapOf<County, Double>()
    val stations = mutableMapOf<County, Radio>()
    input.bufferedReader().use { reader ->
        val date = reader.readLine()
        reader.lineSequence().forEach { row ->
            val county = lookup[row.substringBefore('\t')] ?: return@forEach
            val f = row.split('\t')
            if (f.size != 7 || f[6] != "-") return@forEach
            val distance = distanceMeters(places.getValue(county), GeoPoint(f[3].toDouble(), f[4].toDouble()))
            if (distance < (nearest[county] ?: Double.POSITIVE_INFINITY)) {
                nearest[county] = distance
                stations[county] = Radio(f[1], f[2], f[0], (distance / 1609.344).roundToInt(), date)
            }
        }
    }
    return stations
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

internal data class CountyDeclaration(val county: County, val id: String, val title: String, val date: String)

internal fun routeDeclarations(counties: List<County>, snapshot: JSONObject): List<CountyDeclaration> {
    val entries = snapshot.optJSONObject("counties") ?: return emptyList()
    return buildList {
        for (county in counties.distinctBy { it.code }) {
            val rows = entries.optJSONObject(county.code) ?: continue
            for (id in rows.keys()) {
                val row = rows.optJSONArray(id) ?: continue
                add(CountyDeclaration(county, id, row.optString(1), row.optString(0)))
            }
        }
    }
}

private data class Safety(
    val counties: List<County>,
    val stations: Map<County, Radio>,
    val declarations: JSONObject,
    val missing: Boolean,
)

@Composable
internal fun CountySafety(point: GeoPoint) = CountySafety(listOf(listOf(point)))

@Composable
internal fun CountySafety(lines: List<List<GeoPoint>>) {
    val context = LocalContext.current.applicationContext
    val info by produceState<Safety?>(null, lines) {
        value = null
        withContext(Dispatchers.IO) {
            val points = countySamples(lines)
            val matches = countiesAt(context.assets.open("guardian/counties.bin"), points)
            val places = linkedMapOf<County, GeoPoint>()
            matches.forEachIndexed { i, county -> if (county != null) places.putIfAbsent(county, points[i]) }
            if (places.isEmpty()) return@withContext
            val stations = radiosAt(context.assets.open("guardian/radio.tsv"), places)
            val local = Safety(places.keys.toList(), stations, Declarations.snapshot(context, false), null in matches)
            value = local
            value = local.copy(declarations = Declarations.snapshot(context, true))
        }
    }
    val result = info ?: return
    var expanded by remember(lines) { mutableStateOf(false) }
    val multiple = result.counties.size > 1
    if (multiple || result.missing || lines.size > 1 || lines.firstOrNull().orEmpty().size > 1) {
        Text(stringResource(R.string.guardian_county_samples, result.counties.size), style = MaterialTheme.typography.bodySmall)
        if (result.missing) Text(stringResource(R.string.guardian_county_missing), style = MaterialTheme.typography.bodySmall)
    }
    // Keep declarations visible even when the station list is collapsed.
    val snapshotDate = result.declarations.getString("date")
    val declarations = remember(result) { routeDeclarations(result.counties, result.declarations) }
    if (declarations.isEmpty()) {
        val summary = if (snapshotDate == "0001-01-01") stringResource(R.string.guardian_fema_missing)
            else stringResource(R.string.guardian_fema_empty, snapshotDate)
        Text(summary, style = MaterialTheme.typography.bodySmall)
    }
    for (row in declarations) {
        Text(stringResource(R.string.guardian_fema, row.county.name, row.title, row.id, row.date,
            snapshotDate), style = MaterialTheme.typography.bodySmall)
    }
    for (county in if (expanded) result.counties else result.counties.take(1)) {
        val r = result.stations[county]
        val text = if (r == null) stringResource(R.string.guardian_radio_missing, county.name)
            else stringResource(R.string.guardian_radio, county.name, r.call, r.mhz, r.miles, r.same, r.date)
        Text(text, style = MaterialTheme.typography.bodySmall)
    }
    if (multiple) TextButton(onClick = { expanded = !expanded }) {
        Text(stringResource(if (expanded) R.string.guardian_radio_less else R.string.guardian_radio_more))
    }
}
