package com.kenjigames.ivids.livetv

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class CuratedGuidePublicationTest {
    /** Publishes initial partial and full feeds, but a refresh with the same rows keeps the active UI. */
    @Test fun preservesInitialProgressAndSkipsUnchangedRefresh() = runBlocking {
        val publication = CuratedGuidePublication()
        val alpha = LiveChannel("a", "Alpha", "https://example.test/a")
        val beta = LiveChannel("b", "Beta", "https://example.test/b")
        val snapshots = mutableListOf<List<String>>()
        val deliver: suspend (List<LiveChannel>) -> Unit = { snapshots.add(it.map(LiveChannel::id)) }
        assertTrue(publication.publishIfChanged(listOf(beta), deliver))
        assertTrue(publication.publishIfChanged(listOf(beta, alpha), deliver))
        val alphaWithUpdatedEpg = LiveChannel("a", "Alpha", "https://example.test/a",
            programs = listOf(LiveProgram("Current news", "12:00", "12:30")))
        assertFalse(publication.publishIfChanged(listOf(alphaWithUpdatedEpg, beta), deliver))
        assertEquals(listOf(listOf("b"), listOf("a", "b")), snapshots)
    }

    /** A changed ordered source sequence is republished even if the input collection was mutated in place. */
    @Test fun snapshotsFallbackOrderAndMetadata() = runBlocking {
        val publication = CuratedGuidePublication()
        val links = mutableListOf("https://example.test/b", "https://example.test/c")
        val channel = LiveChannel("a", "Alpha", "https://example.test/a", fallbackUrls = links)
        assertTrue(publication.publishIfChanged(listOf(channel)) {})
        links.reverse()
        assertTrue(publication.publishIfChanged(listOf(channel)) {})
        assertFalse(publication.publishIfChanged(listOf(channel)) {})
        assertTrue(publication.publishIfChanged(listOf(LiveChannel("a", "Alpha news", channel.url, fallbackUrls = links))) {})
    }

    /** Cancellation during delivery must not mark the catalog as successfully applied. */
    @Test fun rejectedPublicationCanBeRetried() = runBlocking {
        val publication = CuratedGuidePublication()
        val rows = listOf(LiveChannel("a", "Alpha", "https://example.test/a"))
        assertFailsWith<CancellationException> { publication.publishIfChanged(rows) { throw CancellationException() } }
        assertTrue(publication.publishIfChanged(rows) {})
    }
}
