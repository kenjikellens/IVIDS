package com.kenjigames.ivids.player

/** Represents the next playback transition decided by [SourceSelection]. */
sealed interface PlaybackStep {
    /** Attempt native playback using [source] at 1-based [number] out of [total]. */
    data class Attempt(val source: StreamSource, val number: Int, val total: Int) : PlaybackStep

    /** Present server selection after a manual attempt at [number] failed with [reason]. */
    data class ChooseServer(val number: Int, val reason: String) : PlaybackStep

    /** Request a fresh batch of stream URLs after exhausting known candidates. */
    data object RefreshLinks : PlaybackStep

    /** Fall back to the embedded web player when no native stream remains. */
    data object OpenWebPlayer : PlaybackStep
}

/** One selection per playback request. A manual selection never advances automatically. */
class SourceSelection(initial: List<StreamSource>) {
    private val sources = initial.distinctBy { it.url }.toMutableList()
    private var refreshes = 0
    private var manual = false
    private var active: PlaybackStep.Attempt? = null
    private var refreshing = false
    private var remaining = 0
    val size get() = sources.size

    /** Returns an immutable snapshot of deduplicated candidate sources. */
    fun sources(): List<StreamSource> = sources.toList()

    /** Maps the resolver's original URL to its deduplicated playback index. */
    fun indexOf(url: String): Int = sources.indexOfFirst { it.url == url }

    /** Visits each known candidate once, including earlier entries after a mid-list start. */
    fun start(initialIndex: Int = 0): PlaybackStep {
        manual = false
        refreshes = 0
        refreshing = false
        remaining = sources.size
        return if (sources.isEmpty()) PlaybackStep.OpenWebPlayer else attempt(initialIndex.coerceIn(sources.indices))
    }

    /** Selects the 1-based candidate [number] manually without automatic fallback on failure. */
    fun select(number: Int): PlaybackStep.Attempt {
        require(number in 1..sources.size)
        manual = true
        refreshing = false
        return attempt(number - 1)
    }

    /** Handles failure of [attempt] and returns the next [PlaybackStep], or `null` if stale. */
    fun failed(attempt: PlaybackStep.Attempt, reason: String, rateLimited: Boolean = false): PlaybackStep? {
        if (active !== attempt) return null
        active = null
        if (manual) return PlaybackStep.ChooseServer(attempt.number, reason)
        remaining--
        if (remaining > 0) return attempt(attempt.number % sources.size)
        if (rateLimited || refreshes >= MAX_REFRESHES) return PlaybackStep.OpenWebPlayer
        refreshes++
        refreshing = true
        return PlaybackStep.RefreshLinks
    }

    /** Appends newly discovered unique [links] and advances to the first new candidate. */
    fun refreshed(links: List<StreamSource>): PlaybackStep? {
        if (!refreshing) return null
        refreshing = false
        val firstNew = sources.size
        val seen = sources.mapTo(mutableSetOf()) { it.url }
        sources.addAll(links.filter { seen.add(it.url) })
        remaining = sources.size - firstNew
        return if (sources.size == firstNew) PlaybackStep.OpenWebPlayer else attempt(firstNew)
    }

    /** Builds an [PlaybackStep.Attempt] for zero-based [index] and marks it active. */
    private fun attempt(index: Int): PlaybackStep.Attempt =
        PlaybackStep.Attempt(sources[index], index + 1, sources.size).also { active = it }

    private companion object {
        const val MAX_REFRESHES = 4
    }
}
