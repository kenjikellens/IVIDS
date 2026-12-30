package com.kenjigames.ivids.livetv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class LiveGuideTest {
    private val channels = """[
        {"id":"a","name":"First","url":"https://example.test/a","group":"News; België"},
        {"id":"b","name":"Second","url":"https://example.test/b","group":"News|Netherlands","countries":["belgium","netherlands"]},
        {"id":"b","name":"Mirror","url":"https://example.test/mirror","group":"News; Belgium"},
        {"name":"Sporza","url":"https://example.test/s","group":"Sports","tvgId":"s.be"},
        {"name":"Other","url":"https://example.test/other","group":"Belgium Extra"}
    ]"""

    @Test
    fun countryBucketsUseExactTagsAndSearchWithinTheCategory() {
        val guide = LiveGuide.fromJson(channels)
        guide.selectCategory("country:belgium")
        assertEquals(listOf("First", "Second", "Mirror", "Sporza"), guide.filteredChannels.map { it.name })
        guide.search("  NEWS ")
        assertEquals(3, guide.filteredChannels.size)
        guide.search("second")
        assertEquals("Second", guide.selected?.name)
        guide.search("other")
        assertNull(guide.selected)
        guide.search("")
        assertEquals(4, guide.filteredChannels.size)
        guide.selectCategory("sports")
        assertEquals("Sporza", guide.selected?.name)
    }

    @Test
    fun restoreDisambiguatesSharedIdsAndFallsBackToNearestIndex() {
        val guide = LiveGuide.fromJson(channels)
        guide.selectCategory("genre:news")
        guide.select(guide.channels[2])
        val saved = guide.snapshot()
        val reloaded = LiveGuide.fromJson(channels)
        reloaded.restore(saved)
        assertEquals("Mirror", reloaded.selected?.name)
        reloaded.restore(saved.copy(selectedId = "gone"))
        assertEquals("Mirror", reloaded.selected?.name)
        reloaded.restore(saved.copy(selectedId = "gone", selectedIndex = 99))
        assertEquals("Mirror", reloaded.selected?.name)
    }

    @Test
    fun favoritesUpdateCountsAndSelectionWithoutRebuildingTheCatalog() {
        val guide = LiveGuide.fromJson("""{"channels":$channels,"favorites":["a","b"],"categoryKey":"favorites"}""")
        assertEquals(3, guide.filteredChannels.size)
        guide.toggleFavorite(guide.channels.first())
        assertEquals("Second", guide.selected?.name)
        assertEquals(2, guide.categories.single { it.key == "favorites" }.count)
        guide.toggleFavorite(guide.channels[1])
        assertNull(guide.selected)
        assertEquals(0, guide.filteredChannels.size)
    }

    @Test
    fun parsesPlaybackMetadataAndUpdatesProgramsWithoutChangingSelection() {
        val guide = LiveGuide.fromJson("""[
            {"url":"https://example.test/a","headers":{"Referer":"https://example.test"},
             "fallbackUrls":["https://example.test/b","https://example.test/b"],
             "programs":[{"title":"News","start":"12:00","end":"13:00","progress":0.5}]},
            {"url":""},null
        ]""")
        val channel = guide.channels.single()
        assertEquals("https://example.test", channel.headers["Referer"])
        assertEquals(listOf("https://example.test/b"), channel.fallbackUrls)
        assertEquals(0.5f, channel.programs.single().progress)
        val filtered = guide.filteredChannels
        guide.updatePrograms(channel, listOf(LiveProgram("Next", "13:00", "14:00")))
        assertSame(filtered, guide.filteredChannels)
        assertEquals("Next", guide.selected?.programs?.single()?.title)
    }
}
