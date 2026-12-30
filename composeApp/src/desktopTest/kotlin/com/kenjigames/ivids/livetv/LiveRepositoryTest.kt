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

    /** Links up to 4 mirror fallback URLs by tvgId or name+country and applies optimizer and broken filter. */
    @Test fun linksMirrorsAndOptimizesStreams() = runBlocking {
        val deadUrl = "https://dead.example.test/stream.m3u8"
        val brokenFilter = BrokenChannelFilter(setOf(BrokenChannelFilter.healthId(deadUrl)!!))
        val source = LiveSource("s1", "https://example.test/list", 1, "General", "belgium")
        val transport = PlaylistTransport {
            buildString {
                appendLine("#EXTM3U")
                appendLine("#EXTINF:-1 tvg-id=\"VRT.be\",VRT 1")
                appendLine("https://tv.streambox.fr/canal/main.m3u8")
                appendLine("#EXTINF:-1 tvg-id=\"vrt.be\",VRT 1 Mirror 1")
                appendLine("https://mirror1.test/vrt.m3u8")
                appendLine("#EXTINF:-1 tvg-id=\"vrt.be\",VRT 1 Mirror 2")
                appendLine("https://mirror2.test/vrt.m3u8")
                appendLine("#EXTINF:-1 tvg-id=\"vrt.be\",VRT 1 Mirror 3")
                appendLine("https://mirror3.test/vrt.m3u8")
                appendLine("#EXTINF:-1 tvg-id=\"vrt.be\",VRT 1 Mirror 4")
                appendLine("https://mirror4.test/vrt.m3u8")
                appendLine("#EXTINF:-1 tvg-id=\"vrt.be\",VRT 1 Mirror 5")
                appendLine("https://mirror5.test/vrt.m3u8")
                appendLine("#EXTINF:-1,Dead Channel")
                appendLine(deadUrl)
            }
        }
        val repo = LiveRepository(transport, brokenFilter = brokenFilter)
        var loaded = emptyList<LiveChannel>()
        repo.load(listOf(source)) { loaded = it }
        assertTrue(loaded.none { it.url == deadUrl })
        val primary = loaded.first()
        assertEquals("http://92.114.85.87:8019/play/a003/index.m3u8", primary.url)
        assertEquals("VLC/3.0.20 LibVLC/3.0.20", primary.headers["User-Agent"])
        assertEquals(4, primary.fallbackUrls.size)
        assertTrue("https://tv.streambox.fr/canal/main.m3u8" in primary.fallbackUrls)
    }
}
