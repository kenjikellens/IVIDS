package com.kenjigames.ivids.data

/**
 * Immutable domain representation of an authenticated IVIDS cloud session and profile metadata.
 *
 * Redacts credentials from [toString] so tokens and email addresses are never emitted in logs.
 */
data class CloudAccountSession(
    val pushId: String,
    val username: String,
    val email: String,
    val refreshToken: String,
    val idToken: String = "",
    val expiresAtEpochMs: Long = 0L,
    val accentColor: String = DEFAULT_ACCENT_COLOR,
    val version: Int = SESSION_VERSION
) {
    /** Reports whether this session holds a non-blank ID token with more than 60 seconds before expiry. */
    fun hasValidToken(nowEpochMs: Long): Boolean =
        idToken.isNotBlank() && expiresAtEpochMs > nowEpochMs + TOKEN_EXPIRY_BUFFER_MS

    /** Returns the uppercase single-character avatar initial for [username], or `"?"` when blank. */
    fun avatarInitial(): String =
        username.trim().firstOrNull()?.uppercase() ?: "?"

    /** Returns a redacted summary omitting tokens and email addresses. */
    override fun toString(): String = "CloudAccountSession(pushId=$pushId, username=$username)"

    companion object {
        const val SESSION_VERSION = 2
        const val TOKEN_EXPIRY_BUFFER_MS = 60_000L
        const val DEFAULT_ACCENT_COLOR = "#46d369"
        private val PUSH_ID_REGEX = Regex("^[A-Za-z0-9_-]{1,128}$")
        private val ACCENT_COLOR_REGEX = Regex("^#[0-9a-fA-F]{6}$")

        /** Validates that [value] matches Firebase's safe push/UID identifier format. */
        fun isValidPushId(value: String): Boolean = PUSH_ID_REGEX.matches(value)

        /** Validates that [value] is a `#RRGGBB` hex color string. */
        fun isValidAccentColor(value: String): Boolean = ACCENT_COLOR_REGEX.matches(value)
    }
}
