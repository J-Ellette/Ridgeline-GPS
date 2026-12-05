/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

/**
 * Reads typed latitude and longitude (Session 20A, "Go to a point"): decimal degrees ("39.9985, -105.2931"),
 * degrees and decimal minutes, or degrees, minutes and seconds ("39°59′54.6″ N 105°17′35.2″ W"), with
 * hemispheres as letters or signs; and, as search-and-rescue teams give them (Session 20B), UTM
 * ("13T 476887 4429365") and MGRS or USNG ("13T DE 76887 29365", any precision).
 */
object CoordinateParser {
    private val NUMBER = Regex("""-?\d+(?:[.,]\d+)?""")

    fun parse(text: String): GeoPoint? {
        if (text.isBlank()) return null
        Coordinates.fromMgrs(text)?.let { return it }
        Coordinates.fromUtmText(text)?.let { return it }
        val s = text.trim().uppercase()
            .replace('′', '\'').replace('’', '\'').replace('″', '"').replace('”', '"').replace("''", "\"")
        if (s.isEmpty()) return null
        val halves = split(s) ?: return null
        val a = component(halves.first) ?: return null
        val b = component(halves.second) ?: return null
        // Hemisphere letters say which is which; otherwise latitude comes first, as everyone writes it.
        val (lat, lon) = when {
            a.second in "EW" || b.second in "NS" -> b to a
            else -> a to b
        }
        val latitude = lat.first * if (lat.second == 'S') -1 else 1
        val longitude = lon.first * if (lon.second == 'W') -1 else 1
        if (lat.second in "EW" || lon.second in "NS") return null
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return null
        return GeoPoint(latitude, longitude)
    }

    /** The text split into its latitude and longitude parts. */
    private fun split(s: String): Pair<String, String>? {
        val letters = s.withIndex().filter { it.value in "NSEW" }
        if (letters.size == 2) {
            val first = letters[0].index
            // "N 39 59 W 105 17": letters lead; "39 59 N 105 17 W": letters follow.
            val leading = s.substring(0, first).none { it.isDigit() }
            return if (leading) s.substring(0, letters[1].index) to s.substring(letters[1].index)
            else s.substring(0, first + 1) to s.substring(first + 1)
        }
        if (letters.isNotEmpty()) return null
        // A comma between the two (decimal commas are only taken when there's a semicolon or a space-comma).
        val separators = listOf(";", ", ", ",")
        for (sep in separators) {
            val parts = s.split(sep)
            if (parts.size == 2 && parts.all { NUMBER.containsMatchIn(it) }) return parts[0] to parts[1]
        }
        // Two plain numbers separated by spaces.
        val numbers = s.split(Regex("""\s+""")).filter { it.isNotBlank() }
        if (numbers.size == 2) return numbers[0] to numbers[1]
        return null
    }

    /** Degrees (positive or negative) and the hemisphere letter, or ' ' when there's none. */
    private fun component(part: String): Pair<Double, Char>? {
        val hemisphere = part.firstOrNull { it in "NSEW" } ?: ' '
        val numbers = NUMBER.findAll(part).map { it.value.replace(',', '.').toDouble() }.toList()
        if (numbers.isEmpty() || numbers.size > 3) return null
        val negative = numbers[0] < 0 || part.trimStart().startsWith("-")
        if (numbers.drop(1).any { it < 0 || it >= 60 }) return null
        val degrees = kotlin.math.abs(numbers[0]) + numbers.getOrElse(1) { 0.0 } / 60 + numbers.getOrElse(2) { 0.0 } / 3600
        if (negative && hemisphere != ' ') return null
        return (if (negative) -degrees else degrees) to hemisphere
    }
}
