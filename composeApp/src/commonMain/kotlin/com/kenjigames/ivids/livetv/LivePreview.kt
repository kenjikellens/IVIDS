package com.kenjigames.ivids.livetv

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kenjigames.ivids.player.StreamSource
import com.kenjigames.ivids.player.VideoEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlin.time.TimeSource

enum class PreviewState { Loading, Playing, Unavailable }
enum class PreviewFailure { EngineError, StartupTimeout, PlaybackStalled }

data class PreviewTiming(val debounceMs: Long = 300, val pollMs: Long = 150,
                         val startupTimeoutMs: Long = 12_000, val stallTimeoutMs: Long = 6_000) {
    init { require(debounceMs >= 0 && pollMs > 0 && startupTimeoutMs > 0 && stallTimeoutMs > 0) }
}

/** Owns the current preview request, its deadline, and the next distinct source to try. */
class LivePreview(
    private val timing: PreviewTiming = PreviewTiming(),
    private val nowMs: () -> Long = monotonicClock(),
    private val wait: suspend (Long) -> Unit = { delay(it) }
) {
    var state by mutableStateOf(PreviewState.Loading)
        private set
    var failure by mutableStateOf<PreviewFailure?>(null)
        private set
    private var ready = false
    private var failed = false
    private var generation = 0L

    /** Media metadata is ready; wait for playback to advance before showing the picture. */
    fun ready() { ready = true }

    /** Retains only a safe failure category, never source URLs or authentication details. */
    fun failed() { failed = true }

    /** Invalidate pending effects before the platform closes the video engine. */
    fun detach() { generation++ }

    /** Debounces selection changes, bounds startup and stalled playback, and releases cancelled attempts. */
    suspend fun show(channel: LiveChannel, engine: VideoEngine) {
        val request = ++generation
        state = PreviewState.Loading
        failure = null
        engine.stop()
        try {
            wait(timing.debounceMs)
            if (request != generation) return
            val links = (listOf(channel.url) + channel.fallbackUrls).distinct()
            for ((index, url) in links.withIndex()) {
                if (request != generation) return
                if (index > 0) engine.stop()
                state = PreviewState.Loading
                failed = false
                ready = false
                val result = try {
                    engine.play(StreamSource(url, channel.headers))
                    observe(request, engine)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    PreviewFailure.EngineError
                }
                if (request != generation) return
                failure = result
            }
            state = PreviewState.Unavailable
        } finally {
            if (request == generation) engine.stop()
        }
    }

    /** A player that is ready but never advances is not counted as working playback. */
    private suspend fun observe(request: Long, engine: VideoEngine): PreviewFailure? {
        val start = nowMs()
        var lastPosition = engine.positionMs()
        var lastProgress = start
        while (request == generation) {
            wait(timing.pollMs)
            if (request != generation) return null
            if (failed) return PreviewFailure.EngineError
            val now = nowMs()
            val position = engine.positionMs()
            if (ready && engine.isPlaying && position > lastPosition) {
                lastProgress = now
                state = PreviewState.Playing
                failure = null
            }
            lastPosition = position
            if (state == PreviewState.Loading && now - start >= timing.startupTimeoutMs)
                return PreviewFailure.StartupTimeout
            if (state == PreviewState.Playing && now - lastProgress >= timing.stallTimeoutMs)
                return PreviewFailure.PlaybackStalled
        }
        return null
    }

    companion object {
        /** Uses elapsed monotonic time so busy frames cannot extend retry deadlines indefinitely. */
        private fun monotonicClock(): () -> Long {
            val origin = TimeSource.Monotonic.markNow()
            return { origin.elapsedNow().inWholeMilliseconds }
        }
    }
}
