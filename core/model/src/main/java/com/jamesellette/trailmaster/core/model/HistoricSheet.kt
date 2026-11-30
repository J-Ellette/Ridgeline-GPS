/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

/** One scanned historic map sheet in the historic overlay: what you're looking at, and from when. */
data class HistoricSheet(val name: String, val year: Int, val scale: Int, val bounds: BoundingBox) {
    companion object {
        /**
         * Reads the `sheets` list from the archive's metadata JSON:
         * `{"sheets": [{"name": "Boulder", "year": 1902, "scale": 62500, "bounds": [w, s, e, n]}, ...]}`.
         * A tiny hand-rolled reader, so core:model stays free of JSON libraries.
         */
        fun parseAll(metadata: String): List<HistoricSheet> {
            val start = metadata.indexOf("\"sheets\"")
            if (start < 0) return emptyList()
            val objects = Regex("""\{[^{}]*\}""").findAll(metadata, start)
            return objects.mapNotNull { match ->
                val text = match.value
                val name = Regex(""""name"\s*:\s*"((?:[^"\\]|\\.)*)"""").find(text)?.groupValues?.get(1)?.replace("\\\"", "\"") ?: return@mapNotNull null
                val year = Regex(""""year"\s*:\s*(-?\d+)""").find(text)?.groupValues?.get(1)?.toInt() ?: return@mapNotNull null
                val scale = Regex(""""scale"\s*:\s*(\d+)""").find(text)?.groupValues?.get(1)?.toInt() ?: return@mapNotNull null
                val box = Regex(""""bounds"\s*:\s*\[([^\]]*)\]""").find(text)?.groupValues?.get(1)
                    ?.split(',')?.mapNotNull { it.trim().toDoubleOrNull() }?.takeIf { it.size == 4 } ?: return@mapNotNull null
                if (box[1] > box[3] || box[0] > box[2]) return@mapNotNull null
                HistoricSheet(name, year, scale, BoundingBox(box[1], box[0], box[3], box[2]))
            }.toList()
        }

        /**
         * The sheet shown at [point]: the overlay draws the oldest on top, except that 1:125,000
         * sheets count 15 years newer (see tools/mapbuild/historic.py), so this mirrors that rule.
         */
        fun shownAt(sheets: List<HistoricSheet>, point: GeoPoint): HistoricSheet? =
            sheets.filter { point in it.bounds }.minByOrNull { it.year + if (it.scale == 125_000) 15 else 0 }
    }
}
