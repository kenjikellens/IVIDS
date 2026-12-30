package com.kenjigames.ivids.home

import kotlinx.serialization.json.*

/** Translates the legacy catalog IPC payload into the typed profile boundary. */
object CatalogProfileBridge {
    private val languagePattern = Regex("[a-zA-Z-]{2,12}")
    private const val defaultAccent = "#46d369"

    /** Extracts only UI fields, tolerating malformed or absent optional values. */
    fun decode(payload: JsonObject): CatalogProfileInput {
        val language = (payload["language"] as? JsonPrimitive)?.contentOrNull
            ?.takeIf(languagePattern::matches) ?: "en"
        val languages = (payload["languages"] as? JsonArray).orEmpty().mapNotNull { item ->
            (item as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.takeIf(languagePattern::matches)
        }.distinct()
        val accent = (payload["accent"] as? JsonPrimitive)?.contentOrNull
            ?.takeIf(ProfileSettingsEditor.AccentPattern::matches) ?: defaultAccent
        val account = (payload["account"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            ?.trim()?.takeIf(String::isNotEmpty)
        return CatalogProfileInput(
            ProfilePreferences(language, accent,
                (payload["includeAdult"] as? JsonPrimitive)?.booleanOrNull == true,
                (payload["dataSaver"] as? JsonPrimitive)?.booleanOrNull == true),
            languages, account,
        )
    }

    /** Writes the existing protocol's allowlisted display fields, not account or provider data. */
    fun encode(values: ProfilePreferences): JsonObject = buildJsonObject {
        put("language", values.language)
        put("accent", values.accent)
        put("includeAdult", values.includeAdult)
        put("dataSaver", values.dataSaver)
    }
}
