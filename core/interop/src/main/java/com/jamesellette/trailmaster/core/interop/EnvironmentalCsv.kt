/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.interop

import java.io.OutputStream
import java.util.Locale

/** Per-point environmental data; blank means missing, never zero. */
object EnvironmentalCsv {
    fun write(points: List<TrackPoint>, output: OutputStream) {
        val writer = output.bufferedWriter(Charsets.UTF_8)
        writer.write("timestamp,latitude,longitude,elevation_m,temperature_c,humidity_pct,pressure_hpa\r\n")
        for (p in points) {
            writer.write(listOf(
                p.time?.let(Xml::time).orEmpty(),
                number(p.point.latitude), number(p.point.longitude), p.point.elevationMeters?.let(::number).orEmpty(),
                p.temperatureC?.let(::number).orEmpty(), p.humidityPercent?.let(::number).orEmpty(), p.pressureHpa?.let(::number).orEmpty(),
            ).joinToString(","))
            writer.write("\r\n")
        }
        writer.flush()
    }

    private fun number(value: Double) = String.format(Locale.ROOT, "%.7f", value).trimEnd('0').trimEnd('.').ifEmpty { "0" }
}
