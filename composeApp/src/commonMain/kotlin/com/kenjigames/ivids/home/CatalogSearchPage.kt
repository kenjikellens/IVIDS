package com.kenjigames.ivids.home

import kotlinx.serialization.json.*

/** Search results keep the server's pagination separate from the local filter's visible rows. */
internal data class CatalogSearchPage(val items: List<HomeTitle>, val hasMore: Boolean) {
    companion object {
        private const val MAX_PAGE = 500
        private const val STANDARD_PAGE_SIZE = 20

        /** Only an exhausted result set is empty; a filtered page may still have more. */
        fun isExhausted(visibleCount: Int, hasMore: Boolean): Boolean = visibleCount == 0 && !hasMore

        /** Checks the raw response so locally excluded rows cannot hide the next page. */
        fun hasMore(response: JsonObject, page: Int): Boolean {
            if (page >= MAX_PAGE) return false
            val total = (response["total_pages"] as? JsonPrimitive)?.intOrNull
            return if (total != null) page < total
            else ((response["results"] as? JsonArray)?.size ?: 0) >= STANDARD_PAGE_SIZE
        }
    }
}
