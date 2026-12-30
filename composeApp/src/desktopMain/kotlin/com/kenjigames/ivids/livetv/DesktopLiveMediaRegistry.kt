package com.kenjigames.ivids.livetv

import kotlinx.coroutines.withTimeoutOrNull

/** Tracks both the current surface and retiring ones across guide/fullscreen composition swaps. */
internal class DesktopLiveMediaRegistry<T : Any>(
    private val close: (T) -> Unit, private val beginRelease: (T) -> Unit,
    private val awaitRelease: suspend (T) -> Boolean, private val isReleased: (T) -> Boolean
) {
    private val engines = linkedSetOf<T>()
    private var active: T? = null

    fun mount(engine: T) {
        active?.takeIf { it !== engine }?.let(close)
        engines.removeAll(isReleased)
        engines.add(engine)
        active = engine
    }
    fun unmount(engine: T) {
        close(engine)
        if (active === engine) active = null
        engines.removeAll(isReleased)
    }
    fun isCurrent(engine: T) = active === engine

    /** No new decoder opens before every predecessor has really released. */
    suspend fun readyForPlayback(engine: T): Boolean =
        isCurrent(engine) && await(engine, includeCurrent = false) && isCurrent(engine)

    /** A handoff must retire all overlapping surfaces, including the exact current engine. */
    suspend fun releaseForHandoff(engine: T): Boolean =
        isCurrent(engine) && await(engine, includeCurrent = true) && isCurrent(engine)

    private suspend fun await(engine: T, includeCurrent: Boolean): Boolean {
        val retiring = engines.filter { includeCurrent || it !== engine }
        val released = withTimeoutOrNull(4_000) {
            // Every close is queued immediately; await each exact receipt under one common deadline.
            retiring.forEach(beginRelease)
            retiring.all { awaitRelease(it) }
        } == true
        engines.removeAll { it !== active && isReleased(it) }
        return released
    }
}
