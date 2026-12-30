package com.kenjigames.ivids.data

import com.sun.jna.platform.win32.Crypt32Util
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/** Stores Windows preferences encrypted via current-user DPAPI and detects optional local `.env` backups. */
class DesktopSecurePreferenceStore(private val directory: File) : SecurePreferenceStore {
    private val file = File(directory, "settings-v1.dpapi")

    /** Decrypts the DPAPI preference store and returns the entry for [key]. */
    @Synchronized
    override fun getString(key: String): String? {
        val map = readMap()
        val stored = (map[key] as? JsonPrimitive)?.contentOrNull
        if (stored != null) return stored
        if (key == "ivids-settings") return readLibraryGlobalFallback()
        return null
    }

    /** Updates [key] in the DPAPI-protected preference file without exposing secrets on disk. */
    @Synchronized
    override fun setString(key: String, value: String): Boolean = runCatching {
        directory.mkdirs()
        val current = readMap().toMutableMap()
        current[key] = JsonPrimitive(value)
        val raw = buildJsonObject {
            for ((entryKey, entryValue) in current) put(entryKey, entryValue)
        }.toString().toByteArray(Charsets.UTF_8)
        val protectedBytes = try {
            Crypt32Util.cryptProtectData(raw)
        } finally {
            raw.fill(0)
        }
        val tmp = File(directory, "settings-v1.dpapi.tmp")
        tmp.writeBytes(protectedBytes)
        if (!tmp.renameTo(file)) {
            file.writeBytes(protectedBytes)
            tmp.delete()
        }
        true
    }.getOrDefault(false)

    /** Checks whether a local `.env` file exposes a non-blank `REAL_DEBRID_API_KEY`. */
    override fun hasEnvDebridBackup(): Boolean = !resolveEnvDebridToken().isNullOrBlank()

    /** Reads `REAL_DEBRID_API_KEY` from environment or workspace `.env` when running locally. */
    override fun resolveEnvDebridToken(): String? {
        System.getenv("REAL_DEBRID_API_KEY")?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        val candidates = listOf(File(".env"), File(directory, ".env"))
        for (envFile in candidates) {
            if (!envFile.isFile || envFile.length() > 65_536L) continue
            val token = runCatching {
                envFile.readLines().firstNotNullOfOrNull { line ->
                    val trimmed = line.trim()
                    if (trimmed.startsWith("#") || !trimmed.startsWith("REAL_DEBRID_API_KEY=")) null
                    else trimmed.substringAfter('=').trim().trim('"', '\'').takeIf { it.isNotEmpty() }
                }
            }.getOrNull()
            if (token != null) return token
        }
        return null
    }

    private fun readMap(): JsonObject {
        if (!file.isFile || file.length() !in 1..4_194_304L) return JsonObject(emptyMap())
        return runCatching {
            val bytes = Crypt32Util.cryptUnprotectData(file.readBytes())
            try {
                Json.parseToJsonElement(bytes.decodeToString()).jsonObject
            } finally {
                bytes.fill(0)
            }
        }.getOrDefault(JsonObject(emptyMap()))
    }

    private fun readLibraryGlobalFallback(): String? {
        val library = File(directory, "library-v1.json")
        if (!library.isFile || library.length() !in 1..4_194_304L) return null
        return runCatching {
            val snapshot = Json.parseToJsonElement(library.readText()).jsonObject
            (snapshot["global"] as? JsonObject)?.toString()
        }.getOrNull()
    }
}
