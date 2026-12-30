package com.kenjigames.ivids.livetv

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Indexes legacy sports identities without evaluating the bundled JavaScript. */
class SportsLegacyIds {
    private val entry = Regex("""\bid:\s*'([^']+)'[^{}]*?\burl:\s*'([^']+)'""")

    /** Preserves favorites when the exact original stream is present. */
    fun read(module: String): Map<String, String> = entry.findAll(module)
        .associate { it.groupValues[2] to it.groupValues[1] }
}

/** Parses curated sports channel definitions directly from `sports-provider.js` without a JS engine. */
object SportsProviderCatalog {
    private val arrayHeader = Regex("""\bverifiedStreams\s*=\s*\[""")

    /** Extracts all curated sports [LiveChannel] entries from the bundled [moduleText]. */
    fun parse(moduleText: String): List<LiveChannel> {
        val header = arrayHeader.find(moduleText) ?: return emptyList()
        val arrayBody = extractBracketBlock(moduleText, header.range.last, '[', ']') ?: return emptyList()
        val objects = splitTopLevelObjects(arrayBody)
        return objects.mapNotNull(::parseChannelObject)
    }

    /** Parses a single JS object literal block into a sports [LiveChannel]. */
    private fun parseChannelObject(block: String): LiveChannel? {
        val fields = parseObjectFields(block)
        val rawUrl = fields["url"]?.toStringValue()?.trim().orEmpty()
        if (rawUrl.isEmpty()) return null
        val optimizedUrl = LiveStreamOptimizer.optimizeUrl(rawUrl).ifBlank { rawUrl }
        val fallbacks = if (optimizedUrl != rawUrl) listOf(rawUrl) else emptyList()
        val parsedHeaders = (fields["headers"] as? ParsedValue.ObjectValue)?.entries.orEmpty()
        val mergedHeaders = LiveStreamOptimizer.requiredHeaders(optimizedUrl) + parsedHeaders
        val group = fields["group"]?.toStringValue()?.takeIf { it.isNotBlank() } ?: "Sports"
        val tags = (fields["groupTags"] as? ParsedValue.ArrayValue)?.items.orEmpty()
        val payload: JsonObject = buildJsonObject {
            fields["id"]?.toStringValue()?.let { put("id", it) }
            fields["name"]?.toStringValue()?.let { put("name", it) }
            put("url", optimizedUrl)
            fields["logo"]?.toStringValue()?.let { put("logo", it) }
            put("group", group)
            fields["country"]?.toStringValue()?.let { put("country", it) }
            fields["tvgId"]?.toStringValue()?.let { put("tvgId", it) }
            put("isSports", true)
            if (fallbacks.isNotEmpty()) {
                putJsonArray("fallbackUrls") { fallbacks.forEach { add(JsonPrimitive(it)) } }
            }
            if (tags.isNotEmpty()) {
                putJsonArray("groupTags") { tags.forEach { add(JsonPrimitive(it)) } }
            }
            if (mergedHeaders.isNotEmpty()) {
                putJsonObject("headers") { mergedHeaders.forEach { (k, v) -> put(k, v) } }
            }
        }
        return ChannelReader.read(payload)
    }

    /** Splits top-level `{ ... }` blocks inside the `verifiedStreams` array while respecting string escapes. */
    private fun splitTopLevelObjects(body: String): List<String> {
        val blocks = mutableListOf<String>()
        var index = 0
        while (index < body.length) {
            index = skipWhitespaceAndComments(body, index)
            if (index >= body.length) break
            if (body[index] == '{') {
                val block = extractBracketBlock(body, index, '{', '}') ?: break
                blocks.add(block)
                index += block.length + 2
            } else {
                index++
            }
        }
        return blocks
    }

    /** Extracts the substring strictly inside matching [open] and [close] delimiters at [openIndex]. */
    private fun extractBracketBlock(text: String, openIndex: Int, open: Char, close: Char): String? {
        if (openIndex !in text.indices || text[openIndex] != open) return null
        var depth = 0
        var quote: Char? = null
        var i = openIndex
        while (i < text.length) {
            val ch = text[i]
            if (quote != null) {
                if (ch == '\\') {
                    i += 2
                    continue
                }
                if (ch == quote) quote = null
            } else {
                when (ch) {
                    '\'', '"' -> quote = ch
                    '/' -> if (i + 1 < text.length && text[i + 1] == '/') {
                        val lineEnd = text.indexOf('\n', i + 2)
                        i = if (lineEnd == -1) text.length else lineEnd + 1
                        continue
                    } else if (i + 1 < text.length && text[i + 1] == '*') {
                        val commentEnd = text.indexOf("*/", i + 2)
                        i = if (commentEnd == -1) text.length else commentEnd + 2
                        continue
                    }
                    open -> depth++
                    close -> {
                        depth--
                        if (depth == 0) return text.substring(openIndex + 1, i)
                    }
                }
            }
            i++
        }
        return null
    }

    /** Parses key/value pairs inside a JS object literal body into typed [ParsedValue] entries. */
    private fun parseObjectFields(body: String): Map<String, ParsedValue> {
        val result = linkedMapOf<String, ParsedValue>()
        var i = 0
        while (i < body.length) {
            i = skipWhitespaceAndComments(body, i)
            if (i >= body.length) break
            if (body[i] == ',') {
                i++
                continue
            }
            val key: String
            if (body[i] == '\'' || body[i] == '"') {
                val (parsedKey, next) = readQuotedString(body, i)
                key = parsedKey
                i = next
            } else {
                val start = i
                while (i < body.length && (body[i].isLetterOrDigit() || body[i] == '_')) i++
                key = body.substring(start, i)
            }
            i = skipWhitespaceAndComments(body, i)
            if (i >= body.length || body[i] != ':') {
                i++
                continue
            }
            i = skipWhitespaceAndComments(body, i + 1)
            if (i >= body.length) break
            when (body[i]) {
                '\'', '"' -> {
                    val (value, next) = readQuotedString(body, i)
                    if (key.isNotEmpty()) result[key] = ParsedValue.StringValue(value)
                    i = next
                }
                '[' -> {
                    val arrayContent = extractBracketBlock(body, i, '[', ']')
                    if (arrayContent != null) {
                        result[key] = ParsedValue.ArrayValue(parseStringArray(arrayContent))
                        i += arrayContent.length + 2
                    } else {
                        i++
                    }
                }
                '{' -> {
                    val nestedContent = extractBracketBlock(body, i, '{', '}')
                    if (nestedContent != null) {
                        val nested = parseObjectFields(nestedContent).mapValues { it.value.toStringValue() }
                        result[key] = ParsedValue.ObjectValue(nested)
                        i += nestedContent.length + 2
                    } else {
                        i++
                    }
                }
                else -> {
                    val start = i
                    while (i < body.length && body[i] != ',' && body[i] != '\n' && body[i] != '}') i++
                    val raw = body.substring(start, i).trim()
                    if (key.isNotEmpty() && raw.isNotEmpty()) result[key] = ParsedValue.StringValue(raw)
                }
            }
        }
        return result
    }

    /** Extracts string elements from a JS array literal body. */
    private fun parseStringArray(body: String): List<String> {
        val items = mutableListOf<String>()
        var i = 0
        while (i < body.length) {
            i = skipWhitespaceAndComments(body, i)
            if (i >= body.length) break
            if (body[i] == '\'' || body[i] == '"') {
                val (value, next) = readQuotedString(body, i)
                items.add(value)
                i = next
            } else {
                i++
            }
        }
        return items
    }

    /** Reads a single- or double-quoted JS string literal and unescapes backslash sequences. */
    private fun readQuotedString(text: String, startQuote: Int): Pair<String, Int> {
        val quote = text[startQuote]
        val out = StringBuilder()
        var i = startQuote + 1
        while (i < text.length) {
            val ch = text[i]
            if (ch == '\\' && i + 1 < text.length) {
                val next = text[i + 1]
                when (next) {
                    '\'', '"', '\\' -> out.append(next)
                    'n' -> out.append('\n')
                    'r' -> out.append('\r')
                    't' -> out.append('\t')
                    else -> out.append(next)
                }
                i += 2
                continue
            }
            if (ch == quote) return out.toString() to (i + 1)
            out.append(ch)
            i++
        }
        return out.toString() to i
    }

    /** Advances past whitespace and single-line or block JS comments. */
    private fun skipWhitespaceAndComments(text: String, start: Int): Int {
        var i = start
        while (i < text.length) {
            when {
                text[i].isWhitespace() -> i++
                text[i] == '/' && i + 1 < text.length && text[i + 1] == '/' -> {
                    val end = text.indexOf('\n', i + 2)
                    i = if (end == -1) text.length else end + 1
                }
                text[i] == '/' && i + 1 < text.length && text[i + 1] == '*' -> {
                    val end = text.indexOf("*/", i + 2)
                    i = if (end == -1) text.length else end + 2
                }
                else -> return i
            }
        }
        return i
    }

    /** Represents a typed field value parsed from a curated sports JS object literal. */
    private sealed interface ParsedValue {
        /** Returns the scalar string representation of this parsed field value. */
        fun toStringValue(): String

        /** Wraps a single string literal extracted from a JS object property. */
        data class StringValue(val value: String) : ParsedValue {
            /** Returns the underlying string literal. */
            override fun toStringValue(): String = value
        }

        /** Wraps a list of string elements parsed from a JS array literal. */
        data class ArrayValue(val items: List<String>) : ParsedValue {
            /** Joins array entries into a comma-separated fallback representation. */
            override fun toStringValue(): String = items.joinToString(",")
        }

        /** Wraps key/value string pairs parsed from a nested JS object literal such as HTTP headers. */
        data class ObjectValue(val entries: Map<String, String>) : ParsedValue {
            /** Returns an empty string since nested objects do not map to scalar text fields. */
            override fun toStringValue(): String = ""
        }
    }
}

/** Applies the existing sports provider's priority and identity to current playlist entries. */
class SportsCatalog(private val legacyIds: Map<String, String>) {
    /** Prioritizes the configured sports playlist without adding a second network request. */
    fun prioritize(sources: List<LiveSource>): List<LiveSource> = sources.map { source ->
        if (source.id != "sports_global") source
        else LiveSource(source.id, source.url, 8, source.category, source.country, source.deferOnLowRam)
    }

    /** Marks all sports entries, including channels whose names contain no genre information. */
    fun classify(source: LiveSource, channel: LiveChannel): LiveChannel {
        if (source.id != "sports_global") return channel
        val id = legacyIds[channel.url] ?: channel.id
        if (channel.isSports && id == channel.id) return channel
        return LiveChannel(id, channel.name, channel.url, channel.logo, channel.group, channel.tvgId,
            channel.headers, channel.fallbackUrls, channel.countries, true, channel.programs, channel.groupTags)
    }
}
