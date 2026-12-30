package com.kenjigames.ivids.livetv

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.*
import com.kenjigames.ivids.home.HomeLayout
import com.kenjigames.ivids.data.DesktopLibrary
import com.kenjigames.ivids.data.LibraryStore
import com.kenjigames.ivids.data.Profile
import com.kenjigames.ivids.player.*
import java.io.File
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter
import kotlinx.coroutines.*

internal class DesktopLive(private val exitGuide: () -> Unit, private val host: GuideHost = GuideHost(),
                  private val fixtureGuide: LiveGuide? = null,
                  private val fixturePreview: ((PreviewState, Boolean) -> Unit)? = null,
                  private val fixtureStage: ((NativeButtonStage) -> Unit)? = null) : LiveNavigation {
    private val library = host.library
    private var guide by mutableStateOf(LiveGuide(emptyList()))
    private val playback = LivePlayback { guide }
    private val media = DesktopLiveMediaRegistry<DesktopVideoEngine>(
        close = DesktopVideoEngine::close, beginRelease = { it.beginRelease(retryFailed = true) },
        awaitRelease = { it.awaitClosed() }, isReleased = DesktopVideoEngine::isReleased)
    private var mediaRevision by mutableLongStateOf(0L)
    private var file by mutableStateOf<File?>(null)
    private var error by mutableStateOf(false)
    private var storage: LibraryStore? = null
    private var owner = Profile.GUEST_ID
    private var hostedPreviewHandoff: ((LiveChannel) -> Boolean)? = null
    private var fallbackPending by mutableStateOf(false)
    private var fallbackError by mutableStateOf(false)

    private var routeRevision = 0L
    private var nextFallbackId = 0
    private var uncancelledFallbackId: Int? = null

    /** The parent receives a commit only from the same authoritative guide/mode/selection visit. */
    private fun useWebPlayer(channel: LiveChannel, scope: CoroutineScope, engine: DesktopVideoEngine): Boolean {
        if (!host.fallbackAvailable || fallbackPending || nextFallbackId >= 1_000_000_000 || !media.isCurrent(engine)) return false
        val active = guide
        val exact = active.filteredChannels.firstOrNull { it.id == channel.id && it.url == channel.url } ?: return false
        if (active.selected !== exact || playback.channel?.let { it.id != exact.id || it.url != exact.url } == true) return false
        val intent = LiveFallbackIntent.capture(owner, active.snapshot(), exact) ?: return false
        val op = LiveFallbackOperation(++nextFallbackId, active, owner, routeRevision, playback.generation, playback.channel != null, intent, playback.currentSession)
        fun isCurrent() = media.isCurrent(engine) && op.isCurrent(guide, owner, routeRevision, playback.generation, playback.channel != null, playback.currentSession)
        fallbackPending = true
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var completed = false
            var released = false
            var markerPublished = false
            try {
                val previous = uncancelledFallbackId
                if (previous != null) {
                    if (!withContext(Dispatchers.IO) { host.cancelWebFallback(previous) }) {
                        if (isCurrent()) fallbackError = true
                        return@launch
                    }
                    uncancelledFallbackId = null
                }
                if (!isCurrent()) return@launch
                uncancelledFallbackId = op.id
                val prepared = withContext(Dispatchers.IO) { host.requestWebFallback(op.id, op.intent) }
                if (!isCurrent()) return@launch
                if (!prepared) { fallbackError = true; return@launch }
                val confirmed = withContext(Dispatchers.IO) { host.confirmWebFallback(op.id) }
                if (!isCurrent()) return@launch
                if (!confirmed) { fallbackError = true; return@launch }
                try {
                    val published = op.publishAfterRelease(
                        release = { media.releaseForHandoff(engine).also { released = it } },
                        isCurrent = ::isCurrent, teardown = playback::exit, publish = { host.commitWebFallback(); markerPublished = true })
                    if (!published) {
                        if (isCurrent()) fallbackError = true
                        return@launch
                    }
                    exitGuide()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Do not overwrite another route marker after a cancellation or a pre-publication failure.
                    if (markerPublished) runCatching { host.result("back") }
                    if (isCurrent() || markerPublished) fallbackError = true
                    return@launch
                }
                completed = true
                uncancelledFallbackId = null
            } finally {
                if (!completed && uncancelledFallbackId == op.id) {
                    val cancelled = withContext(NonCancellable + Dispatchers.IO) { host.cancelWebFallback(op.id) }
                    if (cancelled) uncancelledFallbackId = null
                }
                // Only a completed release permits recreating the same still-mounted surface after a stale/failed handoff.
                if (!completed && released && media.isCurrent(engine)) mediaRevision++
                fallbackPending = false
            }
        }
        return true
    }

    fun open(input: File) { if (fixtureGuide == null) { routeRevision++; file = input } }

    /** Opens the existing profile settings in the host or a local file in standalone mode. */
    override fun settings() {
        routeRevision++
        if (fixtureGuide != null) return exitGuide()
        if (host.settings()) return exitGuide()
        val chooser = JFileChooser(file?.parentFile)
        chooser.fileFilter = FileNameExtensionFilter("Live TV (M3U, M3U8, JSON)", "m3u", "m3u8", "json")
        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) open(chooser.selectedFile)
    }

    /** Persists the active profile's choice independently of the source file. */
    override fun favorite(channel: LiveChannel, enabled: Boolean) {
        try {
            checkNotNull(storage).favorite(owner, channel.id, enabled)
        } catch (_: Exception) {
            guide.toggleFavorite(channel)
            error = true
        }
    }
    /** Handles window-level Escape even when the preview has no Compose focus. */
    fun handleGuideBack(): Boolean {
        if (error || fallbackError) return false
        if (playback.channel != null) {
            playback.back()
            return true
        }
        if (guide.searchQuery.isNotEmpty()) guide.search("") else back()
        return true
    }

    override fun back() { routeRevision++; exitGuide() }

    override fun canPlay(): Boolean = !fallbackPending

    override fun play(channel: LiveChannel, channels: List<LiveChannel>) {
        if (!canPlay()) return
        if (host.canonicalLive && hostedPreviewHandoff?.invoke(channel) == true) return
        playback.play(channel, channels)
    }

    /** Combines the active profile's providers and regional catalog without persisting URLs. */
    private suspend fun regional(db: LibraryStore, personal: List<LiveSource>) {
        val sources = withContext(Dispatchers.IO) {
            val resource = checkNotNull(javaClass.getResourceAsStream("/regional-sources.js"))
            personal + resource.bufferedReader().use { LiveCatalog().read(it.readText()) }
        }
        val transport = HttpPlaylistTransport()
        try {
            val repository = LiveRepository(transport)
            val sports = DesktopSportIds().read()
            while (currentCoroutineContext().isActive) {
                repository.loadWithSports(sources, sports) { channels ->
                    val next = withContext(Dispatchers.Default) { LiveGuide(channels) }
                    db.bindGuide(owner, next)
                    next.restore(guide.snapshot())
                    guide = next
                    error = false
                }
                delay(30 * 60 * 1000L)
            }
        } finally {
            transport.close()
        }
    }

    /** Prioritizes explicit files, then profile providers, remembered files and the public catalog. */
    @Composable
    fun Content() {
        DisposableEffect(Unit) {
            onDispose {
                routeRevision++
                storage?.close()
                storage = null
                file = null
                playback.exit()
                guide = LiveGuide(emptyList())
            }
        }
        val input = file
        LaunchedEffect(input) {
            // Fixed, already verified guest guide: no account database, stored providers or file re-read.
            if (fixtureGuide != null) {
                guide = fixtureGuide
                if (guide.selected != null) fixtureStage?.invoke(NativeButtonStage.GUIDE_SELECTED)
                error = false
                return@LaunchedEffect
            }
            try {
                val db = storage ?: run {
                    var opened: LibraryStore? = null
                    try {
                        withContext(Dispatchers.IO) { opened = library.open() }
                        checkNotNull(opened).also { storage = it }
                    } finally {
                        if (storage == null) opened?.close()
                    }
                }
                val active = db.activeId()
                if (active != owner) { playback.exit(); guide = LiveGuide(emptyList()) }
                owner = active
                if (host.canonicalLive) {
                    val loaded = withContext(Dispatchers.IO) { host.readCanonicalGuide(active) }
                    db.bindGuide(owner, loaded)
                    guide = loaded
                    error = false
                    return@LaunchedEffect
                }
                val personal = if (input == null) withContext(Dispatchers.IO) { library.sources.read(active) } else emptyList()
                val source = input ?: if (personal.isEmpty()) db.lastFile(owner)?.let(::File)?.takeIf { it.isFile } else null
                if (source == null) regional(db, personal)
                else {
                    val loaded = withContext(Dispatchers.IO) { DesktopGuideFile(source).read() }
                    require(loaded.channels.isNotEmpty())
                    db.bindGuide(owner, loaded, source.absolutePath)
                    guide = loaded
                }
                error = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (host.canonicalLive) {
                    runCatching { host.result("web") }
                    exitGuide()
                } else error = true
            }
        }
        val epg = remember { NativeEpg() }
        DisposableEffect(epg) { onDispose { epg.close() } }
        val uiState = key(guide) { rememberLiveGuideUiState(guide) }
        val channel = playback.channel
        if (channel == null) {
            val selected = guide.selected
            LaunchedEffect(guide, selected) {
                if (selected == null || selected.tvgId.isBlank()) return@LaunchedEffect
                delay(300)
                while (isActive) {
                    val result = epg.programs(selected.tvgId)
                    ensureActive()
                    if (guide.selected === selected && result is EpgLookupResult.Resolved) {
                        guide.updatePrograms(selected, result.programs)
                    }
                    delay(60_000)
                }
            }
            val screen = remember(guide) { LiveScreen(guide, HomeLayout.Desktop, this) }
            screen.Content(uiState, detailsEntered = fixtureStage?.let { stage -> { stage(NativeButtonStage.DETAILS_ENTERED) } }) {
                key(mediaRevision) { Preview(it) }
            }
        } else playback.Content { key(mediaRevision) { Watch(it, epg) } }
        if (error || fallbackError) androidx.compose.material3.AlertDialog(
            onDismissRequest = { error = false; fallbackError = false },
            text = { Text(if (fallbackError) "Web player unavailable" else "Could not read or save the channel list.") },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { error = false; fallbackError = false }) { Text("OK") } }
        )
    }

    @Composable
    private fun Preview(channel: LiveChannel) {
        fixtureStage?.invoke(NativeButtonStage.PREVIEW_ENTERED)
        val scope = rememberCoroutineScope()
        val preview = remember { LivePreview() }
        val engine = remember { DesktopVideoEngine(preview::ready, { preview.failed() }, muted = true,
            initializationStage = fixtureStage?.let { stage -> { value -> stage(when (value) {
                DesktopFxStage.RUNTIME_READY -> NativeButtonStage.FX_RUNTIME_READY
                DesktopFxStage.RUNTIME_FAILED -> NativeButtonStage.FX_RUNTIME_FAILED
                DesktopFxStage.PANEL_ALLOCATED -> NativeButtonStage.FX_PANEL_ALLOCATED
                DesktopFxStage.PANEL_FAILED -> NativeButtonStage.FX_PANEL_FAILED
                DesktopFxStage.SCENE_READY -> NativeButtonStage.FX_SCENE_READY
                DesktopFxStage.SCENE_FAILED -> NativeButtonStage.FX_SCENE_FAILED
                DesktopFxStage.WAIT_TIMEOUT -> NativeButtonStage.FX_WAIT_TIMEOUT
            }) } }) }
        fixtureStage?.invoke(NativeButtonStage.ENGINE_CREATED)
        DisposableEffect(engine) {
            media.mount(engine)
            val handoff: (LiveChannel) -> Boolean = { selected ->
                // The selected row may change before Compose recomposes its preview. Release the
                // actual owned current engine; useWebPlayer validates the exact selected guide row.
                if (host.canonicalLive && host.fallbackAvailable && media.isCurrent(engine)) {
                    useWebPlayer(selected, scope, engine)
                } else false
            }
            if (host.canonicalLive) hostedPreviewHandoff = handoff
            onDispose {
                if (hostedPreviewHandoff === handoff) hostedPreviewHandoff = null
                preview.detach(); media.unmount(engine)
            }
        }
        var initializationFailed by remember(engine) { mutableStateOf(false) }
        // Catalog refreshes can replace the channel object without changing its playback sources.
        LaunchedEffect(channel.url, channel.headers, channel.fallbackUrls) {
            if (engine.initialize() && media.isCurrent(engine)) {
                engine.allowPlayback(media.readyForPlayback(engine))
                preview.show(channel, engine)
            } else if (media.isCurrent(engine)) initializationFailed = true
        }
        val previewState = if (initializationFailed) PreviewState.Unavailable else preview.state
        val fallbackAvailable = host.fallbackAvailable && !fallbackPending
        if (fixturePreview != null) LaunchedEffect(previewState, fallbackAvailable) { fixturePreview.invoke(previewState, fallbackAvailable) }
        DesktopPreviewSurface(engine, previewState, fallback = if (fallbackAvailable) {
            { useWebPlayer(channel, scope, engine); Unit }
        } else null)
    }

    /** Keeps zapping on the original list and resolves the selection against the updated guide. */
    @Composable
    private fun Watch(channel: LiveChannel, epg: NativeEpg) {
        val scope = rememberCoroutineScope()
        val request = playback.generation
        val session = remember { playback.session(channel, scope) }
        val engine = remember { DesktopVideoEngine(session::ready, session::failed) }
        val screen = remember { LivePlayerScreen(session, engine, channel, playback.hud, mobile = false,
            webFallback = if (host.fallbackAvailable) ({ useWebPlayer(channel, scope, engine); Unit }) else null) }
        var started by remember { mutableStateOf(false) }
        DisposableEffect(session) {
            media.mount(engine)
            onDispose { session.close(); media.unmount(engine) }
        }
        LaunchedEffect(session) {
            engine.initialize()
            engine.allowPlayback(media.readyForPlayback(engine))
            if (media.isCurrent(engine) && playback.bind(channel, request, session)) {
                session.start(engine)
                started = true
            } else engine.close()
        }
        LaunchedEffect(channel) {
            playback.watchPrograms(channel) { selected ->
                epg.programs(selected.tvgId)
            }
        }
        if (started) screen.Content { DesktopVideoSurface(engine) }
        else Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
            androidx.compose.material3.CircularProgressIndicator()
        }
    }
}
