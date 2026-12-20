/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.trails

import com.jamesellette.trailmaster.core.database.dao.TrailRegionDao
import com.jamesellette.trailmaster.core.model.LandManager
import com.jamesellette.trailmaster.core.model.StateParkAgency
import com.jamesellette.trailmaster.core.model.StateParks
import com.jamesellette.trailmaster.core.model.Trail
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The state park agency for a trail on state park land (Session SP1), all on the phone: the state comes from the
 * trail files it was installed from, and the list ships in the app.
 */
@Singleton
class StateParkLookup @Inject constructor(
    private val regions: TrailRegionDao,
    private val files: TrailFiles,
) {
    suspend fun forTrail(trail: Trail): StateParkAgency? {
        if (trail.landManager != LandManager.STATE_PARK) return null
        // Long-distance files are regions too; only states have park agencies.
        val states = regions.regionsOf(trail.id).filter { it in StateParks.all }
        val state = when (states.size) {
            0 -> null
            1 -> states.single()
            else -> {
                val areas = files.local()?.regions.orEmpty().filter { it.code in states }.map { it.code to it.bounds }
                StateParks.stateOf(trail.start, areas)
            }
        }
        return StateParks.forTrail(trail, state)
    }
}
