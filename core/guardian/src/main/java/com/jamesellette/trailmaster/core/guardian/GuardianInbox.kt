/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.guardian

import com.jamesellette.trailmaster.core.data.guardian.LocalFeed
import com.jamesellette.trailmaster.core.model.*
import kotlinx.serialization.Serializable

/** Bounded local snapshots. Reading an item has no effect on the worker's notification memory. */
@Serializable
data class GuardianItem(
    val kind: GuardianKind,
    val key: String,
    val title: String,
    val detail: String? = null,
    val eventUrl: String? = null,
    val tsunami: Boolean = false,
    val source: String = "",
    val severity: String? = null,
    val issued: Long? = null,
    val expires: Long? = null,
    val distanceMeters: Double? = null,
    val area: String? = null,
    val references: List<String> = emptyList(),
    val thread: String = key,
    val firstSeen: Long = 0,
    val read: Boolean = false,
    val cancelled: Boolean = false,
    val instructions: String? = null,
) {
    val priority: Int get() = when {
        severity == "Extreme" || title in setOf("Evacuation Immediate", "Tsunami Warning", "Evacuation Order", "Shelter In Place Warning", "Shelter In Place") -> 0
        severity == "Severe" || title == "Evacuation Warning" -> 1
        severity == "Moderate" || kind == GuardianKind.WARNINGS -> 2
        else -> 3
    }

    fun expired(now: Long) = expires != null && expires <= now
}

internal fun GuardianItem.describe(report: GuardianReport, center: GeoPoint): GuardianItem = when (report) {
    is GuardianWarning -> copy(
        source = when {
            report.id.startsWith("caloes:") -> "Cal OES"
            report.id.startsWith("oregon:") -> "Oregon OEM"
            else -> LocalFeed.all.find { report.id.startsWith(it.key + ":") }?.label ?: "NWS"
        },
        issued = report.issued?.toEpochMilli(), severity = report.severity,
        expires = listOfNotNull(report.ends, report.expires).minOrNull()?.toEpochMilli(),
        references = report.references, area = report.areaDescription, distanceMeters = report.proximity,
        eventUrl = report.sourceUrl, cancelled = report.cancelled,
        instructions = report.fullText?.takeUnless { report.message?.contains(it) == true },
    )
    is GuardianFire -> copy(source = "NIFC WFIGS", issued = (report.discovered ?: report.fire.updated)?.toEpochMilli(),
        distanceMeters = if (report.fire.rings.isNotEmpty()) Guardian.distance(center, report.fire.rings)
            else report.origin?.let { distanceMeters(center, it) })
    is GuardianQuake -> copy(source = "USGS", issued = report.occurred.toEpochMilli(), distanceMeters = report.distance)
    is GuardianAir -> copy(source = "AirNow", issued = report.observedAt?.toEpochMilli())
    is GuardianHotspots -> copy(source = "NASA FIRMS", issued = report.latest?.toEpochMilli())
    is GuardianFlood -> copy(source = "NOAA", issued = report.observedAt?.toEpochMilli(),
        distanceMeters = report.point?.let { distanceMeters(center, it) })
}

object GuardianInbox {
    fun ordered(items: List<GuardianItem>, nearest: Boolean): List<GuardianItem> =
        items.sortedWith(compareBy<GuardianItem> { it.priority }
            .thenBy { if (nearest) it.distanceMeters ?: Double.MAX_VALUE else 0.0 }
            .thenByDescending { it.issued ?: it.firstSeen })

    /** Retain only changed versions. A different watch location alone does not create an update. */
    internal fun merge(old: GuardianStatus, incoming: List<GuardianItem>, now: Long): GuardianStatus {
        val previous = old.items + old.history
        val replaced = incoming.flatMap { it.references }.toSet()
        val versions = incoming.distinctBy { it.key }.map { item ->
            val prior = previous.firstOrNull { it.key == item.key }
            val thread = prior?.thread ?: previous.firstOrNull { it.key in item.references }?.thread ?: item.key
            val same = prior != null && prior.title == item.title && prior.detail == item.detail &&
                prior.issued == item.issued && prior.expires == item.expires && prior.instructions == item.instructions &&
                prior.area == item.area && prior.severity == item.severity && prior.cancelled == item.cancelled
            item.copy(thread = thread, firstSeen = if (same) prior!!.firstSeen else maxOf(now, (prior?.firstSeen ?: -1) + 1), read = same && prior?.read == true)
        }
        val current = versions.filter { !it.cancelled && it.key !in replaced }
        val history = (versions.filter { it.cancelled || it.key in replaced } + previous)
            .filter { prior -> current.none { it.key == prior.key && it.firstSeen == prior.firstSeen } }
            .distinctBy { it.key to it.firstSeen }
            .sortedByDescending { it.firstSeen }
            .take(100)
        return old.copy(items = current, history = history)
    }
}
