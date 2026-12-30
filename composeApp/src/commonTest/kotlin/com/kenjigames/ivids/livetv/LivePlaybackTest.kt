package com.kenjigames.ivids.livetv

import com.kenjigames.ivids.player.StreamSource
import com.kenjigames.ivids.player.VideoEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.test.*

class LivePlaybackTest {
    private val channels = (1..4).map { LiveChannel("$it", "Channel $it", "https://example.test/$it") }

    @Test fun rapidZapsOnlyCommitLastSelectionFromOriginalOrder() {
        var guide = LiveGuide(channels)
        val playback = LivePlayback { guide }
        playback.play(channels[0], channels)
        val engine = FakeEngine()
        val session = playback.session(channels[0], CoroutineScope(Dispatchers.Unconfined))
        assertTrue(playback.bind(channels[0], playback.generation, session))
        session.start(engine)
        playback.zap(1)
        val first = playback.generation
        assertTrue(engine.closed)
        assertNull(playback.streaming)
        guide = LiveGuide(channels.reversed())
        playback.zap(1)
        val second = playback.generation
        playback.zap(1)
        playback.commitZap(first)
        playback.commitZap(second)
        assertNull(playback.streaming)
        assertSame(channels[3], guide.selected)
        playback.commitZap(playback.generation)
        assertSame(channels[3], playback.streaming)
        assertEquals("Channel 4", playback.hud.zapName)
        playback.exit()
    }

    @Test fun exitingDuringDebounceInvalidatesPendingRequestAndMetadata() {
        val playback = LivePlayback { LiveGuide(channels) }
        playback.play(channels[0], channels)
        playback.zap(-1)
        val pending = playback.generation
        playback.exit()
        playback.commitZap(pending)
        assertNull(playback.streaming)
        assertNull(playback.hud.zapName)
        playback.play(channels[1], channels)
        playback.hud.update(channels[0], EpgLookupResult.Resolved(listOf(LiveProgram("Old", "", "", .5f))))
        assertNull(playback.hud.program)
        playback.hud.update(channels[1], EpgLookupResult.Resolved(listOf(LiveProgram("Future", "", ""), LiveProgram("Now", "", "", .5f))))
        assertEquals("Now", playback.hud.program?.title)
    }

    @Test fun offlineRetryReusesSourcesWithoutChangingGuideAndBackClosesOptionsFirst() {
        val playback = LivePlayback { LiveGuide(channels) }
        playback.play(channels[0], channels)
        val engine = FakeEngine()
        val session = playback.session(channels[0], CoroutineScope(Dispatchers.Unconfined))
        assertTrue(playback.bind(channels[0], playback.generation, session))
        session.start(engine)
        session.failed("HTTP 429")
        assertNotNull(session.error)
        session.retry()
        assertEquals(2, engine.attempts.size)
        assertNull(session.error)
        session.openOptions()
        playback.back()
        assertSame(channels[0], playback.channel)
        playback.back()
        assertNull(playback.channel)
        assertTrue(engine.closed)
    }

    @Test fun lateLookupCannotPublishWhenTheSameChannelIsReopened() {
        val playback = LivePlayback { LiveGuide(channels) }
        playback.play(channels[0], channels)
        lateinit var finish: Continuation<EpgLookupResult>
        val old = CoroutineScope(Dispatchers.Unconfined).launch {
            playback.watchPrograms(channels[0]) { suspendCoroutine { finish = it } }
        }
        val previous = playback.generation
        playback.exit()
        playback.play(channels[0], channels)
        assertNotEquals(previous, playback.generation)
        finish.resume(EpgLookupResult.Resolved(listOf(LiveProgram("Stale program", "", "", .5f))))
        assertNull(playback.hud.program)
        assertTrue(old.isCompleted)
        playback.exit()
    }

    @Test fun exactIdentitySurvivesSharedUrlAndReorderedCatalog() {
        val first = LiveChannel("one", "One", "https://example.test/shared")
        val second = LiveChannel("two", "Two", first.url)
        val refreshed = LiveChannel(second.id, second.name, second.url)
        var catalog = LiveGuide(listOf(first, second))
        val playback = LivePlayback { catalog }
        playback.play(first, catalog.channels)
        catalog = LiveGuide(listOf(first, refreshed))
        playback.zap(1)
        assertSame(refreshed, catalog.selected)
        playback.commitZap(playback.generation)
        assertSame(second, playback.streaming)
        playback.exit()
    }

    @Test fun unavailablePreservesCurrentProgramButResolvedEmptyClearsIt() {
        val seeded = LiveChannel("seed", "Seed", "https://example.test/seed", programs = listOf(LiveProgram("Seeded", "", "", .4f)))
        val hud = LiveHudController()
        hud.open(seeded)
        hud.update(seeded, EpgLookupResult.Unavailable)
        assertEquals("Seeded", hud.program?.title)
        hud.update(seeded, EpgLookupResult.Resolved(listOf(LiveProgram("Valid", "", "", .6f))))
        hud.update(seeded, EpgLookupResult.Unavailable)
        assertEquals("Valid", hud.program?.title)
        hud.update(seeded, EpgLookupResult.Resolved(emptyList()))
        assertNull(hud.program)
        hud.zap(seeded)
        assertEquals("Seeded", hud.program?.title)
    }

    private class FakeEngine : VideoEngine {
        var closed = false
        val attempts = mutableListOf<StreamSource>()
        override fun play(source: StreamSource) { attempts.add(source) }
        override fun pause() = Unit
        override fun resume() = Unit
        override fun seekTo(positionMs: Long) = Unit
        override fun positionMs() = 0L
        override fun durationMs() = 0L
        override val isPlaying = false
        override fun stop() = Unit
        override fun close() { closed = true }
    }
}
