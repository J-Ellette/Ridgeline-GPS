/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data

import com.jamesellette.trailmaster.core.data.trails.TrailAutoDownload
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.LongDistanceFile
import com.jamesellette.trailmaster.core.model.TrailRegionFile
import org.junit.Assert.assertEquals
import org.junit.Test

class TrailAutoDownloadTest {
    private fun file(code: String, bounds: BoundingBox) =
        TrailRegionFile(code, code, "2026-12-01", "trails/2026-12-01/$code.ndjson.gz", 1000, "x", 10, bounds)

    // Rough state boxes: Oklahoma's panhandle reaches north to Kansas's southern edge.
    private val kansas = file("KS", BoundingBox(36.99, -102.05, 40.0, -94.59))
    private val oklahoma = file("OK", BoundingBox(33.62, -103.0, 37.0, -94.43))
    private val missouri = file("MO", BoundingBox(35.99, -95.77, 40.61, -89.1))
    private val routes = file(LongDistanceFile.CODE, BoundingBox(24.0, -125.0, 49.0, -66.0))
    private val all = listOf(kansas, oklahoma, missouri, routes)

    @Test
    fun theStateUnderTheMapCentre() {
        assertEquals(listOf("KS"), TrailAutoDownload.statesAt(all, GeoPoint(38.5, -98.0)).map { it.code })
        assertEquals(listOf("OK"), TrailAutoDownload.statesAt(all, GeoPoint(35.5, -97.5)).map { it.code })
    }

    @Test
    fun nearABorderTheSmallerBoxComesFirst() {
        // Kansas City: inside both Kansas's and Missouri's boxes.
        assertEquals(listOf("KS", "MO"), TrailAutoDownload.statesAt(all, GeoPoint(39.1, -94.6)).map { it.code })
    }

    @Test
    fun neverTheLongDistanceRoutesOrNowhere() {
        assertEquals(emptyList<String>(), TrailAutoDownload.statesAt(all, GeoPoint(45.0, -110.0)).map { it.code })
    }
}
