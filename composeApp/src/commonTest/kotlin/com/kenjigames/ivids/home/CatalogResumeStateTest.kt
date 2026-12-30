package com.kenjigames.ivids.home

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.*

class CatalogResumeStateTest {
    /** A player launched directly from the list returns to the list, not its collection. */
    @Test fun directPlaylistPlaybackKeepsTheListWithoutATitle() {
        val initial = CatalogResumeState(HomeDestination.Playlists, listId = "fixture-films")
        val restored = CatalogResumeState.decode(initial.encode())
        assertEquals(initial, restored)
        assertNull(restored.title)
    }

    /** A nested detail still restores its owning playlist and its selected season together. */
    @Test fun restoresNestedPlaylistTitleAndSeason() {
        val initial = CatalogResumeState(HomeDestination.Playlists, listId = "fixture-series",
            title = HomeTitle("Fixture Series", "", "42", "tv"), season = 2)
        assertEquals(initial, CatalogResumeState.decode(initial.encode()))
    }

    /** Missing and malformed optional bridge fields cannot jump to unrelated playlist locations. */
    @Test fun invalidBridgeInputKeepsASafeDestination() {
        val payload = Json.parseToJsonElement("""{"section":"Search","query":"Moon","listId":"unrelated","id":{"bad":true},"season":2}""")
        assertEquals(CatalogResumeState(HomeDestination.Search, query = "Moon"), CatalogResumeState.decode(payload.jsonObject))
    }
}
