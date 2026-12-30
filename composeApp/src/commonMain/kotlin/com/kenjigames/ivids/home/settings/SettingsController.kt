package com.kenjigames.ivids.home.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kenjigames.ivids.data.AppConstants
import com.kenjigames.ivids.data.DebridConfig
import com.kenjigames.ivids.data.GlobalSettings
import com.kenjigames.ivids.data.I18nCatalog
import com.kenjigames.ivids.data.Profile
import com.kenjigames.ivids.data.ProfileSettings
import com.kenjigames.ivids.data.ProfileSettingsSnapshot
import com.kenjigames.ivids.data.SettingsRepository
import com.kenjigames.ivids.data.Source
import com.kenjigames.ivids.data.XtreamConfig
import kotlin.math.roundToInt

/** Outcome returned by settings mutations that perform input validation before persisting. */
sealed interface SettingsUpdateResult {
    /** Indicates the updated preference passed validation and was saved. */
    data object Saved : SettingsUpdateResult

    /** Indicates validation failed and includes a localization key with an English fallback. */
    data class Invalid(val messageKey: String, val fallbackMessage: String) : SettingsUpdateResult
}

/** Coordinates all settings state, validation, localization lookup, and encrypted persistence across platforms. */
class SettingsController(
    private val repository: SettingsRepository,
    initialCatalog: I18nCatalog,
    val platformLabel: String,
    val installedVersion: String,
    val owner: String = Profile.GUEST_ID,
    private val catalogLoader: ((String) -> I18nCatalog)? = null,
    private val onAppearanceChanged: () -> Unit = {}
) {
    /** Current installation-wide preferences synchronized with local storage. */
    var globalSettings by mutableStateOf(repository.loadGlobal())
        private set

    /** Current profile-scoped preferences and credential readiness flags for [owner]. */
    var profileSnapshot by mutableStateOf(repository.loadProfile(owner))
        private set

    /** Active localization catalog updated immediately when the user changes language. */
    var catalog by mutableStateOf(initialCatalog)
        private set

    /** Active `#RRGGBB` accent color configured on the current profile. */
    val accentColorHex: String get() = profileSnapshot.settings.accentColor

    /** Resolves a translation key from the active [I18nCatalog] with an English fallback. */
    fun text(key: String, defaultText: String = key): String = catalog.text(key, defaultText)

    /** Resolves a translation key and formats `{name}` placeholders using [arguments]. */
    fun format(key: String, defaultText: String, vararg arguments: Pair<String, String>): String =
        catalog.format(key, defaultText, *arguments)

    /** Reloads global and profile settings from [repository] and refreshes the language catalog if needed. */
    fun reload() {
        val loadedGlobal = repository.loadGlobal()
        globalSettings = loadedGlobal
        profileSnapshot = repository.loadProfile(owner)
        catalogLoader?.let { loader -> catalog = loader(loadedGlobal.language) }
    }

    /** Returns the effective numeric UI scale clamped within `[0.5, 2.0]`. */
    fun effectiveUiScale(): Double {
        val raw = profileSnapshot.settings.uiScale ?: globalSettings.uiScale
        return (raw.toDoubleOrNull() ?: 1.0).coerceIn(MIN_UI_SCALE, MAX_UI_SCALE)
    }

    /** Formats the active UI scale as a percentage string such as `"100%"`. */
    fun uiScalePercentLabel(): String = "${(effectiveUiScale() * 100.0).roundToInt()}%"

    /** Updates the interface language, refreshes the active catalog when a loader exists, and persists globally. */
    fun updateLanguage(languageCode: String): SettingsUpdateResult {
        val normalized = languageCode.trim().lowercase()
        val supported = I18nCatalog.AVAILABLE_LANGUAGES.any { it.code.equals(normalized, ignoreCase = true) }
        if (!supported) {
            return SettingsUpdateResult.Invalid("settings.language", "Unsupported language")
        }
        val nextGlobal = globalSettings.copy(language = normalized)
        repository.saveGlobal(nextGlobal)
        globalSettings = nextGlobal
        catalogLoader?.let { loader -> catalog = loader(normalized) }
        onAppearanceChanged()
        return SettingsUpdateResult.Saved
    }

    /** Adjusts the current UI scale by [delta], clamping between `0.5` and `2.0`, and persists both stores. */
    fun adjustUiScale(delta: Double): String =
        updateUiScale((effectiveUiScale() + delta).toString())

    /** Clamps [rawScale] to `[0.5, 2.0]`, persists the scale across global and profile settings, and notifies listeners. */
    fun updateUiScale(rawScale: String): String {
        val clamped = clampUiScale(rawScale)
        val nextGlobal = globalSettings.copy(uiScale = clamped)
        val nextProfile = copyProfileSettings(profileSnapshot.settings, uiScale = clamped)
        repository.saveGlobal(nextGlobal)
        repository.saveProfile(owner, nextProfile)
        globalSettings = nextGlobal
        profileSnapshot = repository.loadProfile(owner)
        onAppearanceChanged()
        return clamped
    }

    /** Validates and persists an `#RRGGBB` accent color for the active profile and notifies appearance listeners. */
    fun updateAccentColor(hexColor: String): SettingsUpdateResult {
        val trimmed = hexColor.trim()
        if (!isValidHexColor(trimmed)) {
            return SettingsUpdateResult.Invalid("settings.accentColor", "Accent color must be #RRGGBB")
        }
        val nextProfile = copyProfileSettings(profileSnapshot.settings, accentColor = trimmed)
        repository.saveProfile(owner, nextProfile)
        profileSnapshot = repository.loadProfile(owner)
        onAppearanceChanged()
        return SettingsUpdateResult.Saved
    }

    /** Updates the navigation/button response delay in milliseconds within `[0, 2000]` and persists globally. */
    fun updateDelayAction(delayMs: Int): SettingsUpdateResult {
        if (delayMs !in 0..2000) {
            return SettingsUpdateResult.Invalid("settings.delayAction", "Response delay must be between 0 and 2000ms")
        }
        val nextGlobal = globalSettings.copy(delayAction = delayMs)
        repository.saveGlobal(nextGlobal)
        globalSettings = nextGlobal
        return SettingsUpdateResult.Saved
    }

    /** Persists the adult content visibility preference and notifies appearance/catalog listeners. */
    fun updateAdultContent(enabled: Boolean): SettingsUpdateResult {
        val nextProfile = copyProfileSettings(profileSnapshot.settings, includeAdult = enabled)
        repository.saveProfile(owner, nextProfile)
        profileSnapshot = repository.loadProfile(owner)
        onAppearanceChanged()
        return SettingsUpdateResult.Saved
    }

    /** Persists the data saver mode preference and notifies appearance/network listeners. */
    fun updateDataSaver(enabled: Boolean): SettingsUpdateResult {
        val nextProfile = copyProfileSettings(profileSnapshot.settings, dataSaver = enabled)
        repository.saveProfile(owner, nextProfile)
        profileSnapshot = repository.loadProfile(owner)
        onAppearanceChanged()
        return SettingsUpdateResult.Saved
    }

    /** Normalizes and persists the custom playback source priority order across the three source tiers. */
    fun updateSourceOrder(order: List<String>): SettingsUpdateResult {
        val normalized = normalizeSourceOrder(order)
        val nextProfile = copyProfileSettings(
            profileSnapshot.settings,
            playbackSourceOrder = normalized,
            hasCustomSourceOrder = true
        )
        repository.saveProfile(owner, nextProfile)
        profileSnapshot = repository.loadProfile(owner)
        return SettingsUpdateResult.Saved
    }

    /** Validates every embed provider URL and persists the prioritized player provider list. */
    fun savePlayerProviders(providers: List<Source>): SettingsUpdateResult {
        if (providers.isEmpty()) {
            return SettingsUpdateResult.Invalid("settings.urlRequired", "Please enter a valid URL before saving.")
        }
        val sanitized = mutableListOf<Source>()
        providers.forEachIndexed { index, source ->
            val trimmedUrl = source.url.trim()
            if (!isValidHttpUrl(trimmedUrl)) {
                return SettingsUpdateResult.Invalid("settings.urlRequired", "Please enter a valid URL before saving.")
            }
            val cleanName = source.name.trim().ifBlank { "${text("settings.playerProvider", "Player Provider")} ${index + 1}" }
            val cleanId = source.id.trim().ifBlank { "custom_${index + 1}" }
            sanitized += Source(cleanId, cleanName, trimmedUrl, source.isCustom)
        }
        val nextProfile = copyProfileSettings(
            profileSnapshot.settings,
            playerProviders = sanitized,
            playerBaseUrl = sanitized.first().url
        )
        repository.saveProfile(owner, nextProfile)
        profileSnapshot = repository.loadProfile(owner)
        return SettingsUpdateResult.Saved
    }

    /** Reads the active Real-Debrid API token from secure storage or `.env` backup for editing. */
    fun loadDebridApiKey(): String = repository.loadDebridApiKey(owner)

    /** Validates addon URLs and persists Real-Debrid and Stremio addon settings to encrypted storage. */
    fun saveDebridConfig(
        apiKey: String?,
        primaryAddonUrl: String,
        httpAddonUrl: String
    ): SettingsUpdateResult {
        val cleanPrimary = primaryAddonUrl.trim()
        val cleanHttp = httpAddonUrl.trim()
        if (!isValidHttpUrl(cleanPrimary) || !isValidHttpUrl(cleanHttp)) {
            return SettingsUpdateResult.Invalid("settings.urlRequired", "Please enter a valid URL before saving.")
        }
        val nextProfile = copyProfileSettings(
            profileSnapshot.settings,
            debridConfig = DebridConfig(cleanPrimary, cleanHttp)
        )
        repository.saveProfile(owner, nextProfile, apiKeyUpdate = apiKey?.trim())
        profileSnapshot = repository.loadProfile(owner)
        return SettingsUpdateResult.Saved
    }

    /** Validates every M3U playlist URL and persists the prioritized Live TV playlist list. */
    fun saveM3uPlaylists(playlists: List<Source>): SettingsUpdateResult {
        val sanitized = mutableListOf<Source>()
        playlists.forEachIndexed { index, source ->
            val trimmedUrl = source.url.trim()
            if (!isValidHttpUrl(trimmedUrl)) {
                return SettingsUpdateResult.Invalid("settings.urlRequired", "Please enter a valid URL before saving.")
            }
            val cleanName = source.name.trim().ifBlank { "${text("playlists.type_label", "Playlist")} ${index + 1}" }
            val cleanId = source.id.trim().ifBlank { "m3u_${index + 1}" }
            sanitized += Source(cleanId, cleanName, trimmedUrl, source.isCustom)
        }
        val nextProfile = copyProfileSettings(
            profileSnapshot.settings,
            m3uPlaylists = sanitized,
            m3uUrl = sanitized.firstOrNull()?.url.orEmpty()
        )
        repository.saveProfile(owner, nextProfile)
        profileSnapshot = repository.loadProfile(owner)
        return SettingsUpdateResult.Saved
    }

    /** Validates and persists Xtream Codes credentials, or clears them when all fields are blank. */
    fun saveXtreamConfig(server: String, username: String, password: String): SettingsUpdateResult {
        val cleanServer = server.trim()
        val cleanUser = username.trim()
        val cleanPass = password.trim()
        if (cleanServer.isEmpty() && cleanUser.isEmpty() && cleanPass.isEmpty()) {
            return clearXtreamConfig()
        }
        if (!isValidHttpUrl(cleanServer) || cleanUser.isEmpty() || cleanPass.isEmpty()) {
            return SettingsUpdateResult.Invalid("settings.urlRequired", "Please enter a valid URL before saving.")
        }
        repository.saveProfile(
            owner,
            profileSnapshot.settings,
            xtreamUpdate = XtreamConfig(cleanServer, cleanUser, cleanPass)
        )
        profileSnapshot = repository.loadProfile(owner)
        return SettingsUpdateResult.Saved
    }

    /** Removes any stored Xtream Codes credentials for the active profile. */
    fun clearXtreamConfig(): SettingsUpdateResult {
        repository.saveProfile(owner, profileSnapshot.settings, clearXtream = true)
        profileSnapshot = repository.loadProfile(owner)
        return SettingsUpdateResult.Saved
    }

    /** Validates and persists the application update mode (`auto`, `manual`, `advanced`, or `none`). */
    fun updateUpdateMode(mode: String): SettingsUpdateResult {
        val normalized = mode.trim().lowercase()
        if (normalized !in VALID_UPDATE_MODES) {
            return SettingsUpdateResult.Invalid("settings.updateMode", "Invalid update mode")
        }
        val nextGlobal = globalSettings.copy(updateMode = normalized)
        repository.saveGlobal(nextGlobal)
        globalSettings = nextGlobal
        return SettingsUpdateResult.Saved
    }

    /** Returns the localized display label for a playback source tier identifier. */
    fun tierLabel(tierId: String): String = when (tierId) {
        "direct_http" -> text("settings.tierDirectHttp", "Direct HTTP (Free)")
        "debrid_primary" -> text("settings.tierDebridPrimary", "Primary Debrid")
        "embed_servers" -> text("settings.tierEmbedServers", "Embed Servers (1-7)")
        else -> tierId
    }

    /** Creates a modified copy of [ProfileSettings] without exposing credentials via `data class` synthesis. */
    private fun copyProfileSettings(
        base: ProfileSettings,
        playerProviders: List<Source> = base.playerProviders,
        debridConfig: DebridConfig = base.debridConfig,
        uiScale: String? = base.uiScale,
        accentColor: String = base.accentColor,
        m3uUrl: String = base.m3uUrl,
        playerProvider: String = base.playerProvider,
        playerBaseUrl: String = base.playerBaseUrl,
        playbackSourceOrder: List<String> = base.playbackSourceOrder,
        hasCustomSourceOrder: Boolean = base.hasCustomSourceOrder,
        m3uPlaylists: List<Source> = base.m3uPlaylists,
        includeAdult: Boolean = base.includeAdult,
        dataSaver: Boolean = base.dataSaver
    ): ProfileSettings = ProfileSettings(
        playerProviders = playerProviders,
        debridConfig = debridConfig,
        uiScale = uiScale,
        accentColor = accentColor,
        m3uUrl = m3uUrl,
        playerProvider = playerProvider,
        playerBaseUrl = playerBaseUrl,
        playbackSourceOrder = playbackSourceOrder,
        hasCustomSourceOrder = hasCustomSourceOrder,
        m3uPlaylists = m3uPlaylists,
        includeAdult = includeAdult,
        dataSaver = dataSaver
    )

    companion object {
        const val MIN_UI_SCALE = 0.5
        const val MAX_UI_SCALE = 2.0
        val VALID_UPDATE_MODES = setOf("auto", "manual", "advanced", "none")
        private val HEX_COLOR_PATTERN = Regex("^#[0-9a-fA-F]{6}$")
        private val HOST_SEGMENT_PATTERN = Regex("^[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)*$")

        /** Checks whether [raw] is a 6-digit `#RRGGBB` hexadecimal color string. */
        fun isValidHexColor(raw: String): Boolean = HEX_COLOR_PATTERN.matches(raw.trim())

        /** Checks whether [raw] is a syntactically valid `http://` or `https://` URL with a host. */
        fun isValidHttpUrl(raw: String): Boolean {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() || it.isISOControl() }) return false
            val schemeSeparator = trimmed.indexOf("://")
            if (schemeSeparator <= 0) return false
            val scheme = trimmed.substring(0, schemeSeparator).lowercase()
            if (scheme != "http" && scheme != "https") return false
            val remainder = trimmed.substring(schemeSeparator + 3)
            val authority = remainder.substringBefore('/').substringBefore('?').substringBefore('#')
            if (authority.isEmpty()) return false
            val hostPort = authority.substringAfterLast('@')
            if (hostPort.isEmpty()) return false
            return if (hostPort.startsWith("[")) {
                val closeBracket = hostPort.indexOf(']')
                if (closeBracket <= 1) return false
                val portSuffix = hostPort.substring(closeBracket + 1)
                portSuffix.isEmpty() || isValidPortSuffix(portSuffix)
            } else {
                val colon = hostPort.indexOf(':')
                val host = if (colon >= 0) hostPort.substring(0, colon) else hostPort
                val portSuffix = if (colon >= 0) hostPort.substring(colon) else ""
                HOST_SEGMENT_PATTERN.matches(host) && (portSuffix.isEmpty() || isValidPortSuffix(portSuffix))
            }
        }

        /** Clamps [raw] to the `[0.5, 2.0]` interval rounded to one decimal place. */
        fun clampUiScale(raw: String): String = SettingsRepository.clampUiScale(raw)

        /** Deduplicates [order] against canonical source tiers and appends any omitted tiers. */
        fun normalizeSourceOrder(order: List<String>): List<String> {
            val valid = AppConstants.DEFAULT_PLAYBACK_SOURCE_ORDER
            val result = mutableListOf<String>()
            for (tier in order) {
                if (tier in valid && tier !in result) result += tier
            }
            for (tier in valid) {
                if (tier !in result) result += tier
            }
            return result
        }

        /** Validates a `:port` authority suffix as an integer within TCP range `1..65535`. */
        private fun isValidPortSuffix(suffix: String): Boolean {
            if (!suffix.startsWith(":")) return false
            val port = suffix.drop(1).toIntOrNull() ?: return false
            return port in 1..65535
        }
    }
}
