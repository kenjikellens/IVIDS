package com.kenjigames.ivids.data

import com.kenjigames.ivids.livetv.LiveSource
import com.kenjigames.ivids.livetv.PersonalSources
import com.sun.jna.platform.win32.Crypt32Util
import java.io.File
import kotlinx.serialization.json.*

class DesktopSources(private val directory: File) {
    /** Uses current-user DPAPI and rejects mismatched or unavailable sidecars. */
    fun read(owner: String): List<LiveSource> {
        val library = File(directory, "library-v1.json")
        val file = File(directory, "live-v1.dpapi")
        if (!library.isFile || !file.isFile || file.length() !in 1..12582912L) return emptyList()
        return try {
            val snapshot = Json.parseToJsonElement(library.readText()).jsonObject
            if (snapshot["activeId"]?.jsonPrimitive?.content != owner) return emptyList()
            val id = snapshot["liveTransferId"]?.jsonPrimitive?.contentOrNull ?: return emptyList()
            val bytes = Crypt32Util.cryptUnprotectData(file.readBytes())
            try {
                PersonalSources().read(Json.parseToJsonElement(bytes.decodeToString()).jsonObject, owner, id)
            } finally {
                bytes.fill(0)
            }
        } catch (_: Exception) {
            emptyList()
        } catch (_: LinkageError) {
            emptyList()
        }
    }
}
