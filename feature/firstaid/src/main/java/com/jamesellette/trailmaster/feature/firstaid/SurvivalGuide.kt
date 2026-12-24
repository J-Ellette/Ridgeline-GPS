/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.firstaid

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class SurvivalReview(val reviewer: String, val date: String, val scope: String, val status: String)

@Serializable
data class SurvivalImage(val path: String, val alt: String)

@Serializable
data class SurvivalTopic(
    val id: String,
    val title: String,
    val category: String,
    val summary: String,
    val keywords: List<String>,
    val paragraphs: List<String>,
    val image: SurvivalImage? = null,
    val links: List<String> = emptyList(),
    val firstAid: List<String> = emptyList(),
    val source: String,
    val changes: String,
    val review: SurvivalReview,
)

@Serializable
data class SurvivalRetired(val id: String, val replacement: String? = null)

@Serializable
data class SurvivalGuidePack(
    val version: Int,
    val revision: String,
    val title: String,
    val author: String,
    val source: String,
    val license: String,
    val licenseUrl: String,
    val licensePath: String,
    val topics: List<SurvivalTopic>,
    val retired: List<SurvivalRetired> = emptyList(),
)

data class SurvivalBookmarks(val active: List<String>, val retired: List<SurvivalRetired>)

object SurvivalGuide {
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(text: String): SurvivalGuidePack = json.decodeFromString(text)

    fun search(pack: SurvivalGuidePack, query: String): List<SurvivalTopic> {
        val words = normalized(query).split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) return pack.topics
        return pack.topics.mapNotNull { topic ->
            val title = normalized(topic.title)
            val keywords = normalized(topic.keywords.joinToString(" "))
            val body = normalized((listOf(topic.summary) + topic.paragraphs).joinToString(" "))
            val score = words.sumOf { word ->
                when {
                    title.contains(word) -> 4
                    keywords.contains(word) -> 3
                    body.contains(word) -> 1
                    else -> 0
                }
            }
            if (words.all { title.contains(it) || keywords.contains(it) || body.contains(it) }) topic to score else null
        }.sortedByDescending { it.second }.map { it.first }
    }

    fun bookmarks(pack: SurvivalGuidePack, saved: Set<String>): SurvivalBookmarks {
        val active = pack.topics.filter { it.id in saved }.map { it.id }
        val declared = pack.retired.filter { it.id in saved }
        val unknown = saved.filter { id -> id !in active && declared.none { it.id == id } }.map { SurvivalRetired(it) }
        val retired = declared + unknown
        return SurvivalBookmarks(active, retired)
    }

    fun replace(pack: SurvivalGuidePack, saved: Set<String>, retiredId: String): Set<String> {
        val replacement = pack.retired.firstOrNull { it.id == retiredId }?.replacement ?: return saved - retiredId
        return if (pack.topics.any { it.id == replacement }) (saved - retiredId) + replacement else saved - retiredId
    }

    fun text(pack: SurvivalGuidePack, topic: SurvivalTopic? = null): String = buildString {
        appendLine(pack.title)
        appendLine("Pack v${pack.version} · ${pack.author}")
        appendLine("Source: ${pack.source}")
        appendLine("License: ${pack.license} (${pack.licenseUrl})")
        appendLine("Ridgeline adaptations: general preparedness only; not medical or procedural advice.")
        appendLine()
        val topics = topic?.let { listOf(it) } ?: pack.topics
        topics.forEach { t ->
            appendLine(t.title)
            appendLine(t.summary)
            t.paragraphs.forEach { appendLine(it) }
            t.image?.let { appendLine("Image description: ${it.alt}") }
            appendLine("Source: ${t.source}")
            appendLine("Changes: ${t.changes}")
            appendLine("Review: ${t.review.reviewer}, ${t.review.date}; ${t.review.scope}")
            appendLine()
        }
    }.trimEnd()

    private fun normalized(value: String): String = value.lowercase(java.util.Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .trim()
}
