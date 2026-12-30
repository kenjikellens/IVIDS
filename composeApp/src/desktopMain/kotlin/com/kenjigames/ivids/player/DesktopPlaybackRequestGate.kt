package com.kenjigames.ivids.player

/** Swing owns issuance; FX and delayed Swing callbacks observe the same volatile generation. */
internal class DesktopPlaybackRequestGate {
    @Volatile private var generation = 0L
    @Volatile private var closed = false
    fun next(): Long { check(!closed); return ++generation }
    fun invalidate(): Long = ++generation
    fun current(request: Long) = !closed && generation == request
    fun capture(): Long? = generation.takeIf { !closed }
    fun close(): Boolean {
        if (closed) return false
        closed = true
        generation++
        return true
    }
}
