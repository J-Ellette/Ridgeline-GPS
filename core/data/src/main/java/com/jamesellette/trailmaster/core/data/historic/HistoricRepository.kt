/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.historic

import android.content.Context
import com.jamesellette.trailmaster.core.data.repository.RouteRepository
import com.jamesellette.trailmaster.core.data.routing.LegOutcome
import com.jamesellette.trailmaster.core.data.routing.RoutePlanner
import com.jamesellette.trailmaster.core.data.routing.RoutingData
import com.jamesellette.trailmaster.core.model.Confidence
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.HistoricCategory
import com.jamesellette.trailmaster.core.model.HistoricJourney
import com.jamesellette.trailmaster.core.model.HistoricSection
import com.jamesellette.trailmaster.core.model.HistoricSegment
import com.jamesellette.trailmaster.core.model.PlannedLeg
import com.jamesellette.trailmaster.core.model.Route
import com.jamesellette.trailmaster.core.model.RoutingMode
import com.jamesellette.trailmaster.core.model.StoryStop
import com.jamesellette.trailmaster.core.model.WalkPoint
import com.jamesellette.trailmaster.core.model.WalkToday
import com.jamesellette.trailmaster.core.model.Waypoint
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Reads the journeys file that `tools/historic/build.py` writes (Session 23C). It ships inside the app,
 * so the journeys work offline from the first launch.
 */
object HistoricFileReader {
    const val VERSION = 1

    /** The journeys in [text]; unknown categories are skipped, so a newer file still reads. */
    fun read(text: String): List<HistoricJourney> {
        val root = Json.parseToJsonElement(text).jsonObject
        val version = root["version"]?.jsonPrimitive?.int ?: 0
        if (version > VERSION) throw IOException("Historic journeys file version $version is newer than this app reads ($VERSION)")
        return root["journeys"]?.jsonArray.orEmpty().map { journey(it.jsonObject) }
    }

    private fun journey(o: JsonObject): HistoricJourney = HistoricJourney(
        id = o.str("id"),
        title = o.str("title"),
        author = o.str("author"),
        book = o.str("book"),
        published = o.getValue("published").jsonPrimitive.int,
        edition = o.str("edition"),
        publicDomain = o.str("publicDomain"),
        url = o.str("url"),
        travelled = o.str("travelled"),
        year = o.getValue("year").jsonPrimitive.int,
        method = o.str("method"),
        categories = o["categories"]?.jsonArray.orEmpty().mapNotNull { c ->
            HistoricCategory.entries.firstOrNull { it.name == c.jsonPrimitive.content }
        },
        summary = o.str("summary"),
        context = o.str("context"),
        lengthMeters = o.getValue("lengthMeters").jsonPrimitive.double,
        stops = o["stops"]?.jsonArray.orEmpty().map { s ->
            val stop = s.jsonObject
            StoryStop(
                id = stop.str("id"),
                name = stop.str("name"),
                date = stop.str("date"),
                point = stop["at"]?.jsonArray?.let(::point),
                placed = stop.str("placed"),
                chapter = stop.str("chapter"),
                passage = stop.str("passage"),
            )
        },
        segments = o["segments"]?.jsonArray.orEmpty().map { s ->
            val seg = s.jsonObject
            HistoricSegment(
                fromStop = seg.str("from"),
                toStop = seg.str("to"),
                confidence = Confidence.of(seg.str("tier")),
                why = seg.str("why"),
                line = seg.getValue("line").jsonArray.map { point(it.jsonArray) },
            )
        },
        sections = o["sections"]?.jsonArray.orEmpty().map { s ->
            val sec = s.jsonObject
            HistoricSection(sec.str("name"), sec.str("from"), sec.str("to"))
        },
        walkToday = walk(o.getValue("walkToday").jsonObject),
    )

    private fun walk(o: JsonObject) = WalkToday(
        o.str("name"),
        o.str("note"),
        o.str("differs"),
        o["points"]?.jsonArray.orEmpty().map { p ->
            val wp = p.jsonObject
            WalkPoint(wp.str("name"), point(wp.getValue("at").jsonArray), wp["stop"]?.jsonPrimitive?.contentOrNull)
        },
    )

    private fun point(a: JsonArray) = GeoPoint(a[0].jsonPrimitive.double, a[1].jsonPrimitive.double)

    private fun JsonObject.str(key: String): String = this[key]?.jsonPrimitive?.contentOrNull.orEmpty()
}

/** The Historical Hikes journeys (Session 23C), read once from the app's assets. */
@Singleton
class HistoricRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val planner: RoutePlanner,
    private val routingData: RoutingData,
    private val routes: RouteRepository,
    private val clock: Clock,
) {
    private val lock = Mutex()
    private var cached: List<HistoricJourney>? = null

    suspend fun journeys(): List<HistoricJourney> = lock.withLock {
        cached ?: withContext(Dispatchers.IO) {
            context.assets.open(ASSET).bufferedReader().use { HistoricFileReader.read(it.readText()) }
        }.also { cached = it }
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
