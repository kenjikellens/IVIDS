package com.kenjigames.ivids.livetv

import kotlin.test.*
import com.kenjigames.ivids.player.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

class LiveFallbackIntentTest {
    @Test fun capturesOnlyOpaqueRowAndFilter() {
        val channel = LiveChannel("live_row", "Channel", "https://example.test/secret?token=private", headers = mapOf("Authorization" to "private"))
        val state = LiveGuideState("all", "Fixture", "live_row", 2, channel.url)
        val intent = assertNotNull(LiveFallbackIntent.capture("anon", state, channel))
        assertEquals(64, intent.urlDigest.length)
        assertEquals("Fixture", intent.search)
        assertFalse(intent.encode().contains("private"))
        assertFalse(intent.encode().contains("https://"))
        assertNull(LiveFallbackIntent.capture("anon", state.copy(searchQuery = "x".repeat(513)), channel))
    }
    @Test fun capturesCanonicalXtreamIdWithoutAnAliasOrCredentialPayload() {
        val row = LiveChannel("xtream_12345", "Channel", "https://example.test/secret?token=private")
        val state = LiveGuideState("all", "", row.id, 0, row.url)
        val intent = assertNotNull(LiveFallbackIntent.capture("anon", state, row))
        assertEquals("xtream_12345", intent.rowId)
        assertFalse(intent.encode().contains("private"))
        val invalid = LiveChannel("xtream_" + "x".repeat(129), "Channel", row.url)
        assertNull(LiveFallbackIntent.capture("anon", state, invalid))
    }
    @Test fun staleGuideFilterModeAndAwayBackCannotCommit() {
        val first = LiveChannel("live_a", "First", "https://example.test/a")
        val second = LiveChannel("live_b", "Second", "https://example.test/b")
        val guide = LiveGuide(listOf(first, second))
        fun operation() = LiveFallbackOperation(1, guide, "anon", 1, 2, false,
            assertNotNull(LiveFallbackIntent.capture("anon", guide.snapshot(), first)))
        fun LiveFallbackOperation.current() = isCurrent(guide, "anon", 1, 2, false)
        val original = operation()
        assertTrue(original.current())
        guide.updatePrograms(first, listOf(LiveProgram("New programme", "12:00", "13:00")))
        assertTrue(original.current()) // mutable EPG does not change route identity
        guide.select(second); guide.select(first)
        assertFalse(original.current())
        val filtered = operation()
        guide.search("First"); guide.search("")
        assertFalse(filtered.current())
        val category = operation()
        guide.selectCategory("genre:general"); guide.selectCategory("all")
        assertFalse(category.current())
        val current = operation()
        assertFalse(current.isCurrent(LiveGuide(listOf(first, second)), "anon", 1, 2, false))
        assertFalse(current.isCurrent(guide, "other", 1, 2, false))
        assertFalse(current.isCurrent(guide, "anon", 2, 2, false))
        assertFalse(current.isCurrent(guide, "anon", 1, 3, false))
        assertFalse(current.isCurrent(guide, "anon", 1, 2, true))
        assertTrue(current.current())
    }
    @Test fun dismissAndReopenOfSamePlayerInvalidatesOperation() {
        val row = LiveChannel("live_a", "First", "https://example.test/a")
        val guide = LiveGuide(listOf(row))
        val navigation = object : PlayerNavigation {
            override fun openWebPlayer(server: WebServer) = Unit
            override fun nextEpisode(episode: Episode) = Unit
            override fun exit() = Unit
        }
        fun newSession() = PlayerSession("Test", emptyList(), emptyList(), null,
            navigation, CoroutineScope(Dispatchers.Unconfined))
        val session = newSession()
        session.openServers()
        val op = LiveFallbackOperation(1, guide, "anon", 1, 2, true,
            assertNotNull(LiveFallbackIntent.capture("anon", guide.snapshot(), row)), session)
        assertTrue(op.isCurrent(guide, "anon", 1, 2, true, session))
        assertFalse(op.isCurrent(guide, "anon", 1, 2, true, newSession()))
        session.dismissLiveOptions(); session.openServers()
        assertFalse(op.isCurrent(guide, "anon", 1, 2, true, session))
    }

    @Test fun failedOrStaleReleaseNeverPublishesMarker() = runBlocking {
        val row = LiveChannel("live_a", "First", "https://example.test/a")
        val guide = LiveGuide(listOf(row))
        val op = LiveFallbackOperation(1, guide, "anon", 1, 2, false,
            assertNotNull(LiveFallbackIntent.capture("anon", guide.snapshot(), row)))
        var published = false
        assertFalse(op.publishAfterRelease({ false }, { true }, {}, { published = true }))
        assertFalse(published)
        var current = true
        assertFalse(op.publishAfterRelease({ current = false; true }, { current }, {}, { published = true }))
        assertFalse(published)
        assertFailsWith<IllegalStateException> {
            op.publishAfterRelease({ true }, { true }, { error("Engine teardown failed") }, { published = true })
        }
        assertFalse(published)
        val order = mutableListOf<String>()
        assertTrue(op.publishAfterRelease({ order.add("fx-closed"); true }, { true },
            { order.add("route-closed") }, { order.add("marker") }))
        assertEquals(listOf("fx-closed", "route-closed", "marker"), order)
    }
}
