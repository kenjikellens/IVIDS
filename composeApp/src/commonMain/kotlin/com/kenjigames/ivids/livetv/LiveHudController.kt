package com.kenjigames.ivids.livetv

import androidx.compose.runtime.*

/** Live metadata and visibility state independent of VOD transport controls. */
internal class LiveHudController {
    var visible by mutableStateOf(true)
        private set
    var interaction by mutableLongStateOf(0)
        private set
    var focusRequested by mutableStateOf(true)
        private set
    var zapName by mutableStateOf<String?>(null)
        private set
    var program by mutableStateOf<LiveProgram?>(null)
        private set
    var upcomingPrograms by mutableStateOf<List<LiveProgram>>(emptyList())
        private set
    private var selected: LiveChannel? = null

    /** Initializes HUD programme state for [channel] and reveals the overlay. */
    fun open(channel: LiveChannel) {
        selected = channel
        zapName = null
        applyPrograms(channel.programs)
        reveal()
    }

    /** Updates HUD state during channel zapping while hiding the full overlay until committed. */
    fun zap(channel: LiveChannel) {
        selected = channel
        applyPrograms(channel.programs)
        visible = false
        zapName = channel.name
    }

    /** Applies a newly resolved [result] for [channel] without clearing data on transient failures. */
    fun update(channel: LiveChannel, result: EpgLookupResult) {
        if (selected === channel && result is EpgLookupResult.Resolved) {
            applyPrograms(result.programs)
        }
    }

    /** Formats the broadcast time range (`HH:mm – HH:mm`) for [entry] or the active programme. */
    fun formattedTimeRange(entry: LiveProgram? = program): String = entry?.timeRange().orEmpty()

    /** Reveals the overlay and optionally requests focus on the primary control. */
    fun reveal(focus: Boolean = true) { focusRequested = focus; visible = true; interaction++ }

    /** Hides the overlay without clearing active programme metadata. */
    fun hide() { visible = false }

    /** Dismisses the transient channel zap badge. */
    fun clearZap() { zapName = null }

    /** Resets all active channel and EPG state when exiting fullscreen playback. */
    fun clear() {
        selected = null
        program = null
        upcomingPrograms = emptyList()
        clearZap()
        hide()
    }

    /** Splits [entries] into the currently airing programme and subsequent upcoming items. */
    private fun applyPrograms(entries: List<LiveProgram>) {
        program = entries.firstOrNull { it.progress != null }
        upcomingPrograms = entries.filter { it.progress == null }
    }
}
