package com.kenjigames.ivids.home

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope
import kotlinx.serialization.json.*

/** Full metadata, media assets, cast, extras, and recommendations for a catalog movie or series. */
data class CatalogDetails(
    val title: HomeTitle,
    val description: String,
    val metadata: String,
    val seasons: List<Int>,
    val poster: String,
    val backdrop: String,
    val cast: List<String>,
    val recommendations: List<HomeTitle>,
    val trailer: String?,
    val imdbId: String? = null,
    val genres: List<MediaGenre> = emptyList(),
    val year: String = "",
    val rating: String = "",
    val certification: String = "",
    val videos: List<MediaVideo> = emptyList(),
    val castMembers: List<CastMember> = emptyList()
)

/** Metadata and still artwork for a single episode inside a series season. */
data class CatalogEpisode(
    val number: Int,
    val title: String,
    val description: String,
    val image: String,
    val runtimeMinutes: Int? = null
)
data class CatalogRecipe(val id: String, val name: String, val path: String, val filters: Map<String, String>)

/** Reads the bundled catalog settings and owns the network client for one profile. */
class CatalogService internal constructor(
    private val source: CatalogResponseSource,
    private val images: String,
    private val includeAdult: Boolean,
    labels: String,
    private val accent: String,
    private val pages: JsonObject? = null,
    private val includePlaybackExternalId: Boolean = false,
    private val dataSaver: Boolean = false
) {
    /** Constructs a [CatalogService] backed by the TMDb HTTP transport with optional data-saver sizing. */
    constructor(apiModule: String, language: String = "en", includeAdult: Boolean = false,
                constantsModule: String = "", labels: String = "", accent: String = "#46d369",
                pages: JsonObject? = null, includePlaybackExternalId: Boolean = false,
                dataSaver: Boolean = false) : this(
        CatalogHttpResponseSource(apiModule, language, includeAdult, constantsModule),
        if (constantsModule.isBlank()) "https://image.tmdb.org/t/p" else catalogConfig(constantsModule, "IMAGE_BASE_PATH"),
        includeAdult, labels, accent, pages, includePlaybackExternalId, dataSaver)

    private val translations = if (labels.isBlank()) null else Json.parseToJsonElement(labels).jsonObject["row"] as? JsonObject

    private suspend fun request(path: String, page: Int? = null, query: String? = null,
                                filters: Map<String, String> = emptyMap()): JsonObject =
        response(path, page, query, filters).jsonObject

    private suspend fun response(path: String, page: Int? = null, query: String? = null,
                                 filters: Map<String, String> = emptyMap()): JsonElement {
        require(page == null || page in 1..500)
        return source.response(CatalogRequest(path, page, query, filters.toMap()))
    }

    /** Maps real titles while excluding people and incomplete records from mixed lists. */
    private fun results(data: JsonObject, type: String? = null): List<JsonObject> =
        data.getValue("results").jsonArray.mapNotNull { it as? JsonObject }.filter { row ->
            val kind = type ?: row.text("media_type")
            kind in listOf("movie", "tv") && row.text("id").toLongOrNull()?.let { it > 0 } == true &&
                row.name().isNotBlank() && (includeAdult || row.text("adult") != "true")
        }

    /** Builds a catalog image URL from a relative path honoring [dataSaver], or preserves full HTTP(S) URLs. */
    fun image(path: String, size: String): String = when {
        path.startsWith("https://") || path.startsWith("http://") -> path
        path.startsWith('/') -> "$images/$size$path"
        else -> ""
    }

    /** Preserves the media type when films and series share a numeric ID. */
    private fun title(row: JsonObject, type: String? = null, banner: Boolean = false): HomeTitle {
        val path = if (banner) row.text("backdrop_path") else row.text("poster_path")
        val size = when {
            dataSaver && banner -> "w300"
            dataSaver -> "w185"
            banner -> "w1280"
            else -> "w342"
        }
        return HomeTitle(row.name(), image(path, size),
            row.text("id"), type ?: row.text("media_type"))
    }

    /** Validates the configured discovery rules against the fixed TMDb origin. */
    fun recipes(section: HomeDestination): List<CatalogRecipe> {
        val rows = pages?.get(section.name.lowercase()) as? JsonArray ?: return emptyList()
        val paths = setOf("trending/all/week", "trending/all/day", "movie/top_rated",
            "tv/top_rated", "tv/popular", "discover/movie", "discover/tv")
        return rows.mapNotNull { item ->
            val row = item as? JsonObject ?: return@mapNotNull null
            val route = row.text("path")
            if (route !in paths) return@mapNotNull null
            val filters = (row["filters"] as? JsonObject).orEmpty().filterKeys {
                it.startsWith("with_") || it.startsWith("vote_") || it.startsWith("primary_release_date.") ||
                    it.startsWith("first_air_date.") || it == "sort_by"
            }.mapValues { it.value.jsonPrimitive.content }
            CatalogRecipe(row.text("id"), row.text("name"), route, filters)
        }.distinctBy { it.id }
    }

    /** Reads one visible category on demand and retains the media type for mixed trends. */
    suspend fun category(recipe: CatalogRecipe, section: HomeDestination): HomeRow {
        val type = recipe.path.substringAfterLast('/').takeIf { it == "tv" || it == "movie" }
            ?: recipe.path.substringBefore('/').takeIf { it == "tv" || it == "movie" }
        val rows = results(request(recipe.path, 1, filters = recipe.filters), type)
        val items = rows.map { title(it, type) }.filter {
            section == HomeDestination.Home || it.type == if (section == HomeDestination.Movies) "movie" else "tv"
        }
        return HomeRow(recipe.name, items)
    }

    /** Loads the featured title from the existing weekly or popular source. */
    suspend fun featured(section: HomeDestination): Home {
        val path = if (section == HomeDestination.Series) "tv/popular" else "trending/all/week"
        val type = if (section == HomeDestination.Series) "tv" else null
        val rows = results(request(path, 1), type).filter {
            section != HomeDestination.Movies || it.text("media_type") == "movie"
        }
        val first = rows.firstOrNull { it.text("backdrop_path").isNotBlank() } ?: rows.first()
        return Home(title(first, type, true), first.text("overview"), metadata(first), emptyList(), accent)
    }

    /** Resolves the poster from the relative path held in the local library. */
    fun savedTitle(media: com.kenjigames.ivids.data.Media) = HomeTitle(media.title,
        image(media.posterPath.orEmpty(), if (dataSaver) "w185" else "w342"), media.id, media.mediaType)

    /** A wide playlist cover prefers the original background art over a cropped portrait. */
    fun playlistCover(media: com.kenjigames.ivids.data.Media) =
        image(media.backdropPath.orEmpty(), if (dataSaver) "w300" else "w780").ifBlank { savedTitle(media).image }

    /** Retrieves the weekly trending list and popular and top-rated collections concurrently. */
    suspend fun home(): Home = supervisorScope {
        val paths = listOf("trending/all/week", "movie/popular", "tv/popular", "movie/top_rated", "tv/top_rated")
        val keys = listOf("trending", "popular_movies", "popular_tv", "top_rated_movies", "top_rated_series")
        val batches = paths.map { path ->
            async {
                val type = path.substringBefore('/').takeUnless { it == "trending" }
                try {
                    results(request(path, 1), type).map { it to type }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    emptyList()
                }
            }
        }.map { it.await() }
        val rows = batches.mapIndexedNotNull { index, batch ->
            if (batch.isEmpty()) return@mapIndexedNotNull null
            val label = translations?.text(keys[index]).orEmpty().ifBlank { keys[index].replace('_', ' ') }
            HomeRow(label, batch.map { (row, type) -> title(row, type) })
        }
        val available = batches.flatten()
        val (featured, type) = available.firstOrNull { it.first.text("backdrop_path").isNotBlank() }
            ?: available.firstOrNull() ?: error("Catalog unavailable")
        Home(title(featured, type, true), featured.text("overview"), metadata(featured), rows, accent)
    }

    /** Lists a page of popular movies or series. */
    suspend fun browse(type: String, page: Int = 1): List<HomeTitle> {
        require(type == "movie" || type == "tv")
        return results(request("$type/popular", page), type).map { title(it, type) }
    }

    /** Searches both media types and skips empty queries without a network request. */
    suspend fun search(query: String, page: Int = 1): List<HomeTitle> {
        if (query.isBlank()) return emptyList()
        return results(request("search/multi", page, query.trim())).map { title(it) }
    }

    /** Uses discovery for filter-only searches and mixed search for text queries. */
    internal suspend fun search(query: String, page: Int, filters: SearchFilters): CatalogSearchPage = supervisorScope {
        if (query.isBlank()) {
            val lists = CatalogDiscoveryMerge.orderedTypes(filters.types).map { type ->
                async {
                    val data = request("discover/$type", page, filters = filters.parameters(type))
                    CatalogDiscoveryBatch(type, results(data, type), CatalogSearchPage.hasMore(data, page))
                }
            }.map { it.await() }
            return@supervisorScope CatalogDiscoveryMerge.combine(lists, filters.sort) { row, type -> title(row, type) }
        }
        val data = request("search/multi", page, query.trim())
        val rows = results(data).filter(filters::accepts)
        val sorted = when (filters.sort) {
            "newest" -> rows.sortedByDescending { it.text("release_date").ifBlank { it.text("first_air_date") } }
            "vote_average.desc" -> rows.sortedByDescending { it.text("vote_average").toDoubleOrNull() }
            "vote_count.desc" -> rows.sortedByDescending { it.text("vote_count").toIntOrNull() }
            else -> rows
        }
        CatalogSearchPage(sorted.map { title(it) }, CatalogSearchPage.hasMore(data, page))
    }

    /** Resolves localized filter choices from the same API as the results. */
    suspend fun searchOptions(): SearchOptions = supervisorScope {
        val genres = listOf("movie", "tv").map { type ->
            async { request("genre/$type/list").getValue("genres").jsonArray }
        }
        val countries = async { response("configuration/countries").jsonArray }
        val ratings = async {
            val data = request("certification/movie/list")
            data["certifications"]?.jsonObject?.get("US")?.jsonArray.orEmpty().map { it.jsonObject.text("certification") }
        }
        val names = genres.flatMap { it.await() }.associate { it.jsonObject.getValue("id").jsonPrimitive.int to it.jsonObject.text("name") }
        val origins = countries.await().associate {
            val item = it.jsonObject
            item.text("iso_3166_1") to item.text("native_name").ifBlank { item.text("english_name") }
        }
        SearchOptions(names, origins, ratings.await().filter { it.isNotBlank() && (includeAdult || it != "XXX") })
    }

    /** Validates the selected route before it becomes part of a remote path. */
    private fun path(item: HomeTitle): String {
        require(item.type == "movie" || item.type == "tv")
        require(item.id.toLongOrNull()?.let { it > 0 } == true)
        return "${item.type}/${item.id}"
    }

    /** Retrieves a full title record with genres, certifications, YouTube extras, cast portraits, and seasons. */
    suspend fun details(item: HomeTitle): CatalogDetails {
        val ratingAppend = if (item.type == "movie") "release_dates" else "content_ratings"
        val append = if (includePlaybackExternalId) {
            "videos,credits,recommendations,external_ids,$ratingAppend"
        } else {
            "videos,credits,recommendations"
        }
        val row = request(path(item), filters = mapOf("append_to_response" to append))
        val seasons = (row["seasons"] as? JsonArray).orEmpty().mapNotNull { season ->
            (season as? JsonObject)?.text("season_number")?.toIntOrNull()?.takeIf { it >= 0 }
        }.distinct().sorted()
        val genres = (row["genres"] as? JsonArray).orEmpty().mapNotNull { entry ->
            val genre = entry as? JsonObject ?: return@mapNotNull null
            val id = genre.text("id").toIntOrNull() ?: return@mapNotNull null
            val name = genre.text("name").takeIf(String::isNotBlank) ?: return@mapNotNull null
            MediaGenre(id, name)
        }
        val credits = row["credits"] as? JsonObject
        val rawCast = (credits?.get("cast") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val cast = rawCast.mapNotNull { it.text("name").takeIf(String::isNotBlank) }
        val castMembers = rawCast.mapNotNull { member ->
            val name = member.text("name").takeIf(String::isNotBlank) ?: return@mapNotNull null
            val id = member.text("id").toIntOrNull() ?: 0
            CastMember(id, name, member.text("character"), image(member.text("profile_path"), "w185"))
        }
        val recommendations = (row["recommendations"] as? JsonObject)?.let { data ->
            results(data, item.type).map { title(it, item.type) }
        }.orEmpty()
        val youtubeKeyPattern = Regex("[a-zA-Z0-9_-]{1,32}")
        val videos = ((row["videos"] as? JsonObject)?.get("results") as? JsonArray).orEmpty()
            .mapNotNull { it as? JsonObject }
            .filter { it.text("site").equals("YouTube", true) }
            .mapNotNull { video ->
                val key = video.text("key").takeIf { it.matches(youtubeKeyPattern) } ?: return@mapNotNull null
                val type = video.text("type")
                val name = video.text("name")
                val id = video.text("id").ifBlank { key }
                MediaVideo(id, name, key, type)
            }
            .sortedBy { videoSortRank(it.type) }
        val trailer = videos.firstOrNull { it.type.equals("Trailer", true) }?.key
        val imdbId = (row["external_ids"] as? JsonObject)?.text("imdb_id")
            ?.takeIf { it.matches(Regex("tt[0-9]+")) }
        val year = row.text("release_date").ifBlank { row.text("first_air_date") }.take(4)
        val rating = row.text("vote_average").toDoubleOrNull()?.takeIf { it > 0 }
            ?.let { (kotlin.math.round(it * 10) / 10).toString() }.orEmpty()
        val certification = parseCertification(row, item.type)
        return CatalogDetails(
            title = title(row, item.type, true),
            description = row.text("overview"),
            metadata = metadata(row),
            seasons = seasons,
            poster = row.text("poster_path"),
            backdrop = row.text("backdrop_path"),
            cast = cast,
            recommendations = recommendations,
            trailer = trailer,
            imdbId = imdbId,
            genres = genres,
            year = year,
            rating = rating,
            certification = certification,
            videos = videos,
            castMembers = castMembers
        )
    }

    /** Orders YouTube extras so trailers appear before teasers, clips, and featurettes. */
    private fun videoSortRank(type: String): Int = when (type.lowercase()) {
        "trailer" -> 0
        "teaser" -> 1
        "clip" -> 2
        else -> 3
    }

    /** Extracts the US release or TV content rating certification from a details payload when present. */
    private fun parseCertification(row: JsonObject, type: String): String {
        if (type == "movie") {
            val results = (row["release_dates"] as? JsonObject)?.get("results") as? JsonArray ?: return ""
            val us = results.mapNotNull { it as? JsonObject }.firstOrNull { it.text("iso_3166_1") == "US" } ?: return ""
            val dates = us["release_dates"] as? JsonArray ?: return ""
            return dates.mapNotNull { it as? JsonObject }
                .firstOrNull { it.text("certification").isNotBlank() }
                ?.text("certification").orEmpty()
        }
        val results = (row["content_ratings"] as? JsonObject)?.get("results") as? JsonArray ?: return ""
        val us = results.mapNotNull { it as? JsonObject }.firstOrNull { it.text("iso_3166_1") == "US" } ?: return ""
        return us.text("rating")
    }

    /** Returns the numbered episodes with optional runtime minutes for a selected season, including specials. */
    suspend fun episodes(item: HomeTitle, season: Int): List<CatalogEpisode> {
        require(item.type == "tv" && season >= 0)
        val data = request("${path(item)}/season/$season")
        return data.getValue("episodes").jsonArray.mapNotNull { entry ->
            val row = entry as? JsonObject ?: return@mapNotNull null
            val number = row.text("episode_number").toIntOrNull() ?: return@mapNotNull null
            val runtime = row.text("runtime").toIntOrNull()?.takeIf { it > 0 }
            CatalogEpisode(number, row.name(), row.text("overview"), image(row.text("still_path"), "w300"), runtime)
        }.sortedBy { it.number }
    }

    /** Uses date and rating only when present in the response. */
    private fun metadata(row: JsonObject): String {
        val year = row.text("release_date").ifBlank { row.text("first_air_date") }.take(4)
        val rating = row.text("vote_average").toDoubleOrNull()?.takeIf { it > 0 }?.let { "★ ${kotlin.math.round(it * 10) / 10}" }
        return listOfNotNull(year.takeIf { it.isNotBlank() }, rating).joinToString(" • ")
    }

    /** Releases outstanding HTTP resources at the end of the catalog lifecycle. */
    fun close() = source.close()

    /** Reads a nullable scalar without displaying JSON null as a title. */
    private fun JsonObject.text(name: String) = (this[name] as? JsonPrimitive)?.contentOrNull.orEmpty()

    /** Resolves film and series names from the corresponding TMDb fields. */
    private fun JsonObject.name() = text("title").ifBlank { text("name") }
}
