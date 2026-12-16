/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.net.URLEncoder

/**
 * The opening of a place's or trail's English Wikipedia article, shortened to a few sentences (Session D06).
 * The text is CC BY-SA 4.0: wherever it shows, so do [title], a link to [url] and the licence.
 */
data class WikiSummary(val title: String, val text: String) {
    /** The article on the English Wikipedia. */
    val url: String
        get() = "https://en.wikipedia.org/wiki/" + URLEncoder.encode(title.replace(' ', '_'), "UTF-8")

    /** Whether [description] (OSM's, say) only repeats this summary, as when a mapper copied Wikipedia's first sentence. */
    fun repeats(description: String): Boolean {
        val d = plain(description)
        return d.isNotEmpty() && plain(text).contains(d)
    }

    companion object {
        private fun plain(s: String) = s.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()

        /** From a place's details: "wikipedia" ("en:Longs Peak") and "wikipedia_summary"; null without both. */
        fun of(details: Map<String, String>): WikiSummary? {
            val text = details["wikipedia_summary"]?.trim().orEmpty()
            val tag = details["wikipedia"].orEmpty()
            if (text.isEmpty() || !tag.startsWith("en:")) return null
            return of(tag.removePrefix("en:"), text)
        }

        /** Null when either part is missing. */
        fun of(title: String?, text: String?): WikiSummary? {
            val t = title?.trim().orEmpty()
            val s = text?.trim().orEmpty()
            return if (t.isEmpty() || s.isEmpty()) null else WikiSummary(t, s)
        }
    }
}
