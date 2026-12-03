/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.interop

import java.io.InputStream
import java.io.Writer
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler

/**
 * A SAX handler that tracks the element path and collects text, so format handlers only deal with
 * "this element ended with this text". Namespaces are ignored (GPX extensions come in several).
 */
internal abstract class PathHandler : DefaultHandler() {
    protected val path = ArrayDeque<String>()
    private val text = StringBuilder()

    final override fun startElement(uri: String?, localName: String, qName: String?, attributes: Attributes) {
        val tag = localName.ifEmpty { qName.orEmpty().substringAfter(':') }
        path.addLast(tag)
        text.setLength(0)
        start(tag, attributes)
    }

    final override fun characters(ch: CharArray, start: Int, length: Int) {
        text.appendRange(ch, start, start + length)
    }

    final override fun endElement(uri: String?, localName: String, qName: String?) {
        val tag = localName.ifEmpty { qName.orEmpty().substringAfter(':') }
        val value = text.toString().trim()
        path.removeLastOrNull()
        end(tag, value)
        text.setLength(0)
    }

    /** The element containing the current one (after [end]'s element was removed, the parent). */
    protected val parent: String? get() = path.lastOrNull()

    protected open fun start(tag: String, attributes: Attributes) {}
    protected abstract fun end(tag: String, text: String)
}

internal object Xml {
    fun parse(input: InputStream, handler: PathHandler) {
        val factory = SAXParserFactory.newInstance().apply {
            isNamespaceAware = true
            // GPS files never need a DTD or external entities; refusing them blocks XXE attacks.
            feature("http://apache.org/xml/features/disallow-doctype-decl", true)
            feature("http://xml.org/sax/features/external-general-entities", false)
            feature("http://xml.org/sax/features/external-parameter-entities", false)
        }
        factory.newSAXParser().parse(input, handler)
    }

    private fun SAXParserFactory.feature(name: String, value: Boolean) {
        runCatching { setFeature(name, value) }
    }

    fun escape(text: String): String = buildString(text.length) {
        for (c in text) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> if (c >= ' ' || c == '\n' || c == '\t') append(c)
            }
        }
    }

    /** "2026-12-02T10:15:30Z": what every format here writes. */
    fun time(instant: Instant): String = DateTimeFormatter.ISO_INSTANT.format(instant)

    /** Times as other apps write them: with Z, an offset, fractions, or (rarely) no zone, read as UTC. */
    fun parseTime(text: String): Instant? {
        if (text.isBlank()) return null
        return runCatching { Instant.parse(text) }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(text).toInstant() }.getOrNull()
            ?: runCatching { Instant.parse(text.trim() + "Z") }.getOrNull()
    }

    fun Writer.element(name: String, value: String?) {
        if (!value.isNullOrBlank()) write("<$name>${escape(value)}</$name>")
    }
}
