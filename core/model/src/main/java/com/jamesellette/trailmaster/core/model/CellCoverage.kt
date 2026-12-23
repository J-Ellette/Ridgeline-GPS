package com.jamesellette.trailmaster.core.model

/** FCC provider IDs are not stable across brands; the build assigns these public carrier keys. */
object CellCarriers {
    const val ATT = "att"
    const val TMOBILE = "tmobile"
    const val VERIZON = "verizon"
    val ids = listOf(ATT, TMOBILE, VERIZON)

    fun name(id: String?): String? = when (id) {
        ATT -> "AT&T"
        TMOBILE -> "T-Mobile"
        VERIZON -> "Verizon"
        else -> null
    }
}

/** A carrier's own claim, never an observation of signal; unknown portions are not treated as gaps. */
data class CellCoverageOnLine(
    val carrier: String,
    val lengthMeters: Double,
    val gapMeters: Double,
    val unknownMeters: Double,
) {
    val known: Boolean get() = lengthMeters > 0 && unknownMeters < lengthMeters
    val gapShare: Double get() = if (lengthMeters > 0) gapMeters / lengthMeters else 0.0
}

object CellCoverageAlong {
    const val STEP_METERS = 100.0

    fun of(line: List<GeoPoint>, carrier: String, covered: (GeoPoint) -> Boolean?): CellCoverageOnLine? {
        if (line.size < 2 || carrier !in CellCarriers.ids) return null
        var gap = 0.0
        var unknown = 0.0
        val total = LineSamples.forEach(line, STEP_METERS) { p, _, weight ->
            when (covered(p)) {
                false -> gap += weight
                null -> unknown += weight
                true -> Unit
            }
        }
        if (total <= 0.0) return null
        return CellCoverageOnLine(carrier, total, gap.coerceAtMost(total), unknown.coerceAtMost(total))
    }
}
