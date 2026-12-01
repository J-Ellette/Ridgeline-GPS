/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

/** One state's trail file on our host, as the trail manifest lists it. */
data class TrailRegionFile(
    /** Census state code, e.g. "CO". */
    val code: String,
    val name: String,
    val version: String,
    /** Path on the host, e.g. "trails/2026-12-01/CO.ndjson.gz". */
    val path: String,
    val bytes: Long,
    val sha256: String,
    val trailCount: Int,
    val bounds: BoundingBox,
)

data class TrailManifest(
    val version: String,
    val regions: List<TrailRegionFile>,
)

enum class TrailRegionState { AVAILABLE, QUEUED, DOWNLOADING, INSTALLED, FAILED }

/** A state's trails as the app sees them: on the host, on the phone, or both. */
data class TrailRegion(
    val code: String,
    val name: String,
    /** Download size of the latest file (0 if the host's list isn't known). */
    val sizeBytes: Long,
    val trailCount: Int,
    val installedVersion: String?,
    val latestVersion: String?,
    val state: TrailRegionState,
    /** Why the last download failed, if it did. */
    val error: String? = null,
) {
    val isInstalled: Boolean get() = installedVersion != null
    val updateAvailable: Boolean get() = installedVersion != null && latestVersion != null && latestVersion != installedVersion
}
