package com.kenjigames.ivids.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Describes one supported interface language with its ISO code, native label, and text direction. */
data class LanguageDescriptor(
    val code: String,
    val nativeName: String,
    val rtl: Boolean = false
)

/** Resolves dot-delimited translation keys from the active language bundle with an English fallback. */
class I18nCatalog(primaryJson: String, fallbackJson: String = "") {
    private val primary: JsonObject = parse(primaryJson)
    private val fallback: JsonObject = parse(fallbackJson)

    /** Returns the localized string for [key], falling back to English and then [defaultText]. */
    fun text(key: String, defaultText: String = key): String =
        lookup(primary, key) ?: lookup(fallback, key) ?: defaultText

    /** Resolves [key] and substitutes `{name}` placeholders using [arguments]. */
    fun format(key: String, defaultText: String, vararg arguments: Pair<String, String>): String {
        var resolved = text(key, defaultText)
        for ((name, value) in arguments) {
            resolved = resolved.replace("{$name}", value)
        }
        return resolved
    }

    /** Reports whether the active language uses right-to-left layout. */
    fun isRtl(languageCode: String): Boolean =
        AVAILABLE_LANGUAGES.any { it.code.equals(languageCode, ignoreCase = true) && it.rtl }

    /** Walks nested JSON keys along dot-separated [key] segments, returning `null` if missing or blank. */
    private fun lookup(root: JsonObject, key: String): String? {
        var node: JsonElement? = root
        for (segment in key.split('.')) {
            node = (node as? JsonObject)?.get(segment) ?: return null
        }
        return (node as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    }

    /** Parses a raw JSON translation string into a [JsonObject], returning an empty map on error. */
    private fun parse(raw: String): JsonObject =
        if (raw.isBlank()) JsonObject(emptyMap())
        else runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())

    companion object {
        val AVAILABLE_LANGUAGES: List<LanguageDescriptor> = listOf(
            LanguageDescriptor("ar", "العربية", rtl = true),
            LanguageDescriptor("bg", "Български"),
            LanguageDescriptor("bn", "বাংলা"),
            LanguageDescriptor("ca", "Català"),
            LanguageDescriptor("cs", "Čeština"),
            LanguageDescriptor("da", "Dansk"),
            LanguageDescriptor("de", "Deutsch"),
            LanguageDescriptor("el", "Ελληνικά"),
            LanguageDescriptor("en", "English"),
            LanguageDescriptor("es", "Español"),
            LanguageDescriptor("fa", "فارسی", rtl = true),
            LanguageDescriptor("fi", "Suomi"),
            LanguageDescriptor("fr", "Français"),
            LanguageDescriptor("he", "עברית", rtl = true),
            LanguageDescriptor("hi", "हिन्दी"),
            LanguageDescriptor("hr", "Hrvatski"),
            LanguageDescriptor("hu", "Magyar"),
            LanguageDescriptor("id", "Bahasa Indonesia"),
            LanguageDescriptor("it", "Italiano"),
            LanguageDescriptor("ja", "日本語"),
            LanguageDescriptor("ko", "한국어"),
            LanguageDescriptor("ms", "Bahasa Melayu"),
            LanguageDescriptor("nl", "Nederlands"),
            LanguageDescriptor("no", "Norsk"),
            LanguageDescriptor("pl", "Polski"),
            LanguageDescriptor("pt", "Português"),
            LanguageDescriptor("ro", "Română"),
            LanguageDescriptor("ru", "Русский"),
            LanguageDescriptor("sk", "Slovenčina"),
            LanguageDescriptor("sr", "Српски"),
            LanguageDescriptor("sv", "Svenska"),
            LanguageDescriptor("th", "ไทย"),
            LanguageDescriptor("tl", "Tagalog"),
            LanguageDescriptor("tr", "Türkçe"),
            LanguageDescriptor("uk", "Українська"),
            LanguageDescriptor("vi", "Tiếng Việt"),
            LanguageDescriptor("zh", "中文")
        )
    }
}
