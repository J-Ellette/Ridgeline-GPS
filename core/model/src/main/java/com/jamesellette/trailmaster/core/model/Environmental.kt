/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.util.UUID

enum class EnvironmentalProtocol { ESS, RUUVI }

data class EnvironmentalSensorPair(val address: String, val name: String, val protocol: EnvironmentalProtocol)

data class EnvironmentalReading(
    val temperatureC: Double? = null,
    val humidityPercent: Double? = null,
    val pressureHpa: Double? = null,
    val atMillis: Long = 0L,
    val temperatureAtMillis: Long? = temperatureC?.let { atMillis },
    val humidityAtMillis: Long? = humidityPercent?.let { atMillis },
    val pressureAtMillis: Long? = pressureHpa?.let { atMillis },
) {
    fun fresh(now: Long): EnvironmentalReading = copy(
        temperatureC = temperatureC.takeIf { temperatureAtMillis != null && now - temperatureAtMillis in -CLOCK_SKEW_MILLIS..FRESH_MILLIS },
        humidityPercent = humidityPercent.takeIf { humidityAtMillis != null && now - humidityAtMillis in -CLOCK_SKEW_MILLIS..FRESH_MILLIS },
        pressureHpa = pressureHpa.takeIf { pressureAtMillis != null && now - pressureAtMillis in -CLOCK_SKEW_MILLIS..FRESH_MILLIS },
    )

    fun merge(newer: EnvironmentalReading): EnvironmentalReading = EnvironmentalReading(
        temperatureC = newer.temperatureC ?: temperatureC,
        humidityPercent = newer.humidityPercent ?: humidityPercent,
        pressureHpa = newer.pressureHpa ?: pressureHpa,
        atMillis = maxOf(atMillis, newer.atMillis),
        temperatureAtMillis = newer.temperatureAtMillis ?: temperatureAtMillis,
        humidityAtMillis = newer.humidityAtMillis ?: humidityAtMillis,
        pressureAtMillis = newer.pressureAtMillis ?: pressureAtMillis,
    )

    val hasValues: Boolean get() = temperatureC != null || humidityPercent != null || pressureHpa != null

    companion object {
        const val FRESH_MILLIS = 120_000L
        private const val CLOCK_SKEW_MILLIS = 1_000L
    }
}

data class RuuviReading(val reading: EnvironmentalReading, val sequence: Int?, val mac: String?)

/** Published Bluetooth ESS characteristics and Ruuvi RAWv2 (Data Format 5); no Android dependency. */
object EnvironmentalCodec {
    const val RUUVI_MANUFACTURER = 0x0499
    val ESS_SERVICE: UUID = uuid("181a")
    val PRESSURE: UUID = uuid("2a6d")
    val TEMPERATURE: UUID = uuid("2a6e")
    val HUMIDITY: UUID = uuid("2a6f")
    val CCCD: UUID = uuid("2902")

    fun characteristic(id: UUID, data: ByteArray, now: Long): EnvironmentalReading? = when (id) {
        TEMPERATURE -> if (data.size < 2) null else {
            val raw = signed16LE(data, 0)
            EnvironmentalReading(temperatureC = raw.takeUnless { it == Short.MIN_VALUE.toInt() }?.div(100.0)?.takeIf { it in -80.0..80.0 }, atMillis = now)
        }
        HUMIDITY -> if (data.size < 2) null else {
            val raw = unsigned16LE(data, 0)
            EnvironmentalReading(humidityPercent = raw.takeUnless { it == 0xffff }?.div(100.0)?.takeIf { it in 0.0..100.0 }, atMillis = now)
        }
        PRESSURE -> if (data.size < 4) null else {
            val raw = unsigned32(data, 0)
            EnvironmentalReading(pressureHpa = raw.takeUnless { it == 0xffffffffL }?.times(0.001)?.takeIf { it in 300.0..1200.0 }, atMillis = now)
        }
        else -> null
    }

    fun ruuvi(data: ByteArray, now: Long): RuuviReading? {
        if (data.isEmpty() || data[0].toInt() != 5) return null
        if (data.size < 7) return null
        val temp = signed16(data, 1).takeUnless { it == Short.MIN_VALUE.toInt() }?.div(200.0)?.takeIf { it in -80.0..80.0 }
        val humidity = unsigned16(data, 3).takeUnless { it == 0xffff }?.div(400.0)?.takeIf { it in 0.0..100.0 }
        val pressure = unsigned16(data, 5).takeUnless { it == 0xffff }?.let { (it + 50000) / 100.0 }?.takeIf { it in 300.0..1200.0 }
        val sequence = if (data.size >= 18) unsigned16(data, 16).takeUnless { it == 0xffff } else null
        val mac = if (data.size >= 24 && data.copyOfRange(18, 24).any { it != 0.toByte() }) {
            data.copyOfRange(18, 24).joinToString(":") { "%02X".format(it.toInt() and 0xff) }
        } else null
        return RuuviReading(EnvironmentalReading(temp, humidity, pressure, now), sequence, mac)
    }

    fun pressureAltitude(hpa: Double): Double = 44330.0 * (1.0 - Math.pow(hpa / 1013.25, 1.0 / 5.255))

    private fun uuid(short: String): UUID = UUID.fromString("0000$short-0000-1000-8000-00805f9b34fb")
    private fun signed16(data: ByteArray, at: Int): Int = unsigned16(data, at).let { if (it >= 0x8000) it - 0x10000 else it }
    private fun unsigned16(data: ByteArray, at: Int): Int = ((data[at].toInt() and 0xff) shl 8) or (data[at + 1].toInt() and 0xff)
    private fun signed16LE(data: ByteArray, at: Int): Int = unsigned16LE(data, at).let { if (it >= 0x8000) it - 0x10000 else it }
    private fun unsigned16LE(data: ByteArray, at: Int): Int = (data[at].toInt() and 0xff) or ((data[at + 1].toInt() and 0xff) shl 8)
    private fun unsigned32(data: ByteArray, at: Int): Long = (0 until 4).fold(0L) { v, i -> v or ((data[at + i].toLong() and 0xff) shl (8 * i)) }
}
