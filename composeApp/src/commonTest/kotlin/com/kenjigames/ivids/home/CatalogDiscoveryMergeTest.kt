package com.kenjigames.ivids.home

import kotlinx.serialization.json.*
import kotlin.test.*

class CatalogDiscoveryMergeTest {
    private fun row(id: String, popularity: Double? = null, rating: Double? = null,
                    votes: Int? = null, dateKey: String = "release_date", date: String? = null) = buildJsonObject {
        put("id", id)
        popularity?.let { put("popularity", it) }
        rating?.let { put("vote_average", it) }
        votes?.let { put("vote_count", it) }
        date?.let { put(dateKey, it) }
    }

    private fun merge(batches: List<CatalogDiscoveryBatch>, sort: String) =
        CatalogDiscoveryMerge.combine(batches, sort) { raw, type ->
            val id = raw.getValue("id").jsonPrimitive.content
            HomeTitle("$type:$id", "", id, type)
        }

    @Test fun combinedRankUsesTheWebFieldsAndStableTiesWithoutRemovingSharedIds() {
        val movie = CatalogDiscoveryBatch("movie", listOf(
            row("1", 10.0, 7.0, 100, date = "2024-01-01"),
            row("2", 4.0, 9.0, 50, date = "2020-01-01"),
            row("3")), false)
        val tv = CatalogDiscoveryBatch("tv", listOf(
            row("1", 12.0, 8.0, 100, "first_air_date", "2025-01-01"),
            row("4", 10.0, 7.0, 200, "first_air_date", "2024-01-01")), true)
        val batches = listOf(movie, tv)
        fun keys(sort: String): List<String> = merge(batches, sort).items.map { it.title }
        assertEquals(listOf("tv:1", "movie:1", "tv:4", "movie:2", "movie:3"), keys("popularity.desc"))
        assertEquals(listOf("movie:2", "tv:1", "movie:1", "tv:4", "movie:3"), keys("vote_average.desc"))
        assertEquals(listOf("tv:4", "movie:1", "tv:1", "movie:2", "movie:3"), keys("vote_count.desc"))
        assertEquals(listOf("tv:1", "movie:1", "tv:4", "movie:2", "movie:3"), keys("newest"))
        assertEquals(5, merge(batches, "newest").items.size)
        assertTrue(merge(batches, "newest").hasMore)
        assertFalse(merge(listOf(movie, tv.copy(hasMore = false)), "newest").hasMore)
    }

    @Test fun togglingMovieOffThenOnRetainsWebTypeOrderAndStableProviderTies() {
        val toggled = setOf("movie", "tv") - "movie" + "movie"
        assertEquals(listOf("tv", "movie"), toggled.toList())
        assertEquals(listOf("movie", "tv"), CatalogDiscoveryMerge.orderedTypes(toggled))
        assertEquals(listOf("tv"), CatalogDiscoveryMerge.orderedTypes(setOf("tv")))
        val movies = CatalogDiscoveryBatch("movie", listOf(row("2", 5.0), row("1", 5.0)), true)
        val series = CatalogDiscoveryBatch("tv", listOf(row("4", 5.0), row("3", 5.0)), false)
        val expected = listOf("movie:2", "movie:1", "tv:4", "tv:3")
        assertEquals(expected, merge(listOf(movies, series), "popularity.desc").items.map { it.title })
        val reversed = merge(listOf(series, movies), "popularity.desc")
        assertEquals(expected, reversed.items.map { it.title })
        assertTrue(reversed.hasMore)
    }

    @Test fun oneProviderKeepsServerOrderAndAnEmptyProviderStillOffersItsNextPage() {
        val supplied = listOf(row("1", 2.0), row("2", 99.0), row("1", 8.0))
        val movies = CatalogDiscoveryBatch("movie", supplied, false)
        assertEquals(listOf("1", "2", "1"), merge(listOf(movies), "popularity.desc").items.map { it.id })
        val result = merge(listOf(movies.copy(rows = emptyList()), CatalogDiscoveryBatch("tv", emptyList(), true)), "newest")
        assertTrue(result.items.isEmpty())
        assertTrue(result.hasMore)
        assertFalse(CatalogSearchPage.isExhausted(result.items.size, result.hasMore))
        assertTrue(CatalogSearchPage.isExhausted(0, false))
        assertFalse(CatalogSearchPage.isExhausted(1, false))
    }
}
