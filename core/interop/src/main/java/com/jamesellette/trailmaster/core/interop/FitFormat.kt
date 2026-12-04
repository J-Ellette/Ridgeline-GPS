/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.interop

import com.jamesellette.trailmaster.core.model.distanceMeters
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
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
        // Semicircles are ~1 cm apart and altitude steps 0.2 m: rounding to those keeps a round trip exact.
        val lat = round(latRaw.toInt() * SEMICIRCLE, 1e7)
        val lon = round(lonRaw.toInt() * SEMICIRCLE, 1e7)
        val altitude = (f[78]?.takeIf { it != 0xFFFFFFFFL } ?: f[2]?.takeIf { it != 0xFFFFL })?.let { round(it / 5.0 - 500, 10.0) }
        val time = FIT_EPOCH.plusSeconds(timestamp)
        return TrackPoint(
            point = geoPoint(lat, lon, altitude),
            time = time,
            heartRate = f[3]?.takeIf { it != 0xFFL }?.toInt(),
            cadence = f[4]?.takeIf { it != 0xFFL }?.toInt(),
        )
    }

    private fun round(v: Double, scale: Double) = Math.round(v * scale) / scale

    // --- Writing (Session 19A): an activity file Garmin Connect, Strava and others take in. ---

    private const val MESG_FILE_ID = 0
    private const val MESG_SESSION = 18
    private const val MESG_LAP = 19
    private const val MESG_ACTIVITY = 34
    private const val SPORT_HIKING = 17
    private const val T_ENUM = 0x00
    private const val T_UINT8 = 0x02
    private const val T_UINT16 = 0x84
    private const val T_SINT32 = 0x85
    private const val T_UINT32 = 0x86

    private class Field(val number: Int, val type: Int) {
        val size = when (type) { T_ENUM, T_UINT8 -> 1; T_UINT16 -> 2; else -> 4 }
    }

    /**
     * Writes the file's tracks as one hiking activity: a record per point (position, altitude, distance,
     * heart rate, cadence), the timer stopped and started between segments (pauses), then a lap, a
     * session and the activity summary. Points without a time are left out: FIT needs one on each.
     */
    fun write(file: GeoFile, output: OutputStream) {
        val segments = file.tracks.flatMap { it.segments }.map { seg -> seg.filter { it.time != null } }.filter { it.isNotEmpty() }
        require(segments.isNotEmpty()) { "FIT needs a track with times" }
        val body = ByteArrayOutputStream()
        val w = FitWriter(body)
        val first = segments.first().first().time!!
        val last = segments.last().last().time!!

        w.define(0, MESG_FILE_ID, Field(0, T_ENUM), Field(1, T_UINT16), Field(2, T_UINT16), Field(4, T_UINT32))
        w.data(0, 4L, 255L, 1L, fitTime(first)) // activity file, "development" manufacturer, product 1

        w.define(1, MESG_EVENT, Field(FIELD_TIMESTAMP, T_UINT32), Field(0, T_ENUM), Field(1, T_ENUM))
        w.define(2, MESG_RECORD, Field(FIELD_TIMESTAMP, T_UINT32), Field(0, T_SINT32), Field(1, T_SINT32), Field(78, T_UINT32), Field(5, T_UINT32), Field(3, T_UINT8), Field(4, T_UINT8))

        var distance = 0.0
        var timerMillis = 0L
        var ascent = 0.0
        var descent = 0.0
        segments.forEachIndexed { i, seg ->
            w.data(1, fitTime(seg.first().time!!), 0L, 0L) // timer start
            var previous: TrackPoint? = null
            for (p in seg) {
                previous?.let { prev -> distance += distanceMeters(prev.point, p.point) }
                w.data(
                    2,
                    fitTime(p.time!!),
                    semicircles(p.point.latitude),
                    semicircles(p.point.longitude),
                    p.point.elevationMeters?.let { Math.round((it + 500) * 5) } ?: 0xFFFFFFFFL,
                    Math.round(distance * 100),
                    p.heartRate?.toLong()?.coerceIn(0, 254) ?: 0xFFL,
                    p.cadence?.toLong()?.coerceIn(0, 254) ?: 0xFFL,
                )
                previous = p
            }
            // Climb by the app's own rule (changes of 3 m), so the file agrees with the recording's page.
            val (up, down) = com.jamesellette.trailmaster.core.model.ElevationProfile.climb(seg.mapNotNull { it.point.elevationMeters })
            ascent += up
            descent += down
            timerMillis += java.time.Duration.between(seg.first().time, seg.last().time).toMillis()
            w.data(1, fitTime(seg.last().time!!), 0L, if (i == segments.lastIndex) 4L else 1L) // timer stop (all, at the end)
        }

        val elapsedMillis = java.time.Duration.between(first, last).toMillis()
        w.define(3, MESG_LAP, Field(FIELD_TIMESTAMP, T_UINT32), Field(2, T_UINT32), Field(7, T_UINT32), Field(8, T_UINT32), Field(9, T_UINT32), Field(0, T_ENUM), Field(1, T_ENUM))
        w.data(3, fitTime(last), fitTime(first), elapsedMillis, timerMillis, Math.round(distance * 100), 9L, 1L)
        w.define(
            4, MESG_SESSION,
            Field(FIELD_TIMESTAMP, T_UINT32), Field(2, T_UINT32), Field(7, T_UINT32), Field(8, T_UINT32), Field(9, T_UINT32),
            Field(5, T_ENUM), Field(6, T_ENUM), Field(22, T_UINT16), Field(23, T_UINT16), Field(25, T_UINT16), Field(26, T_UINT16),
            Field(0, T_ENUM), Field(1, T_ENUM),
        )
        w.data(
            4, fitTime(last), fitTime(first), elapsedMillis, timerMillis, Math.round(distance * 100),
            SPORT_HIKING.toLong(), 0L, Math.round(ascent).coerceAtMost(0xFFFE), Math.round(descent).coerceAtMost(0xFFFE), 0L, 1L, 8L, 1L,
        )
        w.define(5, MESG_ACTIVITY, Field(FIELD_TIMESTAMP, T_UINT32), Field(0, T_UINT32), Field(1, T_UINT16), Field(2, T_ENUM), Field(3, T_ENUM), Field(4, T_ENUM))
        w.data(5, fitTime(last), timerMillis, 1L, 0L, 26L, 1L)

        val data = body.toByteArray()
        val header = ByteBuffer.allocate(14).order(ByteOrder.LITTLE_ENDIAN)
            .put(14).put(0x20).putShort(2132).putInt(data.size).put(".FIT".toByteArray(Charsets.US_ASCII)).array()
        val headerCrc = crc(header, 0, 12)
        header[12] = (headerCrc and 0xFF).toByte()
        header[13] = (headerCrc shr 8).toByte()
        val fileCrc = crc(data, 0, data.size, crc(header, 0, 14))
        output.write(header)
        output.write(data)
        output.write(byteArrayOf((fileCrc and 0xFF).toByte(), (fileCrc shr 8).toByte()))
        output.flush()
    }

    private fun fitTime(instant: Instant): Long = instant.epochSecond - FIT_EPOCH.epochSecond

    private fun semicircles(degrees: Double): Long = Math.round(degrees / SEMICIRCLE).coerceIn(-0x7FFFFFFFL, 0x7FFFFFFEL)

    /** Little-endian definition and data messages; the field values are written in their defined sizes. */
    private class FitWriter(val out: ByteArrayOutputStream) {
        private val defs = HashMap<Int, Array<out Field>>()

        fun define(local: Int, global: Int, vararg fields: Field) {
            defs[local] = fields
            out.write(0x40 or local)
            out.write(0) // reserved
            out.write(0) // little-endian
            out.write(global and 0xFF)
            out.write(global shr 8)
            out.write(fields.size)
            for (f in fields) {
                out.write(f.number)
                out.write(f.size)
                out.write(f.type)
            }
        }

        fun data(local: Int, vararg values: Long) {
            val fields = defs.getValue(local)
            require(values.size == fields.size) { "Message $local: ${values.size} values for ${fields.size} fields" }
            out.write(local)
            fields.forEachIndexed { i, f ->
                val v = values[i]
                for (b in 0 until f.size) out.write(((v shr (8 * b)) and 0xFF).toInt())
            }
        }
    }

    private val CRC_TABLE = intArrayOf(0x0000, 0xCC01, 0xD801, 0x1400, 0xF001, 0x3C00, 0x2800, 0xE401, 0xA001, 0x6C00, 0x7800, 0xB401, 0x5000, 0x9C01, 0x8801, 0x4400)

    /** FIT's CRC-16, nibble by nibble as the SDK does it. */
    private fun crc(bytes: ByteArray, from: Int, until: Int, start: Int = 0): Int {
        var crc = start
        for (i in from until until) {
            val byte = bytes[i].toInt() and 0xFF
            var tmp = CRC_TABLE[crc and 0xF]
            crc = (crc shr 4) and 0x0FFF
            crc = crc xor tmp xor CRC_TABLE[byte and 0xF]
            tmp = CRC_TABLE[crc and 0xF]
            crc = (crc shr 4) and 0x0FFF
            crc = crc xor tmp xor CRC_TABLE[(byte shr 4) and 0xF]
        }
        return crc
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
