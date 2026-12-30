package com.kenjigames.ivids.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

data class WebServer(val id: String, val name: String)
data class Episode(val season: Int, val episode: Int) {
    val label get() = "S$season E$episode"
}

interface PlayerNavigation {
    fun openWebPlayer(server: WebServer)
    fun returnToWebPlayer() = Unit
    fun startNativePlayback() = Unit
    fun nextEpisode(episode: Episode)
    fun exit()
}

/** One session owns the playback queue. Engine callbacks and UI events run on the UI thread. */
class PlayerSession(
    val title: String,
    sources: List<StreamSource>,
    val servers: List<WebServer>,
    val next: Episode?,
    private val navigation: PlayerNavigation,
    private val scope: CoroutineScope,
    private val reload: suspend () -> List<StreamSource> = { emptyList() },
    private val directWebFallback: ((StreamSource?) -> Boolean)? = null
) {
    private val selection = SourceSelection(sources)
    private val initialOrder = sources.map(StreamSource::url)
    private var active: PlaybackStep.Attempt? = null
    private var lookup: Job? = null
    /** User interaction identity is separate from network/engine callbacks and HUD updates. */
    internal var interactionRevision = 0L
        private set
    internal fun noteInteraction() { interactionRevision++ }

    private var lookupRevision = 0L
    private var startup: Job? = null
    private var closed = false
    private var webOverlay = false
    private var failedDirectSource by mutableStateOf<StreamSource?>(null)
    data class DirectWebChoice internal constructor(internal val source: StreamSource, internal val interaction: Long)
    val directWebChoice: DirectWebChoice? get() = failedDirectSource?.takeIf {
        !closed && directWebFallback != null && error != null && menu == Menu.Servers
    }?.let { DirectWebChoice(it, interactionRevision) }

    private lateinit var engine: VideoEngine

    var sourceCount by mutableStateOf(selection.size)
        private set
    var currentServer by mutableStateOf("")
        private set
    var loading by mutableStateOf<String?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var menu by mutableStateOf<Menu?>(null)
        private set
    var focusedServer by mutableStateOf(0)
        private set

    var tracks by mutableStateOf<List<TrackGroup>>(emptyList())
        private set
    var category by mutableStateOf<TrackKind?>(null)
        private set
    enum class Menu { Options, Servers, Tracks }

    /** Opens the chosen stream or starts automatic playback at the resolver's first eligible index. */
    fun start(video: VideoEngine, initialIndex: Int = 0, currentWebServer: WebServer? = null, manual: Boolean = false) {
        check(!closed && !::engine.isInitialized)
        engine = video
        if (currentWebServer != null) {
            webOverlay = true
            currentServer = currentWebServer.name
            focusedServer = sourceCount + servers.indexOf(currentWebServer)
            openOptions()
        } else {
            val preferred = initialOrder.getOrNull(initialIndex)?.let(selection::indexOf) ?: -1
            advance(if (manual && preferred >= 0) selection.select(preferred + 1) else selection.start(preferred))
        }
    }

    fun openOptions() {
        noteInteraction()
        updateTracks()
        menu = Menu.Options
    }

    fun openServers() {
        noteInteraction()
        category = null
        menu = Menu.Servers
    }

    fun openTracks(kind: TrackKind) {
        noteInteraction()
        category = kind
        menu = Menu.Tracks
    }

    fun chooseTrack(option: TrackOption) {
        noteInteraction()
        (engine as? TrackSelection)?.choose(option)
        updateTracks()
    }

    private fun updateTracks() {
        tracks = (engine as? TrackSelection)?.tracks().orEmpty()
        if (menu == Menu.Tracks && tracks.none { it.kind == category }) menu = Menu.Options
    }

    fun back() {
        noteInteraction()
        when (menu) {
            Menu.Servers, Menu.Tracks -> menu = Menu.Options
            Menu.Options -> {
                menu = null
                if (webOverlay) navigation.returnToWebPlayer()
            }
            null -> navigation.exit()
        }
    }

    /** The live drawer may be dismissed directly by a tap on the video outside it. */
    fun dismissLiveOptions() {
        if (!closed && !webOverlay && menu != null) {
            noteInteraction()
            menu = null
        }
    }

    fun select(index: Int) {
        if (closed || index !in 0 until sourceCount + servers.size) return
        noteInteraction()
        lookupRevision++
        lookup?.cancel()
        startup?.cancel()
        focusedServer = index
        failedDirectSource = null
        error = null
        if (index < sourceCount) {
            if (webOverlay) {
                webOverlay = false
                navigation.startNativePlayback()
            }
            advance(selection.select(index + 1))
        }
        else openWeb(servers[index - sourceCount])
    }

    /** Explicit retry starts the same known queue without changing the route. */
    fun retry() {
        if (closed || !::engine.isInitialized || error == null) return
        noteInteraction()
        lookupRevision++
        lookup?.cancel()
        startup?.cancel()
        error = null
        failedDirectSource = null
        menu = null
        advance(selection.start())
    }

    fun nextEpisode() {
        next?.let(navigation::nextEpisode)
    }

    fun ready() {
        if (closed || active == null) return
        startup?.cancel()
        loading = null
        error = null
        updateTracks()
    }

    fun failed(reason: String) {
        val attempt = active ?: return
        if (closed) return
        val step = selection.failed(attempt, reason, reason == "HTTP 429") ?: return
        if (directWebFallback != null && step !is PlaybackStep.ChooseServer) {
            // A raw native decoder failure does not prove that the original proxied URL failed.
            // Preserve the exact web resolver order: hand the FIRST automatic failure back.
            active = null
            startup?.cancel()
            lookupRevision++
            lookup?.cancel()
            loading = null
            failedDirectSource = null
            engine.stop()
            if (!directWebFallback.invoke(null)) {
                error = reason
                openServers()
            }
            return
        }
        failedDirectSource = attempt.source.takeIf { step is PlaybackStep.ChooseServer && directWebFallback != null }
        advance(step)
    }

    /** Explicit manual recovery is bound to the exact failed source, never to a later selection. */
    fun useDirectWeb(choice: DirectWebChoice) {
        if (choice != directWebChoice || !::engine.isInitialized) return
        engine.stop()
        if (directWebFallback?.invoke(choice.source) == true) {
            noteInteraction()
            failedDirectSource = null
        }
    }

    private fun advance(step: PlaybackStep) {
        if (closed) return
        startup?.cancel()
        active = null
        loading = null
        when (step) {
            is PlaybackStep.Attempt -> {
                active = step
                sourceCount = step.total
                focusedServer = step.number - 1
                currentServer = "HTTP ${step.number}"
                loading = "$currentServer of $sourceCount"
                startup = scope.launch {
                    delay(15_000)
                    if (active === step && loading != null) failed("Playback timeout")
                }
                engine.play(step.source)
            }
            is PlaybackStep.ChooseServer -> {
                engine.stop()
                error = step.reason
                openServers()
            }
            PlaybackStep.RefreshLinks -> {
                loading = "Loading..."
                val revision = ++lookupRevision
                lookup = scope.launch {
                    val links = try {
                        reload()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        emptyList()
                    }
                    if (!closed && revision == lookupRevision) selection.refreshed(links)?.let(::advance)
                }
            }
            PlaybackStep.OpenWebPlayer -> {
                // Only Windows VOD opts in. Existing Live/Android sessions keep their original behavior.
                if (directWebFallback != null) {
                    engine.stop()
                    if (!directWebFallback.invoke(null)) {
                        error = "No available streams"
                        openServers()
                    }
                    return
                }
                val server = servers.firstOrNull()
                if (server != null) openWeb(server)
                else {
                    engine.stop()
                    error = "No available streams"
                }
            }
        }
    }

    private fun openWeb(server: WebServer) {
        active = null
        failedDirectSource = null
        engine.stop()
        currentServer = server.name
        focusedServer = sourceCount + servers.indexOf(server)
        loading = server.name
        navigation.openWebPlayer(server)
    }

    fun close() {
        if (closed) return
        closed = true
        noteInteraction()
        lookupRevision++
        startup?.cancel()
        lookup?.cancel()
        if (::engine.isInitialized) engine.close()
    }
}
