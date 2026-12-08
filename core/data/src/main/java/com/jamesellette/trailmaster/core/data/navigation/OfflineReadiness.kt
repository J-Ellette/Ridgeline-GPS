/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.navigation

import com.jamesellette.trailmaster.core.data.repository.EntitlementRepository
import com.jamesellette.trailmaster.core.data.repository.OfflineRegionRepository
import com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository
import com.jamesellette.trailmaster.core.data.routing.RoutingData
import com.jamesellette.trailmaster.core.data.trails.TrailFiles
import com.jamesellette.trailmaster.core.data.weather.WeatherRepository
import com.jamesellette.trailmaster.core.database.dao.TrailRegionDao
import com.jamesellette.trailmaster.core.model.AlertsStatus
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.DownloadStatus
import com.jamesellette.trailmaster.core.model.Feed
import com.jamesellette.trailmaster.core.model.Freshness
import com.jamesellette.trailmaster.core.model.FreshnessLevel
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.LineCoverage
import com.jamesellette.trailmaster.core.model.LineGap
import com.jamesellette.trailmaster.core.model.MapLayers
import com.jamesellette.trailmaster.core.model.OfflineArea
import com.jamesellette.trailmaster.core.model.OfflineRegionSpec
import com.jamesellette.trailmaster.core.model.Readiness
import com.jamesellette.trailmaster.core.model.ReadinessItem
import com.jamesellette.trailmaster.core.model.ReadinessKind
import com.jamesellette.trailmaster.core.model.ReadinessStatus
import com.jamesellette.trailmaster.core.model.RegionCoverage
import com.jamesellette.trailmaster.core.model.RoutingTiles
import com.jamesellette.trailmaster.core.model.WeatherReport
import com.jamesellette.trailmaster.core.model.isLongDistance
import java.time.Clock
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.withContext

/**
 * The offline readiness check (Session 20B): before setting off on a route or trail, and whenever a route is
 * edited, whether its corridor has downloaded maps, elevation, routing data and POIs, and the stretches
 * that haven't, with one tap to download them. Since Session 21A, whether a forecast and alerts are saved
 * and how old they are; closures show as not applicable until Session 23. A missing download is a warning,
 * never a blocker.
 */
@Singleton
class OfflineReadiness @Inject constructor(
    private val regions: OfflineRegionRepository,
    private val routing: RoutingData,
    private val trailRegions: TrailRegionDao,
    private val trailFiles: TrailFiles,
    private val preferences: UserPreferencesRepository,
    private val entitlements: EntitlementRepository,
    private val weather: WeatherRepository,
    private val clock: Clock,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val fetchingManifest = java.util.concurrent.atomic.AtomicBoolean(false)

    /** The check for [line], again whenever downloads finish or start (so a tap on "download" shows). */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observe(line: List<GeoPoint>): Flow<Readiness> =
        combine(regions.observeRegions(), routing.installed, trailRegions.observeAll(), weather.changes, trailFiles.manifest) { _, _, _, _, _ -> Unit }
            .mapLatest { check(line) }

    suspend fun check(line: List<GeoPoint>): Readiness = withContext(Dispatchers.Default) {
        if (line.size < 2) return@withContext Readiness(emptyList())
        val all = regions.observeRegions().first()
        val complete = all.filter { it.status == DownloadStatus.COMPLETE }
        val box = BoundingBox.of(line)
        val downloading = all.count { r ->
            (r.status == DownloadStatus.QUEUED || r.status == DownloadStatus.DOWNLOADING) && box != null && r.bounds.intersects(box)
        }
        val maps = complete.filter { RegionCoverage.hasMaps(it) }
        val elevation = complete.filter { RegionCoverage.hasElevation(it) }
        val installed = trailRegions.observeAll().first().map { it.code }.toSet()
        // The saved copy of the trail list is enough to know the states' outlines: no signal needed, and
        // never wait on the network here (Session 23C1: with weak signal the card spun for minutes). With
        // no saved copy yet, fetch it in the background; the check runs again when it arrives.
        val manifest = trailFiles.local()
        if (manifest == null && fetchingManifest.compareAndSet(false, true)) {
            scope.launch { try { runCatching { trailFiles.refresh() } } finally { fetchingManifest.set(false) } }
        }
        val states = manifest?.regions.orEmpty().filter { !it.isLongDistance && it.code in installed }.map { it.bounds }
        val routingTiles = HashMap<String, Boolean>()
        val report = weather.cached(line.first())
        Readiness(
            listOf(
                item(ReadinessKind.MAPS, line) { p -> maps.any { RegionCoverage.covers(it, p) } },
                item(ReadinessKind.ELEVATION, line) { p -> elevation.any { RegionCoverage.covers(it, p) } },
                item(ReadinessKind.ROUTING, line) { p ->
                    val tile = RoutingTiles.nameAt(p)
                    routingTiles.getOrPut(tile) { routing.missing(setOf(tile)).isEmpty() }
                },
                item(ReadinessKind.POIS, line) { p -> states.any { p in it } },
                weatherItem(report, clock.instant()),
                // Session 23 brings these; until then it's not applicable, never green.
                ReadinessItem(ReadinessKind.CLOSURES, ReadinessStatus.NOT_APPLICABLE),
            ),
            downloading = downloading,
        )
    }

    /**
     * Downloads what [readiness] found missing along [name]'s line: a corridor download for each uncovered
     * stretch, in the layers the map is showing (or the topo map), with elevation. Each brings the routing
     * data and the states' trails and POIs it touches, as every map download does (Sessions 13 and 15).
     * Returns how many downloads were started.
     */
    suspend fun downloadMissing(name: String, readiness: Readiness, wifiOnly: Boolean = false, line: List<GeoPoint> = emptyList()): Int {
        // The forecast and alerts first: a quick fetch, saved with its time.
        val weatherStarted = if (readiness[ReadinessKind.WEATHER]?.status != ReadinessStatus.READY && line.size >= 2) {
            runCatching { weather.refresh(line) }.getOrNull() == WeatherRepository.Outcome.UPDATED
        } else {
            false
        }
        val gaps = readiness.gaps.filter { it.points.size >= 2 }
        if (gaps.isEmpty()) return if (weatherStarted) 1 else 0
        val tier = entitlements.tier.value
        val shown = preferences.preferences.first().mapLayers.layers
            .filter { it.offlineAllowed && it.bands.isNotEmpty() && it.availableTo(tier) && !MapLayers.drawnOnPhone(it) && !it.isUserMap }
            .map { MapLayers.downloadedAs(it.id) }
            .toSet()
        val layers = shown.ifEmpty { setOf(MapLayers.TOPO.id) }
        var started = 0
        gaps.forEachIndexed { i, gap ->
            val spec = OfflineRegionSpec(
                name = if (gaps.size == 1) name else "$name (${i + 1}/${gaps.size})",
                area = OfflineArea.Corridor(padded(gap)),
                layerIds = layers,
                includeElevation = true,
                minZoom = MIN_ZOOM,
                maxZoom = OfflineRegionSpec.MAX_OFFLINE_ZOOM,
            )
            runCatching { regions.startDownload(spec, wifiOnly) }.onSuccess { started++ }
        }
        return started + if (weatherStarted) 1 else 0
    }

    private fun item(kind: ReadinessKind, line: List<GeoPoint>, covered: (GeoPoint) -> Boolean): ReadinessItem {
        val (share, gaps) = LineCoverage.check(line, covered)
        val status = when {
            gaps.isEmpty() -> ReadinessStatus.READY
            share <= 0.0 -> ReadinessStatus.MISSING
            else -> ReadinessStatus.PARTIAL
        }
        return ReadinessItem(kind, status, share, gaps)
    }

    /**
     * Weather is ready when the forecast is fresh (under 3 hours) and the alerts were checked recently enough
     * to say; aging (under a day) is partly ready; older, or never fetched, is missing. Its age is shown.
     */
    private fun weatherItem(report: WeatherReport?, now: Instant): ReadinessItem {
        val fetched = report?.forecastFetchedAt
        val forecast = Freshness.of(Feed.FORECAST, fetched, now).level
        val alertsKnown = report != null && report.alertsStatus(now) !is AlertsStatus.Unavailable
        val status = when {
            forecast == FreshnessLevel.FRESH && alertsKnown -> ReadinessStatus.READY
            forecast == FreshnessLevel.FRESH || forecast == FreshnessLevel.AGING -> ReadinessStatus.PARTIAL
            else -> ReadinessStatus.MISSING
        }
        return ReadinessItem(ReadinessKind.WEATHER, status, if (status == ReadinessStatus.READY) 1.0 else 0.0, fetchedAt = fetched)
    }

    /** A gap that's one sample long is still a line for a corridor. */
    private fun padded(gap: LineGap): List<GeoPoint> = gap.points.distinct().let { if (it.size >= 2) it else gap.points }

    private companion object {
        /** As the download screen's default. */
        const val MIN_ZOOM = 10
    }
}
