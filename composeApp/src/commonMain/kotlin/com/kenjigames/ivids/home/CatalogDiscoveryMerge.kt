package com.kenjigames.ivids.home

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** One unchanged provider page; continuation is determined before local filtering. */
internal data class CatalogDiscoveryBatch(
    val mediaType: String,
    val rows: List<JsonObject>,
    val hasMore: Boolean
)

/** Combines selected media types with the same per-page rank fields as the web catalog. */
internal object CatalogDiscoveryMerge {
    private data class RankedRow(val mediaType: String, val data: JsonObject)

    /** The web checkbox order is movie then TV, even after deselecting and reselecting a type. */
    fun orderedTypes(types: Set<String>): List<String> = types.sortedBy(::typeRank)

    private fun typeRank(type: String): Int = when (type) {
        "movie" -> 0
        "tv" -> 1
        else -> 2
    }

    fun combine(batches: List<CatalogDiscoveryBatch>, sort: String,
                title: (JsonObject, String) -> HomeTitle): CatalogSearchPage {
        val combined = batches.sortedBy { typeRank(it.mediaType) }.flatMap { batch ->
            batch.rows.map { RankedRow(batch.mediaType, it) }
        }
        // Stable sorting retains provider row order for ties. A single provider already supplies sorted rows.
        val ranked = if (batches.size < 2) combined else when (sort) {
            "newest", "primary_release_date.desc" -> combined.sortedByDescending {
                it.data.text("release_date").ifBlank { it.data.text("first_air_date") }
            }
            "vote_average.desc" -> combined.sortedByDescending { it.data.number("vote_average") }
            "vote_count.desc" -> combined.sortedByDescending { it.data.number("vote_count") }
            else -> combined.sortedByDescending { it.data.number("popularity") }
        }
        return CatalogSearchPage(ranked.map { title(it.data, it.mediaType) }, batches.any { it.hasMore })
    }

    private fun JsonObject.text(name: String): String = (this[name] as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.number(name: String): Double = text(name).toDoubleOrNull()?.takeIf { it.isFinite() } ?: 0.0
}
