package com.kenjigames.ivids.livetv

import com.kenjigames.ivids.data.XtreamConfig
import io.ktor.http.encodeURLParameter
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** Downloads public guide feeds on the HTTP worker and closes the socket on cancellation. */
internal interface GuideScheduleTransport {
    /** Downloads and parses a gzipped XMLTV schedule from [url]. */
    suspend fun fetch(url: String): GuideSchedule

    /** Downloads a bounded UTF-8 JSON or text document from [url]. */
    suspend fun fetchText(url: String): String = ""

    /** Cancels in-flight requests and releases underlying HTTP resources. */
    fun close()
}

/** OkHttp-backed [GuideScheduleTransport] enforcing bounded XMLTV and metadata reads. */
internal class GuideDownload : GuideScheduleTransport {
    private val http = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build()

    /** Keeps parsing inside the lifetime of the response body. */
    override suspend fun fetch(url: String): GuideSchedule = suspendCancellableCoroutine { continuation ->
        val call = http.newCall(Request.Builder().url(url).build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            /** Passes the error back to the active guide request. */
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWithException(e)
            }

            /** Parses only successful responses and releases all network resources. */
            override fun onResponse(call: Call, response: Response) {
                try {
                    val schedule = response.use {
                        check(it.isSuccessful)
                        val body = checkNotNull(it.body)
                        XmlTvGuide().read(body.byteStream(), System.currentTimeMillis()) { continuation.isActive }
                    }
                    continuation.resume(schedule)
                } catch (failure: Exception) {
                    continuation.resumeWithException(failure)
                }
            }
        })
    }

    /** Downloads a bounded UTF-8 text response up to 16 MB for guide metadata and Xtream short EPG. */
    override suspend fun fetchText(url: String): String = suspendCancellableCoroutine { continuation ->
        val call = http.newCall(Request.Builder().url(url).build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            /** Propagates network failures to the active EPG lookup. */
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWithException(e)
            }

            /** Reads up to 16 MB of UTF-8 text from successful HTTP responses. */
            override fun onResponse(call: Call, response: Response) {
                try {
                    val text = response.use {
                        check(it.isSuccessful)
                        val body = checkNotNull(it.body)
                        GuideInput(body.byteStream(), MAX_METADATA_BYTES).readBytes().toString(Charsets.UTF_8)
                    }
                    continuation.resume(text)
                } catch (failure: Exception) {
                    continuation.resumeWithException(failure)
                }
            }
        })
    }

    /** Cancels pending downloads and releases idle connections when the guide closes. */
    override fun close() {
        http.dispatcher.cancelAll()
        http.connectionPool.evictAll()
    }

    private companion object {
        const val MAX_METADATA_BYTES = 16 * 1024 * 1024
    }
}

/** Owns the schedules for one open Android or Windows guide. */
internal class NativeEpg(private val download: GuideScheduleTransport = GuideDownload()) {
    private val cache = LinkedHashMap<String, Pair<Long, GuideSchedule>>(2, 0.75f, true)
    private val failures = mutableMapOf<String, Long>()
    private val guideLookup = mutableMapOf<String, List<String>>()
    private val guideMutex = Mutex()
    private var guidesInitialized = false
    private var metadataRetryAfter = 0L

    private val countryCodes = mapOf(
        "nl" to "NL1", "be" to "BE2", "fr" to "FR1", "de" to "DE1",
        "it" to "IT1", "es" to "ES1", "pt" to "PT1", "uk" to "UK1", "gb" to "UK1", "tr" to "TR1"
    )
    private val languageCodes = mapOf(
        "nld" to "NL1", "nl" to "NL1",
        "fra" to "FR1", "fr" to "FR1",
        "deu" to "DE1", "de" to "DE1",
        "ita" to "IT1", "it" to "IT1",
        "spa" to "ES1", "es" to "ES1",
        "por" to "PT1", "pt" to "PT1",
        "tur" to "TR1", "tr" to "TR1",
        "bel" to "BE2"
    )

    /** Lazily downloads and indexes `iptv-org/api/guides.json` with a 30s failure backoff. */
    private suspend fun ensureGuideMetadata() {
        if (guidesInitialized || System.currentTimeMillis() < metadataRetryAfter) return
        guideMutex.withLock {
            if (guidesInitialized || System.currentTimeMillis() < metadataRetryAfter) return
            try {
                val raw = download.fetchText(GUIDES_URL)
                if (raw.isBlank()) return
                val array = Json.parseToJsonElement(raw) as? JsonArray ?: error("Invalid guides metadata")
                guideLookup.clear()
                for (element in array) {
                    val obj = element as? JsonObject ?: continue
                    val channel = obj.str("channel").trim()
                    if (channel.isEmpty()) continue
                    val feed = obj.str("feed").trim()
                    val lang = obj.str("lang").trim()
                    val urls = buildGuideUrls(channel, lang)
                    addGuideKey(channel, urls)
                    if (feed.isNotEmpty()) addGuideKey("$channel@$feed", urls)
                }
                guidesInitialized = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                metadataRetryAfter = System.currentTimeMillis() + METADATA_RETRY_MS
            }
        }
    }

    /** Inserts a normalized guide key without overwriting a previously registered primary feed. */
    private fun addGuideKey(key: String, urls: List<String>) {
        val normalized = key.trim().lowercase()
        if (normalized.isNotEmpty() && normalized !in guideLookup) {
            guideLookup[normalized] = urls
        }
    }

    /** Maps an iptv-org guide descriptor or channel TLD + language to active XMLTV feed URLs. */
    private fun buildGuideUrls(channel: String, lang: String): List<String> {
        val lowerChannel = channel.trim().lowercase()
        val lowerLang = lang.trim().lowercase()
        val tld = lowerChannel.substringBefore('@').substringAfterLast('.', "")
        return when {
            tld == "us" || tld == "ca" || (lowerLang == "eng" && (".us" in lowerChannel || ".ca" in lowerChannel)) ->
                listOf("$DAILY_BASE/US_guide.xml.gz")
            tld == "uk" || (lowerLang == "eng" && ".uk" in lowerChannel) ->
                listOf("$DAILY_BASE/UK_guide.xml.gz")
            lowerLang in LATINO_LANGS || tld in LATINO_TLDS ->
                listOf("$DAILY_BASE/Latino_guide.xml.gz")
            else -> {
                val epgshareCode = countryCodes[tld] ?: languageCodes[lowerLang]
                if (epgshareCode != null) {
                    listOf(
                        "https://epgshare01.online/epgshare01/epg_ripper_$epgshareCode.xml.gz",
                        "$DAILY_BASE/guide.xml.gz"
                    )
                } else {
                    listOf("$DAILY_BASE/guide.xml.gz")
                }
            }
        }
    }

    /** Resolves ordered XMLTV feed URLs using `guides.json`, channel TLD, and [languageHint]. */
    internal suspend fun feedsFor(tvgId: String, languageHint: String = ""): List<String> {
        val id = tvgId.trim().lowercase()
        if (id.isEmpty()) return emptyList()
        ensureGuideMetadata()
        guideLookup[id]?.let { return it }
        guideLookup[id.substringBefore('@')]?.let { return it }
        return buildGuideUrls(id, languageHint)
    }

    /** Tries the next feed if the preferred one failed or lacks the requested channel. */
    suspend fun programs(tvgId: String): EpgLookupResult = programs(tvgId, languageHint = "")

    /** Looks up XMLTV programmes for [channel] and falls back to [xtreamShortEpg] for Xtream streams. */
    suspend fun programs(channel: LiveChannel, xtream: XtreamConfig? = null): EpgLookupResult {
        val xmltv = if (channel.tvgId.isNotBlank()) programs(channel.tvgId) else EpgLookupResult.Unavailable
        if (xmltv is EpgLookupResult.Resolved && xmltv.programs.isNotEmpty()) return xmltv
        if (xtream != null && channel.id.startsWith("xtream_")) {
            val streamId = channel.id.removePrefix("xtream_")
            if (streamId.isNotBlank()) {
                val shortEpg = xtreamShortEpg(streamId, xtream)
                if (shortEpg is EpgLookupResult.Resolved && shortEpg.programs.isNotEmpty()) return shortEpg
            }
        }
        return xmltv
    }

    /** Resolves schedules for [tvgId] using `guides.json`, language-based epgshare01, and daily fallbacks. */
    suspend fun programs(tvgId: String, languageHint: String): EpgLookupResult {
        val id = tvgId.trim().lowercase()
        if (id.isEmpty()) return EpgLookupResult.Unavailable
        var resolvedEmpty = false
        for (url in feedsFor(id, languageHint)) {
            val now = System.currentTimeMillis()
            val cached = cache[url]?.takeIf { it.first > now }?.second
            if ((failures[url] ?: 0L) > now) continue
            val schedule = cached ?: try {
                download.fetch(url).also {
                    cache[url] = (System.currentTimeMillis() + CACHE_TTL_MS) to it
                    if (cache.size > 2) cache.remove(cache.keys.first())
                    failures.remove(url)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failures[url] = now + FAILED_CACHE_TTL_MS
                continue
            }
            val result = schedule.lookup(id, System.currentTimeMillis())
            if (result is EpgLookupResult.Resolved) {
                if (result.programs.isNotEmpty()) return result
                resolvedEmpty = true
            }
        }
        return if (resolvedEmpty) EpgLookupResult.Resolved(emptyList()) else EpgLookupResult.Unavailable
    }

    /** Fetches short EPG listings from an Xtream Codes `get_short_epg` API endpoint. */
    suspend fun xtreamShortEpg(streamId: String, xtream: XtreamConfig, limit: Int = 6): EpgLookupResult {
        val host = xtream.server.trim().trimEnd('/')
        if (host.isEmpty() || xtream.username.isBlank() || xtream.password.isBlank() || streamId.isBlank()) {
            return EpgLookupResult.Unavailable
        }
        val url = "$host/player_api.php?username=${xtream.username.encodeURLParameter()}" +
            "&password=${xtream.password.encodeURLParameter()}" +
            "&action=get_short_epg&stream_id=${streamId.encodeURLParameter()}&limit=$limit"
        val raw = try {
            download.fetchText(url)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return EpgLookupResult.Unavailable
        }
        if (raw.isBlank()) return EpgLookupResult.Unavailable
        val root = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
            ?: return EpgLookupResult.Unavailable
        val listings = root["epg_listings"] as? JsonArray ?: return EpgLookupResult.Unavailable
        val nowMs = System.currentTimeMillis()
        val timeFormat = SimpleDateFormat("HH:mm", Locale.ROOT)
        val parsed = listings.mapNotNull { entry ->
            val obj = entry as? JsonObject ?: return@mapNotNull null
            val title = decodeTitle(obj.str("title"))
            if (title.isBlank()) return@mapNotNull null
            val startMs = parseEpochMs(obj, "start_timestamp", "start") ?: return@mapNotNull null
            val endMs = parseEpochMs(obj, "stop_timestamp", "end") ?: return@mapNotNull null
            if (endMs <= startMs || endMs <= nowMs) return@mapNotNull null
            val progress = if (startMs <= nowMs) ((nowMs - startMs).toFloat() / (endMs - startMs)).coerceIn(0f, 1f) else null
            LiveProgram(title, timeFormat.format(Date(startMs)), timeFormat.format(Date(endMs)), progress)
        }.take(limit)
        return EpgLookupResult.Resolved(parsed)
    }

    /** Clears in-memory data and closes the guide's HTTP owner. */
    fun close() {
        download.close()
        cache.clear()
        failures.clear()
        guideLookup.clear()
        guidesInitialized = false
    }

    /** Decodes Base64-encoded Xtream programme titles when valid, falling back to plain text. */
    private fun decodeTitle(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val decoded = runCatching {
            val bytes = Base64.getDecoder().decode(trimmed)
            val text = bytes.toString(Charsets.UTF_8)
            if (text.isNotBlank() && text.none { it.isISOControl() && !it.isWhitespace() }) text.trim() else null
        }.getOrNull()
        return decoded ?: trimmed
    }

    /** Extracts millisecond timestamps from either numeric epoch seconds or `yyyy-MM-dd HH:mm:ss` strings. */
    private fun parseEpochMs(obj: JsonObject, timestampKey: String, dateKey: String): Long? {
        val tsPrim = obj[timestampKey] as? JsonPrimitive
        val seconds = tsPrim?.longOrNull ?: tsPrim?.contentOrNull?.toLongOrNull()
        if (seconds != null && seconds > 0) return seconds * 1000L
        val rawDate = obj.str(dateKey).trim()
        if (rawDate.isEmpty()) return null
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).apply { isLenient = false }
        return runCatching { fmt.parse(rawDate)?.time }.getOrNull()
    }

    /** Returns the primitive string value for [key], or an empty string when missing. */
    private fun JsonObject.str(key: String): String =
        (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

    private companion object {
        const val GUIDES_URL = "https://iptv-org.github.io/api/guides.json"
        const val DAILY_BASE = "https://raw.githubusercontent.com/acidjesuz/EPGTalk/master"
        const val CACHE_TTL_MS = 7_200_000L
        const val FAILED_CACHE_TTL_MS = 1_800_000L
        const val METADATA_RETRY_MS = 30_000L
        val LATINO_LANGS = setOf("spa", "por", "es", "pt")
        val LATINO_TLDS = setOf("mx", "cl", "ar", "co", "pe", "br")
    }
}
