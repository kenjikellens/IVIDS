package com.kenjigames.ivids.player.vod

import com.kenjigames.ivids.player.StreamSource
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.Parameters
import io.ktor.http.Url
import io.ktor.http.encodeURLParameter
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Network-backed [VodProviderPort] querying Stremio HTTP/Debrid addons and Real-Debrid REST APIs.
 *
 * All URL building and credential lookups stay bounded to the active profile owner.
 */
internal class NetworkVodProvider(
    private val tokenProvider: (owner: String) -> String,
    private val client: HttpClient = defaultClient(),
    private val ownsClient: Boolean = true,
    private val realDebridBaseUrl: String = REAL_DEBRID_API_BASE
) : VodProviderPort {
    private val cacheMutex = Mutex()
    private val premiumCache = mutableMapOf<String, Boolean>()

    /** Fetches raw candidate descriptors from the configured Direct HTTP or Debrid Stremio addon. */
    override suspend fun lookup(
        tier: VodTier,
        media: VodMediaIdentity,
        configuration: VodConfiguration
    ): List<VodRawCandidate> {
        if (media.imdbId.isBlank()) return emptyList()
        val addonUrl = when (tier) {
            VodTier.DirectHttp -> configuration.addons.httpAddonUrl
            VodTier.Debrid -> {
                val token = tokenProvider(configuration.owner).trim()
                if (token.isEmpty()) return emptyList()
                buildDebridBaseUrl(configuration.addons.primaryAddonUrl, token)
            }
            VodTier.Embed -> return emptyList()
        }
        val endpoint = buildStreamEndpoint(addonUrl, media) ?: return emptyList()
        val response = try {
            client.get(endpoint)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return emptyList()
        }
        if (!response.status.isSuccess()) return emptyList()
        return parseStreamsJson(response.bodyAsText())
    }

    /** Checks whether the profile owner has a non-blank Real-Debrid token available. */
    override suspend fun hasDebridCredentials(configuration: VodConfiguration): Boolean =
        tokenProvider(configuration.owner).trim().isNotEmpty()

    /** Verifies whether the owner's Real-Debrid token has an active Premium subscription, cached per key. */
    override suspend fun hasDebridPremium(configuration: VodConfiguration): Boolean {
        val token = tokenProvider(configuration.owner).trim()
        if (token.isEmpty()) return false
        cacheMutex.withLock {
            premiumCache[token]?.let { return it }
        }
        val active = try {
            val response = client.get("${realDebridBaseUrl.trimEnd('/')}/user") {
                header(HttpHeaders.Authorization, "Bearer $token")
            }
            when {
                response.status.isSuccess() -> parseUserPremium(response.bodyAsText())
                response.status.value == 401 || response.status.value == 403 -> false
                else -> return false
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return false
        }
        cacheMutex.withLock { premiumCache[token] = active }
        return active
    }

    /** Extracts a normalized lowercase host key for cooldown tracking from a validated HTTP(S) URL. */
    override fun canonicalHost(rawUrl: String): String {
        val parsed = safeHttpUrl(rawUrl) ?: return ""
        val host = parsed.host.lowercase()
        return if (parsed.specifiedPort != 0 && parsed.specifiedPort != parsed.protocol.defaultPort) {
            "$host:${parsed.specifiedPort}"
        } else host
    }

    /** Maps a direct HTTP candidate URL to a [VodResolvedStream] without issuing network calls. */
    override fun directStream(candidate: VodCandidate, configuration: VodConfiguration): VodResolvedStream? {
        val parsed = safeHttpUrl(candidate.raw.url) ?: return null
        return VodResolvedStream(StreamSource(parsed.toString()), canonicalHost(parsed.toString()))
    }

    /** Resolves either a direct HTTPS Debrid link or a BitTorrent infoHash via Real-Debrid REST APIs. */
    override suspend fun resolveDebrid(
        candidate: VodCandidate,
        configuration: VodConfiguration
    ): VodResolvedStream? {
        safeHttpUrl(candidate.raw.url)?.let { direct ->
            return VodResolvedStream(StreamSource(direct.toString()), canonicalHost(direct.toString()))
        }
        val infoHash = candidate.raw.providerReference?.trim().orEmpty()
        if (infoHash.isEmpty()) return null
        val token = tokenProvider(configuration.owner).trim()
        if (token.isEmpty()) return null

        val base = realDebridBaseUrl.trimEnd('/')
        return try {
            val addResp = client.post("$base/torrents/addMagnet") {
                header(HttpHeaders.Authorization, "Bearer $token")
                setBody(FormDataContent(Parameters.build { append("magnet", "magnet:?xt=urn:btih:$infoHash") }))
            }
            if (!addResp.status.isSuccess()) return null
            val torrentId = parseTorrentId(addResp.bodyAsText()) ?: return null

            var fileId: Int? = null
            for (attempt in 0 until 4) {
                if (attempt > 0) kotlinx.coroutines.delay(350)
                val infoResp = client.get("$base/torrents/info/$torrentId") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                }
                if (!infoResp.status.isSuccess()) return null
                fileId = selectTorrentFileId(infoResp.bodyAsText(), candidate.raw.fileIndex)
                if (fileId != null) break
            }
            if (fileId == null) return null

            val selectResp = client.post("$base/torrents/selectFiles/$torrentId") {
                header(HttpHeaders.Authorization, "Bearer $token")
                setBody(FormDataContent(Parameters.build { append("files", fileId.toString()) }))
            }
            if (!selectResp.status.isSuccess()) return null

            var firstLink: String? = null
            for (attempt in 0 until 6) {
                if (attempt > 0) kotlinx.coroutines.delay(450)
                val afterInfoResp = client.get("$base/torrents/info/$torrentId") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                }
                if (!afterInfoResp.status.isSuccess()) return null
                firstLink = parseInfoLinks(afterInfoResp.bodyAsText()).firstOrNull()
                if (firstLink != null) break
            }
            if (firstLink == null) return null

            val unrestrictResp = client.post("$base/unrestrict/link") {
                header(HttpHeaders.Authorization, "Bearer $token")
                setBody(FormDataContent(Parameters.build { append("link", firstLink) }))
            }
            if (!unrestrictResp.status.isSuccess()) return null
            val downloadUrl = parseUnrestrictDownload(unrestrictResp.bodyAsText()) ?: return null
            val safeDownload = safeHttpUrl(downloadUrl) ?: return null
            VodResolvedStream(StreamSource(safeDownload.toString()), canonicalHost(safeDownload.toString()))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    /** Closes the internal Ktor [HttpClient] when owned by this provider. */
    fun close() {
        if (ownsClient) client.close()
    }

    /** Pure URL builders, JSON payload parsers, and HTTP client helpers for [NetworkVodProvider]. */
    companion object {
        private const val REAL_DEBRID_API_BASE = "https://api.real-debrid.com/rest/1.0"
        private val manifestSuffix = Regex("""/manifest\.json$""", RegexOption.IGNORE_CASE)
        private val videoFilePattern = Regex("""\.(mp4|mkv|webm|avi|mov|m4v)$""", RegexOption.IGNORE_CASE)

        /** Injects Torrentio or Comet Real-Debrid configuration when a bare addon host URL is provided. */
        @OptIn(ExperimentalEncodingApi::class)
        internal fun buildDebridBaseUrl(rawAddonUrl: String, token: String): String {
            var base = rawAddonUrl.trim().replace(manifestSuffix, "").trimEnd('/')
            if (base.isEmpty() || token.isBlank()) return base
            val parsed = runCatching { Url(base) }.getOrNull() ?: return base
            val pathOnly = parsed.encodedPath.trim('/')
            val hasCredentials = parsed.user != null || parsed.password != null
            if (pathOnly.isEmpty() && parsed.protocol.name.equals("https", ignoreCase = true) && !hasCredentials) {
                val host = parsed.host.lowercase()
                if (host == "torrentio.strem.fun") {
                    val encodedConfig = "sort=qualitysize|realdebrid=$token".encodeURLParameter()
                    base = "$base/$encodedConfig"
                } else if (host == "comet.elfhosted.com") {
                    val payload = buildJsonObject {
                        put("debridService", "realdebrid")
                        put("debridApiKey", token)
                    }.toString()
                    val encoded = Base64.Default.encode(payload.encodeToByteArray())
                    base = "$base/$encoded"
                }
            }
            return base
        }

        /** Constructs the Stremio `/stream/{movie|series}/{id}.json` URL for [media], or `null` when invalid. */
        internal fun buildStreamEndpoint(addonBaseUrl: String, media: VodMediaIdentity): String? {
            val cleanBase = addonBaseUrl.trim().replace(manifestSuffix, "").trimEnd('/')
            if (safeHttpUrl(cleanBase) == null || media.imdbId.isBlank()) return null
            val stremioType = if (media.mediaType == "tv") "series" else "movie"
            val streamId = if (stremioType == "series") {
                "${media.imdbId.trim()}:${media.season}:${media.episode}"
            } else {
                media.imdbId.trim()
            }
            return "$cleanBase/stream/${stremioType.encodeURLParameter()}/${streamId.encodeURLParameter()}.json"
        }

        /** Parses a Stremio stream JSON payload into [VodRawCandidate] items. */
        internal fun parseStreamsJson(rawJson: String): List<VodRawCandidate> {
            val root = runCatching { Json.parseToJsonElement(rawJson) as? JsonObject }.getOrNull()
                ?: return emptyList()
            val streams = root["streams"] as? JsonArray ?: return emptyList()
            return streams.mapNotNull { element ->
                val item = element as? JsonObject ?: return@mapNotNull null
                val url = item.string("url").orEmpty().trim()
                val infoHash = item.string("infoHash")?.trim()?.takeIf { it.isNotEmpty() }
                if (url.isEmpty() && infoHash == null) return@mapNotNull null
                VodRawCandidate(
                    url = url,
                    name = item.string("name").orEmpty(),
                    title = item.string("title").orEmpty(),
                    description = item.string("description").orEmpty(),
                    providerReference = infoHash,
                    fileIndex = item.int("fileIdx")
                )
            }
        }

        /** Determines whether a Real-Debrid `/user` JSON payload indicates an active Premium account. */
        internal fun parseUserPremium(rawJson: String): Boolean {
            val root = runCatching { Json.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return false
            val type = root.string("type")
            val premiumSeconds = (root["premium"] as? JsonPrimitive)?.longOrNull ?: 0L
            return type.equals("premium", ignoreCase = true) || premiumSeconds > 0L
        }

        /** Extracts the torrent ID returned by Real-Debrid `/torrents/addMagnet`. */
        internal fun parseTorrentId(rawJson: String): String? {
            val root = runCatching { Json.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return null
            return root.string("id")?.trim()?.takeIf { it.isNotEmpty() }
        }

        /** Selects the target file ID from Real-Debrid `/torrents/info/{id}` by [fileIndex] or largest video file. */
        internal fun selectTorrentFileId(rawJson: String, fileIndex: Int?): Int? {
            val root = runCatching { Json.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return null
            val files = (root["files"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            if (files.isEmpty()) return null
            if (fileIndex != null && fileIndex in files.indices) {
                files[fileIndex].int("id")?.let { return it }
            }
            val videoFiles = files.filter { videoFilePattern.containsMatchIn(it.string("path").orEmpty()) }
            val pool = videoFiles.ifEmpty { files }
            return pool.maxByOrNull { (it["bytes"] as? JsonPrimitive)?.longOrNull ?: 0L }?.int("id")
        }

        /** Extracts unrestricted-ready hoster links from Real-Debrid `/torrents/info/{id}`. */
        internal fun parseInfoLinks(rawJson: String): List<String> {
            val root = runCatching { Json.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return emptyList()
            val links = root["links"] as? JsonArray ?: return emptyList()
            return links.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { u -> u.isNotEmpty() } }
        }

        /** Extracts the direct download HTTPS URL from Real-Debrid `/unrestrict/link`. */
        internal fun parseUnrestrictDownload(rawJson: String): String? {
            val root = runCatching { Json.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return null
            return root.string("download")?.trim()?.takeIf { it.isNotEmpty() }
        }

        /** Validates that [rawUrl] is an HTTP(S) URL without embedded credentials. */
        internal fun safeHttpUrl(rawUrl: String): Url? {
            val trimmed = rawUrl.trim()
            if (trimmed.isEmpty()) return null
            val parsed = runCatching { Url(trimmed) }.getOrNull() ?: return null
            val scheme = parsed.protocol.name.lowercase()
            if ((scheme != "http" && scheme != "https") || parsed.user != null || parsed.password != null) return null
            if (parsed.host.isBlank()) return null
            return parsed
        }

        /** Extracts a string field from a JSON object, or returns `null`. */
        private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

        /** Extracts an integer field from a JSON object, or returns `null`. */
        private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

        /** Creates the default Ktor OkHttp client with VOD connect and request timeouts. */
        private fun defaultClient(): HttpClient = HttpClient(OkHttp) {
            followRedirects = true
            install(HttpTimeout) {
                connectTimeoutMillis = 5_000
                requestTimeoutMillis = 15_000
            }
        }
    }
}
