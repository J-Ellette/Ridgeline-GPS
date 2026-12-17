/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.usermaps.geopdf

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/** A PDF we can't read the structure of. */
class PdfFormatException(message: String) : IOException(message)

/** A PDF name, such as /Type. */
data class PdfName(val name: String)

/** A reference to an indirect object, such as `12 0 R`. */
data class PdfRef(val num: Int, val gen: Int)

/** A PDF string: bytes, read as text with [text]. */
class PdfString(val bytes: ByteArray) {
    /** As a PDF text string: UTF-16BE with a byte order mark, UTF-8 with one, or else PDFDocEncoding. */
    fun text(): String = when {
        bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() -> String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        else -> buildString(bytes.size) { bytes.forEach { append(pdfDocChar(it.toInt() and 0xFF)) } }
    }

    private companion object {
        /** PDFDocEncoding is Latin-1 except for these: accents at 0x18-0x1F, punctuation and letters at 0x80-0xA0. */
        const val LOW = "\u02D8\u02C7\u02C6\u02D9\u02DD\u02DB\u02DA\u02DC"
        const val HIGH = "\u2022\u2020\u2021\u2026\u2014\u2013\u0192\u2044\u2039\u203A\u2212\u2030\u201E\u201C\u201D\u2018" +
            "\u2019\u201A\u2122\uFB01\uFB02\u0141\u0152\u0160\u0178\u017D\u0131\u0142\u0153\u0161\u017E\uFFFD\u20AC"

        fun pdfDocChar(b: Int): Char = when (b) {
            in 0x18..0x1F -> LOW[b - 0x18]
            in 0x80..0xA0 -> HIGH[b - 0x80]
            else -> b.toChar()
        }
    }

    override fun toString() = text()
}

/** A stream: its dictionary, and where its data starts in the file. */
class PdfStream(val dict: Map<String, Any?>, val dataOffset: Long)

/** Bytes we can read at any position. */
interface ByteSource : Closeable {
    val length: Long

    /** Reads up to [len] bytes at [pos]; returns how many were read (0 at the end). */
    fun read(pos: Long, buf: ByteArray, off: Int, len: Int): Int
}

class ByteArraySource(private val bytes: ByteArray) : ByteSource {
    override val length: Long get() = bytes.size.toLong()
    override fun read(pos: Long, buf: ByteArray, off: Int, len: Int): Int {
        if (pos >= bytes.size) return 0
        val n = minOf(len.toLong(), bytes.size - pos).toInt()
        System.arraycopy(bytes, pos.toInt(), buf, off, n)
        return n
    }
    override fun close() = Unit
}

class FileSource(file: File) : ByteSource {
    private val raf = RandomAccessFile(file, "r")
    override val length: Long = raf.length()
    override fun read(pos: Long, buf: ByteArray, off: Int, len: Int): Int {
        if (pos >= length) return 0
        raf.seek(pos)
        var done = 0
        while (done < len) {
            val n = raf.read(buf, off + done, len - done)
            if (n <= 0) break
            done += n
        }
        return done
    }
    override fun close() = raf.close()
}

/** Reads bytes through a few cached blocks, so the parser can look at one byte at a time. */
private class Cursor(private val src: ByteSource, var pos: Long) {
    private val blocks = LinkedHashMap<Long, ByteArray>(8, 0.75f, true)

    fun peek(at: Long = pos): Int {
        if (at < 0 || at >= src.length) return -1
        val start = at - at % BLOCK
        val block = blocks[start] ?: ByteArray(minOf(BLOCK.toLong(), src.length - start).toInt()).also {
            src.read(start, it, 0, it.size)
            blocks[start] = it
            if (blocks.size > 8) blocks.remove(blocks.keys.first())
        }
        val i = (at - start).toInt()
        return if (i < block.size) block[i].toInt() and 0xFF else -1
    }

    fun next(): Int = peek().also { if (it >= 0) pos++ }

    fun bytes(at: Long, n: Int): ByteArray {
        val out = ByteArray(n)
        val read = src.read(at, out, 0, n)
        return if (read == n) out else out.copyOf(read)
    }

    companion object {
        const val BLOCK = 64 * 1024
    }
}

private fun isWhite(c: Int) = c == 0x20 || c == 0x0A || c == 0x0D || c == 0x09 || c == 0x0C || c == 0x00
private fun isDelim(c: Int) = c == '('.code || c == ')'.code || c == '<'.code || c == '>'.code || c == '['.code || c == ']'.code ||
    c == '{'.code || c == '}'.code || c == '/'.code || c == '%'.code

/** Parses PDF objects (ISO 32000-1 section 7.3) from a [Cursor]. */
private class Parser(val c: Cursor) {
    fun skipSpace() {
        while (true) {
            val ch = c.peek()
            when {
                ch < 0 -> return
                isWhite(ch) -> c.pos++
                ch == '%'.code -> while (true) {
                    val x = c.next()
                    if (x < 0 || x == '\n'.code || x == '\r'.code) break
                }
                else -> return
            }
        }
    }

    /** The next bare word (a keyword or number), without moving past it if [peekOnly]. */
    fun word(peekOnly: Boolean = false): String {
        skipSpace()
        val start = c.pos
        val sb = StringBuilder()
        while (true) {
            val ch = c.peek()
            if (ch < 0 || isWhite(ch) || isDelim(ch)) break
            sb.append(ch.toChar())
            c.pos++
            if (sb.length > 64) break
        }
        if (peekOnly) c.pos = start
        return sb.toString()
    }

    /** Parses one object; at a dictionary followed by `stream`, returns a [PdfStream]. */
    fun obj(depth: Int = 0): Any? {
        if (depth > 64) throw PdfFormatException("Objects nested too deeply")
        skipSpace()
        val ch = c.peek()
        return when {
            ch < 0 -> throw PdfFormatException("Unexpected end of file")
            ch == '/'.code -> { c.pos++; name() }
            ch == '('.code -> { c.pos++; literal() }
            ch == '['.code -> {
                c.pos++
                val list = ArrayList<Any?>()
                while (true) {
                    skipSpace()
                    val x = c.peek()
                    if (x < 0) throw PdfFormatException("Unclosed array")
                    if (x == ']'.code) { c.pos++; break }
                    list.add(obj(depth + 1))
                }
                list
            }
            ch == '<'.code && c.peek(c.pos + 1) == '<'.code -> {
                c.pos += 2
                val map = LinkedHashMap<String, Any?>()
                while (true) {
                    skipSpace()
                    val x = c.peek()
                    if (x < 0) throw PdfFormatException("Unclosed dictionary")
                    if (x == '>'.code) {
                        c.pos++
                        if (c.peek() == '>'.code) c.pos++
                        break
                    }
                    val key = obj(depth + 1)
                    if (key !is PdfName) throw PdfFormatException("Dictionary key isn't a name")
                    map[key.name] = obj(depth + 1)
                }
                val after = c.pos
                if (word() == "stream") {
                    // The data starts after the end of line that follows the keyword.
                    if (c.peek() == '\r'.code) c.pos++
                    if (c.peek() == '\n'.code) c.pos++
                    PdfStream(map, c.pos)
                } else {
                    c.pos = after
                    map
                }
            }
            ch == '<'.code -> { c.pos++; hex() }
            ch == '+'.code || ch == '-'.code || ch == '.'.code || ch in '0'.code..'9'.code -> number()
            else -> when (val w = word()) {
                "true" -> true
                "false" -> false
                "null" -> null
                "" -> { c.pos++; throw PdfFormatException("Unexpected character ${ch.toChar()}") }
                else -> PdfKeyword(w)
            }
        }
    }

    private fun number(): Any {
        val text = word()
        val value = text.toDoubleOrNull() ?: throw PdfFormatException("Bad number $text")
        // `n g R` is a reference.
        if (text.all { it.isDigit() }) {
            val save = c.pos
            val gen = word()
            if (gen.isNotEmpty() && gen.all { it.isDigit() } && word() == "R") return PdfRef(text.toInt(), gen.toInt())
            c.pos = save
        }
        return value
    }

    private fun name(): PdfName {
        val out = ByteArrayOutputStream()
        while (true) {
            val ch = c.peek()
            if (ch < 0 || isWhite(ch) || isDelim(ch)) break
            c.pos++
            if (ch == '#'.code) {
                val h = hexDigit(c.peek()) * 16 + hexDigit(c.peek(c.pos + 1))
                if (h >= 0) { out.write(h); c.pos += 2 } else out.write(ch)
            } else {
                out.write(ch)
            }
        }
        return PdfName(String(out.toByteArray(), Charsets.UTF_8))
    }

    private fun literal(): PdfString {
        val out = ByteArrayOutputStream()
        var nest = 1
        while (true) {
            val ch = c.next()
            if (ch < 0) throw PdfFormatException("Unclosed string")
            when (ch) {
                '('.code -> { nest++; out.write(ch) }
                ')'.code -> { nest--; if (nest == 0) break; out.write(ch) }
                '\\'.code -> {
                    val e = c.next()
                    when (e) {
                        'n'.code -> out.write('\n'.code)
                        'r'.code -> out.write('\r'.code)
                        't'.code -> out.write('\t'.code)
                        'b'.code -> out.write(8)
                        'f'.code -> out.write(12)
                        // A backslash at the end of a line joins the lines.
                        '\r'.code -> if (c.peek() == '\n'.code) c.pos++
                        '\n'.code -> Unit
                        in '0'.code..'7'.code -> {
                            var v = e - '0'.code
                            repeat(2) {
                                val d = c.peek()
                                if (d in '0'.code..'7'.code) { v = v * 8 + (d - '0'.code); c.pos++ }
                            }
                            out.write(v and 0xFF)
                        }
                        -1 -> throw PdfFormatException("Unclosed string")
                        else -> out.write(e)
                    }
                }
                else -> out.write(ch)
            }
        }
        return PdfString(out.toByteArray())
    }

    private fun hex(): PdfString {
        val out = ByteArrayOutputStream()
        var high = -1
        while (true) {
            val ch = c.next()
            if (ch < 0) throw PdfFormatException("Unclosed hex string")
            if (ch == '>'.code) break
            val d = hexDigit(ch)
            if (d < 0) continue
            if (high < 0) high = d else { out.write(high * 16 + d); high = -1 }
        }
        if (high >= 0) out.write(high * 16)
        return PdfString(out.toByteArray())
    }

    private fun hexDigit(ch: Int) = when (ch) {
        in '0'.code..'9'.code -> ch - '0'.code
        in 'a'.code..'f'.code -> ch - 'a'.code + 10
        in 'A'.code..'F'.code -> ch - 'A'.code + 10
        else -> -1
    }
}

/** A bare keyword such as `obj`, `endobj` or `xref`. */
internal data class PdfKeyword(val word: String)

/**
 * Just enough of a PDF reader to find a map's georeferencing: the cross-reference table (or stream),
 * object streams, and Flate-compressed streams. It doesn't draw anything; the page itself is drawn by
 * Android's PDF renderer.
 */
class PdfDocument(private val src: ByteSource) : Closeable {
    private sealed interface Entry
    private data class InFile(val offset: Long) : Entry
    private data class InStream(val stream: Int, val index: Int) : Entry

    private val cursor = Cursor(src, 0)
    private val xref = HashMap<Int, Entry>()
    private val cache = HashMap<Int, Any?>()
    private val objectStreams = HashMap<Int, Pair<ByteArray, IntArray>>()
    private var trailer: Map<String, Any?> = emptyMap()

    init {
        val ok = runCatching { readXrefChain() }.isSuccess && dict(trailer["Root"]) != null
        if (!ok) rebuild()
        if (dict(trailer["Root"]) == null) throw PdfFormatException("No document catalogue")
    }

    override fun close() = src.close()

    /** The trailer's encryption dictionary, if the file is encrypted. */
    val encrypted: Boolean get() = trailer["Encrypt"] != null

    /** The document's title from its information dictionary, if it has one. */
    val title: String? get() = (resolve(dict(trailer["Info"])?.get("Title")) as? PdfString)?.text()?.trim()?.takeIf { it.isNotEmpty() }

    /** The document's author from its information dictionary, if it has one. */
    val author: String? get() = (resolve(dict(trailer["Info"])?.get("Author")) as? PdfString)?.text()?.trim()?.takeIf { it.isNotEmpty() }

    /** Every page's dictionary, in order, with inherited MediaBox, CropBox and Rotate filled in. */
    fun pages(): List<Map<String, Any?>> {
        val root = dict(trailer["Root"]) ?: return emptyList()
        val out = ArrayList<Map<String, Any?>>()
        val seen = HashSet<Any>()
        fun walk(node: Any?, inherited: Map<String, Any?>, depth: Int) {
            if (depth > 32 || out.size > 10_000) return
            if (node is PdfRef && !seen.add(node)) return
            val d = dict(node) ?: return
            val carried = inherited.toMutableMap()
            for (k in INHERITED) d[k]?.let { carried[k] = it }
            val kids = resolve(d["Kids"]) as? List<*>
            val type = (resolve(d["Type"]) as? PdfName)?.name
            if (kids != null && type != "Page") {
                kids.forEach { walk(it, carried, depth + 1) }
            } else {
                out.add(d + carried.filterKeys { it in INHERITED })
            }
        }
        walk(root["Pages"], emptyMap(), 0)
        return out
    }

    /** Follows references until it reaches a direct object. */
    fun resolve(value: Any?): Any? {
        var v = value
        var hops = 0
        while (v is PdfRef && hops++ < 32) v = obj(v.num)
        return v
    }

    fun dict(value: Any?): Map<String, Any?>? = when (val v = resolve(value)) {
        is Map<*, *> -> @Suppress("UNCHECKED_CAST") (v as Map<String, Any?>)
        is PdfStream -> v.dict
        else -> null
    }

    /** A stream's data with its filters undone (Flate, with or without a PNG predictor). */
    fun data(stream: PdfStream, limit: Int = 64 * 1024 * 1024): ByteArray {
        val length = (resolve(stream.dict["Length"]) as? Double)?.toLong()
            ?: throw PdfFormatException("Stream without a length")
        if (length < 0 || length > limit || stream.dataOffset + length > src.length) throw PdfFormatException("Bad stream length")
        val raw = cursor.bytes(stream.dataOffset, length.toInt())
        val filters = when (val f = resolve(stream.dict["Filter"])) {
            null -> emptyList()
            is PdfName -> listOf(f.name)
            is List<*> -> f.map { (resolve(it) as? PdfName)?.name }
            else -> throw PdfFormatException("Bad filter")
        }
        val params = when (val p = resolve(stream.dict["DecodeParms"])) {
            is List<*> -> p.map { dict(it) }
            else -> listOf(dict(p))
        }
        var bytes = raw
        filters.forEachIndexed { i, f ->
            bytes = when (f) {
                "FlateDecode", "Fl" -> unpredict(inflate(bytes, limit), params.getOrNull(i))
                else -> throw PdfFormatException("Unsupported filter $f")
            }
        }
        return bytes
    }

    private fun obj(num: Int): Any? {
        if (cache.containsKey(num)) return cache[num]
        cache[num] = null // guards against a loop while it's read
        val value = runCatching {
            when (val e = xref[num]) {
                is InFile -> readAt(e.offset, num)
                is InStream -> fromObjectStream(e.stream, e.index)
                null -> null
            }
        }.getOrNull()
        cache[num] = value
        return value
    }

    /** Reads `num gen obj <object>` at [offset]. */
    private fun readAt(offset: Long, expected: Int? = null): Any? {
        cursor.pos = offset
        val p = Parser(cursor)
        val num = p.word().toIntOrNull() ?: throw PdfFormatException("No object at $offset")
        p.word()
        if (p.word() != "obj") throw PdfFormatException("No object at $offset")
        if (expected != null && num != expected) throw PdfFormatException("Object $expected isn't at $offset")
        return p.obj()
    }

    private fun fromObjectStream(streamNum: Int, index: Int): Any? {
        val (data, offsets) = objectStreams.getOrPut(streamNum) {
            val s = resolve(PdfRef(streamNum, 0)) as? PdfStream ?: throw PdfFormatException("Missing object stream")
            val n = (resolve(s.dict["N"]) as? Double)?.toInt() ?: 0
            val first = (resolve(s.dict["First"]) as? Double)?.toInt() ?: 0
            val bytes = data(s)
            val header = Parser(Cursor(ByteArraySource(bytes), 0))
            val offs = IntArray(n) {
                header.word()
                first + (header.word().toIntOrNull() ?: 0)
            }
            bytes to offs
        }
        val at = offsets.getOrNull(index) ?: return null
        return Parser(Cursor(ByteArraySource(data), at.toLong())).obj()
    }

    private fun readXrefChain() {
        val tailLen = minOf(src.length, 4096L).toInt()
        val tail = String(cursor.bytes(src.length - tailLen, tailLen), Charsets.ISO_8859_1)
        val at = tail.lastIndexOf("startxref")
        if (at < 0) throw PdfFormatException("No startxref")
        var offset: Long? = Regex("""startxref\s+(\d+)""").find(tail, at)?.groupValues?.get(1)?.toLong()
        val visited = HashSet<Long>()
        var first = true
        while (offset != null && visited.add(offset) && visited.size < 256) {
            val t = readXref(offset)
            if (first) { trailer = t; first = false }
            // A hybrid file also lists objects in a cross-reference stream.
            (resolve(t["XRefStm"]) as? Double)?.toLong()?.let { if (visited.add(it)) readXref(it) }
            offset = (t["Prev"] as? Double)?.toLong()
        }
        if (first) throw PdfFormatException("No cross-reference table")
    }

    /** Reads one cross-reference section and returns its trailer. Entries already known (newer) are kept. */
    private fun readXref(offset: Long): Map<String, Any?> {
        cursor.pos = offset
        val p = Parser(cursor)
        if (p.word(peekOnly = true) == "xref") {
            p.word()
            while (true) {
                val w = p.word()
                if (w == "trailer") break
                val start = w.toIntOrNull() ?: throw PdfFormatException("Bad cross-reference table")
                val count = p.word().toIntOrNull() ?: throw PdfFormatException("Bad cross-reference table")
                for (i in 0 until count) {
                    val off = p.word().toLongOrNull() ?: throw PdfFormatException("Bad cross-reference entry")
                    p.word()
                    val kind = p.word()
                    val num = start + i
                    if (kind == "n" && num !in xref && off > 0) xref[num] = InFile(off)
                    if (kind == "f" && num !in xref) xref[num] = InFile(-1)
                }
            }
            @Suppress("UNCHECKED_CAST")
            return p.obj() as? Map<String, Any?> ?: throw PdfFormatException("Bad trailer")
        }
        val stream = readAt(offset) as? PdfStream ?: throw PdfFormatException("No cross-reference at $offset")
        val d = stream.dict
        val w = (d["W"] as? List<*>)?.map { (it as Double).toInt() } ?: throw PdfFormatException("Cross-reference stream without /W")
        if (w.size != 3 || w.any { it !in 0..8 }) throw PdfFormatException("Bad /W")
        val size = (d["Size"] as? Double)?.toInt() ?: 0
        val index = (d["Index"] as? List<*>)?.map { (it as Double).toInt() } ?: listOf(0, size)
        val bytes = data(stream)
        val row = w.sum()
        var pos = 0
        for (k in index.indices step 2) {
            val start = index[k]
            for (i in 0 until index.getOrElse(k + 1) { 0 }) {
                if (pos + row > bytes.size) break
                fun field(n: Int, default: Long): Long {
                    if (n == 0) return default
                    var v = 0L
                    repeat(n) { v = (v shl 8) or (bytes[pos++].toLong() and 0xFF) }
                    return v
                }
                val type = field(w[0], 1)
                val a = field(w[1], 0)
                val b = field(w[2], 0)
                val num = start + i
                if (num in xref) continue
                when (type) {
                    0L -> xref[num] = InFile(-1)
                    1L -> xref[num] = InFile(a)
                    2L -> xref[num] = InStream(a.toInt(), b.toInt())
                }
            }
        }
        return d
    }

    /** For a damaged cross-reference table: finds `n g obj` everywhere in the file, and the last trailer. */
    private fun rebuild() {
        xref.clear()
        cache.clear()
        objectStreams.clear()
        val pattern = Regex("""(?<![0-9])(\d{1,7})\s+(\d{1,5})\s+obj\b""")
        val chunk = 4 * 1024 * 1024
        val overlap = 64
        var pos = 0L
        var lastTrailer: Long? = null
        while (pos < src.length) {
            val bytes = cursor.bytes(pos, minOf(chunk.toLong(), src.length - pos).toInt())
            val text = String(bytes, Charsets.ISO_8859_1)
            pattern.findAll(text).forEach { m -> if (m.range.first < bytes.size - overlap || pos + bytes.size >= src.length) xref[m.groupValues[1].toInt()] = InFile(pos + m.range.first) }
            var t = text.indexOf("trailer")
            while (t >= 0) { lastTrailer = pos + t; t = text.indexOf("trailer", t + 1) }
            if (pos + bytes.size >= src.length) break
            pos += bytes.size - overlap
        }
        val fromTrailer = lastTrailer?.let { at ->
            cursor.pos = at + "trailer".length
            @Suppress("UNCHECKED_CAST")
            runCatching { Parser(cursor).obj() as? Map<String, Any?> }.getOrNull()
        }
        trailer = fromTrailer ?: run {
            // A file with only cross-reference streams: find the catalogue among the objects.
            val root = xref.keys.sorted().firstOrNull { (dict(PdfRef(it, 0))?.get("Type") as? PdfName)?.name == "Catalog" }
            if (root != null) mapOf("Root" to PdfRef(root, 0)) else emptyMap()
        }
        // Objects listed in object streams.
        xref.keys.toList().forEach { num ->
            val s = resolve(PdfRef(num, 0)) as? PdfStream ?: return@forEach
            if ((s.dict["Type"] as? PdfName)?.name != "ObjStm") return@forEach
            runCatching {
                val n = (s.dict["N"] as? Double)?.toInt() ?: 0
                val header = Parser(Cursor(ByteArraySource(data(s)), 0))
                for (i in 0 until n) {
                    val objNum = header.word().toIntOrNull() ?: break
                    header.word()
                    if (objNum !in xref) xref[objNum] = InStream(num, i)
                }
            }
        }
    }

    private fun inflate(bytes: ByteArray, limit: Int): ByteArray {
        val inflater = Inflater()
        try {
            inflater.setInput(bytes)
            val out = ByteArrayOutputStream(bytes.size * 3)
            val buf = ByteArray(64 * 1024)
            while (!inflater.finished()) {
                val n = try { inflater.inflate(buf) } catch (e: DataFormatException) { break }
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
                out.write(buf, 0, n)
                if (out.size() > limit) throw PdfFormatException("Stream too large")
            }
            return out.toByteArray()
        } finally {
            inflater.end()
        }
    }

    /** Undoes a PNG predictor (DecodeParms /Predictor 10 to 15), as cross-reference streams use. */
    private fun unpredict(bytes: ByteArray, params: Map<String, Any?>?): ByteArray {
        val predictor = (params?.get("Predictor") as? Double)?.toInt() ?: 1
        if (predictor < 10) return bytes
        val colors = (params?.get("Colors") as? Double)?.toInt() ?: 1
        val bits = (params?.get("BitsPerComponent") as? Double)?.toInt() ?: 8
        val columns = (params?.get("Columns") as? Double)?.toInt() ?: 1
        val bpp = maxOf(1, colors * bits / 8)
        val rowLen = (columns * colors * bits + 7) / 8
        val rows = bytes.size / (rowLen + 1)
        val out = ByteArray(rows * rowLen)
        val prev = ByteArray(rowLen)
        for (r in 0 until rows) {
            val type = bytes[r * (rowLen + 1)].toInt()
            val base = r * (rowLen + 1) + 1
            for (i in 0 until rowLen) {
                val x = bytes[base + i].toInt() and 0xFF
                val a = if (i >= bpp) out[r * rowLen + i - bpp].toInt() and 0xFF else 0
                val b = prev[i].toInt() and 0xFF
                val c = if (i >= bpp) prev[i - bpp].toInt() and 0xFF else 0
                val v = when (type) {
                    1 -> x + a
                    2 -> x + b
                    3 -> x + (a + b) / 2
                    4 -> {
                        val pp = a + b - c
                        val pa = Math.abs(pp - a)
                        val pb = Math.abs(pp - b)
                        val pc = Math.abs(pp - c)
                        x + if (pa <= pb && pa <= pc) a else if (pb <= pc) b else c
                    }
                    else -> x
                }
                out[r * rowLen + i] = v.toByte()
            }
            System.arraycopy(out, r * rowLen, prev, 0, rowLen)
        }
        return out
    }

    private companion object {
        val INHERITED = listOf("MediaBox", "CropBox", "Rotate", "Resources")
    }
}
