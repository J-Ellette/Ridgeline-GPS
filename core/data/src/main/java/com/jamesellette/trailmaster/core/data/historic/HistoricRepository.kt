/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.historic

import android.content.Context
import com.jamesellette.trailmaster.core.data.BuildConfig
import com.jamesellette.trailmaster.core.data.offline.TileNetwork
import com.jamesellette.trailmaster.core.data.repository.RouteRepository
import com.jamesellette.trailmaster.core.data.routing.LegOutcome
import com.jamesellette.trailmaster.core.data.routing.RoutePlanner
import com.jamesellette.trailmaster.core.data.routing.RoutingData
import com.jamesellette.trailmaster.core.model.HistoricJourney
import com.jamesellette.trailmaster.core.model.PlannedLeg
import com.jamesellette.trailmaster.core.model.Route
import com.jamesellette.trailmaster.core.model.RoutingMode
import com.jamesellette.trailmaster.core.model.StoryStop
import com.jamesellette.trailmaster.core.model.WalkPoint
import com.jamesellette.trailmaster.core.model.Waypoint
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch

/**
 * The Historical Hikes journeys (Session 23C): the app's own copy, or a newer one from our map host
 * (Session W6, [JourneyFiles]).
 */
@Singleton
class HistoricRepository @Inject constructor(
    @ApplicationContext context: Context,
    private val planner: RoutePlanner,
    private val routingData: RoutingData,
    private val routes: RouteRepository,
    private val clock: Clock,
    network: TileNetwork,
) {
    private val files = JourneyFiles(
        dir = File(context.filesDir, "historic"),
        shipped = { context.assets.open(ASSET) },
        baseUrl = BuildConfig.MAP_BASE_URL,
        http = network.downloadClient,
    )

    /** The journeys on the phone now. */
    suspend fun journeys(): List<HistoricJourney> = files.load().journeys

    /** The journeys on the phone at once, then newer ones if the host has them. */
    fun observeJourneys(): Flow<List<HistoricJourney>> = channelFlow {
        files.load()
        launch { files.refresh() }
        files.journeys.collect { send(it) }
    }

    suspend fun journey(id: String): HistoricJourney? = journeys().firstOrNull { it.id == id }

    /** What making a "walk it today" route needs or did. */
    sealed interface WalkResult {
        /** Saved as a route with this id; [straightLegs] legs had no path and were drawn straight. */
        data class Saved(val routeId: Long, val straightLegs: Int) : WalkResult

        /** The routing data for the area isn't on the phone: download [tiles] and try again. */
        data class NeedsData(val tiles: Set<String>) : WalkResult
    }

    /**
     * Routes the journey's "walk it today" points along today's trails and roads (Session 15's routing on
     * the phone) and saves it as one of the user's routes, named after the journey, with each point a named
     * waypoint, so following it shows the story's stops as Next.
     */
    suspend fun makeWalkRoute(journey: HistoricJourney): WalkResult {
        val walk = journey.walkToday
        val pts = walk.points
        val tiles = pts.zipWithNext { a, b -> planner.tilesFor(a.point, b.point) }.flatten().toSet()
        val missing = routingData.missing(tiles)
        if (missing.isNotEmpty()) return WalkResult.NeedsData(missing)
        var straight = 0
        val legs = pts.zipWithNext { a, b ->
            when (val outcome = planner.route(a.point, b.point, RoutingMode.SNAP_TO_TRAILS)) {
                is LegOutcome.Routed -> outcome.leg
                else -> {
                    straight++
                    PlannedLeg.straight(a.point, b.point, RoutingMode.SNAP_TO_TRAILS)
                }
            }
        }
        val line = legs.flatMapIndexed { i, leg -> if (i == 0) leg.points else leg.points.drop(1) }
        val now = clock.instant()
        val id = routes.save(
            Route(
                name = walk.name,
                routingMode = RoutingMode.SNAP_TO_TRAILS,
                geometry = line,
                distanceMeters = legs.sumOf { it.lengthMeters },
                waypoints = pts.mapIndexed { i, p ->
                    // Session 23G: a story stop keeps which one it is, so following can read its passage.
                    Waypoint(order = i, point = p.point, name = waypointName(journey, p), poiId = p.stopId?.let { storyId(journey.id, it) }, leg = legs.getOrNull(i - 1))
                },
                createdAt = now,
                updatedAt = now,
            ),
        )
        return WalkResult.Saved(id, straight)
    }

    /**
     * The story stop a "walk it today" route's waypoint stands for (Session 23G), for its passage while
     * following. Found by the ID the waypoint keeps, or for a route made before that, by the route's and the
     * waypoint's names.
     */
    suspend fun storyStop(routeName: String, waypoint: Waypoint): StoryStop? {
        val id = waypoint.poiId
        if (id != null && id.startsWith(STORY_PREFIX)) {
            val (journeyId, stopId) = id.removePrefix(STORY_PREFIX).split(':', limit = 2).takeIf { it.size == 2 } ?: return null
            return journey(journeyId)?.stop(stopId)
        }
        val name = waypoint.name ?: return null
        if (!name.contains(" · ")) return null
        val journey = journeys().firstOrNull { it.walkToday.name == routeName } ?: return null
        return journey.walkToday.points.firstOrNull { p -> p.stopId != null && waypointName(journey, p) == name }?.stopId?.let(journey::stop)
    }

    /** Downloads the routing data a walk needs. */
    suspend fun downloadRouting(tiles: Set<String>) = routingData.download(tiles)

    /** A waypoint's name: a story stop's date and name ("Sept. 7, 1869 · Cathedral Peak"), else the point's own. */
    private fun waypointName(journey: HistoricJourney, p: WalkPoint): String =
        p.stopId?.let(journey::stop)?.let { "${it.date} · ${p.name}" } ?: p.name

    companion object {
        private const val ASSET = "historic/journeys.json"

        /** A waypoint's `poiId` for a story stop: "historic:<journey>:<stop>". */
        const val STORY_PREFIX = "historic:"

        fun storyId(journeyId: String, stopId: String) = "$STORY_PREFIX$journeyId:$stopId"
    }
}
