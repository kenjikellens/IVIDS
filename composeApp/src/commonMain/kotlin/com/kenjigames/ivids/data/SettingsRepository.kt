package com.kenjigames.ivids.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Optional Xtream Codes Live TV credentials held outside unencrypted SQLite storage. */
class XtreamConfig(
    val server: String,
    val username: String,
    val password: String
) {
    /** Returns a redacted representation so Xtream credentials are never printed in logs. */
    override fun toString() = "XtreamConfig"
}

/** Combined non-secret profile settings and credential readiness indicators for UI and VOD resolution. */
data class ProfileSettingsSnapshot(
    val settings: ProfileSettings,
    val apiKeyConfigured: Boolean,
    val envBackupAvailable: Boolean,
    val xtream: XtreamConfig?
)

/** Port for reading and persisting global installation settings in the local database. */
interface InstallationSettingsPort {
    /** Reads the installation-wide global settings. */
    fun loadGlobal(): GlobalSettings

    /** Persists updated installation-wide global settings. */
    fun saveGlobal(settings: GlobalSettings)
}

/** Synchronizes GlobalSettings and encrypted ProfileSettings across SQLite and platform secure storage. */
class SettingsRepository(
    private val installation: InstallationSettingsPort,
    private val secure: SecurePreferenceStore
) {
    /** Convenience constructor wrapping a store factory in an [InstallationSettingsPort]. */
    constructor(openStore: () -> LibraryStore, secure: SecurePreferenceStore) : this(
        installation = object : InstallationSettingsPort {
            override fun loadGlobal(): GlobalSettings {
                val store = openStore()
                return try { store.globalSettings() } finally { store.close() }
            }

            override fun saveGlobal(settings: GlobalSettings) {
                val store = openStore()
                try { store.updateGlobalSettings(settings) } finally { store.close() }
            }
        },
        secure = secure
    )

    /** Reads global installation preferences, preferring the encrypted preference store when present. */
    fun loadGlobal(): GlobalSettings {
        val dbGlobal = installation.loadGlobal()
        val secureJson = secure.getString(GLOBAL_KEY)?.let(::parseObject) ?: return dbGlobal
        return GlobalSettings(
            language = secureJson.text("language") ?: dbGlobal.language,
            updateMode = secureJson.text("updateMode") ?: dbGlobal.updateMode,
            uiScale = secureJson.text("uiScale") ?: dbGlobal.uiScale,
            delayAction = secureJson.int("delayAction") ?: dbGlobal.delayAction
        )
    }

    /** Persists global preferences to both the encrypted preference store and SQLite installation row. */
    fun saveGlobal(settings: GlobalSettings) {
        val normalized = settings.copy(
            uiScale = clampUiScale(settings.uiScale),
            delayAction = settings.delayAction.coerceIn(0, 2000)
        )
        val payload = buildJsonObject {
            put("language", normalized.language)
            put("updateMode", normalized.updateMode)
            put("uiScale", normalized.uiScale)
            put("delayAction", normalized.delayAction)
        }.toString()
        secure.setString(GLOBAL_KEY, payload)
        installation.saveGlobal(normalized)
    }

    /** Loads profile-scoped settings and credential status for [owner] without exposing the API key string. */
    fun loadProfile(owner: String): ProfileSettingsSnapshot {
        val raw = secure.getString(profileKey(owner))?.let(::parseObject)
        val defaults = AppConstants.defaultPlayerProviders()
        if (raw == null) {
            val envReady = secure.hasEnvDebridBackup()
            return ProfileSettingsSnapshot(
                settings = ProfileSettings(
                    playerProviders = defaults,
                    debridConfig = AppConstants.DEFAULT_DEBRID_CONFIG
                ),
                apiKeyConfigured = false,
                envBackupAvailable = envReady,
                xtream = null
            )
        }
        val providers = parseSources(raw["playerProviders"] as? JsonArray).ifEmpty { defaults }
        val debridObj = raw["debridConfig"] as? JsonObject
        val apiKey = debridObj?.text("apiKey").orEmpty().trim()
        val debridConfig = DebridConfig(
            primaryAddonUrl = debridObj?.text("primaryAddonUrl")?.takeIf { it.isNotBlank() }
                ?: AppConstants.DEFAULT_DEBRID_CONFIG.primaryAddonUrl,
            httpAddonUrl = debridObj?.text("httpAddonUrl")?.takeIf { it.isNotBlank() }
                ?: AppConstants.DEFAULT_DEBRID_CONFIG.httpAddonUrl
        )
        val m3uPlaylists = parseM3uPlaylists(raw)
        val legacyM3u = raw.text("m3uUrl").orEmpty().trim()
        val baseUrl = raw.text("playerBaseUrl")?.takeIf { it.isNotBlank() }
            ?: providers.firstOrNull()?.url ?: "https://vidlink.pro"
        val order = (raw["playbackSourceOrder"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            .ifEmpty {
                if (apiKey.isNotEmpty()) listOf("direct_http", "debrid_primary", "embed_servers")
                else AppConstants.DEFAULT_PLAYBACK_SOURCE_ORDER
            }
        val settings = ProfileSettings(
            playerProviders = providers,
            debridConfig = debridConfig,
            uiScale = raw.text("uiScale"),
            accentColor = raw.text("accentColor")?.takeIf { it.matches(Regex("#[0-9a-fA-F]{6}")) } ?: "#46d369",
            m3uUrl = m3uPlaylists.firstOrNull()?.url ?: legacyM3u,
            playerProvider = raw.text("playerProvider") ?: "custom",
            playerBaseUrl = baseUrl,
            playbackSourceOrder = order,
            hasCustomSourceOrder = raw.bool("hasCustomSourceOrder") == true,
            m3uPlaylists = m3uPlaylists,
            includeAdult = raw.bool("includeAdult") == true,
            dataSaver = raw.bool("dataSaver") == true
        )
        val xtreamServer = raw.text("xtreamServer").orEmpty().trim()
        val xtreamUser = raw.text("xtreamUser").orEmpty().trim()
        val xtreamPass = raw.text("xtreamPassword").orEmpty().trim()
        val xtream = if (xtreamServer.isNotEmpty() && xtreamUser.isNotEmpty() && xtreamPass.isNotEmpty()) {
            XtreamConfig(xtreamServer, xtreamUser, xtreamPass)
        } else null
        return ProfileSettingsSnapshot(
            settings = settings,
            apiKeyConfigured = apiKey.isNotEmpty(),
            envBackupAvailable = secure.hasEnvDebridBackup(),
            xtream = xtream
        )
    }

    /** Reads the active Real-Debrid token from secure storage or the platform `.env` backup. */
    fun loadDebridApiKey(owner: String): String {
        val raw = secure.getString(profileKey(owner))?.let(::parseObject)
        val stored = (raw?.get("debridConfig") as? JsonObject)?.text("apiKey").orEmpty().trim()
        return stored.ifEmpty { secure.resolveEnvDebridToken().orEmpty() }
    }

    /** Saves profile settings and optionally updates the Real-Debrid key or Xtream credentials. */
    fun saveProfile(
        owner: String,
        settings: ProfileSettings,
        apiKeyUpdate: String? = null,
        xtreamUpdate: XtreamConfig? = null,
        clearXtream: Boolean = false
    ) {
        val existingRaw = secure.getString(profileKey(owner))?.let(::parseObject)
        val existingKey = (existingRaw?.get("debridConfig") as? JsonObject)?.text("apiKey").orEmpty()
        val resolvedKey = (apiKeyUpdate ?: existingKey).trim()
        val existingXtream = if (clearXtream) null else xtreamUpdate ?: loadProfile(owner).xtream
        val providers = settings.playerProviders.ifEmpty { AppConstants.defaultPlayerProviders() }
        val order = if (settings.hasCustomSourceOrder) {
            settings.playbackSourceOrder.ifEmpty { AppConstants.DEFAULT_PLAYBACK_SOURCE_ORDER }
        } else if (resolvedKey.isNotEmpty()) {
            listOf("direct_http", "debrid_primary", "embed_servers")
        } else {
            AppConstants.DEFAULT_PLAYBACK_SOURCE_ORDER
        }
        val payload = buildJsonObject {
            settings.uiScale?.let { put("uiScale", clampUiScale(it)) }
            put("accentColor", settings.accentColor)
            put("m3uUrl", settings.m3uPlaylists.firstOrNull()?.url ?: settings.m3uUrl)
            put("playerProvider", settings.playerProvider)
            put("playerBaseUrl", providers.firstOrNull()?.url ?: settings.playerBaseUrl)
            putJsonArray("playerProviders") {
                for (provider in providers) addJsonObject {
                    put("id", provider.id)
                    put("name", provider.name)
                    put("url", provider.url)
                    put("isCustom", provider.isCustom)
                }
            }
            putJsonArray("playbackSourceOrder") {
                for (tier in order) add(tier)
            }
            put("hasCustomSourceOrder", settings.hasCustomSourceOrder)
            putJsonObject("debridConfig") {
                put("apiKey", resolvedKey)
                put("primaryAddonUrl", settings.debridConfig.primaryAddonUrl)
                put("httpAddonUrl", settings.debridConfig.httpAddonUrl)
            }
            putJsonArray("m3uPlaylists") {
                for (playlist in settings.m3uPlaylists) addJsonObject {
                    put("id", playlist.id)
                    put("name", playlist.name)
                    put("url", playlist.url)
                    put("isCustom", playlist.isCustom)
                }
            }
            put("includeAdult", settings.includeAdult)
            put("dataSaver", settings.dataSaver)
            if (existingXtream != null) {
                put("xtreamServer", existingXtream.server)
                put("xtreamUser", existingXtream.username)
                put("xtreamPassword", existingXtream.password)
            }
        }.toString()
        secure.setString(profileKey(owner), payload)
    }

    /** Builds the secure preference key scoped to [owner] or the anonymous guest profile. */
    private fun profileKey(owner: String): String =
        if (owner == Profile.GUEST_ID || owner.isBlank()) "ivids-anon-settings"
        else "ivids-acc-$owner-settings"

    /** Parses a JSON array of [Source] objects, skipping blank or malformed entries. */
    private fun parseSources(array: JsonArray?): List<Source> = array.orEmpty().mapIndexedNotNull { idx, item ->
        val obj = item as? JsonObject ?: return@mapIndexedNotNull null
        val url = obj.text("url").orEmpty().trim()
        if (url.isBlank()) return@mapIndexedNotNull null
        val id = obj.text("id")?.takeIf { it.isNotBlank() } ?: "source_${idx + 1}"
        val name = obj.text("name")?.takeIf { it.isNotBlank() } ?: "Source ${idx + 1}"
        val custom = obj.bool("isCustom") ?: false
        Source(id, name, url, custom)
    }

    /** Parses stored M3U playlists, migrating a legacy single `m3uUrl` field when needed. */
    private fun parseM3uPlaylists(raw: JsonObject): List<Source> {
        val list = parseSources(raw["m3uPlaylists"] as? JsonArray)
        if (list.isNotEmpty()) return list
        val legacy = raw.text("m3uUrl").orEmpty().trim()
        return if (legacy.isNotEmpty()) listOf(Source("custom_m3u", "Custom M3U", legacy, true)) else emptyList()
    }

    /** Safely parses a raw JSON string into a [JsonObject], returning `null` if invalid. */
    private fun parseObject(raw: String): JsonObject? =
        runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull()

    /** Reads a string primitive for [key] from this [JsonObject], or `null` when absent. */
    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    /** Reads an integer primitive for [key] from this [JsonObject], or `null` when absent. */
    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

    /** Reads a boolean primitive for [key] from this [JsonObject], or `null` when absent. */
    private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

    companion object {
        private const val GLOBAL_KEY = "ivids-settings"

        /** Clamps the numeric UI scale string to the supported `[0.5, 2.0]` interval. */
        fun clampUiScale(raw: String): String {
            val numeric = raw.toDoubleOrNull()?.coerceIn(0.5, 2.0) ?: 1.0
            val rounded = kotlin.math.round(numeric * 10.0) / 10.0
            return rounded.toString()
        }
    }
}
