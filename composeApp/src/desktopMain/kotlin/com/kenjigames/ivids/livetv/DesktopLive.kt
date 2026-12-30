package com.kenjigames.ivids.livetv

import androidx.compose.foundation.layout.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import com.kenjigames.ivids.data.DesktopSecurePreferenceStore
import com.kenjigames.ivids.data.I18nCatalog
import com.kenjigames.ivids.data.LibraryStore
import com.kenjigames.ivids.data.PersistedLiveState
import com.kenjigames.ivids.data.Profile
import com.kenjigames.ivids.data.ProfileSettingsSnapshot
import com.kenjigames.ivids.data.SettingsRepository
import com.kenjigames.ivids.data.XtreamConfig
import com.kenjigames.ivids.home.CatalogSettingsTarget
import com.kenjigames.ivids.home.HomeLayout
import com.kenjigames.ivids.home.settings.SettingsController
import com.kenjigames.ivids.home.settings.SettingsScreen
import com.kenjigames.ivids.home.settings.SettingsUiState
import com.kenjigames.ivids.player.*
import java.io.File
import kotlinx.coroutines.*

/** Coordinates the desktop Compose Live TV guide, inline preview, fullscreen player, and web fallback handoff. */
internal class DesktopLive(
    private val exitGuide: () -> Unit,
    private val host: GuideHost = GuideHost(),
    private val fixtureGuide: LiveGuide? = null,
    private val fixturePreview: ((PreviewState, Boolean) -> Unit)? = null,
    private val fixtureStage: ((NativeButtonStage) -> Unit)? = null
) : LiveNavigation {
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
    private var i18nCatalog by mutableStateOf<I18nCatalog?>(null)
    private var xtreamConfig by mutableStateOf<XtreamConfig?>(null)
    private var accent by mutableStateOf(Color(0xff46d369))
    private var fallbackPending by mutableStateOf(false)
    private var fallbackError by mutableStateOf(false)
    private var showSettingsOverlay by mutableStateOf(false)
    private var settingsRevision by mutableIntStateOf(0)
    private var restoringInitialState by mutableStateOf(false)
    private val settingsUiState = SettingsUiState()

    private var routeRevision = 0L
    private var nextFallbackId = 0
    private var uncancelledFallbackId: Int? = null

    /** Hands the current authorized channel off to Electron's web player as an explicit fallback. */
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

    /** Opens a local M3U/JSON playlist file in standalone desktop mode. */
    fun open(input: File) { if (fixtureGuide == null) { routeRevision++; file = input } }

    /** Opens the in-window Kotlin settings overlay directly on the Live TV playlists section. */
    override fun settings() {
        routeRevision++
        persistLiveState()
        if (fixtureGuide != null) return exitGuide()
        settingsUiState.applyTarget(CatalogSettingsTarget.LiveTvPlaylists)
        showSettingsOverlay = true
    }

    /** Closes the in-window settings overlay and triggers reloading personal Live TV sources. */
    private fun closeSettingsOverlay() {
        while (settingsUiState.handleBack()) Unit
        showSettingsOverlay = false
        settingsRevision++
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
        if (showSettingsOverlay) {
            if (!settingsUiState.handleBack()) closeSettingsOverlay()
            return true
        }
        if (playback.channel != null) {
            playback.back()
            return true
        }
        if (guide.searchQuery.isNotEmpty()) {
            guide.search("")
            persistLiveState()
        } else {
            back()
        }
        return true
    }

    /** Persists the active filter/selection and exits the desktop Live TV window. */
    override fun back() {
        routeRevision++
        persistLiveState()
        exitGuide()
    }

    /** Reports whether playback or handoff interactions are currently unlocked. */
    override fun canPlay(): Boolean = !fallbackPending

    /** Opens native fullscreen playback first in every desktop mode, reserving web fallback for explicit errors or user choice. */
    override fun play(channel: LiveChannel, channels: List<LiveChannel>) {
        if (!canPlay()) return
        persistLiveState()
        playback.play(channel, channels)
    }

    /** Combines the active profile's providers, curated sports, and regional catalog without persisting URLs. */
    private suspend fun regional(
        db: LibraryStore,
        personal: List<LiveSource>,
        loadedI18n: I18nCatalog,
        savedState: PersistedLiveState?
    ) {
        val (sources, sportsIds, curatedSports, brokenFilter) = withContext(Dispatchers.IO) {
            val resource = checkNotNull(javaClass.getResourceAsStream("/regional-sources.js"))
            val catalog = personal + resource.bufferedReader().use { LiveCatalog().read(it.readText()) }
            val sportsModule = javaClass.getResourceAsStream("/sports-provider.js")?.bufferedReader()?.use { it.readText() }
            val legacyIds = sportsModule?.let { SportsLegacyIds().read(it) } ?: DesktopSportIds().read()
            val sportsChannels = sportsModule?.let { SportsProviderCatalog.parse(it) }.orEmpty()
            val brokenJson = javaClass.getResourceAsStream("/broken-channels.json")?.bufferedReader()?.use { it.readText() }
                ?: File("app/src/main/assets/main/logic/livetv/broken-channels.json").takeIf { it.isFile }?.readText()
                ?: ""
            Quadruple(catalog, legacyIds, sportsChannels, BrokenChannelFilter.fromJson(brokenJson))
        }
        val transport = HttpPlaylistTransport()
        try {
            val repository = LiveRepository(transport, brokenFilter = brokenFilter)
            var pendingRestore = savedState
            restoringInitialState = savedState != null
            while (currentCoroutineContext().isActive) {
                try {
                    repository.loadWithSports(sources, sportsIds, curatedSports) { channels ->
                        val next = withContext(Dispatchers.Default) { LiveGuide(channels, i18n = loadedI18n) }
                        db.bindGuide(owner, next)
                        val restoreCandidate = pendingRestore
                        val targetState = if (restoreCandidate != null) {
                            LiveGuideState(
                                restoreCandidate.categoryKey,
                                restoreCandidate.searchQuery,
                                restoreCandidate.lastChannelId.ifBlank { null },
                                0
                            )
                        } else {
                            guide.snapshot()
                        }
                        next.restore(targetState)
                        if (restoreCandidate != null && (
                                restoreCandidate.categoryKey in setOf("all", "favorites", "sports", "iptv") ||
                                    next.categories.any { it.key == restoreCandidate.categoryKey }
                                )
                        ) {
                            pendingRestore = null
                            restoringInitialState = false
                        }
                        guide = next
                        error = false
                    }
                } finally {
                    pendingRestore = null
                    restoringInitialState = false
                }
                delay(30 * 60 * 1000L)
            }
        } finally {
            restoringInitialState = false
            transport.close()
        }
    }

    /** Merges DPAPI legacy sources with personal M3U playlists and Xtream from [SettingsRepository]. */
    private fun mergePersonalSources(
        legacySources: List<LiveSource>,
        snapshot: ProfileSettingsSnapshot
    ): List<LiveSource> {
        val merged = mutableListOf<LiveSource>()
        val seenUrls = mutableSetOf<String>()
        val playlists = snapshot.settings.m3uPlaylists.map { it.url.trim() }.filter { it.isNotBlank() }
            .ifEmpty { listOfNotNull(snapshot.settings.m3uUrl.trim().takeIf { it.isNotBlank() }) }
        playlists.forEachIndexed { index, url ->
            val optimized = LiveStreamOptimizer.optimizePlaylistUrl(url)
            if (seenUrls.add(optimized)) {
                merged.add(LiveSource("custom_$index", optimized, 1, "Custom", ""))
            }
        }
        snapshot.xtream?.let { xt ->
            val host = xt.server.trim().trimEnd('/')
            if ((host.startsWith("https://", true) || host.startsWith("http://", true)) &&
                '?' !in host && '#' !in host && xt.username.isNotBlank() && xt.password.isNotBlank() &&
                seenUrls.add("xtream:$host:${xt.username}")
            ) {
                merged.add(
                    LiveSource(
                        "xtream_custom",
                        host,
                        5,
                        "Xtream",
                        "",
                        xtream = XtreamClient(host, xt.username, xt.password)
                    )
                )
            }
        }
        for (source in legacySources) {
            val optimized = LiveStreamOptimizer.optimizePlaylistUrl(source.url)
            if (seenUrls.add(optimized)) {
                merged.add(
                    LiveSource(source.id, optimized, source.priority, source.category, source.country, source.deferOnLowRam, source.xtream)
                )
            }
        }
        return merged
    }

    /** Loads the packaged [I18nCatalog] for [languageCode] with English fallback. */
    private fun loadI18nCatalog(languageCode: String): I18nCatalog {
        val fallback = resourceText("/lang/en.json").orEmpty()
        val primary = if (languageCode.equals("en", ignoreCase = true)) fallback
        else resourceText("/lang/$languageCode.json") ?: fallback
        return I18nCatalog(primary, fallback)
    }

    /** Reads a UTF-8 classpath resource when bundled in the desktop distribution. */
    private fun resourceText(path: String): String? =
        javaClass.getResourceAsStream(path)?.bufferedReader()?.use { it.readText() }

    /** Parses a `#RRGGBB` hex accent setting into a Compose [Color], defaulting to `#46d369`. */
    private fun parseAccentColor(hex: String): Color {
        val parsed = hex.trim().removePrefix("#").takeIf { it.length == 6 }?.toIntOrNull(16)
        return Color((parsed ?: 0x46d369) or 0xff000000.toInt())
    }

    /** Persists the current category, search query, and selected channel ID to SQLite. */
    private fun persistLiveState(activeGuide: LiveGuide = guide) {
        if (fixtureGuide != null || restoringInitialState || activeGuide.channels.isEmpty()) return
        val db = storage ?: return
        runCatching {
            db.saveLiveState(
                owner,
                PersistedLiveState(activeGuide.categoryKey, activeGuide.searchQuery, activeGuide.selected?.id.orEmpty())
            )
        }
    }

    /** Prioritizes explicit files, then canonical host catalogs, profile providers, remembered files, and the public catalog. */
    @Composable
    fun Content() {
        DisposableEffect(Unit) {
            onDispose {
                routeRevision++
                persistLiveState()
                storage?.close()
                storage = null
                file = null
                playback.exit()
                guide = LiveGuide(emptyList())
            }
        }
        val input = file
        val activeRevision = settingsRevision
        val settingsRepo = remember {
            SettingsRepository(
                { host.library.open() },
                DesktopSecurePreferenceStore(host.library.storageDirectory)
            )
        }
        LaunchedEffect(input, activeRevision) {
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
                val (globalSettings, profileSnapshot) = withContext(Dispatchers.IO) {
                    settingsRepo.loadGlobal() to settingsRepo.loadProfile(active)
                }
                val loadedI18n = withContext(Dispatchers.IO) {
                    loadI18nCatalog(globalSettings.language.ifBlank { db.globalSettings().language })
                }
                i18nCatalog = loadedI18n
                xtreamConfig = profileSnapshot.xtream
                accent = parseAccentColor(profileSnapshot.settings.accentColor)
                val savedState = db.loadLiveState(owner)
                if (host.canonicalLive) {
                    val loaded = withContext(Dispatchers.IO) { host.readCanonicalGuide(active) }
                    loaded.localize(loadedI18n)
                    db.bindGuide(owner, loaded)
                    savedState?.let {
                        loaded.restore(LiveGuideState(it.categoryKey, it.searchQuery, it.lastChannelId.ifBlank { null }, 0))
                    }
                    guide = loaded
                    error = false
                    return@LaunchedEffect
                }
                val personal = if (input == null) {
                    val legacy = withContext(Dispatchers.IO) { library.sources.read(active) }
                    mergePersonalSources(legacy, profileSnapshot)
                } else emptyList()
                val source = input ?: if (personal.isEmpty()) db.lastFile(owner)?.let(::File)?.takeIf { it.isFile } else null
                if (source == null) regional(db, personal, loadedI18n, savedState)
                else {
                    val loaded = withContext(Dispatchers.IO) { DesktopGuideFile(source).read() }
                    require(loaded.channels.isNotEmpty())
                    loaded.localize(loadedI18n)
                    db.bindGuide(owner, loaded, source.absolutePath)
                    savedState?.let {
                        loaded.restore(LiveGuideState(it.categoryKey, it.searchQuery, it.lastChannelId.ifBlank { null }, 0))
                    }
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
        val activeI18n = i18nCatalog
        val uiState = key(guide) { rememberLiveGuideUiState(guide) }
        LaunchedEffect(guide, guide.categoryKey, guide.searchQuery, guide.selected?.id) {
            persistLiveState(guide)
        }
        val channel = playback.channel
        val activeAccent = accent
        val activeXtream = xtreamConfig
        if (showSettingsOverlay) {
            val activeController = remember(owner, activeI18n) {
                SettingsController(
                    repository = settingsRepo,
                    initialCatalog = activeI18n ?: loadI18nCatalog("en"),
                    platformLabel = "Windows",
                    installedVersion = javaClass.`package`?.implementationVersion?.takeIf { it.isNotBlank() } ?: "v0.6.18",
                    owner = owner,
                    catalogLoader = { code -> loadI18nCatalog(code).also { i18nCatalog = it } }
                )
            }
            SettingsScreen(
                controller = activeController,
                layout = HomeLayout.Desktop,
                initialTarget = CatalogSettingsTarget.LiveTvPlaylists,
                onBack = { closeSettingsOverlay() },
                showHeader = true,
                uiState = settingsUiState
            ).Content()
            return
        }
        if (channel == null) {
            val selected = guide.selected
            LaunchedEffect(guide, selected, activeXtream) {
                if (selected == null || (selected.tvgId.isBlank() && (activeXtream == null || !selected.id.startsWith("xtream_")))) {
                    return@LaunchedEffect
                }
                delay(300)
                while (isActive) {
                    val result = epg.programs(selected, activeXtream)
                    ensureActive()
                    if (guide.selected === selected && result is EpgLookupResult.Resolved) {
                        guide.updatePrograms(selected, result.programs)
                    }
                    delay(60_000)
                }
            }
            val screen = remember(guide, activeAccent, activeI18n) {
                LiveScreen(guide, HomeLayout.Desktop, this, accent = activeAccent, i18n = activeI18n)
            }
            screen.Content(uiState, detailsEntered = fixtureStage?.let { stage -> { stage(NativeButtonStage.DETAILS_ENTERED) } }) {
                key(mediaRevision) { Preview(it, activeI18n) }
            }
        } else playback.Content(accent = activeAccent) { key(mediaRevision) { Watch(it, epg, activeI18n, activeAccent, activeXtream) } }
        if (error || fallbackError) AlertDialog(
            onDismissRequest = { error = false; fallbackError = false },
            text = {
                Text(
                    if (fallbackError) activeI18n?.text("error.contentLoadFailed", "Web player unavailable") ?: "Web player unavailable"
                    else activeI18n?.text("livetv.noChannels", "Could not read or save the channel list.")
                        ?: "Could not read or save the channel list."
                )
            },
            confirmButton = {
                TextButton(onClick = { error = false; fallbackError = false }) {
                    Text(activeI18n?.text("common.close", "OK") ?: "OK")
                }
            }
        )
    }

    /** Renders the muted desktop preview surface with optional web-player fallback on failure. */
    @Composable
    private fun Preview(channel: LiveChannel, i18n: I18nCatalog?) {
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
            }) } }, i18n = i18n) }
        fixtureStage?.invoke(NativeButtonStage.ENGINE_CREATED)
        DisposableEffect(engine) {
            media.mount(engine)
            onDispose {
                preview.detach()
                media.unmount(engine)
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
        } else null, i18n = i18n)
    }

    /** Keeps zapping on the original list and opens native fullscreen [LivePlayerScreen] first. */
    @Composable
    private fun Watch(
        channel: LiveChannel,
        epg: NativeEpg,
        i18n: I18nCatalog?,
        activeAccent: Color,
        xtream: XtreamConfig?
    ) {
        val scope = rememberCoroutineScope()
        val request = playback.generation
        val session = remember { playback.session(channel, scope, i18n) }
        val engine = remember { DesktopVideoEngine(session::ready, session::failed, i18n = i18n) }
        val screen = remember(channel, activeAccent, i18n) {
            LivePlayerScreen(
                session, engine, channel, playback.hud, mobile = false,
                accent = activeAccent,
                webFallback = if (host.fallbackAvailable) ({ useWebPlayer(channel, scope, engine); Unit }) else null,
                i18n = i18n
            )
        }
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
        LaunchedEffect(channel, xtream) {
            playback.watchPrograms(channel) { selected ->
                epg.programs(selected, xtream)
            }
        }
        if (started) screen.Content { DesktopVideoSurface(engine) }
        else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = activeAccent)
        }
    }

    /** Groups the four regional catalog inputs loaded asynchronously on the IO dispatcher. */
    private data class Quadruple<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
}
