/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data

/**
 * Turns free text typed by a user into a safe FTS4 MATCH expression.
 *
 * Punctuation, quotes and FTS operators are stripped so user input can never produce a
 * syntax error. Each word becomes a prefix term, so "pacific cre" matches "Pacific Crest".
 * Words are ANDed (FTS4's implicit operator).
 */
object FtsQuery {
    private const val MAX_TERMS = 8
    private val nonWord = Regex("[^\\p{L}\\p{N}]+")

    /** Returns null when the input contains nothing searchable. */
    fun from(input: String): String? {
        val terms = input
            .lowercase() // FTS operators (AND, OR, NOT, NEAR) are only operators in upper case
            .split(nonWord)
            .filter { it.isNotEmpty() }
            .take(MAX_TERMS)
        return if (terms.isEmpty()) null else terms.joinToString(" ") { "$it*" }
    }
}
