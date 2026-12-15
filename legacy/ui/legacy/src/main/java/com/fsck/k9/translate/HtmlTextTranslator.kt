package com.fsck.k9.translate

/**
 * Translates the visible text of an HTML message body while keeping the markup untouched.
 *
 * Only text nodes are sent to the translation engine. Tags, attributes, CSS and inline
 * images stay byte-for-byte identical, so the rendered message keeps its layout. HTML
 * entities are swapped for placeholder tokens before the request and restored afterwards,
 * because translation engines drop or rewrite them.
 */
object HtmlTextTranslator {

    private const val MAX_CHUNK = 3_000

    private val NODE_MARKER = Regex("@@K9T(\\d+)@@")
    private val ENTITY_MARKER = Regex("@@K9E(\\d+)@@")
    private val ENTITY = Regex("&(?:[a-zA-Z][a-zA-Z0-9]{0,31}|#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6});")

    private class Part(val raw: String, val isText: Boolean)

    private class TextNode(
        val index: Int,
        val masked: String,
        val leading: String,
        val trailing: String,
    )

    /**
     * @param translateChunk sends one chunk of marker-separated text to the engine and
     *   returns the translated text. Markers must be preserved by the engine.
     */
    fun translateHtml(html: String, translateChunk: (String) -> String): String {
        val parts = splitHtml(html)
        val entities = mutableListOf<String>()
        val nodes = mutableListOf<TextNode>()
        val nodeByPart = HashMap<Int, TextNode>()

        parts.forEachIndexed { index, part ->
            if (!part.isText || part.raw.isBlank()) return@forEachIndexed
            val masked = maskEntities(part.raw, entities)
            val leading = masked.takeWhile { it.isWhitespace() }
            val trailing = masked.takeLastWhile { it.isWhitespace() }
            val core = masked.trim()
            if (core.isEmpty()) return@forEachIndexed
            val node = TextNode(index, core, leading, trailing)
            nodes.add(node)
            nodeByPart[index] = node
        }

        if (nodes.isEmpty()) return html

        val translated = translateNodes(nodes, translateChunk)
        if (translated.isEmpty()) throw TranslationException("翻译服务没有返回可用的内容")

        val out = StringBuilder(html.length + 256)
        parts.forEachIndexed { index, part ->
            val node = nodeByPart[index]
            val value = node?.let { translated[it.index] }
            if (node == null || value == null) {
                out.append(part.raw)
            } else {
                out.append(node.leading)
                out.append(unmaskEntities(value, entities))
                out.append(node.trailing)
            }
        }
        return out.toString()
    }

    private fun translateNodes(
        nodes: List<TextNode>,
        translateChunk: (String) -> String,
    ): Map<Int, String> {
        val result = HashMap<Int, String>()
        val pending = mutableListOf<TextNode>()
        var size = 0

        fun flush() {
            if (pending.isEmpty()) return
            val payload = pending.joinToString("\n") { "@@K9T${it.index}@@\n${it.masked}" }
            pending.clear()
            size = 0

            val translated = runCatching { translateChunk(payload) }.getOrNull() ?: return
            val matches = NODE_MARKER.findAll(translated).toList()
            matches.forEachIndexed { position, match ->
                val id = match.groupValues[1].toIntOrNull() ?: return@forEachIndexed
                val start = match.range.last + 1
                val end = if (position + 1 < matches.size) {
                    matches[position + 1].range.first
                } else {
                    translated.length
                }
                val body = translated.substring(start, end).trim()
                if (body.isNotEmpty()) result[id] = body
            }
        }

        for (node in nodes) {
            if (node.masked.length > MAX_CHUNK) {
                flush()
                val pieces = splitLongText(node.masked, MAX_CHUNK).mapNotNull { piece ->
                    runCatching { translateChunk(piece) }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
                }
                if (pieces.isNotEmpty()) result[node.index] = pieces.joinToString(" ")
            } else {
                if (size > 0 && size + node.masked.length + 24 > MAX_CHUNK) flush()
                pending.add(node)
                size += node.masked.length + 24
            }
        }
        flush()

        return result
    }

    private fun splitLongText(text: String, maxLength: Int): List<String> {
        val pieces = mutableListOf<String>()
        var current = StringBuilder()
        for (word in text.split(' ')) {
            if (current.isNotEmpty() && current.length + word.length + 1 > maxLength) {
                pieces.add(current.toString())
                current = StringBuilder()
            }
            if (current.isNotEmpty()) current.append(' ')
            current.append(word)
        }
        if (current.isNotEmpty()) pieces.add(current.toString())
        return pieces
    }

    private fun maskEntities(text: String, store: MutableList<String>): String =
        ENTITY.replace(text) { match ->
            store.add(match.value)
            "@@K9E${store.size - 1}@@"
        }

    private fun unmaskEntities(text: String, store: List<String>): String =
        ENTITY_MARKER.replace(text) { match ->
            val id = match.groupValues[1].toIntOrNull()
            if (id != null && id in store.indices) store[id] else match.value
        }

    private fun splitHtml(html: String): List<Part> {
        val parts = mutableListOf<Part>()
        var index = 0
        var textStart = -1
        var skipping = false

        fun flushText(end: Int) {
            if (textStart >= 0 && end > textStart) {
                parts.add(Part(html.substring(textStart, end), !skipping))
            }
            textStart = -1
        }

        while (index < html.length) {
            if (html[index] != '<') {
                if (textStart < 0) textStart = index
                index++
                continue
            }

            flushText(index)

            if (html.startsWith("<!--", index)) {
                val close = html.indexOf("-->", index + 4)
                val end = if (close < 0) html.length else close + 3
                parts.add(Part(html.substring(index, end), false))
                index = end
                continue
            }

            val tagEnd = findTagEnd(html, index)
            val tag = html.substring(index, tagEnd)
            parts.add(Part(tag, false))

            val name = tagName(tag)
            if (name == "style" || name == "script") {
                skipping = !tag.trimStart().startsWith("</")
            }
            index = tagEnd
        }

        flushText(html.length)
        return parts
    }

    private fun findTagEnd(html: String, start: Int): Int {
        var index = start + 1
        var quote = '\u0000'
        while (index < html.length) {
            val ch = html[index]
            if (quote != '\u0000') {
                if (ch == quote) quote = '\u0000'
            } else {
                when (ch) {
                    '"', '\'' -> quote = ch
                    '>' -> return index + 1
                }
            }
            index++
        }
        return html.length
    }

    private fun tagName(tag: String): String {
        var index = 1
        if (index < tag.length && tag[index] == '/') index++
        val start = index
        while (index < tag.length && tag[index].isLetterOrDigit()) index++
        return tag.substring(start, index).lowercase()
    }
}
