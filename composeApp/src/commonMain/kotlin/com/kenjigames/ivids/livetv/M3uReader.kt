package com.kenjigames.ivids.livetv

import io.ktor.http.decodeURLQueryComponent
import kotlinx.serialization.json.*

class M3uReader {
    private val attribute = Regex("""([\w-]+)="([^"]*)"""")
    private val headerNames = mapOf(
        "user-agent" to "User-Agent", "useragent" to "User-Agent",
        "referrer" to "Referer", "referer" to "Referer", "origin" to "Origin"
    )

    private val web = Regex("""https?://[^/\s?#]+[^\s]*""", RegexOption.IGNORE_CASE)
    private val geo = Regex("""\s*\[geo-?blocked]\s*""", RegexOption.IGNORE_CASE)

    /** Builds native guide entries from a local or remote source. */
    fun read(lines: Sequence<String>, source: LiveSource? = null): List<LiveChannel> {
        val channels = mutableListOf<LiveChannel>()
        rows(lines, source) { row -> ChannelReader.read(row)?.let(channels::add) }
        return channels
    }

    /** Emits one row at a time without carrying metadata across stream boundaries. */
    fun rows(lines: Sequence<String>, source: LiveSource?, emit: (JsonObject) -> Unit) {
        val headers = mutableMapOf<String, String>()
        var metadata = emptyMap<String, String>()
        var name: String? = null
        lines.forEach { raw ->
            val line = raw.trim()
            when {
                line.startsWith("#EXTINF:") -> {
                    headers.clear()
                    val title = line.substringAfterLast(',').trim()
                    name = title.takeUnless { it.contains("[drm]", true) }?.replace(geo, " ")?.trim()
                    metadata = attribute.findAll(line).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
                    metadata.forEach { (key, value) -> addHeader(headers, key, value) }
                }
                line.startsWith("#EXTVLCOPT:") ->
                    addHeader(headers, line.substringAfter(':').substringBefore('='), line.substringAfter('=', ""))
                name != null && line.isNotEmpty() && !line.startsWith('#') -> {
                    val url = line.substringBefore('|').trim()
                    val title = name
                    name = null
                    if (!web.matches(url) || url.any { it.isISOControl() }) return@forEach
                    for (pair in line.substringAfter('|', "").split('&')) {
                        val value = runCatching { pair.substringAfter('=', "").decodeURLQueryComponent() }.getOrNull()
                        if (value != null) addHeader(headers, pair.substringBefore('='), value)
                    }
                    val row = buildJsonObject {
                        put("name", title)
                        put("url", url)
                        put("group", metadata["group-title"] ?: source?.category)
                        put("country", source?.country)
                        put("logo", metadata["tvg-logo"]?.takeIf(web::matches))
                        put("tvgId", metadata["tvg-id"])
                        put("headers", JsonObject(headers.mapValues { JsonPrimitive(it.value) }))
                    }
                    emit(row)
                }
            }
        }
    }

    /** Accepts only playback headers with single-line values. */
    private fun addHeader(headers: MutableMap<String, String>, key: String, value: String) {
        val name = headerNames[key.trim().lowercase().removePrefix("http-")] ?: return
        if (value.isNotBlank() && value.none { it.isISOControl() }) headers[name] = value.trim()
    }
}
