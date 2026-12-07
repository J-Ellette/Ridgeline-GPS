/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data

import com.jamesellette.trailmaster.core.data.trails.TrailUpdateWorker
import com.jamesellette.trailmaster.core.database.entity.TrailRegionEntity
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.TrailManifest
import com.jamesellette.trailmaster.core.model.TrailRegionFile
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

/** Session 22B: which downloaded states the daily update fetches again. */
class TrailUpdateTest {
    private fun file(code: String, version: String) =
        TrailRegionFile(code, code, version, "trails/$version/$code.ndjson.gz", 1000, "x", 10, BoundingBox(0.0, 0.0, 1.0, 1.0))

    private fun installed(code: String, version: String) = TrailRegionEntity(code, code, version, 10, 1000, Instant.EPOCH)

    @Test
    fun `only states on the phone with a newer file`() {
        val manifest = TrailManifest("2026-12-05c", listOf(file("OK", "2026-12-05c"), file("CO", "2026-12-05c"), file("UT", "2026-12-05c")))
        val phone = listOf(installed("OK", "2026-12-01"), installed("CO", "2026-12-05c"), installed("XX", "2026-12-01"))
        // OK is behind; CO is current; UT isn't on the phone; XX is no longer on the host.
        assertEquals(listOf("OK"), TrailUpdateWorker.outdated(manifest, phone))
    }
}
