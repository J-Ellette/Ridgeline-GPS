/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.routing

import btools.router.WayTags
import com.jamesellette.trailmaster.core.model.WayFlags
import btools.router.OsmNodeNamed
import btools.router.RoutingContext
import btools.router.RoutingEngine
import btools.router.TurnHints
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.LegFlag
import com.jamesellette.trailmaster.core.model.RawJunction
import com.jamesellette.trailmaster.core.model.LegSource
import com.jamesellette.trailmaster.core.model.PlannedLeg
import com.jamesellette.trailmaster.core.model.RoutingMode
import com.jamesellette.trailmaster.core.model.RoutingTiles
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A stretch of a followed line routed on the network (Session 20B): its line, junctions and way hazards. */
data class RoutedStretch(val points: List<GeoPoint>, val junctions: List<RawJunction>, val flags: List<LegFlag>)

/** What came of routing one leg. */
sealed interface LegOutcome {
    data class Routed(val leg: PlannedLeg) : LegOutcome

    /** The routing data for these tiles isn't on the phone. */
    data class NeedsData(val tiles: Set<String>) : LegOutcome

    /** No way joins the points (e.g. a point far from any path), with BRouter's reason. */
    data class NoPath(val reason: String) : LegOutcome
}

/**
 * Routes legs on the phone with BRouter (Session 15). Trails mode follows paths and avoids roads where
 * it can; roads-and-tracks mode takes the hiking profile as it is (roads, tracks and paths alike);
 * straight-line legs need no router.
 */
@Singleton
class RoutePlanner @Inject constructor(private val data: RoutingData) {
    /** BRouter isn't built for parallel searches in one process: one leg at a time. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val routerThread = Dispatchers.IO.limitedParallelism(1)

    fun tilesFor(from: GeoPoint, to: GeoPoint): Set<String> = RoutingTiles.forLeg(from, to)

    suspend fun route(from: GeoPoint, to: GeoPoint, mode: RoutingMode): LegOutcome {
        if (mode == RoutingMode.STRAIGHT_LINE) return LegOutcome.Routed(PlannedLeg.straight(from, to, mode))
        val missing = data.missing(tilesFor(from, to))
        if (missing.isNotEmpty()) return LegOutcome.NeedsData(missing)
        return withContext(routerThread) { runBRouter(from, to, mode) }
    }

    /**
     * Routes the stretch [from]–[to] of a line being followed, with BRouter's turn instructions (Session
     * 20B): null when the routing data isn't here or no path joins them. Offline, from the downloaded tiles.
     * [vias], points of the drawn line between the ends, hold the router to it rather than a shortcut.
     */
    suspend fun routeStretch(from: GeoPoint, to: GeoPoint, mode: RoutingMode, vias: List<GeoPoint> = emptyList()): RoutedStretch? {
        if (mode == RoutingMode.STRAIGHT_LINE) return null
        if (data.missing(tilesFor(from, to)).isNotEmpty()) return null
        return withContext(routerThread) {
            val track = runEngine(listOf(from) + vias + to, mode, turns = true) ?: return@withContext null
            val points = pointsOf(track)
            val flags = runCatching { WayFlags.runs(WayTags.of(track).toList()) }.getOrDefault(emptyList())
            val junctions = runCatching {
                TurnHints.of(track).map { h -> RawJunction(h.indexInTrack, h.command, h.chosenTags, h.alternativeTags.zip(h.alternativeAngles)) }
            }.getOrDefault(emptyList())
            RoutedStretch(points, junctions, flags)
        }
    }

    /** Whether routing tiles for the stretch [from]–[to] are on the phone. */
    fun hasDataFor(from: GeoPoint, to: GeoPoint): Boolean = data.missing(tilesFor(from, to)).isEmpty()

    private fun runBRouter(from: GeoPoint, to: GeoPoint, mode: RoutingMode): LegOutcome = try {
        val track = runEngine(listOf(from, to), mode, turns = false)
        if (track == null) {
            LegOutcome.NoPath(lastError ?: "No route found")
        } else {
            // The ways' tags, for the difficult-section warnings (Session 16B).
            val flags = runCatching { WayFlags.runs(WayTags.of(track).toList()) }.getOrDefault(emptyList())
            LegOutcome.Routed(PlannedLeg(mode, pointsOf(track), LegSource.ROUTED, flags))
        }
    } catch (e: RuntimeException) {
        LegOutcome.NoPath(e.message ?: "Routing failed")
    }

    /** Only touched on [routerThread]. */
    private var lastError: String? = null

    /** BRouter's track through [points] in order, or null (its reason in [lastError]). Runs on [routerThread]. */
    private fun runEngine(points: List<GeoPoint>, mode: RoutingMode, turns: Boolean): btools.router.OsmTrack? {
        val rc = RoutingContext()
        rc.localFunction = data.profileFile.path
        rc.keyValues = HashMap(PARAMS.getValue(mode))
        // Any mode but "auto" (1) keeps the profile from choosing: 2 is Locus-style, which only affects beelines.
        if (turns) rc.turnInstructionMode = 2
        val waypoints = points.mapIndexed { i, p -> node(if (i == 0) "from" else if (i == points.lastIndex) "to" else "via$i", p) }
        val engine = RoutingEngine(null, null, data.segmentDir, waypoints, rc)
        engine.quite = true
        return try {
            engine.doRun(MAX_RUNNING_MS)
            lastError = engine.errorMessage
            engine.foundTrack?.takeIf { it.nodes.size >= 2 }
        } catch (e: RuntimeException) {
            lastError = e.message
            null
        }
    }

    /** BRouter's integer coordinates are microdegrees offset to be positive; elevations are metres. */
    private fun pointsOf(track: btools.router.OsmTrack): List<GeoPoint> = track.nodes.map { n ->
        GeoPoint(n.iLat / 1e6 - 90.0, n.iLon / 1e6 - 180.0, n.elev.takeIf { !it.isNaN() && it > -1000 })
    }

    private fun node(name: String, p: GeoPoint) = OsmNodeNamed().apply {
        this.name = name
        ilon = ((p.longitude + 180.0) * 1e6 + 0.5).toInt()
        ilat = ((p.latitude + 90.0) * 1e6 + 0.5).toInt()
    }

    private companion object {
        const val MAX_RUNNING_MS = 30_000L

        /** Overrides of the hiking-mountain profile's settings. */
        val PARAMS = mapOf(
            // Strongly prefer paths and marked hiking routes over roads; allow paths up to SAC T5.
            RoutingMode.SNAP_TO_TRAILS to mapOf("path_preference" to "20.0", "hiking_routes_preference" to "0.5", "SAC_scale_limit" to "5"),
            // The profile as it is: roads and tracks are fine.
            RoutingMode.SNAP_TO_ROADS to mapOf("SAC_scale_limit" to "3"),
            RoutingMode.STRAIGHT_LINE to emptyMap(),
        )
    }
}
