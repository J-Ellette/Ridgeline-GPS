/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Instant

/** What the trail files call a trail with no name in OpenStreetMap (Session 21B, `UNNAMED_PREFIX`). */
const val UNNAMED_TRAIL_PREFIX = "Unnamed trail"

/** No name yet: "Suggest a name" rather than "Suggest a name change" (Session 22C). */
val Trail.isUnnamed: Boolean get() = name.startsWith(UNNAMED_TRAIL_PREFIX)

/**
 * The trail on OpenStreetMap's editor, so a hiker can add the name there too. Unnamed trails are
 * `u`/`k` plus a way's ID, named ones `w` (a way) or `r` (a route relation).
 */
val Trail.openStreetMapEditUrl: String?
    get() {
        val number = id.drop(1).takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: return null
        return when (id[0]) {
            'u', 'k', 'w' -> "https://www.openstreetmap.org/edit?way=$number"
            'r' -> "https://www.openstreetmap.org/edit?relation=$number"
            else -> null
        }
    }

/** Where the hiker saw the name. Kept short so the review sheet can sort by it. */
enum class NameSource(val code: String) {
    SIGN("sign"),
    PARK_MAP("park_map"),
    WEBSITE("website"),
    LOCAL_USE("local_use"),
    OTHER("other"),
    ;

    companion object {
        fun of(code: String?): NameSource? = entries.firstOrNull { it.code == code }
    }
}

/** A name the hiker is about to send. */
data class NameSuggestionDraft(
    val trailId: String,
    val currentName: String,
    val name: String,
    val source: NameSource?,
    val link: String = "",
    val note: String = "",
)

enum class NameSuggestionProblem { NO_NAME, NAME_TOO_LONG, SAME_NAME, NO_SOURCE, BAD_LINK, NOTE_TOO_LONG }

enum class NameSuggestionStatus(val code: String) {
    PENDING("pending"),
    ACCEPTED("accepted"),
    DECLINED("declined"),
    ;

    companion object {
        fun of(code: String?): NameSuggestionStatus = entries.firstOrNull { it.code == code } ?: PENDING
    }
}

/** One the hiker sent, as the server keeps it. */
data class NameSuggestion(
    val id: String,
    val trailId: String,
    val name: String,
    val status: NameSuggestionStatus,
    val createdAt: Instant,
)

/** The rules for a name suggestion (Session 22C); the server checks the same limits. */
object TrailNames {
    const val MAX_NAME = 80
    const val MAX_LINK = 300
    const val MAX_NOTE = 300

    /** Spaces tidied; nothing else changed, so "Two Rivers Trail" reaches review as typed. */
    fun cleaned(draft: NameSuggestionDraft) = draft.copy(
        name = draft.name.trim().replace(Regex("\\s+"), " "),
        link = draft.link.trim(),
        note = draft.note.trim(),
    )

    fun problems(draft: NameSuggestionDraft): List<NameSuggestionProblem> {
        val d = cleaned(draft)
        return buildList {
            when {
                d.name.isEmpty() -> add(NameSuggestionProblem.NO_NAME)
                d.name.length > MAX_NAME -> add(NameSuggestionProblem.NAME_TOO_LONG)
                d.name.equals(d.currentName.trim(), ignoreCase = true) -> add(NameSuggestionProblem.SAME_NAME)
            }
            if (d.source == null) add(NameSuggestionProblem.NO_SOURCE)
            if (d.link.isNotEmpty() && (d.link.length > MAX_LINK || !d.link.matches(Regex("(?i)https?://[^\\s/]+\\.[^\\s]+")))) {
                add(NameSuggestionProblem.BAD_LINK)
            }
            if (d.note.length > MAX_NOTE) add(NameSuggestionProblem.NOTE_TOO_LONG)
        }
    }
}
