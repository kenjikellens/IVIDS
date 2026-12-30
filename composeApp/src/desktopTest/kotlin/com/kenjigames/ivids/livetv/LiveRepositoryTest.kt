package com.kenjigames.ivids.livetv

import kotlin.test.*
import kotlinx.coroutines.*

class LiveRepositoryTest {
    /** Checks the deployed resource, including the regional priority fields. */
    @Test fun bundledSources() {
        val catalog = javaClass.getResourceAsStream("/regional-sources.js")!!.bufferedReader().use {
            LiveCatalog().read(it.readText())
        }
        assertEquals(catalog.size, catalog.distinctBy { it.id }.size)
        assertTrue(catalog.all { it.url.startsWith("https://") })
        assertTrue(catalog.any { it.country == "belgium" })
        assertTrue(catalog.any { it.country == "netherlands" })
    }

    /** Tests precedence, failed sources, duplicate URLs and restoration after the final batch. */
    @Test fun incrementalGuide() = runBlocking {
        val sources = (1..5).map {
            LiveSource("id$it", "https://example.test/$it", it, "News", if (it == 5) "belgium" else "global")
        }
        val repo = LiveRepository(PlaylistTransport { url ->
            val n = url.last()
            if (n == '2') error("Unavailable")
            "#EXTINF:-1,News $n\nhttps://media.test/" + if (n == '5') '1' else n
        })
        var previous: LiveGuide? = null
        var calls = 0
        repo.load(sources.reversed() + sources.first()) { rows ->
            calls++
            assertEquals(listOf("News 1", "News 3", "News 4"), rows.map { it.name })
            val guide = LiveGuide(rows, setOf(rows.first().id))
            val old = previous
            if (old == null) {
                guide.selectCategory("favorites")
                guide.search("news")
                previous = guide
            } else {
                guide.restore(old.snapshot())
                assertEquals(old.snapshot(), guide.snapshot())
                assertEquals(setOf("belgium"), guide.selected?.countries)
            }
        }
        assertEquals(2, calls)
    }

    /** Ensures cancelled requests cannot replace a newer guide. */
    @Test fun refreshPreservesOnlyConfiguredSources() = runBlocking {
        val source = LiveSource("news", "https://example.test/news", 1, "News", "belgium")
        var online = true
        val repository = LiveRepository(PlaylistTransport {
            if (!online) error("Offline")
            "#EXTINF:-1,News\nhttps://media.test/news"
        })
        repository.load(listOf(source)) { assertEquals("News", it.single().name) }
        online = false
        repository.load(listOf(source)) { assertEquals("News", it.single().name) }
        assertFailsWith<IllegalStateException> { repository.load(emptyList()) { fail() } }
        assertFailsWith<IllegalStateException> { repository.load(listOf(source)) { fail() } }
        Unit
    }

    /** Ensures cancelled requests cannot replace a newer guide. */
    @Test fun cancellation() = runBlocking {
        val repo = LiveRepository(PlaylistTransport { throw CancellationException() })
        assertFailsWith<CancellationException> {
            repo.load(listOf(LiveSource("a", "https://example.test", 1, "", ""))) { fail() }
        }
        Unit
    }

    /** Rejects unsupported endpoints, unsafe headers and DRM entries. */
    @Test fun safeRows() {
        val rows = M3uReader().read(sequenceOf(
            "#EXTINF:-1,[DRM] News", "https://media.test/1",
            "#EXTINF:-1,Other", "file:///example", "https://media.test/2",
            "#EXTINF:-1,News", "https://media.test/3|Origin=bad%0d%0aevil&User-Agent=A+B"
        ))
        assertEquals(mapOf("User-Agent" to "A+B"), rows.single().headers)
    }
}
