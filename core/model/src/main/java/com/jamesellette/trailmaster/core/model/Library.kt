/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.text.Normalizer
import java.time.Instant

/**
 * The kinds of things a hiker keeps (Session 23D): what search finds and what collections hold. A collection
 * itself is kept too (Session 23E: backup and sync) but is never inside one.
 */
enum class ItemKind {
    ROUTE, RECORDING, PLACE, TRAIL, COLLECTION;

    companion object {
        /** What a collection can hold. */
        val COLLECTABLE = listOf(ROUTE, RECORDING, PLACE, TRAIL)
    }
}

/** One kept thing: a route, recording or place by its number, or a trail by its ID. */
data class ItemRef(val kind: ItemKind, val id: String) {
    companion object {
        fun route(id: Long) = ItemRef(ItemKind.ROUTE, id.toString())
        fun recording(id: Long) = ItemRef(ItemKind.RECORDING, id.toString())
        fun place(id: Long) = ItemRef(ItemKind.PLACE, id.toString())
        fun trail(id: String) = ItemRef(ItemKind.TRAIL, id)
    }
}

/** A named collection ("Colorado 2027", "AT thru-hike prep"). One item can be in several. */
data class ItemCollection(
    val id: Long,
    val name: String,
    val createdAt: Instant,
    val updatedAt: Instant,
    val itemCount: Int = 0,
)

/**
 * One kept thing as lists, search and collections show it: its name, the numbers to sort by, and the
 * words search looks through ([extra]: a place's note, a trail's description).
 */
data class LibraryEntry(
    val ref: ItemRef,
    val name: String,
    /** When it was made, hiked, saved or added to the collection being shown. */
    val time: Instant,
    val distanceMeters: Double? = null,
    val ascentMeters: Double? = null,
    /** A place's position, or where a trail starts. */
    val point: GeoPoint? = null,
    val extra: String? = null,
    /** For a saved trail, the lists it's on (Wishlist, Done). */
    val lists: Set<SavedList> = emptySet(),
)

/** How a list of kept things is ordered. */
enum class LibrarySort {
    /** Newest first. */
    RECENT,
    NAME,
    /** Longest first; things without a length (places) last. */
    DISTANCE,
    ;

    fun apply(entries: List<LibraryEntry>): List<LibraryEntry> = when (this) {
        RECENT -> entries.sortedByDescending { it.time }
        NAME -> entries.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        DISTANCE -> entries.sortedWith(compareByDescending<LibraryEntry> { it.distanceMeters ?: -1.0 }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    companion object {
        fun parse(value: String?): LibrarySort = entries.firstOrNull { it.name == value } ?: RECENT
    }
}

/** One search across everything kept (Session 23D), on the phone and offline. */
object LibrarySearch {
    /** Lower case, accents dropped, anything but letters and digits as spaces: "Mt. Élbert" → "mt elbert". */
    fun normalize(text: String): String {
        val plain = Normalizer.normalize(text, Normalizer.Form.NFD).replace(MARKS, "")
        return plain.lowercase().replace(NOT_WORD, " ").trim().replace(SPACES, " ")
    }

    /** Whether every word of [query] starts a word of the entry's name or extra text. A blank query matches everything. */
    fun matches(query: String, entry: LibraryEntry): Boolean {
        val words = normalize(query).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return true
        val haystack = normalize(listOfNotNull(entry.name, entry.extra).joinToString(" ")).split(' ')
        return words.all { w -> haystack.any { it.startsWith(w) } }
    }

    /** The entries [query] finds, names that start with it first, then the rest in [sort] order. */
    fun find(query: String, entries: List<LibraryEntry>, sort: LibrarySort = LibrarySort.RECENT): List<LibraryEntry> {
        val found = sort.apply(entries.filter { matches(query, it) })
        val q = normalize(query)
        if (q.isEmpty()) return found
        val (first, rest) = found.partition { normalize(it.name).startsWith(q) }
        return first + rest
    }

    private val MARKS = Regex("\\p{Mn}+")
    private val NOT_WORD = Regex("[^\\p{L}\\p{N}]+")
    private val SPACES = Regex(" +")
}

/** What a collection adds up to: how many of each kind, and the distance and climb of its lines. */
data class LibraryTotals(
    val counts: Map<ItemKind, Int>,
    val distanceMeters: Double,
    val ascentMeters: Double,
) {
    val items: Int get() = counts.values.sum()

    companion object {
        fun of(entries: List<LibraryEntry>) = LibraryTotals(
            counts = entries.groupingBy { it.ref.kind }.eachCount(),
            distanceMeters = entries.sumOf { it.distanceMeters ?: 0.0 },
            ascentMeters = entries.sumOf { it.ascentMeters ?: 0.0 },
        )
    }
}
