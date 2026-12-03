/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.interop

import java.io.InputStream
import java.time.Instant

/**
 * Garmin's FIT activity and course files (also COROS, Suunto, Wahoo, Polar exports), decoded from the
 * published FIT protocol rather than Garmin's SDK. It reads `record` messages (time, position,
 * altitude, heart rate, cadence) and starts a new segment when the timer stops; everything else is
 * skipped by its declared size, so newer files with unknown messages and developer fields still read.
 */
internal object FitFormat {
    private const val MAX_BYTES = 64 * 1024 * 1024
    private const val MESG_RECORD = 20
    private const val MESG_EVENT = 21
    private const val FIELD_TIMESTAMP = 253
    private val FIT_EPOCH: Instant = Instant.parse("1989-12-31T00:00:00Z")
    private const val SEMICIRCLE = 180.0 / 2147483648.0

    private class FieldDef(val number: Int, val size: Int, val baseType: Int)
    private class MessageDef(val global: Int, val bigEndian: Boolean, val fields: List<FieldDef>, val devBytes: Int)

    fun read(input: InputStream): GeoFile {
        val bytes = input.readAtMost(MAX_BYTES + 1)
        if (bytes.size > MAX_BYTES) throw GeoFormatException("The FIT file is too large")
        val segments = mutableListOf<List<TrackPoint>>()
        var segment = mutableListOf<TrackPoint>()
        var offset = 0
        // A FIT file can be several FIT files chained together.
        while (offset + 12 <= bytes.size) {
            val headerSize = bytes[offset].toInt() and 0xFF
            if (headerSize < 12 || offset + headerSize > bytes.size) break
            if (String(bytes, offset + 8, 4, Charsets.US_ASCII) != ".FIT") throw GeoFormatException("Not a FIT file")
            val dataSize = u32le(bytes, offset + 4).toInt()
            var p = offset + headerSize
            val end = minOf(p + dataSize, bytes.size)
            val defs = arrayOfNulls<MessageDef>(16)
            var lastTimestamp = 0L

            while (p < end) {
                val header = bytes[p++].toInt() and 0xFF
                if (header and 0x80 != 0) {
                    // Compressed timestamp header: a data message with a 5-bit time offset.
                    val def = defs[(header shr 5) and 0x03] ?: throw GeoFormatException("Data before its definition")
                    val timeOffset = header and 0x1F
                    lastTimestamp = if (timeOffset >= (lastTimestamp and 0x1F)) {
                        (lastTimestamp and 0x1F.inv().toLong()) + timeOffset
                    } else {
                        (lastTimestamp and 0x1F.inv().toLong()) + timeOffset + 0x20
                    }
                    val fields = readFields(bytes, p, def)
                    p += def.fields.sumOf { it.size } + def.devBytes
                    handle(def, fields, lastTimestamp)?.let { segment += it }
                    continue
                }
                val local = header and 0x0F
                if (header and 0x40 != 0) {
                    val hasDev = header and 0x20 != 0
                    val bigEndian = bytes[p + 1].toInt() == 1
                    val global = if (bigEndian) u16be(bytes, p + 2) else u16le(bytes, p + 2)
                    val count = bytes[p + 4].toInt() and 0xFF
                    p += 5
                    val fields = (0 until count).map { i ->
                        FieldDef(bytes[p + i * 3].toInt() and 0xFF, bytes[p + i * 3 + 1].toInt() and 0xFF, bytes[p + i * 3 + 2].toInt() and 0xFF)
                    }
                    p += count * 3
                    var devBytes = 0
                    if (hasDev) {
                        val devCount = bytes[p].toInt() and 0xFF
                        p++
                        for (i in 0 until devCount) devBytes += bytes[p + i * 3 + 1].toInt() and 0xFF
                        p += devCount * 3
                    }
                    defs[local] = MessageDef(global, bigEndian, fields, devBytes)
                } else {
                    val def = defs[local] ?: throw GeoFormatException("Data before its definition")
                    val fields = readFields(bytes, p, def)
                    p += def.fields.sumOf { it.size } + def.devBytes
                    fields[FIELD_TIMESTAMP]?.let { if (it != 0xFFFFFFFFL) lastTimestamp = it }
                    if (def.global == MESG_EVENT && isTimerStop(fields)) {
                        if (segment.isNotEmpty()) { segments += segment; segment = mutableListOf() }
                        continue
                    }
                    handle(def, fields, lastTimestamp)?.let { segment += it }
                }
            }
            offset = end + 2 // the file's CRC
        }
        if (segment.isNotEmpty()) segments += segment
        return GeoFile(tracks = if (segments.isEmpty()) emptyList() else listOf(Track(null, segments)))
    }

    /** Event 0 (timer) of type 1 (stop) or 4 (stop all). */
    private fun isTimerStop(fields: Map<Int, Long>): Boolean = fields[0] == 0L && (fields[1] == 1L || fields[1] == 4L)

    private fun handle(def: MessageDef, f: Map<Int, Long>, timestamp: Long): TrackPoint? {
        if (def.global != MESG_RECORD) return null
        val latRaw = f[0] ?: return null
        val lonRaw = f[1] ?: return null
        if (latRaw == 0x7FFFFFFFL || lonRaw == 0x7FFFFFFFL) return null
        val lat = latRaw.toInt() * SEMICIRCLE
        val lon = lonRaw.toInt() * SEMICIRCLE
        val altitude = f[78]?.takeIf { it != 0xFFFFFFFFL }?.let { it / 5.0 - 500 }
            ?: f[2]?.takeIf { it != 0xFFFFL }?.let { it / 5.0 - 500 }
        val time = FIT_EPOCH.plusSeconds(timestamp)
        return TrackPoint(
            point = geoPoint(lat, lon, altitude),
            time = time,
            heartRate = f[3]?.takeIf { it != 0xFFL }?.toInt(),
            cadence = f[4]?.takeIf { it != 0xFFL }?.toInt(),
        )
    }

    /** The message's integer fields of 1, 2 or 4 bytes, by field number (others are skipped). */
    private fun readFields(bytes: ByteArray, start: Int, def: MessageDef): Map<Int, Long> {
        val out = HashMap<Int, Long>()
        var p = start
        for (field in def.fields) {
            if (p + field.size > bytes.size) throw GeoFormatException("The FIT file is cut short")
            val v = when (field.size) {
                1 -> (bytes[p].toInt() and 0xFF).toLong()
                2 -> (if (def.bigEndian) u16be(bytes, p) else u16le(bytes, p)).toLong()
                4 -> if (def.bigEndian) u32be(bytes, p) else u32le(bytes, p)
                else -> null
            }
            if (v != null) out[field.number] = v
            p += field.size
        }
        return out
    }

    private fun u16le(b: ByteArray, p: Int) = (b[p].toInt() and 0xFF) or ((b[p + 1].toInt() and 0xFF) shl 8)
    private fun u16be(b: ByteArray, p: Int) = ((b[p].toInt() and 0xFF) shl 8) or (b[p + 1].toInt() and 0xFF)
    private fun u32le(b: ByteArray, p: Int) = (u16le(b, p).toLong()) or (u16le(b, p + 2).toLong() shl 16)
    private fun u32be(b: ByteArray, p: Int) = (u16be(b, p).toLong() shl 16) or u16be(b, p + 2).toLong()
}
