package com.kenjigames.ivids.player

sealed interface PlaybackStep {
    data class Attempt(val source: StreamSource, val number: Int, val total: Int) : PlaybackStep
    data class ChooseServer(val number: Int, val reason: String) : PlaybackStep
    data object RefreshLinks : PlaybackStep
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

    fun select(number: Int): PlaybackStep.Attempt {
        require(number in 1..sources.size)
        manual = true
        refreshing = false
        return attempt(number - 1)
    }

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

    fun refreshed(links: List<StreamSource>): PlaybackStep? {
        if (!refreshing) return null
        refreshing = false
        val firstNew = sources.size
        val seen = sources.mapTo(mutableSetOf()) { it.url }
        sources.addAll(links.filter { seen.add(it.url) })
        remaining = sources.size - firstNew
        return if (sources.size == firstNew) PlaybackStep.OpenWebPlayer else attempt(firstNew)
    }

    private fun attempt(index: Int): PlaybackStep.Attempt =
        PlaybackStep.Attempt(sources[index], index + 1, sources.size).also { active = it }

    private companion object {
        const val MAX_REFRESHES = 4
    }
}
