package com.kenjigames.ivids.data

data class GlobalSettings(
    val language: String = "en",
    val updateMode: String = "manual",
    val uiScale: String = "1.0",
    val delayAction: Int = 100,
)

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

// Source URLs can contain credentials. Avoid generated toString output for URL-bearing classes.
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
