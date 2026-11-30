/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.vectormap

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPInputStream

/**
 * Reads tiles from a PMTiles v3 archive (one file holding a whole tile pyramid), fetching only
 * the bytes it needs. See https://github.com/protomaps/PMTiles/blob/main/spec/v3/spec.md.
 */
class PmtilesReader(private val source: RangeSource) {
    private val lock = Any()
    @Volatile private var header: PmtilesHeader? = null
    private var root: List<PmtilesEntry> = emptyList()

    /** Leaf directories by their offset; a hike touches a handful, a region download a few hundred. */
    private val leaves = object : LinkedHashMap<Long, List<PmtilesEntry>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, List<PmtilesEntry>>) = size > MAX_LEAVES
    }

    fun header(): PmtilesHeader = header ?: synchronized(lock) {
        header ?: run {
            // The spec keeps the header and root directory within the first 16 KiB.
            val start = source.read(0, ROOT_FETCH_BYTES)
            val h = PmtilesHeader.parse(start)
            val rootBytes = if (h.rootDirOffset + h.rootDirLength <= start.size) {
                start.copyOfRange(h.rootDirOffset.toInt(), (h.rootDirOffset + h.rootDirLength).toInt())
            } else {
                source.read(h.rootDirOffset, h.rootDirLength.toInt())
            }
            root = PmtilesDirectory.decode(decompress(rootBytes, h.internalCompression))
            header = h
            h
        }
    }

    /** The archive's metadata JSON (layer list, attribution, and for historic maps the sheet list). */
    fun metadata(): String {
        val h = header()
        if (h.metadataLength == 0L) return "{}"
        val bytes = source.read(h.metadataOffset, h.metadataLength.toInt())
        return String(decompress(bytes, h.internalCompression), Charsets.UTF_8)
    }

    /** The tile's bytes, uncompressed (e.g. a raw Mapbox Vector Tile), or null if the archive has none there. */
    fun tile(z: Int, x: Int, y: Int): ByteArray? {
        val h = header()
        if (z < h.minZoom || z > h.maxZoom) return null
        val id = PmtilesTileId.of(z, x, y)
        var entries = synchronized(lock) { root }
        repeat(MAX_DEPTH) {
            val entry = PmtilesDirectory.find(entries, id) ?: return null
            if (entry.runLength > 0) {
                val data = source.read(h.tileDataOffset + entry.offset, entry.length.toInt())
                return decompress(data, h.tileCompression)
            }
            val leafOffset = h.leafDirsOffset + entry.offset
            entries = synchronized(lock) { leaves[leafOffset] } ?: run {
                val leaf = PmtilesDirectory.decode(decompress(source.read(leafOffset, entry.length.toInt()), h.internalCompression))
                synchronized(lock) { leaves[leafOffset] = leaf }
                leaf
            }
        }
        throw IOException("PMTiles directory nested too deep")
    }

    companion object {
        private const val ROOT_FETCH_BYTES = 16_384
        private const val MAX_LEAVES = 256
        private const val MAX_DEPTH = 4

        internal fun decompress(data: ByteArray, compression: Int): ByteArray = when (compression) {
            COMPRESSION_NONE, COMPRESSION_UNKNOWN -> data
            COMPRESSION_GZIP -> GZIPInputStream(ByteArrayInputStream(data)).use { it.readBytes() }
            else -> throw IOException("Unsupported PMTiles compression $compression")
        }

        const val COMPRESSION_UNKNOWN = 0
        const val COMPRESSION_NONE = 1
        const val COMPRESSION_GZIP = 2
    }
}

/** Where an archive's bytes come from: a server that answers HTTP range requests, or a file. */
fun interface RangeSource {
    /** Exactly [length] bytes from [offset], or fewer only at the end of the archive. */
    fun read(offset: Long, length: Int): ByteArray
}

data class PmtilesHeader(
    val rootDirOffset: Long,
    val rootDirLength: Long,
    val metadataOffset: Long,
    val metadataLength: Long,
    val leafDirsOffset: Long,
    val leafDirsLength: Long,
    val tileDataOffset: Long,
    val tileDataLength: Long,
    val internalCompression: Int,
    val tileCompression: Int,
    val tileType: Int,
    val minZoom: Int,
    val maxZoom: Int,
    /** West, south, east, north in degrees. */
    val bounds: DoubleArray,
) {
    companion object {
        const val LENGTH = 127
        const val TILE_TYPE_MVT = 1

        fun parse(bytes: ByteArray): PmtilesHeader {
            if (bytes.size < LENGTH) throw IOException("PMTiles header too short")
            if (String(bytes, 0, 7, Charsets.US_ASCII) != "PMTiles") throw IOException("Not a PMTiles archive")
            if (bytes[7].toInt() != 3) throw IOException("Unsupported PMTiles version ${bytes[7]}")
            val b = ByteBuffer.wrap(bytes, 0, LENGTH).order(ByteOrder.LITTLE_ENDIAN)
            fun e7(at: Int) = b.getInt(at) / 10_000_000.0
            return PmtilesHeader(
                rootDirOffset = b.getLong(8),
                rootDirLength = b.getLong(16),
                metadataOffset = b.getLong(24),
                metadataLength = b.getLong(32),
                leafDirsOffset = b.getLong(40),
                leafDirsLength = b.getLong(48),
                tileDataOffset = b.getLong(56),
                tileDataLength = b.getLong(64),
                internalCompression = bytes[97].toInt() and 0xFF,
                tileCompression = bytes[98].toInt() and 0xFF,
                tileType = bytes[99].toInt() and 0xFF,
                minZoom = bytes[100].toInt() and 0xFF,
                maxZoom = bytes[101].toInt() and 0xFF,
                bounds = doubleArrayOf(e7(102), e7(106), e7(110), e7(114)),
            )
        }
    }
}

/** A run of [runLength] consecutive tiles with the same data, or (runLength 0) a pointer to a leaf directory. */
data class PmtilesEntry(val tileId: Long, val offset: Long, val length: Long, val runLength: Long)

object PmtilesDirectory {
    fun decode(bytes: ByteArray): List<PmtilesEntry> {
        val reader = VarintReader(bytes)
        val count = reader.next().toInt()
        val ids = LongArray(count)
        var last = 0L
        for (i in 0 until count) {
            last += reader.next()
            ids[i] = last
        }
        val runs = LongArray(count) { reader.next() }
        val lengths = LongArray(count) { reader.next() }
        val offsets = LongArray(count)
        for (i in 0 until count) {
            val v = reader.next()
            // 0 means "right after the previous entry".
            offsets[i] = if (v == 0L && i > 0) offsets[i - 1] + lengths[i - 1] else v - 1
        }
        return List(count) { PmtilesEntry(ids[it], offsets[it], lengths[it], runs[it]) }
    }

    /** The entry holding [tileId]: an exact match, a run covering it, or the leaf directory that may. */
    fun find(entries: List<PmtilesEntry>, tileId: Long): PmtilesEntry? {
        var lo = 0
        var hi = entries.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val cmp = entries[mid].tileId.compareTo(tileId)
            when {
                cmp < 0 -> lo = mid + 1
                cmp > 0 -> hi = mid - 1
                else -> return entries[mid]
            }
        }
        // hi is now the last entry before tileId.
        if (hi >= 0) {
            val e = entries[hi]
            if (e.runLength == 0L) return e
            if (tileId - e.tileId < e.runLength) return e
        }
        return null
    }

    /** For tests: the inverse of [decode]. */
    fun encode(entries: List<PmtilesEntry>): ByteArray {
        val out = ByteArrayOutputStream()
        fun put(value: Long) {
            var v = value
            while (v and 0x7FL.inv() != 0L) {
                out.write(((v and 0x7F) or 0x80).toInt())
                v = v ushr 7
            }
            out.write(v.toInt())
        }
        put(entries.size.toLong())
        var last = 0L
        entries.forEach { put(it.tileId - last); last = it.tileId }
        entries.forEach { put(it.runLength) }
        entries.forEach { put(it.length) }
        entries.forEachIndexed { i, e ->
            val previous = entries.getOrNull(i - 1)
            put(if (previous != null && e.offset == previous.offset + previous.length) 0 else e.offset + 1)
        }
        return out.toByteArray()
    }

    private class VarintReader(private val bytes: ByteArray) {
        private var pos = 0
        fun next(): Long {
            var result = 0L
            var shift = 0
            while (true) {
                if (pos >= bytes.size) throw IOException("PMTiles directory ends early")
                val b = bytes[pos++].toInt() and 0xFF
                result = result or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) return result
                shift += 7
                if (shift > 63) throw IOException("PMTiles varint too long")
            }
        }
    }
}

/** Tile IDs order tiles by zoom, then along a Hilbert curve, so neighbouring tiles sit close in the file. */
object PmtilesTileId {
    fun of(z: Int, x: Int, y: Int): Long {
        require(z in 0..26) { "zoom $z" }
        var acc = 0L
        for (t in 0 until z) acc += (1L shl t) * (1L shl t)
        val n = 1L shl z
        var tx = x.toLong()
        var ty = y.toLong()
        var d = 0L
        var s = n / 2
        while (s > 0) {
            val rx = if (tx and s > 0) 1L else 0L
            val ry = if (ty and s > 0) 1L else 0L
            d += s * s * ((3 * rx) xor ry)
            // Rotate the quadrant so the curve stays continuous.
            if (ry == 0L) {
                if (rx == 1L) {
                    tx = n - 1 - tx
                    ty = n - 1 - ty
                }
                val t = tx
                tx = ty
                ty = t
            }
            s /= 2
        }
        return acc + d
    }
}
