/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.guardian

import com.jamesellette.trailmaster.core.data.guardian.LocalFeed
import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.net.TrafficStats
import android.os.Build
import android.os.Process
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.jamesellette.trailmaster.core.data.guardian.GuardianSources
import com.jamesellette.trailmaster.core.data.navigation.LastPosition
import com.jamesellette.trailmaster.core.data.navigation.TimedPosition
import com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.Guardian
import com.jamesellette.trailmaster.core.model.GuardianArea
import com.jamesellette.trailmaster.core.model.GuardianKind
import com.jamesellette.trailmaster.core.model.GuardianMemory
import com.jamesellette.trailmaster.core.model.GuardianNotice
import com.jamesellette.trailmaster.core.model.GuardianReport
import com.jamesellette.trailmaster.core.model.GuardianSettings
import com.jamesellette.trailmaster.core.model.GuardianTold
import com.jamesellette.trailmaster.core.model.UnitSystem
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import com.jamesellette.trailmaster.core.model.GuardianWarning
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.Executors
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// Counts of complete paired polls on this device. Two warnings in one watch area may
// concern different incidents. Never suppress an alert based on this comparison.
@Serializable
data class RegionalChecks(
    val both: Int = 0,
    val regionalOnly: Int = 0,
    val nwsOnly: Int = 0,
    val neither: Int = 0,
    val possibleOverlap: Int = 0,
) {
    fun record(regional: List<GuardianWarning>, nws: List<GuardianWarning>) = when {
        regional.isNotEmpty() && nws.isNotEmpty() -> {
            // Count a paired poll once, even if multiple polygons match. No incident IDs leave the device.
            val candidate = regional.any { local ->
                val issued = local.issued ?: return@any false
                val action = when (local.event.uppercase()) {
                    "SHELTER IN PLACE", "SHELTER IN PLACE WARNING" -> "Shelter In Place Warning"
                    "EVACUATION ORDER", "MANDATORY EVACUATION ORDER", "GO!", "GO! (EVACUATION ORDER)",
                    "LEVEL 3: GO (LEAVE IMMEDIATELY)", "LEVEL 3: GO NOW!", "LEVEL 3: GO", "GO",
                    "LEVEL 3 - GO NOW", "GO STATUS" -> "Evacuation Immediate"
                    else -> return@any false
                }
                nws.any { national ->
                    national.event == action && national.issued?.let {
                        Duration.between(issued, it).abs() <= Duration.ofMinutes(15)
                    } == true
                }
            }
            copy(both = both + 1, possibleOverlap = possibleOverlap + if (candidate) 1 else 0)
        }
        regional.isNotEmpty() -> copy(regionalOnly = regionalOnly + 1)
        nws.isNotEmpty() -> copy(nwsOnly = nwsOnly + 1)
        else -> copy(neither = neither + 1)
    }
}

/**
 * The last check: when, for where (and how old that position was), what was active, which feeds couldn't be
 * reached, and today's checks and data, for measuring what Guardian costs on a phone.
 */
@Serializable
data class WarningCheck(
    val matches: Int? = null, // null means no usable response, zero means an empty result
    val incomplete: Boolean = false,
    val lastComplete: Long? = null,
)

@Serializable
data class GuardianStatus(
    val checkedAt: Long? = null,
    val lastComplete: Long? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val placeAt: Long? = null,
    val noPlace: Boolean = false,
    val items: List<GuardianItem> = emptyList(),
    val history: List<GuardianItem> = emptyList(),
    val missed: List<GuardianKind> = emptyList(),
    val day: String? = null,
    val checksToday: Int = 0,
    val bytesToday: Long = 0,
    val missedSources: List<String> = emptyList(),
    val nationalLevel: Int? = null,
    val region: String? = null,
    val regionalLevel: Int? = null,
    val warningChecks: Map<String, WarningCheck> = emptyMap(),
    val regionalChecks: Map<String, RegionalChecks> = emptyMap(),
) {
    val place: GeoPoint? get() = if (latitude != null && longitude != null) GeoPoint(latitude, longitude) else null
}

// These coarse bounds select links only. Never treat them as alert boundaries or send a location.
enum class LocalResource(
    val label: String, val url: String,
    val west: Double, val east: Double, val south: Double, val north: Double,
) {
    POCATELLO("Pocatello, ID · Fire zones (may be stale)",
        "https://www.arcgis.com/apps/mapviewer/index.html?webmap=272ba7bd1b1547e4a1e72b49c2b5e49d",
        -112.64, -112.35, 42.79, 42.94),
    DAVIS("Davis County, UT · Incident map",
        "https://www.arcgis.com/apps/mapviewer/index.html?webmap=873b60d0abcd418c91888d109b78b466",
        -112.15, -111.73, 40.81, 41.16),
    MISSOULA("Missoula County, MT · Evacuation guidance",
        "https://www.missoulacounty.gov/departments/office-of-emergency-management/evacuation-process",
        -114.85, -113.25, 46.3, 47.65),
    WASHINGTON_UT("Washington County, UT · Evacuation zones",
        "https://www.washco.utah.gov/departments/emergency-management/evacuation-zones",
        -114.06, -112.89, 36.99, 37.61),
    DOUGLAS_NV("Douglas County, NV · Evacuation information",
        "https://www.douglascountynv.gov/GOVERNMENT/departments/emergency-management/evacaution_terminolgy_and_proceedures",
        -120.0, -119.31, 38.6, 39.12),
    WASHOE("Washoe County, NV · Perimeter map",
        "https://perimetermap.com/", -120.02, -119.15, 39.15, 42.02),
    WASHINGTON("Washington EOC · Public incident map (manual)",
        "https://www.arcgis.com/home/item.html?id=cee84395f08a4d32b2ae128e8f149cd3",
        -124.9, -116.9, 45.5, 49.05),
}

fun GuardianStatus.localResources(radiusMeters: Double): List<LocalResource> {
    if (noPlace || checkedAt == null) return emptyList()
    val bounds = GuardianArea(place ?: return emptyList(), radiusMeters).bounds
    return LocalResource.entries.filter {
        bounds.east >= it.west && bounds.west <= it.east && bounds.north >= it.south && bounds.south <= it.north
    }
}

@Serializable
private data class ToldEntry(val level: Double, val toldAt: Long, val seenAt: Long)

@Serializable
private data class MemoryFile(val started: Boolean = false, val told: Map<String, ToldEntry> = emptyMap())

/**
 * Guardian Lite (Session D03): checks the area around you about once an hour ([GuardianWorker]) and notifies
 * once for each official warning, new or growing fire, new hotspots, unhealthy air or flooding gauge. Off by
 * default. The rules are [Guardian]'s; the feeds are [GuardianSources].
 */
@Singleton
class GuardianWatch internal constructor(
    private val context: Context,
    private val sources: GuardianSources,
    private val position: suspend () -> TimedPosition?,
    private val units: suspend () -> UnitSystem,
    private val clock: Clock,
    private val post: (GuardianNotice, GuardianText.Line) -> Unit,
    private val pilot: ((Context, Set<String>) -> Unit)? =
        if (PushTransport.available) PushTransport::reconcile else null,
) {
    @Inject constructor(
        @ApplicationContext context: Context,
        sources: GuardianSources,
        lastPosition: LastPosition,
        preferences: UserPreferencesRepository,
        clock: Clock,
    ) : this(
        context,
        sources,
        { locate(context, lastPosition, clock) },
        { preferences.preferences.first().unitSystem },
        clock,
        { notice, line -> GuardianNotifications.post(context, notice, line) },
    )

    private val prefs = context.getSharedPreferences("guardian", Context.MODE_PRIVATE)
    private val dir = File(context.filesDir, "guardian")
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Mutex()
    private val _settings = MutableStateFlow(readSettings())
    private val _status = MutableStateFlow(readStatus())

    val settings: StateFlow<GuardianSettings> = _settings.asStateFlow()
    val status: StateFlow<GuardianStatus> = _status.asStateFlow()

    val pushAvailable get() = pilot != null
    val pushEnabled = MutableStateFlow(prefs.getBoolean("pilot_enabled", false) && pushAvailable)

    internal fun acceptsTopic(zone: String?): Boolean = pushEnabled.value &&
        clock.millis() < prefs.getLong("pilot_until",0) && zone != null &&
        zone in prefs.getStringSet("pilot_zones",emptySet()).orEmpty()

    @Synchronized
    fun setPush(enabled: Boolean) {
        if (!pushAvailable) return
        pushEnabled.value = enabled && settings.value.on && GuardianKind.WARNINGS in settings.value.kinds
        prefs.edit().putBoolean("pilot_enabled", pushEnabled.value).apply()
        if (!pushEnabled.value) {
            updateTopics(emptySet())
            androidx.work.WorkManager.getInstance(context).cancelAllWorkByTag("guardian-pilot")
        } else if (_settings.value.on) {
            GuardianWorker.refreshNow(context)
        }
    }

    @Synchronized
    private fun updateTopics(zones: Set<String>) {
        if (!pushAvailable) return
        val codes = if (pushEnabled.value) zones.filter { it.matches(Regex("[A-Z]{2}[CZ][0-9]{3}")) }.toSet() else emptySet()
        prefs.edit().putStringSet("pilot_zones",codes)
            .putLong("pilot_until",if (codes.isEmpty()) 0L else clock.millis() + 7200000L).apply()
        runCatching { pilot?.invoke(context,codes) }
    }

    /** Restore the pilot only while its local lease remains valid. */
    fun start() {
        if (pushAvailable) runCatching {
            val retained = prefs.getStringSet("pilot_zones",emptySet()).orEmpty().filter(::acceptsTopic).toSet()
            pilot?.invoke(context,retained)
        }
        if (_settings.value.on && GuardianApp.installed(context)) setOn(false)
        GuardianWorker.schedule(context, _settings.value.on)
    }

    /** Turning on starts afresh: what's already there is listed, and only what's new from then on is notified. */
    @Synchronized
    fun setOn(on: Boolean) {
        if (on == _settings.value.on) return
        save(_settings.value.copy(on = on))
        if (!on) setPush(false)
        File(dir, MEMORY).delete()
        if (!on) persistStatus(_status.value.copy(
            checkedAt = null, lastComplete = null, items = emptyList(), history = emptyList(), missed = emptyList(), missedSources = emptyList(),
            nationalLevel = null, warningChecks = emptyMap(), regionalChecks = emptyMap(), regionalLevel = null, region = null,
        ))
        GuardianWorker.schedule(context, on)
    }

    suspend fun markRead(key: String, version: Long) = lock.withLock {
        val status = _status.value
        fun mark(row: GuardianItem) = if (row.key == key && row.firstSeen == version) row.copy(read = true) else row
        writeStatus(status.copy(items = status.items.map(::mark), history = status.history.map(::mark)))
    }

    fun setRadius(miles: Int) {
        if (miles !in GuardianSettings.RADII_MILES || miles == _settings.value.radiusMiles) return
        save(_settings.value.copy(radiusMiles = miles))
        if (pushEnabled.value) {
            updateTopics(emptySet())
            GuardianWorker.refreshNow(context)
        }
    }

    fun setKind(kind: GuardianKind, on: Boolean) {
        if (!on && kind == GuardianKind.WARNINGS) setPush(false)
        val kinds = if (on) _settings.value.kinds + kind else _settings.value.kinds - kind
        save(_settings.value.copy(kinds = kinds))
    }

    /** Checks the area now; the number of notifications sent. Nothing when Guardian is off. */
    suspend fun check(): Int = check(null)

    private data class Refresh(val id: String, val deadline: Long, val zone: String)

    /** A transport hint carries no display text. Always verify against the local NWS result. */
    suspend fun checkPush(data: Map<String, String>): Int {
        if (data["type"] != "guardian_nws_refresh") return 0
        val id = data["id"]?.takeIf { it.isNotBlank() && it.length <= 512 } ?: return 0
        val deadline = data["deadline"]?.toLongOrNull() ?: return 0
        val zone = data["zone"] ?: return 0
        return check(Refresh(id, deadline, zone))
    }

    private suspend fun check(refresh: Refresh?): Int = lock.withLock {
        val settings = _settings.value
        if (!settings.on) return@withLock 0
        val now = clock.instant()
        if (refresh != null) {
            if (!acceptsTopic(refresh.zone) || GuardianKind.WARNINGS !in settings.kinds ||
                refresh.deadline <= now.toEpochMilli() || refresh.deadline > now.plusSeconds(900).toEpochMilli()
            ) return@withLock 0
            val known = _status.value
            if ((known.items + known.history).any { it.key == refresh.id || refresh.id in it.references })
                return@withLock 0
        }
        if (pushEnabled.value && prefs.getLong("pilot_until",0) <= clock.millis()) updateTopics(emptySet())
        val before = bytes()
        val where = runCatching { position() }.getOrNull()
        val old = _status.value
        if (refresh != null && (where == null || where.time.isBefore(now.minus(FRESH)))) return@withLock 0
        val place = where?.point ?: old.place
        if (place == null) {
            writeStatus(counted(old.copy(checkedAt = now.toEpochMilli(), noPlace = true), now, before))
            return@withLock 0
        }
        // The area's centre to about 1 km: plenty for a 10 or 25 mile area, and the feeds never get an exact position.
        val area = GuardianArea(GeoPoint(Math.round(place.latitude * 100) / 100.0, Math.round(place.longitude * 100) / 100.0), settings.radiusMeters)
        val missed = mutableListOf<GuardianKind>()
        val reports = mutableListOf<GuardianReport>()
        val cancellations = mutableListOf<GuardianReport>()
        val missedSources = mutableListOf<String>()
        suspend fun feed(kind: GuardianKind, source: String? = null, block: suspend () -> Unit) {
            if (kind !in settings.kinds) return
            try {
                block()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w(TAG, "Guardian: $kind not reached", e)
                if (source == null) missed += kind else missedSources += source
            }
        }
        // Only show sources attempted for this check. Never present previous matches as current.
        val checks = linkedMapOf<String, WarningCheck>()
        fun begin(name: String) {
            checks[name] = WarningCheck(lastComplete = old.warningChecks[name]?.lastComplete)
        }
        fun received(name: String, result: GuardianSources.WarningResult) {
            if (!result.queried) {
                checks.remove(name)
                return
            }
            val last = if (result.incomplete) checks[name]?.lastComplete else clock.millis()
            checks[name] = WarningCheck(result.alerts.size, result.incomplete, last)
        }
        var nwsProtectiveAction: List<GuardianWarning>? = null
        var perimeters = emptyList<com.jamesellette.trailmaster.core.model.FirePerimeter>()
        feed(GuardianKind.WARNINGS) {
            begin("NWS")
            val known = old.items + old.history
            val superseded = known.flatMap { it.references }.toSet()
            val prior = known.filter { it.source == "NWS" && !it.cancelled && it.key !in superseded &&
                !it.expired(now.toEpochMilli()) && it.firstSeen >= now.minusSeconds(86400).toEpochMilli()
            }.map { it.key }.toSet()
            val weather = sources.warnings(area, GuardianSettings.NWS_EVENTS, prior)
            if (pushEnabled.value && settings == _settings.value && where != null && !where.time.isBefore(now.minus(FRESH))) {
                updateTopics(weather.zones)
            }
            received("NWS", weather)
            if (!weather.incomplete) nwsProtectiveAction = weather.alerts.filter {
                it.event == "Evacuation Immediate" || it.event == "Shelter In Place Warning"
            }
            cancellations += weather.cancellations
            reports += weather.alerts
            if (weather.incomplete) missedSources += "NWS (partial)"
        }
        // A coarse topic may include other parts of the zone. A missing report must
        // leave the normal polling baseline intact, even if the feed failed.
        val target = refresh?.let { hint ->
            val warnings = reports.filterIsInstance<com.jamesellette.trailmaster.core.model.GuardianWarning>()
            if (warnings.any { hint.id in it.references }) return@withLock 0
            warnings.firstOrNull { it.id == hint.id && !it.cancelled && it.expires != null }
                ?: return@withLock 0
        }
        feed(GuardianKind.FIRES) {
            val (fires, all) = sources.fires(area)
            reports += fires.distinctBy { it.key }
            perimeters = all
        }
        // Supplemental feeds fail independently. A state outage must not prevent the first baseline.
        val comparisons = old.regionalChecks.toMutableMap()
        suspend fun regional(name: String, load: suspend () -> GuardianSources.WarningResult) {
            feed(GuardianKind.WARNINGS, name) {
                begin(name)
                val result = load()
                received(name, result)
                reports += result.alerts
                if (result.incomplete) missedSources += name
                val national = nwsProtectiveAction
                if (result.queried && !result.incomplete && national != null && refresh == null) {
                    comparisons[name] = (comparisons[name] ?: RegionalChecks())
                        .record(result.alerts, national)
                }
            }
        }
        regional("Cal OES") { sources.california(area) }
        regional("Oregon OEM") { sources.oregon(area) }
        for (feed in LocalFeed.all) {
            if (feed.nearby(area)) regional(feed.label) { sources.localWarnings(feed, area) }
        }
        feed(GuardianKind.FIRES, "NIFC WFIGS") {
            for (point in sources.points(area)) {
                val index = reports.indexOfFirst { it.key == point.key }
                if (index < 0) reports += point
                else {
                    val mapped = reports[index] as com.jamesellette.trailmaster.core.model.GuardianFire
                    reports[index] = mapped.copy(discovered = point.discovered, fire = mapped.fire.copy(
                        acres = point.fire.acres ?: mapped.fire.acres,
                        containedPercent = point.fire.containedPercent ?: mapped.fire.containedPercent,
                    ))
                }
            }
        }
        if (GuardianKind.HOTSPOTS in settings.kinds && GuardianKind.FIRES !in settings.kinds) {
            // Hotspots are placed against the mapped fires even when fires aren't wanted themselves.
            runCatching { perimeters = sources.fires(area).second }
        }
        feed(GuardianKind.HOTSPOTS) { sources.hotspots(area, perimeters)?.let { reports += it } }
        feed(GuardianKind.AIR) { sources.air(area.center)?.let { reports += it } }
        feed(GuardianKind.FLOODS) { reports += sources.floods(area) }

        feed(GuardianKind.EARTHQUAKES, "USGS") { reports += sources.earthquakes(area) }

        // A feed that wasn't reached keeps its memory: a report it still has isn't new when it's back.
        if (!_settings.value.on) return@withLock 0
        if (refresh != null) {
            val finished = clock.instant()
            // A queued hint can outlive opt-in or its zone while the feeds are loading.
            if (!acceptsTopic(refresh.zone) || settings != _settings.value || finished.toEpochMilli() >= refresh.deadline ||
                target?.expires?.isAfter(finished) != true || target.ends?.isAfter(finished) == false
            ) return@withLock 0
        }
        val memory = readMemory()
        val (notices, after) = Guardian.decide(reports, memory, now)
        // The first check is the starting point only once every wanted feed has answered; until then a feed
        // that comes back later would announce what was already there.
        val kept = after.copy(
            started = memory.started || missed.isEmpty(),
            told = memory.told.filterKeys { k -> missedKey(k, missed) } + after.told,
        )
        writeMemory(kept)

        val text = GuardianText(context, units(), settings.radiusMiles)
        for (n in notices) post(n, text.notice(n))
        // Context never participates in alert memory, and cannot delay posting a warning.
        val readiness = try {
            sources.preparedness(area)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) { null }
        if (!_settings.value.on) return@withLock notices.size
        val items = (reports + cancellations).filter { it !is com.jamesellette.trailmaster.core.model.GuardianAir || it.category.code >= com.jamesellette.trailmaster.core.model.AqiCategory.UNHEALTHY.code }
            .map { r -> text.item(r).describe(r, area.center) }
        writeStatus(
            counted(
                GuardianInbox.merge(old, items, now.toEpochMilli()).copy(
                    checkedAt = now.toEpochMilli(),
                    lastComplete = if (missed.isEmpty() && missedSources.isEmpty()) now.toEpochMilli() else old.lastComplete,
                    latitude = place.latitude,
                    longitude = place.longitude,
                    placeAt = (where?.time ?: old.placeAt?.let(Instant::ofEpochMilli) ?: now).toEpochMilli(),
                    noPlace = false,
                    missed = missed,
                    missedSources = missedSources,
                    warningChecks = checks,
                    regionalChecks = comparisons,
                    nationalLevel = readiness?.national,
                    region = readiness?.region,
                    regionalLevel = readiness?.regional,
                ),
                now,
                before,
            ),
        )
        notices.size
    }

    private fun missedKey(key: String, missed: List<GuardianKind>): Boolean = when {
        key.startsWith("quake:") -> GuardianKind.EARTHQUAKES in missed
        key.startsWith("fire:") -> GuardianKind.FIRES in missed
        key.startsWith("spot:") -> GuardianKind.HOTSPOTS in missed
        key.startsWith("flood:") -> GuardianKind.FLOODS in missed
        key == com.jamesellette.trailmaster.core.model.GuardianAir.AIR_KEY -> GuardianKind.AIR in missed
        else -> GuardianKind.WARNINGS in missed
    }

    /** Adds this check to today's count and the data it used (the app's own traffic while it ran). */
    private fun counted(s: GuardianStatus, now: Instant, before: Long): GuardianStatus {
        val today = LocalDate.now(clock.withZone(clock.zone)).toString()
        val used = (bytes() - before).coerceAtLeast(0)
        return if (s.day == today) s.copy(checksToday = s.checksToday + 1, bytesToday = s.bytesToday + used)
        else s.copy(day = today, checksToday = 1, bytesToday = used)
    }

    private fun bytes(): Long {
        val uid = Process.myUid()
        val rx = TrafficStats.getUidRxBytes(uid)
        val tx = TrafficStats.getUidTxBytes(uid)
        return if (rx < 0 || tx < 0) 0 else rx + tx
    }

    // --- Saved settings, memory and status ---

    private fun readSettings(): GuardianSettings {
        val kinds = prefs.getStringSet(KEY_KINDS, null)?.mapNotNull { n -> GuardianKind.entries.firstOrNull { it.name == n } }?.toSet()
        return GuardianSettings(
            on = prefs.getBoolean(KEY_ON, false),
            radiusMiles = prefs.getInt(KEY_RADIUS, GuardianSettings.DEFAULT_RADIUS_MILES).takeIf { it in GuardianSettings.RADII_MILES }
                ?: GuardianSettings.DEFAULT_RADIUS_MILES,
            // Add the new kind once for upgrades. A later explicit opt-out must survive restart.
            kinds = when {
                kinds == null -> GuardianKind.entries.toSet()
                !prefs.contains("has_quake_setting") -> kinds + GuardianKind.EARTHQUAKES
                else -> kinds
            },
        )
    }

    private fun save(s: GuardianSettings) {
        prefs.edit().putBoolean("has_quake_setting", true).putBoolean(KEY_ON, s.on).putInt(KEY_RADIUS, s.radiusMiles).putStringSet(KEY_KINDS, s.kinds.map { it.name }.toSet()).apply()
        _settings.value = s
    }

    private fun readMemory(): GuardianMemory {
        val f = File(dir, MEMORY)
        val m = runCatching { json.decodeFromString<MemoryFile>(f.readText()) }.getOrNull() ?: return GuardianMemory()
        return GuardianMemory(
            m.started,
            m.told.mapKeys { (k, _) ->
                if (k.startsWith("fire:")) "fire:" + k.removePrefix("fire:").trim().removeSurrounding("{", "}").lowercase() else k
            }.mapValues { (_, t) -> GuardianTold(t.level, Instant.ofEpochMilli(t.toldAt), Instant.ofEpochMilli(t.seenAt)) },
        )
    }

    private fun writeMemory(m: GuardianMemory) {
        val file = MemoryFile(m.started, m.told.mapValues { (_, t) -> ToldEntry(t.level, t.toldAt.toEpochMilli(), t.seenAt.toEpochMilli()) })
        write(MEMORY, json.encodeToString(MemoryFile.serializer(), file))
    }

    private fun readStatus(): GuardianStatus =
        runCatching { json.decodeFromString<GuardianStatus>(File(dir, STATUS).readText()) }.getOrNull() ?: GuardianStatus()

    // A check or read can finish while the settings page switches the watch off.
    @Synchronized
    private fun writeStatus(s: GuardianStatus) {
        if (_settings.value.on) persistStatus(s)
    }

    private fun persistStatus(s: GuardianStatus) {
        write(STATUS, json.encodeToString(GuardianStatus.serializer(), s))
        _status.value = s
    }

    private fun write(name: String, text: String) {
        dir.mkdirs()
        val part = File(dir, "$name.part")
        part.writeText(text)
        if (!part.renameTo(File(dir, name))) {
            File(dir, name).delete()
            part.renameTo(File(dir, name))
        }
    }

    companion object {
        private const val TAG = "Guardian"
        private const val KEY_ON = "on"
        private const val KEY_RADIUS = "radius_miles"
        private const val KEY_KINDS = "kinds"
        private const val MEMORY = "memory.json"
        private const val STATUS = "status.json"

        /** A position this recent is used as it is; otherwise a new one is asked for. */
        private val FRESH: Duration = Duration.ofMinutes(15)
        /** How long the low-power provider gets, then GPS (with no network location, only GPS knows). */
        private const val LOW_POWER_TIMEOUT_MS = 15_000L
        private const val GPS_TIMEOUT_MS = 30_000L

        /**
         * Where you are: a recent position if the phone has one, else a new fix (the fused or network provider
         * first, GPS only if they find nothing), else the last known position however old.
         */
        internal suspend fun locate(context: Context, lastPosition: LastPosition, clock: Clock): TimedPosition? {
            val last = runCatching { lastPosition.latest() }.getOrNull()
            if (last != null && Duration.between(last.time, clock.instant()) <= FRESH) return last
            return fix(context) ?: last
        }

        private suspend fun fix(context: Context): TimedPosition? {
            val allowed = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                .any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
            if (!allowed) return null
            val manager = context.getSystemService(LocationManager::class.java) ?: return null
            val providers = runCatching { manager.getProviders(true) }.getOrDefault(emptyList())
            val lowPower = listOfNotNull(
                if (Build.VERSION.SDK_INT >= 31) LocationManager.FUSED_PROVIDER else null,
                LocationManager.NETWORK_PROVIDER,
            ).firstOrNull { it in providers }
            lowPower?.let { current(manager, it, LOW_POWER_TIMEOUT_MS) }?.let { return it }
            return if (LocationManager.GPS_PROVIDER in providers) current(manager, LocationManager.GPS_PROVIDER, GPS_TIMEOUT_MS) else null
        }

        @SuppressLint("MissingPermission") // checked by the caller
        private suspend fun current(manager: LocationManager, provider: String, timeoutMs: Long): TimedPosition? {
            val executor = Executors.newSingleThreadExecutor()
            return try {
                withContext(Dispatchers.IO) {
                    withTimeoutOrNull(timeoutMs) {
                        suspendCancellableCoroutine<Location?> { cont ->
                            @Suppress("DEPRECATION") val cancel = androidx.core.os.CancellationSignal()
                            cont.invokeOnCancellation { cancel.cancel() }
                            runCatching {
                                LocationManagerCompat.getCurrentLocation(manager, provider, cancel, executor) { loc -> if (cont.isActive) cont.resume(loc) }
                            }.onFailure { if (cont.isActive) cont.resume(null) }
                        }
                    }
                }?.let { TimedPosition(GeoPoint(it.latitude, it.longitude), Instant.ofEpochMilli(it.time), if (it.hasAccuracy()) it.accuracy else null) }
            } finally {
                executor.shutdown()
            }
        }
    }
}
