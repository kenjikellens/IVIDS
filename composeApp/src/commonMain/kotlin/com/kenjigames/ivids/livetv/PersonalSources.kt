package com.kenjigames.ivids.livetv

import io.ktor.http.*
import kotlinx.serialization.json.*

/** Maps an already unprotected transfer to one profile's in-memory providers. */
class PersonalSources {
    /** Rejects a stale transfer before creating any network requests. */
    fun read(payload: JsonObject, owner: String, transferId: String): List<LiveSource> {
        require(owner.isNotBlank() && transferId.isNotBlank())
        require(payload.text("owner") == owner && payload.text("transferId") == transferId)
        val playlists = payload.getValue("urls").jsonArray.mapIndexedNotNull { index, item ->
            val url = (item as? JsonPrimitive)?.contentOrNull?.trim() ?: return@mapIndexedNotNull null
            if (isWeb(url)) LiveSource("custom_$index", url, 1, "Custom", "") else null
        }
        val account = payload["xtream"] as? JsonObject ?: return playlists
        val host = account.text("server").trimEnd('/')
        val user = account.text("user")
        val password = account.text("password")
        if (!isWeb(host) || '?' in host || '#' in host || user.isBlank() || password.isBlank()) return playlists
        return playlists + LiveSource("xtream_custom", host, 5, "Xtream", "", xtream = XtreamClient(host, user, password))
    }

    /** Accepts only absolute HTTP endpoints. */
    private fun isWeb(value: String) = (value.startsWith("https://", true) || value.startsWith("http://", true)) &&
        runCatching { Url(value).host.isNotBlank() }.getOrDefault(false)
}

/** Holds one account in memory and never prints credentials in an object description. */
class XtreamClient(private val host: String, private val user: String, private val password: String) {
    /** Authenticates before asking for channels and preserves the legacy favorite identity. */
    suspend fun channels(transport: PlaylistTransport): List<LiveChannel> {
        val endpoint = "$host/player_api.php?username=${user.encodeURLParameter()}&password=${password.encodeURLParameter()}"
        val account = Json.parseToJsonElement(transport.fetch(endpoint)).jsonObject
        if ((account["user_info"] as? JsonObject)?.text("auth") != "1") return emptyList()
        val rows = Json.parseToJsonElement(transport.fetch("$endpoint&action=get_live_streams")).jsonArray
        val base = "$host/live/${user.encodeURLParameter()}/${password.encodeURLParameter()}"
        return rows.mapNotNull { entry ->
            val row = entry as? JsonObject ?: return@mapNotNull null
            val id = row.text("stream_id").takeIf { it.toLongOrNull()?.let { n -> n > 0 } == true }
                ?: return@mapNotNull null
            ChannelReader.read(buildJsonObject {
                put("id", "xtream_$id")
                put("name", row.text("name").ifBlank { "Xtream Channel" })
                put("group", row.text("category_name").ifBlank { row.text("category_id").ifBlank { "Xtream IPTV" } })
                put("logo", row.text("stream_icon").takeIf { it.startsWith("https://") || it.startsWith("http://") })
                put("tvgId", row.text("epg_channel_id"))
                put("url", "$base/$id.m3u8")
                putJsonArray("fallbackUrls") { add("$base/$id.ts") }
            })
        }
    }
}

/** Reads optional provider metadata without accepting nested objects as text. */
private fun JsonObject.text(name: String) = (this[name] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
