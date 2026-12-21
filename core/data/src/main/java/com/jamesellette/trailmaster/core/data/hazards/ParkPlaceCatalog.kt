/* Copyright (c) 2026 Ridgeline GPS. All rights reserved. */
package com.jamesellette.trailmaster.core.data.hazards

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.jamesellette.trailmaster.core.data.offline.TileNetwork
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.NearbyParkPlace
import com.jamesellette.trailmaster.core.model.ParkPlaces
import com.jamesellette.trailmaster.core.model.Poi
import com.jamesellette.trailmaster.core.model.PoiCategory
import com.jamesellette.trailmaster.core.model.distanceMeters
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/**
 * Session SP2. National park visitor centers and campgrounds for the whole country, on the phone so they
 * work in flight mode. Read like the Recreation.gov catalog (R1); no location leaves the device.
 */
@Singleton
class ParkPlaceCatalog @Inject constructor(
    @ApplicationContext context: Context,
    network: TileNetwork,
) {
    private val catalog = CatalogFile(context, network, "nps-v1", "nps-v1.bin", "nps/places-v1.db.gz") { db ->
        query(db, "1 LIMIT 1", emptyArray()).isNotEmpty()
    }

    private fun read(where: String, args: Array<String>): List<Poi> =
        catalog.read(emptyList()) { db -> query(db, where, args) }

    /** Visitor centers and/or campgrounds in [box]. */
    fun inArea(box: BoundingBox, categories: Set<PoiCategory>) = catalog.revision.map {
        val kinds = buildList {
            if (PoiCategory.NPS_VISITOR_CENTER in categories) add("v")
            if (PoiCategory.NPS_CAMPGROUND in categories) add("c")
        }
        if (kinds.isEmpty()) emptyList() else read(
            "lat BETWEEN ? AND ? AND lon BETWEEN ? AND ? AND substr(id,1,1) IN (${kinds.joinToString { "'$it'" }}) LIMIT 2000",
            arrayOf(box.south, box.north, box.west, box.east).map { it.toString() }.toTypedArray(),
        )
    }.flowOn(Dispatchers.IO)

    fun place(id: String) = catalog.revision.map {
        read("id = ?", arrayOf(id.removePrefix(ParkPlaces.PREFIX))).firstOrNull()
    }.flowOn(Dispatchers.IO)

    /** Park places within [km] of a trail's start, nearest first. */
    fun nearby(start: GeoPoint, km: Double = 10.0) = catalog.revision.map {
        val dLat = km / 111.0
        val dLon = km / (111.0 * kotlin.math.cos(Math.toRadians(start.latitude)).coerceAtLeast(0.1))
        read("lat BETWEEN ? AND ? AND lon BETWEEN ? AND ?",
            arrayOf(start.latitude - dLat, start.latitude + dLat, start.longitude - dLon, start.longitude + dLon)
                .map { it.toString() }.toTypedArray())
            .map { NearbyParkPlace(it, distanceMeters(start, it.point) / 1000) }
            .filter { it.distanceKm <= km }
            .sortedBy { it.distanceKm }
    }.flowOn(Dispatchers.IO)

    internal companion object {
        private val COLUMNS = listOf(
            "park", "park_name", "url", "phone", "hours", "closures", "season", "reservable", "first_come",
            "fees", "water", "toilets", "showers", "lockers", "cell", "booking", "ridb",
        )

        fun query(db: SQLiteDatabase, where: String, args: Array<String>): List<Poi> {
            val collected = db.rawQuery("SELECT value FROM meta WHERE key = 'collected'", null).use {
                if (it.moveToFirst()) it.getString(0) else ""
            }
            val sql = "SELECT id,lat,lon,name,${COLUMNS.joinToString(",")} FROM places WHERE $where"
            return db.rawQuery(sql, args).use { c ->
                buildList {
                    while (c.moveToNext()) {
                        val key = c.getString(0)
                        val details = buildMap {
                            COLUMNS.forEachIndexed { i, column ->
                                c.getString(4 + i)?.takeIf { it.isNotBlank() }?.let { put(column, it) }
                            }
                            if (collected.isNotBlank()) put("collected", collected)
                        }
                        val category = if (key.startsWith("v")) PoiCategory.NPS_VISITOR_CENTER else PoiCategory.NPS_CAMPGROUND
                        add(Poi(ParkPlaces.PREFIX + key, c.getString(3), category, GeoPoint(c.getDouble(1), c.getDouble(2)),
                            description = details["season"].orEmpty(), updatedAt = Instant.EPOCH, details = details))
                    }
                }
            }
        }
    }
}
