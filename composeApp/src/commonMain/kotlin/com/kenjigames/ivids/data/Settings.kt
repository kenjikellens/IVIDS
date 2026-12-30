package com.kenjigames.ivids.data

/** Installation-wide display and behavior preferences shared across profiles. */
data class GlobalSettings(
    val language: String = "en",
    val updateMode: String = "manual",
    val uiScale: String = "1.0",
    val delayAction: Int = 100,
)

/** Per-profile playback, appearance, and Live TV source preferences without raw secret strings. */
class ProfileSettings(
    val playerProviders: List<Source>,
    val debridConfig: DebridConfig,
    val uiScale: String? = null,
    val accentColor: String = "#46d369",
    val m3uUrl: String = "",
    val playerProvider: String = "custom",
    val playerBaseUrl: String = "https://vidlink.pro",
    val playbackSourceOrder: List<String> = listOf("direct_http", "embed_servers", "debrid_primary"),
    val hasCustomSourceOrder: Boolean = false,
    val m3uPlaylists: List<Source> = emptyList(),
    val includeAdult: Boolean = false,
    val dataSaver: Boolean = false,
)

/** Configured media or playlist endpoint; avoids generated `toString` so credentialed URLs are never logged. */
class Source(
    val id: String,
    val name: String,
    val url: String,
    val isCustom: Boolean,
)

/** The API key belongs in platform secure storage. */
class DebridConfig(
    val primaryAddonUrl: String,
    val httpAddonUrl: String,
)

/** Canonical defaults matching the web application configuration registry. */
object AppConstants {
    val ACCENT_COLORS: List<Pair<String, String>> = listOf(
        "#46d369" to "settings.colors.green",
        "#e50914" to "settings.colors.red",
        "#00d4ff" to "settings.colors.blue",
        "#9146ff" to "settings.colors.purple",
        "#ff6b35" to "settings.colors.orange",
        "#ffd700" to "settings.colors.yellow"
    )

    val DELAY_OPTIONS: List<Triple<Int, String, String>> = listOf(
        Triple(0, "settings.delay0", "0ms (Instant)"),
        Triple(100, "settings.delay100", "100ms (Default)"),
        Triple(250, "settings.delay250", "250ms"),
        Triple(500, "settings.delay500", "500ms")
    )

    val DEFAULT_DEBRID_CONFIG = DebridConfig(
        primaryAddonUrl = "https://torrentio.strem.fun",
        httpAddonUrl = "https://addon.notorrent2.workers.dev"
    )

    val DEFAULT_PLAYBACK_SOURCE_ORDER: List<String> =
        listOf("direct_http", "embed_servers", "debrid_primary")

    /** Returns the built-in embed servers in their default priority order. */
    fun defaultPlayerProviders(): List<Source> = listOf(
        Source("vidlink", "VidLink (Server 1)", "https://vidlink.pro", false),
        Source("vidsrc_to", "VidSrc.to (Server 2)", "https://vidsrc.to/embed", false),
        Source("videasy", "Videasy (Server 3)", "https://player.videasy.net", false),
        Source("vidsrc_me", "VidSrc.me (Server 4)", "https://vidsrc.me/embed", false),
        Source("vidsrc_pm", "VidSrc.pm (Server 5)", "https://vidsrc.pm/embed", false),
        Source("2embed", "2Embed (Server 6)", "https://www.2embed.cc/embed", false),
        Source("vidjoy", "VidJoy (Server 7)", "https://vidjoy.pro/embed", false)
    )
}
