package com.kenjigames.ivids.home

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class Home(
    val featured: HomeTitle,
    val description: String,
    val metadata: String,
    val rows: List<HomeRow>,
    val accent: String = "#46d369"
)

data class HomeRow(val name: String, val items: List<HomeTitle>)

data class HomeTitle(val title: String, val image: String, val id: String, val type: String)

enum class HomeDestination { Home, Movies, Series, Search, Account, Playlists, LiveTv, Settings }

interface HomeNavigation {
    fun open(destination: HomeDestination)
    fun details(title: HomeTitle)
}

/** The migration adapter reads the existing catalog without transferring credentials. */
class HomeCatalog {
    fun read(json: String): Home {
        val page = Json.parseToJsonElement(json).jsonObject
        return Home(
            featured = item(page),
            description = page.string("description"),
            metadata = page.string("meta"),
            accent = page.string("accent").ifBlank { "#46d369" },
            rows = page.getValue("rows").jsonArray.map { row ->
                val data = row.jsonObject
                HomeRow(data.string("name"), data.getValue("items").jsonArray.map { item(it.jsonObject) })
            }
        )
    }

    private fun item(data: JsonObject): HomeTitle = HomeTitle(
        title = data.string("title"),
        image = data.string("image"),
        id = data.string("id"),
        type = data.string("type")
    )

    private fun JsonObject.string(key: String) = get(key)?.jsonPrimitive?.content.orEmpty()
}
