package com.kenjigames.ivids.home

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

/** The selected discovery constraints for one search. */
data class SearchFilters(
    val types: Set<String> = setOf("movie", "tv"),
    val genres: Set<Int> = emptySet(),
    val year: String = "",
    val country: String = "",
    val certification: String = "",
    val sort: String = "popularity.desc"
) {
    /** Selects the date field appropriate for the media type. */
    fun parameters(type: String): Map<String, String> = buildMap {
        put("sort_by", if (sort == "newest") {
            if (type == "movie") "primary_release_date.desc" else "first_air_date.desc"
        } else sort)
        if (genres.isNotEmpty()) put("with_genres", genres.joinToString(","))
        if (year.isNotEmpty()) put(if (type == "movie") "primary_release_year" else "first_air_date_year", year)
        if (country.isNotEmpty()) put("with_origin_country", country)
        if (certification.isNotEmpty()) {
            put("certification_country", "US")
            put("certification", certification)
        }
    }

    /** Applies constraints supported by mixed title-search rows. */
    fun accepts(row: JsonObject): Boolean {
        val type = row["media_type"]?.jsonPrimitive?.content
        if (type !in types) return false
        val ids = (row["genre_ids"] as? JsonArray).orEmpty().mapNotNull { it.jsonPrimitive.intOrNull }
        if (!ids.containsAll(genres)) return false
        val date = (row["release_date"] ?: row["first_air_date"])?.jsonPrimitive?.content.orEmpty()
        if (year.isNotEmpty() && !date.startsWith(year)) return false
        val origins = (row["origin_country"] as? JsonArray).orEmpty().map { it.jsonPrimitive.content }
        return country.isEmpty() || country in origins
    }
}

/** Loads the service's current genre and country names for the active language. */
data class SearchOptions(val genres: Map<Int, String>, val countries: Map<String, String>, val ratings: List<String>)

class SearchDialog(private val service: CatalogService, private val label: (String, String) -> String) {
    /** Keeps unconfirmed edits local to the dialog. */
    @Composable
    fun Content(initial: SearchFilters, apply: (SearchFilters) -> Unit, close: () -> Unit) {
        var draft by remember { mutableStateOf(initial) }
        var options by remember { mutableStateOf<SearchOptions?>(null) }
        var failed by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            try { options = service.searchOptions() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { failed = true }
        }
        AlertDialog(onDismissRequest = close, title = { Text(label("search.filters", "Filters")) },
            text = {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    for (type in listOf("movie", "tv")) {
                        val checked = type in draft.types
                        FilterChip(checked, onClick = {
                            val types = if (checked) draft.types - type else draft.types + type
                            if (types.isNotEmpty()) draft = draft.copy(types = types)
                        }, label = { Text(if (type == "movie") label("search.movies", "Movies") else label("search.series", "Series")) })
                    }
                    OutlinedTextField(draft.year, { value ->
                        if (value.length <= 4 && value.all(Char::isDigit)) draft = draft.copy(year = value)
                    }, label = { Text(label("search.year", "Year")) }, singleLine = true)
                    Text(label("search.sortBy", "Sort"))
                    val sorting = listOf("popularity.desc" to "popularity", "vote_average.desc" to "topRated",
                        "newest" to "newest", "vote_count.desc" to "mostVoted")
                    for ((key, name) in sorting) {
                        FilterChip(draft.sort == key, { draft = draft.copy(sort = key) },
                            label = { Text(label("search.$name", name)) })
                    }
                    val choices = options
                    if (choices != null) {
                        Text(label("search.genres", "Genres"))
                        for ((id, name) in choices.genres) {
                            FilterChip(id in draft.genres, {
                                draft = draft.copy(genres = if (id in draft.genres) draft.genres - id else draft.genres + id)
                            }, label = { Text(name) })
                        }
                        Text(label("search.rating", "Rating"))
                        for (rating in choices.ratings) {
                            FilterChip(draft.certification == rating, {
                                draft = draft.copy(certification = if (draft.certification == rating) "" else rating)
                            }, label = { Text(rating) })
                        }
                        Text(label("search.country", "Country"))
                        var country by remember { mutableStateOf("") }
                        OutlinedTextField(country, { country = it }, singleLine = true,
                            label = { Text(label("search.searchCountries", "Search countries")) })
                        val matches = choices.countries.filterValues { it.contains(country, true) }
                        LazyColumn(Modifier.heightIn(max = 180.dp)) {
                            matches.forEach { (code, name) ->
                                item(key = code) {
                                    FilterChip(draft.country == code, {
                                        draft = draft.copy(country = if (draft.country == code) "" else code)
                                    }, label = { Text(name) })
                                }
                            }
                        }
                    } else if (failed) Text(label("error.message", "Could not load filters"))
                    else CircularProgressIndicator()
                    TextButton(onClick = { draft = SearchFilters() }) { Text(label("search.clearFilters", "Clear")) }
                }
            },
            confirmButton = {
                TextButton(enabled = draft.year.isEmpty() || draft.year.length == 4, onClick = { apply(draft) }) {
                    Text(label("search.confirm", "Confirm"))
                }
            }, dismissButton = { TextButton(onClick = close) { Text(label("search.cancel", "Cancel")) } })
    }
}
