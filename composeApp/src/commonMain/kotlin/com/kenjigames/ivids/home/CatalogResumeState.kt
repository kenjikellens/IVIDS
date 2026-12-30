package com.kenjigames.ivids.home

import kotlinx.serialization.json.*

/** Restores the catalog location independently of whether a title detail had been open. */
internal data class CatalogResumeState(val section: HomeDestination = HomeDestination.Home, val query: String = "",
                                       val listId: String? = null, val title: HomeTitle? = null, val season: Int? = null) {
    /** Keeps the existing desktop and Android bridge field names. */
    fun encode(): JsonObject = buildJsonObject {
        put("section", section.name)
        put("query", query)
        put("listId", listId)
        title?.let {
            put("id", it.id)
            put("type", it.type)
            put("title", it.title)
            put("season", season)
        }
    }

    companion object {
        /** Reads older bridge payloads and tolerates missing or invalid optional fields. */
        fun decode(json: JsonObject?): CatalogResumeState {
            fun value(key: String) = json?.get(key) as? JsonPrimitive
            val section = HomeDestination.entries.firstOrNull { it.name == value("section")?.contentOrNull }
                ?: HomeDestination.Home
            val id = value("id")?.contentOrNull
            val type = value("type")?.contentOrNull
            val title = if (id != null && type != null && id.toLongOrNull() != null && (type == "movie" || type == "tv")) {
                HomeTitle(value("title")?.contentOrNull.orEmpty(), "", id, type)
            } else null
            return CatalogResumeState(section, value("query")?.contentOrNull.orEmpty(),
                value("listId")?.contentOrNull?.takeIf { section == HomeDestination.Playlists },
                title, value("season")?.intOrNull?.takeIf { title != null })
        }
    }
}
