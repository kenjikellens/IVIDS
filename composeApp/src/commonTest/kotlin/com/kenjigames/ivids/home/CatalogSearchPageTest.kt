package com.kenjigames.ivids.home

import kotlinx.serialization.json.*
import kotlin.test.*

class CatalogSearchPageTest {
    /** A page with no locally eligible titles can still offer the next server page. */
    @Test fun anEmptyFilteredPageDoesNotEndSearch() {
        val data = Json.parseToJsonElement("""{"total_pages":4,"results":[{"media_type":"person"}]}""").jsonObject
        val visible = CatalogSearchPage(emptyList(), CatalogSearchPage.hasMore(data, 2))
        assertTrue(visible.items.isEmpty())
        assertTrue(visible.hasMore)
        assertFalse(CatalogSearchPage.isExhausted(visible.items.size, visible.hasMore))
        assertTrue(CatalogSearchPage.isExhausted(0, false))
        assertFalse(CatalogSearchPage.hasMore(data, 4))
    }

    /** Unknown totals only offer another page after a full response and cannot overrun the API cap. */
    @Test fun fallbackAndServerLimitAreBounded() {
        val full = buildJsonObject { putJsonArray("results") { repeat(20) { add(JsonNull) } } }
        val short = Json.parseToJsonElement("""{"results":[{}]}""").jsonObject
        val oversized = Json.parseToJsonElement("""{"total_pages":5000,"results":[]}""").jsonObject
        assertTrue(CatalogSearchPage.hasMore(full, 17))
        assertFalse(CatalogSearchPage.hasMore(short, 17))
        assertFalse(CatalogSearchPage.hasMore(oversized, 500))
    }
}
