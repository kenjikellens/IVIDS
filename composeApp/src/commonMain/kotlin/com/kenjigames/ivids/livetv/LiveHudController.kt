package com.kenjigames.ivids.livetv

import androidx.compose.runtime.*

/** Live metadata and visibility are independent of VOD transport controls. */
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
    private var selected: LiveChannel? = null

    fun open(channel: LiveChannel) {
        selected = channel
        zapName = null
        program = channel.programs.firstOrNull { it.progress != null }
        reveal()
    }

    fun zap(channel: LiveChannel) {
        selected = channel
        program = channel.programs.firstOrNull { it.progress != null }
        visible = false
        zapName = channel.name
    }

    fun update(channel: LiveChannel, result: EpgLookupResult) {
        if (selected === channel && result is EpgLookupResult.Resolved) {
            program = result.programs.firstOrNull { it.progress != null }
        }
    }

    fun reveal(focus: Boolean = true) { focusRequested = focus; visible = true; interaction++ }
    fun hide() { visible = false }
    fun clearZap() { zapName = null }
    fun clear() { selected = null; program = null; clearZap(); hide() }
}
