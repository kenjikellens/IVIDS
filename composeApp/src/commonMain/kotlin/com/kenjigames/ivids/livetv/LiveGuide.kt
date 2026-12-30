package com.kenjigames.ivids.livetv

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kenjigames.ivids.data.I18nCatalog
import kotlin.math.abs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull

/** Represents a single scheduled EPG broadcast entry with optional playback progress. */
data class LiveProgram(val title: String, val start: String, val end: String, val progress: Float? = null) {
    /** Formats the broadcast window as `HH:mm – HH:mm` when both bounds are available. */
    fun timeRange(): String = when {
        start.isNotBlank() && end.isNotBlank() -> "$start – $end"
        start.isNotBlank() -> start
        else -> end
    }
}

/** Represents a localized Live TV filter category and its current channel count. */
data class LiveCategory(val key: String, val label: String, val count: Int)

/** Captures the active category, search filter, and selected channel identity for state restoration. */
data class LiveGuideState(
    val categoryKey: String,
    val searchQuery: String,
    val selectedId: String?,
    val selectedIndex: Int,
    val selectedUrl: String? = null
) {
    /** Formats a log-safe summary without exposing channel URLs or stream credentials. */
    override fun toString() = "LiveGuideState(categoryKey=$categoryKey, selectedIndex=$selectedIndex)"
}

/** Represents a playable Live TV channel with its stream endpoints, headers, and EPG schedule. */
class LiveChannel(
    val id: String,
    val name: String,
    val url: String,
    val logo: String = "",
    val group: String = "General",
    val tvgId: String = "",
    val headers: Map<String, String> = emptyMap(),
    val fallbackUrls: List<String> = emptyList(),
    val countries: Set<String> = emptySet(),
    val isSports: Boolean = false,
    programs: List<LiveProgram> = emptyList(),
    val groupTags: List<String> = emptyList()
) {
    var programs by mutableStateOf(programs)
        internal set

    private val searchableName = name.lowercase()
    private val searchableGroup = group.lowercase()
    private val searchableCountries = countries.map { it.lowercase() }
    private val searchableGroupTags = groupTags.map { it.lowercase() }

    /** Evaluates whether [query] matches the channel's name, group, countries, or group tags. */
    internal fun matches(query: String): Boolean {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return true
        return q in searchableName ||
            q in searchableGroup ||
            searchableCountries.any { q in it } ||
            searchableGroupTags.any { q in it }
    }

    /** Keeps the preferred endpoint and its headers when regional lists add countries. */
    internal fun withCountries(tags: Set<String>) = LiveChannel(
        id, name, url, logo, group, tvgId, headers, fallbackUrls, tags, isSports, programs, groupTags
    )
}

/** One guide per active profile. Changes run on the UI thread, never during rendering. */
class LiveGuide(
    val channels: List<LiveChannel>,
    favorites: Set<String> = emptySet(),
    i18n: I18nCatalog? = null
) {
    private var catalogI18n: I18nCatalog? = i18n
    var favorites by mutableStateOf(favorites.toSet())
        private set
    private val buckets = buildBuckets()
    private val indices = channels.withIndex().associate { it.value to it.index }

    /** Returns the stable zero-based list index key for [channel] within this guide. */
    fun rowKey(channel: LiveChannel) = indices.getValue(channel)
    var categories by mutableStateOf(buildCategories())
        private set
    var categoryKey by mutableStateOf("all")
        private set
    var searchQuery by mutableStateOf("")
        private set
    var filteredChannels by mutableStateOf(channels)
        private set
    var selected by mutableStateOf(channels.firstOrNull())
        private set

    /** Monotonic selection/filter identity; programme refreshes do not invalidate navigation. */
    internal var navigationRevision = 0L
        private set

    /** Switches the active category bucket to [key] and recomputes [filteredChannels]. */
    fun selectCategory(key: String) {
        if (key == categoryKey || key !in buckets) return
        categoryKey = key
        filter()
    }

    /** Updates [searchQuery] and filters channels within the currently selected category. */
    fun search(query: String) {
        if (query == searchQuery) return
        searchQuery = query
        filter()
    }

    /** Marks [channel] as the active preview selection when present in [filteredChannels]. */
    fun select(channel: LiveChannel) {
        if (channel in filteredChannels && selected !== channel) {
            navigationRevision++
            selected = channel
        }
    }

    /** Replaces the legacy favorite set while preserving the selected channel if still visible. */
    internal fun restoreFavorites(ids: Set<String>) {
        if (ids == favorites) return
        val state = snapshot()
        favorites = ids.toSet()
        buckets["favorites"] = channels.filter { it.id in favorites }
        categories = buildCategories()
        if (categoryKey == "favorites") restore(state)
    }

    /** Updates the favorite category and picks the nearest row after removal. */
    fun toggleFavorite(channel: LiveChannel) {
        if (channel !in channels) return
        favorites = if (channel.id in favorites) favorites - channel.id else favorites + channel.id
        buckets["favorites"] = channels.filter { it.id in favorites }
        categories = buildCategories()
        if (categoryKey == "favorites") filter(selectedIndex())
    }

    /** Replaces the active EPG schedule on [channel] when it belongs to this guide. */
    fun updatePrograms(channel: LiveChannel, programs: List<LiveProgram>) {
        if (channel in channels) channel.programs = programs.toList()
    }

    /** Captures the current category, search query, and selection into a [LiveGuideState]. */
    fun snapshot() = LiveGuideState(
        categoryKey, searchQuery, selected?.id, selectedIndex(), selected?.url
    )

    /** Returns the index of [selected] inside [filteredChannels], or `-1` when absent. */
    private fun selectedIndex() = selected?.let { filteredChannels.indexOf(it) } ?: -1

    /** Restores category, search query, and channel selection from a prior [LiveGuideState]. */
    fun restore(state: LiveGuideState) {
        categoryKey = state.categoryKey.takeIf { it in buckets } ?: "all"
        searchQuery = state.searchQuery
        filter(state.selectedIndex, state.selectedId, state.selectedUrl)
    }

    /** Recomputes [filteredChannels] from the active bucket and [searchQuery], preserving selection when possible. */
    private fun filter(index: Int = 0, id: String? = null, url: String? = null) {
        navigationRevision++
        val bucket = buckets.getValue(categoryKey)
        val query = searchQuery.trim().lowercase()
        filteredChannels = if (query.isEmpty()) bucket else bucket.filter { it.matches(query) }
        val matches = if (id == null) filteredChannels else filteredChannels.filter { it.id == id }
        selected = matches.firstOrNull { url != null && it.url == url }
            ?: matches.firstOrNull { id != null }
            ?: filteredChannels.getOrNull(index.coerceIn(0, filteredChannels.lastIndex.coerceAtLeast(0)))
    }

    /** Indexes [channels] into `all`, `favorites`, `sports`, country, and genre category buckets. */
    private fun buildBuckets(): MutableMap<String, List<LiveChannel>> {
        val index = mutableMapOf<String, MutableList<LiveChannel>>()
        fun add(key: String, channel: LiveChannel) {
            index.getOrPut(key) { mutableListOf() }.add(channel)
        }
        for (channel in channels) {
            if (channel.isSports) add("sports", channel)
            for (country in channel.countries) add("country:$country", channel)
            val genre = channel.group.substringBefore(';').substringBefore('|').trim().lowercase()
            if (genre in genres) add("genre:$genre", channel)
        }
        val result = mutableMapOf(
            "all" to channels,
            "favorites" to channels.filter { it.id in favorites },
            "sports" to index["sports"].orEmpty()
        )
        for (key in countries.map { "country:$it" } + genres.map { "genre:$it" }) {
            index[key]?.let { result[key] = it }
        }
        return result
    }

    /** Updates category display labels using the supplied [i18n] localization catalog. */
    fun localize(i18n: I18nCatalog) {
        catalogI18n = i18n
        categories = buildCategories()
    }

    /** Builds the ordered list of [LiveCategory] descriptors from [buckets]. */
    private fun buildCategories() = buckets.map { (key, items) ->
        LiveCategory(key, categoryLabel(key), items.size)
    }

    /** Resolves a localized display label for [key] from [catalogI18n] with an English fallback. */
    private fun categoryLabel(key: String): String {
        val translationKey = categoryI18nKeys[key]
        val defaultLabel = when (key) {
            "all" -> "All Channels"
            "favorites" -> "Favorites"
            else -> defaultCountryLabels[key] ?: key.substringAfter(':').split(' ')
                .joinToString(" ") { it.replaceFirstChar(Char::uppercaseChar) }
        }
        return if (translationKey != null) catalogI18n?.text(translationKey, defaultLabel) ?: defaultLabel else defaultLabel
    }

    companion object {
        private val defaultCountryLabels = mapOf(
            "country:united kingdom" to "United Kingdom",
            "country:united states" to "United States"
        )
        private val categoryI18nKeys = mapOf(
            "all" to "livetv.allChannels",
            "favorites" to "livetv.favorites",
            "sports" to "livetv.catSports",
            "country:netherlands" to "livetv.countryNetherlands",
            "country:belgium" to "livetv.countryBelgium",
            "country:france" to "livetv.countryFrance",
            "country:spain" to "livetv.countrySpain",
            "country:germany" to "livetv.countryGermany",
            "country:portugal" to "livetv.countryPortugal",
            "country:italy" to "livetv.countryItaly",
            "country:united kingdom" to "livetv.countryUk",
            "country:united states" to "livetv.countryUs",
            "genre:news" to "livetv.catNews",
            "genre:movies" to "livetv.catMovies",
            "genre:entertainment" to "livetv.catEntertainment",
            "genre:music" to "livetv.catMusic",
            "genre:kids" to "livetv.catKids",
            "genre:documentary" to "livetv.catDocumentary",
            "genre:general" to "livetv.catGeneral",
            "genre:series" to "livetv.catSeries",
            "genre:comedy" to "livetv.catComedy",
            "genre:lifestyle" to "livetv.catLifestyle",
            "genre:culture" to "livetv.catCulture",
            "genre:education" to "livetv.catEducation",
            "genre:science" to "livetv.catScience"
        )

        /** Parses a JSON array of EPG entries into validated [LiveProgram] items. */
        fun readPrograms(items: JsonArray): List<LiveProgram> = items.mapNotNull { item ->
            val program = item as? JsonObject ?: return@mapNotNull null
            val title = program.text("title")
            if (title.isBlank()) return@mapNotNull null
            val progress = (program["progress"] as? JsonPrimitive)?.floatOrNull?.takeIf { it in 0f..1f }
            LiveProgram(title, program.text("start"), program.text("end"), progress)
        }

        private val countries = listOf("netherlands", "belgium", "france", "spain", "germany",
            "portugal", "italy", "united kingdom", "united states")
        private val genres = listOf("news", "movies", "entertainment", "music", "kids", "documentary",
            "general", "series", "comedy", "lifestyle", "culture", "education", "science")

        /** Parses a serialized guide JSON string with optional [favorites] and [i18n] catalog. */
        fun fromJson(json: String, favorites: Set<String> = emptySet(), i18n: I18nCatalog? = null) =
            fromData(Json.parseToJsonElement(json), favorites, i18n)

        /** Builds a [LiveGuide] from a decoded JSON tree with optional [favorites] and [i18n] catalog. */
        internal fun fromData(
            data: kotlinx.serialization.json.JsonElement,
            favorites: Set<String> = emptySet(),
            i18n: I18nCatalog? = null
        ): LiveGuide {
            val root = data as? JsonObject
            val rows = data as? JsonArray ?: root?.array("channels").orEmpty()
            val channels = rows.mapNotNull { (it as? JsonObject)?.let(ChannelReader::read) }
            val saved = root?.array("favorites").orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            val guide = LiveGuide(channels, favorites + saved, i18n)
            if (root != null) {
                val selection = root["selected"] as? JsonObject
                guide.restore(LiveGuideState(
                    root.text("categoryKey"), root.text("searchQuery"),
                    selection?.text("id") ?: root.text("selectedId").ifEmpty { root.text("selected") },
                    (root["selectedIndex"] as? JsonPrimitive)?.intOrNull ?: 0,
                    selection?.text("url") ?: root.text("selectedUrl")
                ))
            }
            return guide
        }
    }
}

/** Returns the child [JsonArray] stored under [name], or `null` when absent or non-array. */
private fun JsonObject.array(name: String) = this[name] as? JsonArray

/** Returns the primitive string value stored under [name], or an empty string when missing. */
private fun JsonObject.text(name: String) = (this[name] as? JsonPrimitive)?.contentOrNull.orEmpty()

/** Decodes serialized channel JSON payloads into normalized [LiveChannel] domain instances. */
internal object ChannelReader {
    private val aliases = mapOf(
        "netherlands" to listOf("the netherlands", "nederland", "dutch", "holland", "nl"),
        "belgium" to listOf("belgie", "belgië", "belgique", "belgian", "be"),
        "france" to listOf("french", "fr"), "spain" to listOf("españa", "espana", "spanish", "es"),
        "germany" to listOf("deutschland", "german", "de"), "portugal" to listOf("portuguese", "pt"),
        "italy" to listOf("italia", "italian", "it"),
        "united kingdom" to listOf("uk", "gb", "great britain", "britain", "england"),
        "united states" to listOf("usa", "us", "america")
    ).flatMap { (country, names) -> (names + country).map { it to country } }.toMap()
    private val sports = Regex("sport|voetbal|football|soccer|bein|ziggo|dazn|espn|premier league|golf|tennis|nba|nfl|ufc|f1|fifa|uefa|sporza|boxing|cycling|motogp|wrestling", RegexOption.IGNORE_CASE)

    /** Reads a [LiveChannel] from [data], returning `null` if the stream URL is missing. */
    fun read(data: JsonObject): LiveChannel? {
        val url = data.text("url").trim()
        if (url.isEmpty()) return null
        val name = data.text("name").trim().ifEmpty { "Unknown Channel" }
        val group = data.text("group").trim().ifEmpty { "General" }
        val tvgId = data.text("tvgId").trim()
        val tags = group.split(';', '|') + data.strings("groupTags")
        val normalizedTags = tags.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
        val countries = data.strings("countries").mapNotNull { aliases[it.lowercase()] }.toMutableSet()
        if (countries.isEmpty() && name.none { it in '\u0400'..'\u04ff' }) {
            val suffix = tvgId.substringBefore('@').substringAfterLast('.', "")
            val candidates = listOf(data.text("country")) + tags + suffix
            candidates.firstNotNullOfOrNull { aliases[it.trim().lowercase()] }?.let(countries::add)
        }
        val headers = (data["headers"] as? JsonObject).orEmpty().mapNotNull { (key, value) ->
            (value as? JsonPrimitive)?.contentOrNull?.let { key to it }
        }.toMap()
        val programs = data.array("programs")?.let(LiveGuide::readPrograms).orEmpty()
        val sportsFlag = (data["isSports"] as? JsonPrimitive)?.booleanOrNull
        return LiveChannel(
            id = data.text("id").ifBlank { "live_" + abs(url.hashCode().toLong()).toString(36) },
            name = name, url = url, logo = data.text("logo"), group = group, tvgId = tvgId,
            headers = headers, fallbackUrls = data.strings("fallbackUrls").distinct().filterNot { it == url },
            countries = countries, isSports = sportsFlag ?: sports.containsMatchIn("$name $group"),
            programs = programs, groupTags = normalizedTags
        )
    }

    /** Extracts trimmed, non-blank string entries from the JSON array field [name]. */
    private fun JsonObject.strings(name: String) = array(name).orEmpty().mapNotNull {
        (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)
    }
}
