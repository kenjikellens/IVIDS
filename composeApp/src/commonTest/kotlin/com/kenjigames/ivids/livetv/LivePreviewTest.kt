package com.kenjigames.ivids.livetv

import com.kenjigames.ivids.player.StreamSource
import com.kenjigames.ivids.player.VideoEngine
import kotlinx.coroutines.CancellationException
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LivePreviewTest {
    private val channel = LiveChannel("1", "Channel", "primary", fallbackUrls = listOf("fallback", "primary"))
    private val timing = PreviewTiming(0, 10, 30, 30)

    @Test
    fun metadataReadyWithoutPlaybackExhaustsDistinctSources() {
        var clock = 0L
        val preview = LivePreview(timing, { clock }) { clock += it }
        val engine = FakeEngine { preview.ready() }
        synchronous { preview.show(channel, engine) }
        assertEquals(listOf("primary", "fallback"), engine.urls)
        assertEquals(PreviewState.Unavailable, preview.state)
        assertEquals(PreviewFailure.StartupTimeout, preview.failure)
        assertEquals(3, engine.stops)
    }

    @Test
    fun videoMustAdvanceAndStalledPlaybackFallsBack() {
        var clock = 0L
        lateinit var engine: FakeEngine
        lateinit var preview: LivePreview
        val states = mutableListOf<PreviewState>()
        preview = LivePreview(timing, { clock }) { step ->
            clock += step
            if (engine.urls.lastOrNull() == "primary" && clock <= 20) engine.position += step
            states += preview.state
        }
        engine = FakeEngine {
            preview.ready()
            if (it.url == "fallback") preview.failed()
        }
        engine.playing = true
        synchronous { preview.show(channel, engine) }
        assertTrue(PreviewState.Playing in states)
        assertEquals(listOf("primary", "fallback"), engine.urls)
        assertEquals(PreviewState.Unavailable, preview.state)
        assertEquals(PreviewFailure.EngineError, preview.failure)
    }

    @Test
    fun cancellationReleasesOwnedAttemptWithoutPublishingUnavailable() {
        var clock = 0L
        val preview = LivePreview(timing, { clock }) {
            clock += it
            if (clock > 0) throw CancellationException("Test cancellation")
        }
        val engine = FakeEngine { preview.ready() }
        assertFailsWith<CancellationException> { synchronous { preview.show(channel, engine) } }
        assertEquals(2, engine.stops)
        assertEquals(PreviewState.Loading, preview.state)
    }

    @Test
    fun detachInvalidatesOldEffectBeforePlatformEngineCloses() {
        var clock = 0L
        lateinit var preview: LivePreview
        val engine = FakeEngine { preview.ready() }
        preview = LivePreview(timing, { clock }) {
            clock += it
            if (clock > 0) {
                preview.detach()
                engine.close()
            }
        }
        synchronous { preview.show(channel, engine) }
        assertEquals(listOf("primary"), engine.urls)
        assertEquals(1, engine.stops)
        assertEquals(PreviewState.Loading, preview.state)
    }

    /** The fake delay never suspends, so the state machine can be exercised deterministically. */
    private fun synchronous(block: suspend () -> Unit) {
        var completed: Result<Unit>? = null
        block.startCoroutine(object : Continuation<Unit> {
            override val context = EmptyCoroutineContext
            override fun resumeWith(result: Result<Unit>) { completed = result }
        })
        checkNotNull(completed).getOrThrow()
    }

    private class FakeEngine(private val onPlay: (StreamSource) -> Unit) : VideoEngine {
        val urls = mutableListOf<String>()
        var stops = 0
        var position = 0L
        var playing = false

        override fun play(source: StreamSource) { urls += source.url; onPlay(source) }
        override fun pause() = Unit
        override fun resume() = Unit
        override fun seekTo(positionMs: Long) { position = positionMs }
        override fun positionMs() = position
        override fun durationMs() = 0L
        override val isPlaying get() = playing
        override fun stop() { stops++; position = 0 }
        override fun close() = Unit
    }
}
