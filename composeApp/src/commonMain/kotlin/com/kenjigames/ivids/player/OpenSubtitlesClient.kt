package com.kenjigames.ivids.player

import com.kenjigames.ivids.player.vod.NetworkVodProvider
import com.kenjigames.ivids.player.vod.VodMediaIdentity
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Port for discovering and loading external timed subtitle tracks for a media item. */
internal interface SubtitleClientPort {
    /** Queries available external subtitle descriptors for [media]. */
    suspend fun fetch(media: VodMediaIdentity): List<ExternalSubtitle>

    /** Downloads and parses timed subtitle cues for [subtitle]. */
    suspend fun fetchCues(subtitle: ExternalSubtitle): List<SubtitleCue>
}

/** Represents a remote subtitle track returned by the Stremio OpenSubtitles v3 addon. */
data class ExternalSubtitle(
    val id: String,
    val lang: String,
    val url: String,
    val label: String
) {
    /** Returns a redacted descriptor string without exposing the subtitle URL. */
    override fun toString() = "ExternalSubtitle($lang)"
}

/** Fetches and downloads bounded community subtitles from Stremio OpenSubtitles v3. */
internal class OpenSubtitlesClient(
    private val client: HttpClient = defaultClient(),
    private val ownsClient: Boolean = true,
    private val baseUrl: String = OPENSUBTITLES_BASE
) : SubtitleClientPort {
    /** Queries OpenSubtitles v3 for [media] and returns prioritized, capped subtitle tracks. */
    override suspend fun fetch(media: VodMediaIdentity): List<ExternalSubtitle> {
        if (media.imdbId.isBlank()) return emptyList()
        val stremioType = if (media.mediaType == "tv") "series" else "movie"
        val idTuple = if (stremioType == "series") {
            "${media.imdbId.trim()}:${media.season}:${media.episode}"
        } else {
            media.imdbId.trim()
        }
        val endpoint = "${baseUrl.trimEnd('/')}/subtitles/${stremioType.encodeURLPathPart()}/${idTuple.encodeURLPathPart()}.json"
        val text = fetchBoundedText(endpoint) ?: return emptyList()
        return parseAndRank(text)
    }

    /** Downloads bounded subtitle text (up to 2 MB) for [subtitle], or returns `null` on failure. */
    suspend fun download(subtitle: ExternalSubtitle): String? {
        if (NetworkVodProvider.safeHttpUrl(subtitle.url) == null) return null
        return fetchBoundedText(subtitle.url)
    }

    /** Downloads and parses timed [SubtitleCue] entries for [subtitle], returning empty on failure. */
    override suspend fun fetchCues(subtitle: ExternalSubtitle): List<SubtitleCue> {
        val raw = download(subtitle) ?: return emptyList()
        return SubtitleCueParser.parse(raw)
    }

    /** Downloads an HTTP(S) text payload while enforcing [MAX_SUBTITLE_BYTES]. */
    private suspend fun fetchBoundedText(url: String): String? {
        return try {
            val response = client.get(url)
            if (!response.status.isSuccess()) return null
            readBoundedText(response, MAX_SUBTITLE_BYTES)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    /** Releases the underlying Ktor client when owned by this instance. */
    fun close() {
        if (ownsClient) client.close()
    }

    /** Ranking, bounded stream-reading, and HTTP client helpers for [OpenSubtitlesClient]. */
    companion object {
        const val MAX_SUBTITLE_BYTES = 2 * 1024 * 1024
        private const val MAX_PER_LANGUAGE = 3
        private const val MAX_TOTAL = 24
        private const val OPENSUBTITLES_BASE = "https://opensubtitles-v3.strem.io"
        private val preferredOrder = listOf(
            "nld", "dut", "nl", "eng", "en", "fra", "deu", "spa", "por", "ita", "tur", "ara"
        )

        /** Parses raw Stremio subtitle JSON, sorts by preferred languages, and caps at 3 per language / 24 total. */
        internal fun parseAndRank(rawJson: String): List<ExternalSubtitle> {
            val root = runCatching { Json.parseToJsonElement(rawJson) as? JsonObject }.getOrNull()
                ?: return emptyList()
            val array = root["subtitles"] as? JsonArray ?: return emptyList()
            val valid = array.mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                val url = obj.string("url")?.trim().orEmpty()
                if (NetworkVodProvider.safeHttpUrl(url) == null) return@mapNotNull null
                val lang = obj.string("lang")?.trim().orEmpty()
                val id = obj.string("id")?.trim().takeUnless { it.isNullOrEmpty() } ?: url
                Triple(id, lang, url)
            }.sortedWith { a, b ->
                val aLang = a.second.lowercase()
                val bLang = b.second.lowercase()
                val ai = preferredOrder.indexOf(aLang)
                val bi = preferredOrder.indexOf(bLang)
                when {
                    ai != -1 && bi != -1 -> ai.compareTo(bi)
                    ai != -1 -> -1
                    bi != -1 -> 1
                    else -> aLang.compareTo(bLang)
                }
            }
            val counts = mutableMapOf<String, Int>()
            val filtered = valid.filter { (_, lang, _) ->
                val code = lang.ifBlank { "und" }.lowercase()
                val nextCount = (counts[code] ?: 0) + 1
                counts[code] = nextCount
                nextCount <= MAX_PER_LANGUAGE
            }.take(MAX_TOTAL)

            return filtered.mapIndexed { index, (id, lang, url) ->
                val code = lang.ifBlank { "SUB" }.uppercase()
                ExternalSubtitle(
                    id = id,
                    lang = lang.ifBlank { "und" },
                    url = url,
                    label = "$code #${index + 1}"
                )
            }
        }

        /** Reads at most [maxBytes] UTF-8 bytes from [response], returning `null` if exceeded. */
        internal suspend fun readBoundedText(response: HttpResponse, maxBytes: Int): String? {
            val contentLength = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
            if (contentLength != null && contentLength > maxBytes) return null
            val channel = response.bodyAsChannel()
            var accumulated = ByteArray(0)
            val buffer = ByteArray(8192)
            while (true) {
                val read = channel.readAvailable(buffer, 0, buffer.size)
                if (read < 0) break
                if (read == 0) continue
                if (accumulated.size + read > maxBytes) return null
                val next = ByteArray(accumulated.size + read)
                accumulated.copyInto(next)
                buffer.copyInto(next, destinationOffset = accumulated.size, startIndex = 0, endIndex = read)
                accumulated = next
            }
            return accumulated.decodeToString()
        }

        /** Extracts a string field from a JSON object, or returns `null`. */
        private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

        /** Builds the default Ktor OkHttp client with bounded subtitle fetch timeouts. */
        private fun defaultClient(): HttpClient = HttpClient(OkHttp) {
            followRedirects = true
            install(HttpTimeout) {
                connectTimeoutMillis = 5_000
                requestTimeoutMillis = 10_000
            }
        }
    }
}
