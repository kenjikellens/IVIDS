package com.kenjigames.ivids.livetv

import com.kenjigames.ivids.data.DesktopLibrary
import com.kenjigames.ivids.data.I18nCatalog
import com.kenjigames.ivids.data.PersistedLiveState
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Verifies `PersistedLiveState` SQLite persistence and `LiveGuide` search/localization enhancements. */
class PersistedLiveStateTest {
    private val folder = createTempDirectory("ivids-live-state").toFile()
    private val factory = DesktopLibrary(folder)

    /** Removes the temporary SQLite directory after each test. */
    @AfterTest
    fun clean() {
        folder.deleteRecursively()
    }

    /** Persists and restores `PersistedLiveState` per profile across store reopenings. */
    @Test
    fun persistedLiveStateRoundTripsAcrossRestarts() {
        val stateA = PersistedLiveState("country:netherlands", "NPO", "live_npo1")
        val stateB = PersistedLiveState("sports", "football", "sport_fifa_plus")

        factory.open().use { store ->
            assertNull(store.loadLiveState("alice"))
            store.saveLiveState("alice", stateA)
            store.saveLiveState("bob", stateB)
        }

        factory.open().use { store ->
            assertEquals(stateA, store.loadLiveState("alice"))
            assertEquals(stateB, store.loadLiveState("bob"))
            val updated = PersistedLiveState("favorites", "", "sport_uefa_tv")
            store.saveLiveState("alice", updated)
            assertEquals(updated, store.loadLiveState("alice"))
        }
    }

    /** Verifies `LiveChannel.matches` checks name, group, countries, and groupTags, and `LiveGuide` localizes categories. */
    @Test
    fun liveGuideMatchesGroupTagsAndLocalizesCategories() {
        val nlJson = javaClass.getResourceAsStream("/lang/nl.json")?.bufferedReader()?.use { it.readText() }.orEmpty()
        val enJson = javaClass.getResourceAsStream("/lang/en.json")?.bufferedReader()?.use { it.readText() }.orEmpty()
        val i18n = I18nCatalog(nlJson, enJson)
        val channel = LiveChannel(
            id = "sport_redbull_tv",
            name = "Red Bull TV HD",
            url = "https://example.test/redbull.m3u8",
            group = "Sports",
            countries = setOf("netherlands"),
            isSports = true,
            groupTags = listOf("sports", "motorsport", "netherlands")
        )
        val guide = LiveGuide(listOf(channel), i18n = i18n)
        assertTrue(channel.matches("motorsport"))
        assertTrue(channel.matches("netherlands"))
        assertTrue(channel.matches("Sports"))
        assertTrue(channel.matches("red bull"))

        val categories = guide.categories.associateBy { it.key }
        assertEquals(i18n.text("livetv.allChannels", "All Channels"), categories["all"]?.label)
        assertEquals(i18n.text("livetv.favorites", "Favorites"), categories["favorites"]?.label)
        assertEquals(i18n.text("livetv.catSports", "Sports"), categories["sports"]?.label)
        assertEquals(i18n.text("livetv.countryNetherlands", "Netherlands"), categories["country:netherlands"]?.label)
    }

    /** Ensures `LibraryStore` is closed even if an assertion throws. */
    private inline fun <T> com.kenjigames.ivids.data.LibraryStore.use(block: (com.kenjigames.ivids.data.LibraryStore) -> T): T =
        try { block(this) } finally { close() }
}
