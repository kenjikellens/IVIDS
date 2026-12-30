package com.kenjigames.ivids.player

import com.kenjigames.ivids.data.AppConstants
import com.kenjigames.ivids.data.Source
import io.ktor.http.Url

/** Platform boundary for displaying third-party embed streams and YouTube trailers. */
interface EmbedPlayerPort {
    /** Opens the embed player for [url] with available [servers] and [activeServerId] selected. */
    fun openEmbed(url: String, title: String, servers: List<WebServer>, activeServerId: String)

    /** Opens a YouTube trailer identified by [ytKey] with display [title]. */
    fun openTrailer(ytKey: String, title: String)

    /** Closes any active embed or trailer surface and releases browser resources. */
    fun close()
}

/** Builds and validates embed URLs for built-in servers, custom endpoints, and YouTube trailers. */
object EmbedUrlBuilder {
    private const val EMBED_PARAMS = "autoplay=true&autoPlay=true&ds_lang=en"
    private val youtubeKeyPattern = Regex("""^[\w-]{11}$""")
    private val ipv6GlobalUnicast = Regex("""^[23][0-9a-f]{3}:""", RegexOption.IGNORE_CASE)
    private val ipv6Reserved = Regex("""^(?:2001:db8|2001:0:|2002:)""", RegexOption.IGNORE_CASE)

    /** Builds a validated embed URL for [tmdbId] using [serverId] or [servers], or `null` when unsafe. */
    fun buildEmbedUrl(
        tmdbId: String,
        mediaType: String,
        season: Int = 1,
        episode: Int = 1,
        serverId: String? = null,
        servers: List<Source> = AppConstants.defaultPlayerProviders(),
        fallbackBaseUrl: String? = null
    ): String? {
        val cleanId = tmdbId.trim()
        if (cleanId.isEmpty() || mediaType !in listOf("movie", "tv")) return null
        val selected = if (serverId != null) servers.firstOrNull { it.id == serverId } else servers.firstOrNull()
        val rawBase = (selected?.url ?: fallbackBaseUrl ?: AppConstants.defaultPlayerProviders().first().url)
            .trim()
            .trimEnd('/')
        if (rawBase.isEmpty()) return null
        val url = if (mediaType == "tv") {
            val safeSeason = season.coerceAtLeast(0)
            val safeEpisode = episode.coerceAtLeast(1)
            "$rawBase/tv/$cleanId/$safeSeason/$safeEpisode?$EMBED_PARAMS"
        } else {
            "$rawBase/movie/$cleanId?$EMBED_PARAMS"
        }
        return url.takeIf(::isSafeEmbedUrl)
    }

    /** Builds a validated embed URL directly from a [Source] endpoint, or `null` when unsafe. */
    fun buildFromSource(
        source: Source,
        tmdbId: String,
        mediaType: String,
        season: Int = 1,
        episode: Int = 1
    ): String? = buildEmbedUrl(
        tmdbId = tmdbId,
        mediaType = mediaType,
        season = season,
        episode = episode,
        serverId = source.id,
        servers = listOf(source),
        fallbackBaseUrl = source.url
    )

    /** Builds a validated YouTube trailer embed URL for an 11-character [ytKey], or `null` if invalid. */
    fun buildTrailerUrl(ytKey: String): String? {
        val cleanKey = ytKey.trim()
        if (!youtubeKeyPattern.matches(cleanKey)) return null
        val url = "https://www.youtube.com/embed/$cleanKey?autoplay=1&enablejsapi=1"
        return url.takeIf(::isSafeEmbedUrl)
    }

    /**
     * Validates that [rawUrl] uses HTTP(S), carries no embedded credentials,
     * and does not target localhost, private networks, or cloud metadata hosts.
     */
    fun isSafeEmbedUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return false
        val parsed = runCatching { Url(trimmed) }.getOrNull() ?: return false
        val scheme = parsed.protocol.name.lowercase()
        if ((scheme != "https" && scheme != "http") || parsed.user != null || parsed.password != null) {
            return false
        }
        val host = parsed.host.lowercase().trimStart('[').trimEnd(']')
        if (host.isEmpty() || host == "localhost" || host == "metadata" ||
            host.endsWith(".localhost") || host.endsWith(".local") || host == "metadata.google.internal"
        ) {
            return false
        }
        if (host.all { it in '0'..'9' }) return false
        if (host.contains(':')) {
            return ipv6GlobalUnicast.containsMatchIn(host) && !ipv6Reserved.containsMatchIn(host)
        }
        val parts = host.split('.')
        if (parts.size == 4) {
            val octets = parts.map { it.toIntOrNull() }
            if (octets.all { it != null && it in 0..255 }) {
                val a = octets[0]!!
                val b = octets[1]!!
                if (a == 0 || a == 10 || a == 127 || a >= 224 ||
                    (a == 169 && b == 254) ||
                    (a == 172 && b in 16..31) ||
                    (a == 192 && b == 168) ||
                    (a == 100 && b in 64..127) ||
                    (a == 198 && (b == 18 || b == 19))
                ) {
                    return false
                }
            }
        }
        return true
    }
}
