package com.kenjigames.ivids.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

class PlayerSessionTest {
    private val sources = (1..5).map { StreamSource("https://example.test/$it") }
    private val web = WebServer("vidlink", "VidLink")
    private val engine = TestEngine()
    private val navigation = TestNavigation()

    private fun session(links: List<StreamSource> = sources, reload: suspend () -> List<StreamSource> = { emptyList() }) =
        PlayerSession("Test", links, listOf(web), null, navigation, CoroutineScope(Dispatchers.Unconfined), reload)
            .also { it.start(engine) }

    @Test
    fun automaticPlaybackTriesEveryLinkBeforeTheBrowser() {
        val player = session()
        repeat(4) { player.failed("Timeout") }
        assertEquals(sources, engine.attempts)
        assertEquals("HTTP 5 of 5", player.loading)
        assertNull(navigation.opened)
        player.failed("Timeout")
        assertEquals(web, navigation.opened)
        player.close()
    }

    @Test
    fun newLinksExtendTheQueueWithoutRestartingEarlierAttempts() {
        val player = session(sources.take(1)) { sources }
        player.failed("Timeout")
        assertEquals("HTTP 2 of 5", player.loading)
        player.ready()
        assertNull(player.loading)
        assertNull(navigation.opened)
        player.close()
    }

    @Test
    fun manualFailureReturnsToTheSelectedServer() {
        val player = session()
        player.select(1)
        player.failed("Timeout")
        assertEquals(PlayerSession.Menu.Servers, player.menu)
        assertEquals(1, player.focusedServer)
        assertEquals("Timeout", player.error)
        assertEquals(sources.take(2), engine.attempts)
        assertNull(navigation.opened)
        player.back()
        assertEquals(PlayerSession.Menu.Options, player.menu)
        player.back()
        assertNull(player.menu)
        player.close()
    }

    /** A late resolver or ready callback cannot override the latest manual selection. */
    @Test
    fun ignoresStaleRefreshAfterManualSelection() {
        lateinit var finish: Continuation<List<StreamSource>>
        val player = session(sources.take(1)) { suspendCoroutine { finish = it } }
        player.failed("Timeout")
        player.ready()
        assertEquals("Loading...", player.loading)
        player.select(0)
        player.select(99)
        finish.resume(sources)
        assertEquals(listOf(sources.first(), sources.first()), engine.attempts)
        assertEquals("HTTP 1 of 1", player.loading)
        assertNull(navigation.opened)
        player.close()
    }

    /** The original native index remains stable when duplicate candidate URLs are removed. */
    @Test
    fun manualInitialIndexUsesTheOriginalCandidateIdentity() {
        val player = PlayerSession("Test", listOf(sources[0], sources[0], sources[1]), listOf(web), null,
            navigation, CoroutineScope(Dispatchers.Unconfined))
        player.start(engine, initialIndex = 2, manual = true)
        assertEquals(listOf(sources[1]), engine.attempts)
        player.failed("No media")
        assertEquals(1, player.focusedServer)
        assertEquals(PlayerSession.Menu.Servers, player.menu)
        player.close()
    }

    @Test
    fun explicitDrawerAndRetryInteractionsInvalidateTheSnapshot() {
        val player = session()
        player.openOptions()
        val first = player.interactionRevision
        player.dismissLiveOptions(); player.openOptions()
        assertEquals(first + 2, player.interactionRevision)
        player.openServers(); player.select(0); player.failed("Timeout")
        val failed = player.interactionRevision
        player.retry()
        assertEquals(failed + 1, player.interactionRevision)
        val retried = player.interactionRevision
        player.ready()
        assertEquals(retried, player.interactionRevision)
        player.close()
    }

    @Test
    fun desktopExhaustionReturnsToOriginalRendererInsteadOfFirstEmbed() {
        val direct = mutableListOf<StreamSource?>()
        val player = PlayerSession("Test", sources.take(1), listOf(web), null, navigation,
            CoroutineScope(Dispatchers.Unconfined), directWebFallback = { direct.add(it); true })
        player.start(engine)
        player.failed("No media")
        assertEquals(listOf<StreamSource?>(null), direct)
        assertNull(navigation.opened)
        player.close()
    }

    @Test
    fun desktopManualFallbackUsesExactFailedSourceAndRejectsStaleChoice() {
        val direct = mutableListOf<StreamSource?>()
        val player = PlayerSession("Test", sources, listOf(web), null, navigation,
            CoroutineScope(Dispatchers.Unconfined), directWebFallback = { direct.add(it); true })
        player.start(engine, initialIndex = 1, manual = true)
        player.failed("No media")
        val stale = kotlin.test.assertNotNull(player.directWebChoice)
        player.select(2); player.failed("No media")
        val current = kotlin.test.assertNotNull(player.directWebChoice)
        player.useDirectWeb(stale)
        assertEquals(emptyList<StreamSource?>(), direct)
        player.useDirectWeb(current); player.useDirectWeb(current)
        assertEquals(listOf<StreamSource?>(sources[2]), direct)
        assertNull(navigation.opened)
        player.close()
    }

    private class TestNavigation : PlayerNavigation {
        var opened: WebServer? = null
        override fun openWebPlayer(server: WebServer) { opened = server }
        override fun nextEpisode(episode: Episode) = Unit
        override fun exit() = Unit
    }

    private class TestEngine : VideoEngine {
        val attempts = mutableListOf<StreamSource>()
        override fun play(source: StreamSource) { attempts.add(source) }
        override fun pause() = Unit
        override fun resume() = Unit
        override fun seekTo(positionMs: Long) = Unit
        override fun positionMs() = 0L
        override fun durationMs() = 0L
        override val isPlaying = false
        override fun stop() = Unit
        override fun close() = Unit
    }
}
