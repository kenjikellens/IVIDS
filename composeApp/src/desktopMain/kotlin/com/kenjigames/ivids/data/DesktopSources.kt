package com.kenjigames.ivids.data

import com.kenjigames.ivids.livetv.LiveSource
import com.kenjigames.ivids.livetv.PersonalSources
import com.sun.jna.platform.win32.Crypt32Util
import java.io.File
import kotlinx.serialization.json.*

class DesktopSources(private val directory: File) {
    /** Uses current-user DPAPI and rejects mismatched or unavailable sidecars. */
    fun read(owner: String): List<LiveSource> {
        val payload = readPayload(owner) ?: return emptyList()
        val id = payload.second
        return runCatching { PersonalSources().read(payload.first, owner, id) }.getOrDefault(emptyList())
    }

    /** Extracts optional encrypted [XtreamConfig] credentials from `live-v1.dpapi` for [owner]. */
    internal fun readXtream(owner: String): XtreamConfig? {
        val (payload, _) = readPayload(owner) ?: return null
        val account = payload["xtream"] as? JsonObject ?: return null
        val server = (account["server"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim().trimEnd('/')
        val user = (account["user"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
        val password = (account["password"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
        if ((!server.startsWith("https://", true) && !server.startsWith("http://", true)) ||
            '?' in server || '#' in server || user.isBlank() || password.isBlank()
        ) {
            return null
        }
        return XtreamConfig(server, user, password)
    }

    /** Decrypts and validates ownership + transfer ID of `live-v1.dpapi`. */
    private fun readPayload(owner: String): Pair<JsonObject, String>? {
        val library = File(directory, "library-v1.json")
        val file = File(directory, "live-v1.dpapi")
        if (!library.isFile || !file.isFile || file.length() !in 1..12582912L) return null
        return try {
            val snapshot = Json.parseToJsonElement(library.readText()).jsonObject
            if (snapshot["activeId"]?.jsonPrimitive?.content != owner) return null
            val id = snapshot["liveTransferId"]?.jsonPrimitive?.contentOrNull ?: return null
            val bytes = Crypt32Util.cryptUnprotectData(file.readBytes())
            try {
                val obj = Json.parseToJsonElement(bytes.decodeToString()).jsonObject
                if (obj["owner"]?.jsonPrimitive?.contentOrNull != owner ||
                    obj["transferId"]?.jsonPrimitive?.contentOrNull != id
                ) {
                    null
                } else {
                    obj to id
                }
            } finally {
                bytes.fill(0)
            }
        } catch (_: Exception) {
            null
        } catch (_: LinkageError) {
            null
        }
    }
}
