package com.kenjigames.ivids.player

data class StreamSource(
    val url: String,
    val headers: Map<String, String> = emptyMap()
) {
    override fun toString() = "StreamSource"
}

interface VideoEngine {
    fun play(source: StreamSource)
    fun pause()
    fun resume()
    fun seekTo(positionMs: Long)
    fun positionMs(): Long
    /** Returns zero until the duration is known. */
    fun durationMs(): Long
    val isPlaying: Boolean
    fun stop()
    fun close()
}
