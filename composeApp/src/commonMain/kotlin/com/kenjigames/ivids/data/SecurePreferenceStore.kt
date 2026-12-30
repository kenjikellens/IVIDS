package com.kenjigames.ivids.data

/** Platform abstraction for encrypted storage of settings and provider credentials. */
interface SecurePreferenceStore {
    /** Reads a decrypted preference payload by [key], or null when absent or unreadable. */
    fun getString(key: String): String?

    /** Encrypts and persists [value] under [key], returning whether the write succeeded. */
    fun setString(key: String, value: String): Boolean

    /** Indicates whether a local development `.env` Real-Debrid backup token is available. */
    fun hasEnvDebridBackup(): Boolean = false

    /** Reads the local development `.env` Real-Debrid backup token when present. */
    fun resolveEnvDebridToken(): String? = null
}
