/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.repository

import com.jamesellette.trailmaster.core.database.asEntity
import com.jamesellette.trailmaster.core.database.asModel
import com.jamesellette.trailmaster.core.database.dao.LongDistanceDao
import com.jamesellette.trailmaster.core.database.entity.LongDistanceRouteEntity
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.LongDistanceRoute
import com.jamesellette.trailmaster.core.model.LongDistanceSummary
import com.jamesellette.trailmaster.core.model.StagePlan
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/** Long-distance routes from the routes file (Offline tab), and the user's stage plan for each. */
interface LongDistanceRepository {
    fun observeRoutes(): Flow<List<LongDistanceSummary>>
    fun observeRoute(id: String): Flow<LongDistanceRoute?>

    /** The routes [trailId] is a section of (e.g. "PCT - California Section A" is part of the PCT). */
    fun observeRoutesWithSection(trailId: String): Flow<List<LongDistanceSummary>>

    /** Routes whose name (or official name) has every word of [text]; blank text finds nothing. */
    fun search(text: String): Flow<List<LongDistanceSummary>>

    /** The user's stages and direction; the route's sections, northbound, until they change it. */
    fun observePlan(routeId: String): Flow<StagePlan>
    suspend fun savePlan(routeId: String, plan: StagePlan)
}

internal class RoomLongDistanceRepository @Inject constructor(private val dao: LongDistanceDao) : LongDistanceRepository {
    override fun observeRoutes() = dao.observeRoutes().map { list -> list.map { it.summary() } }

    // Decoding a 2,650-mile route's lines and profile is real work: off the main thread.
    override fun observeRoute(id: String) = dao.observeRoute(id).map { it?.asModel() }.flowOn(Dispatchers.Default)

    override fun observeRoutesWithSection(trailId: String) = dao.observeRoutesWithSection(trailId).map { list -> list.map { it.summary() } }

    override fun search(text: String): Flow<List<LongDistanceSummary>> {
        val words = text.trim().split(Regex("""\s+""")).filter { it.length >= 2 }.map { it.replace("%", "").replace("_", "") }.take(4)
        if (words.isEmpty()) return flowOf(emptyList())
        return dao.search(words).map { list -> list.map { it.summary() } }
    }

    override fun observePlan(routeId: String) = dao.observePlan(routeId).map { it?.asModel() ?: StagePlan() }

    override suspend fun savePlan(routeId: String, plan: StagePlan) = dao.savePlan(plan.asEntity(routeId))

    private fun LongDistanceRouteEntity.summary() = LongDistanceSummary(
        id, name, officialName, lengthMeters, BoundingBox(south, west, north, east),
        hasTrailMiles = com.jamesellette.trailmaster.core.database.LongDistanceExtras.miles(extras)?.approximate == false,
    )
}
