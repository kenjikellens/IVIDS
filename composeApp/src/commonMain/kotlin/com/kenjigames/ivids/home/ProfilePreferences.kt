package com.kenjigames.ivids.home

/** Display preferences safe to pass across the native catalog boundary. */
data class ProfilePreferences(
    val language: String,
    val accent: String,
    val includeAdult: Boolean,
    val dataSaver: Boolean,
)

/** Non-sensitive input for the profile editor; account identity remains with the owning application. */
data class CatalogProfileInput(
    val preferences: ProfilePreferences,
    val availableLanguages: List<String>,
    val accountName: String?,
)

/** Writes allowed display preferences via the current profile's existing settings owner. */
fun interface ProfileSettingsPort {
    fun saveSettings(values: ProfilePreferences)
}

/** Validates drafts before handing them to the owning platform. */
class ProfileSettingsEditor(val input: CatalogProfileInput, private val port: ProfileSettingsPort) {
    /** Checks both the language allowlist and the persisted RGB format. */
    fun canSave(draft: ProfilePreferences): Boolean =
        draft.language in input.availableLanguages && AccentPattern.matches(draft.accent)

    /** Publishes only a valid draft, leaving the current settings untouched otherwise. */
    fun save(draft: ProfilePreferences): Boolean {
        if (!canSave(draft)) return false
        port.saveSettings(draft)
        return true
    }

    companion object {
        internal val AccentPattern = Regex("#[0-9a-fA-F]{6}")
    }
}
