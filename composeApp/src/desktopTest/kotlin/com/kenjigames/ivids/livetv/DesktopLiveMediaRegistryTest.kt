package com.kenjigames.ivids.livetv

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlin.test.*

class DesktopLiveMediaRegistryTest {
    private class Surface {
        var requested = 0
        var receipt = CompletableDeferred<Boolean>()
        var released = false
        fun complete(value: Boolean) { released = value; receipt.complete(value) }
    }

    private fun registry() = DesktopLiveMediaRegistry<Surface>(
        close = { it.requested++ }, beginRelease = { it.requested++ },
        awaitRelease = { it.receipt.await() }, isReleased = { it.released })

    @Test fun fullscreenDoesNotStartBeforePreviewClosesAndHandoffWaitsForCurrent() = runBlocking {
        val registry = registry()
        val preview = Surface(); val fullscreen = Surface()
        registry.mount(preview); registry.mount(fullscreen)
        val start = async { registry.readyForPlayback(fullscreen) }
        yield()
        assertFalse(start.isCompleted)
        preview.complete(true)
        assertTrue(start.await())
        val handoff = async { registry.releaseForHandoff(fullscreen) }
        yield()
        assertFalse(handoff.isCompleted)
        fullscreen.complete(true)
        assertTrue(handoff.await())
    }

    @Test fun failedPredecessorBlocksPlaybackAndCurrentHandoffUntilExplicitRetry() = runBlocking {
        val registry = registry()
        val old = Surface(); val current = Surface()
        registry.mount(old); registry.mount(current)
        old.complete(false)
        assertFalse(registry.readyForPlayback(current))
        current.complete(true)
        assertFalse(registry.releaseForHandoff(current))
        old.receipt = CompletableDeferred(); old.complete(true)
        assertTrue(registry.releaseForHandoff(current))
        val other = Surface(); registry.mount(other)
        assertFalse(registry.releaseForHandoff(current))
    }
}
