package com.kenjigames.ivids.livetv

import androidx.compose.runtime.*
import androidx.compose.ui.input.key.*
import com.kenjigames.ivids.data.I18nCatalog
import com.kenjigames.ivids.player.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive

/** Holds the filtered zapping order for one entry into fullscreen playback. */
class LivePlayback(private val guide: () -> LiveGuide?) : PlayerNavigation {
    var channel by mutableStateOf<LiveChannel?>(null)
        private set
    private val sequence = LiveChannelSequence()
    var streaming by mutableStateOf<LiveChannel?>(null)
        private set
    var generation by mutableLongStateOf(0L)
        private set
    var zapping by mutableStateOf(false)
        private set
    internal val hud = LiveHudController()
    private var session: PlayerSession? = null
    internal val currentSession get() = session

    /** Captures the channel variant before a new catalog batch can replace it. */
    fun play(selected: LiveChannel, channels: List<LiveChannel>) {
        if (selected !in channels) return
        exit()
        sequence.open(selected, channels)
        channel = selected
        streaming = selected
        hud.open(selected)
    }

    /** Resolves the selected row in the most recent catalog while keeping zapping order stable. */
    fun zap(delta: Int) {
        val next = sequence.move(delta) ?: return
        session?.close()
        session = null
        streaming = null
        generation++
        zapping = true
        val active = guide()
        active?.filteredChannels?.firstOrNull { it.id == next.id && it.url == next.url }?.let(active::select)
        channel = next
        hud.zap(next)
    }

    /** A delayed request can never restart an exited or superseded selection. */
    fun commitZap(request: Long) {
        if (request == generation && zapping && channel != null) {
            streaming = channel
            zapping = false
        }
    }

    /** Handles channel buttons and page keys before the video overlay receives them. */
    fun key(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown || session?.menu != null) return false
        when (event.key) {
            Key.ChannelUp, Key.PageUp -> zap(1)
            Key.ChannelDown, Key.PageDown -> zap(-1)
            Key.DirectionUp -> zap(-1)
            Key.DirectionDown -> zap(1)
            else -> return false
        }
        return true
    }

    /** Creates a player with the same headers, localization catalog, and alternatives as the preview. */
    fun session(channel: LiveChannel, scope: CoroutineScope, i18n: I18nCatalog? = null) = PlayerSession(channel.name,
        (listOf(channel.url) + channel.fallbackUrls).map { StreamSource(it, channel.headers) },
        emptyList(), null, this, scope, i18n = i18n)

    /** Routes hardware Back through the active player menu first. */
    fun bind(selected: LiveChannel, request: Long, player: PlayerSession): Boolean {
        if (streaming !== selected || generation != request) { player.close(); return false }
        session = player
        return true
    }

    /** Dismisses a menu or returns to the guide. */
    fun back() {
        session?.back() ?: exit()
        if (channel != null) hud.reveal()
    }

    /** One cancellable effect per committed channel, with a second identity guard for late callbacks. */
    suspend fun watchPrograms(selected: LiveChannel, lookup: suspend (LiveChannel) -> EpgLookupResult) {
        val request = generation
        if (streaming !== selected) return
        while (currentCoroutineContext().isActive && request == generation && streaming === selected) {
            val programs = try { lookup(selected) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { EpgLookupResult.Unavailable }
            currentCoroutineContext().ensureActive()
            if (request != generation || streaming !== selected) return
            hud.update(selected, programs)
            if (programs is EpgLookupResult.Resolved) {
                selected.programs = programs.programs.toList()
                guide()?.let { current ->
                    current.channels.firstOrNull { it.id == selected.id && it.url == selected.url }
                        ?.let { current.updatePrograms(it, programs.programs) }
                }
            }
            delay(60_000)
        }
    }

    /** Releases the filtered list when the user returns to the guide. */
    override fun exit() {
        generation++
        session?.close()
        session = null
        sequence.clear()
        streaming = null
        zapping = false
        channel = null
        hud.clear()
    }

    /** Live sources have no embedded server menu. */
    override fun openWebPlayer(server: WebServer) = Unit

    /** Live channels have no next episode. */
    override fun nextEpisode(episode: Episode) = Unit
}
