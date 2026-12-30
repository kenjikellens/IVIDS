package com.kenjigames.ivids.livetv

import android.app.Activity
import android.content.res.Configuration
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.ui.PlayerView
import com.kenjigames.ivids.data.AndroidLibrary
import com.kenjigames.ivids.data.AndroidSecurePreferenceStore
import com.kenjigames.ivids.data.I18nCatalog
import com.kenjigames.ivids.data.PersistedLiveState
import com.kenjigames.ivids.data.Profile
import com.kenjigames.ivids.data.SettingsRepository
import com.kenjigames.ivids.data.XtreamConfig
import com.kenjigames.ivids.home.HomeLayout
import com.kenjigames.ivids.player.AndroidVideoEngine
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import kotlin.coroutines.resume

/** Hosts the native Compose Live TV guide, preview, and fullscreen player inside Android [activity]. */
class AndroidLiveGuide @JvmOverloads constructor(
    private val activity: Activity,
    private val browser: WebView,
    private val storage: AndroidLibrary,
    private val onOpenSettings: (() -> Unit)? = null
) : LiveNavigation {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var owner = Profile.GUEST_ID
    private var loading: Job? = null
    private var view: ComposeView? = null
    private var guide by mutableStateOf<LiveGuide?>(null)
    private val playback = LivePlayback { guide }
    private var video: AndroidVideoEngine? = null
    private var resumeVideo = false
    private var refreshPending = false
    private var firstSelection: LiveGuideState? = null
    private var revision = ""
    private var nativeRevision: String? = null
    private var epg: NativeEpg? = null
    private var xtreamConfig: XtreamConfig? = null
    private var i18nCatalog by mutableStateOf<I18nCatalog?>(null)
    private var accent by mutableStateOf(Color(0xff46d369))
    private var foreground by mutableStateOf(true)
    val isVisible get() = view != null || loading?.isActive == true

    /** Discards callbacks when the route has already been released. */
    private suspend fun evaluate(script: String): String? = suspendCancellableCoroutine { continuation ->
        browser.evaluateJavascript(script) { result ->
            if (continuation.isActive) continuation.resume(result?.takeUnless { it == "null" })
        }
    }

    /** Coalesces updates while a provider batch is being read. */
    fun show() {
        if (activity.isDestroyed || activity.isFinishing) return
        if (loading?.isActive == true) {
            refreshPending = true
            return
        }
        loading = scope.launch {
            do {
                refreshPending = false
                try {
                    if (!loadNativeGuide() && !refreshFromWebSnapshot() && guide == null) {
                        hide()
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    android.util.Log.w("IVIDS", "Live guide unavailable: " + error.javaClass.simpleName)
                    if (guide == null) hide()
                }
            } while (refreshPending)
        }
    }

    /** Loads regional, curated sports, personal M3U, and Xtream channels directly in Kotlin. */
    private suspend fun loadNativeGuide(): Boolean {
        val seedResponse = evaluate("window.kotlinLiveGuide?.nativeSeed()")
        val seed = seedResponse?.let { raw ->
            runCatching { Json.parseToJsonElement(Json.parseToJsonElement(raw).jsonPrimitive.content).jsonObject }.getOrNull()
        }
        val token = seed?.get("revision") as? JsonPrimitive
        val (dbOwner, dbGlobal) = storage.withStore { it.activeId() to it.globalSettings() }
        val profileOwner = seed?.get("profileId")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: dbOwner
        val secure = AndroidSecurePreferenceStore(activity)
        val settingsRepo = SettingsRepository({ error("Store managed by AndroidLibrary") }, secure)
        val (profileSnapshot, loadedI18n) = withContext(Dispatchers.IO) {
            val snapshot = settingsRepo.loadProfile(profileOwner)
            val language = secure.getString("ivids-settings")?.let { raw ->
                runCatching { Json.parseToJsonElement(raw).jsonObject["language"]?.jsonPrimitive?.contentOrNull }.getOrNull()
            }?.takeIf { it.isNotBlank() } ?: dbGlobal.language
            snapshot to loadI18nCatalog(language)
        }
        val personalSources = buildPersonalSources(profileSnapshot.settings.m3uPlaylists, profileSnapshot.settings.m3uUrl, profileSnapshot.xtream)
        val seedFavorites = (seed?.get("favorites") as? JsonArray).orEmpty().take(1000)
            .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet()
        val savedLiveState = storage.loadLiveState(profileOwner)
        val parsedAccent = Color(
            runCatching { android.graphics.Color.parseColor(profileSnapshot.settings.accentColor) }
                .getOrElse {
                    runCatching { android.graphics.Color.parseColor(seed?.get("accent")?.jsonPrimitive?.content) }
                        .getOrDefault(0xff46d369.toInt())
                }
        )
        val feed = AndroidPublicLiveFeed(activity)
        var accepted = false
        var pendingRestore = savedLiveState
        var suppressingPersist = savedLiveState != null
        try {
            withTimeoutOrNull(85_000L) {
                feed.load(personalSources) { channels ->
                    val current = guide?.takeIf { profileOwner == owner && pendingRestore == null }?.snapshot()
                        ?: pendingRestore?.let {
                            LiveGuideState(it.categoryKey, it.searchQuery, it.lastChannelId.ifBlank { null }, 0)
                        }
                        ?: seed?.let {
                            LiveGuideState(
                                it["categoryKey"]?.jsonPrimitive?.contentOrNull ?: "all",
                                it["searchQuery"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                                null,
                                0
                            )
                        }
                    val next = withContext(Dispatchers.Default) {
                        LiveGuide(channels, seedFavorites, loadedI18n)
                    }
                    storage.bind(profileOwner, next)
                    current?.let(next::restore)
                    val pending = pendingRestore
                    if (pending != null && (
                            pending.categoryKey in setOf("all", "favorites", "sports", "iptv") ||
                                next.categories.any { it.key == pending.categoryKey }
                            )
                    ) {
                        pendingRestore = null
                        suppressingPersist = false
                    }
                    restoringLiveState = suppressingPersist
                    if (token != null) {
                        evaluate("window.kotlinLiveGuide?.acceptNative($token)")
                    } else {
                        evaluate("if(window.kotlinLiveGuide){window.kotlinLiveGuide.suspended=true;}")
                    }
                    if (profileOwner != owner) playback.exit()
                    owner = profileOwner
                    xtreamConfig = profileSnapshot.xtream
                    i18nCatalog = loadedI18n
                    nativeRevision = token?.content ?: "native"
                    revision = token?.content ?: "native"
                    accent = parsedAccent
                    guide = next
                    if (view == null) attach()
                    accepted = true
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            android.util.Log.w("IVIDS", "Native Live TV feed failed: " + failure.javaClass.simpleName)
        } finally {
            restoringLiveState = false
            feed.close()
            if (!accepted && token != null && currentCoroutineContext().isActive) {
                evaluate("window.kotlinLiveGuide?.fallbackNative($token)")
            }
        }
        return accepted
    }

    /** Fallback snapshot reader used only when the native feed has not loaded yet. */
    private suspend fun refreshFromWebSnapshot(): Boolean {
        val result = evaluate("window.kotlinLiveGuide?.snapshot()") ?: return false
        val data = Json.parseToJsonElement(Json.parseToJsonElement(result).jsonPrimitive.content).jsonObject
        val token = data.getValue("revision").jsonPrimitive
        val profile = data.getValue("profileId").jsonPrimitive.content
        val count = data.getValue("size").jsonPrimitive.int
        val rows = ArrayList<LiveChannel>()
        for (start in 0 until count step 512) {
            val page = evaluate("window.kotlinLiveGuide?.rows($token,$start,512)") ?: return false
            withContext(Dispatchers.Default) {
                val json = Json.parseToJsonElement(page).jsonPrimitive.content
                val items = Json.parseToJsonElement(json).jsonArray
                require(items.size == minOf(count - start, 512))
                items.forEach { rows.add(requireNotNull(ChannelReader.read(it.jsonObject))) }
            }
        }
        val secure = AndroidSecurePreferenceStore(activity)
        val settingsRepo = SettingsRepository({ error("Store managed by AndroidLibrary") }, secure)
        val (dbGlobal, profileSnapshot) = withContext(Dispatchers.IO) {
            storage.withStore { it.globalSettings() } to settingsRepo.loadProfile(profile)
        }
        val language = secure.getString("ivids-settings")?.let { raw ->
            runCatching { Json.parseToJsonElement(raw).jsonObject["language"]?.jsonPrimitive?.contentOrNull }.getOrNull()
        }?.takeIf { it.isNotBlank() } ?: dbGlobal.language
        val loadedI18n = withContext(Dispatchers.IO) { loadI18nCatalog(language) }
        val savedLiveState = storage.loadLiveState(profile)
        val catalog = withContext(Dispatchers.Default) {
            val initial = LiveGuide.fromData(data, i18n = loadedI18n)
            LiveGuide(rows, initial.favorites, loadedI18n).apply {
                val selected = data["selected"] as? JsonObject
                restore(
                    savedLiveState?.let {
                        LiveGuideState(it.categoryKey, it.searchQuery, it.lastChannelId.ifBlank { null }, 0)
                    } ?: LiveGuideState(
                        data.getValue("categoryKey").jsonPrimitive.content,
                        data.getValue("searchQuery").jsonPrimitive.content,
                        selected?.get("id")?.jsonPrimitive?.contentOrNull,
                        data.getValue("selectedIndex").jsonPrimitive.int,
                        selected?.get("url")?.jsonPrimitive?.contentOrNull
                    )
                )
            }
        }
        try {
            storage.bind(profile, catalog)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            android.util.Log.w("IVIDS", "Using saved WebView favorites: " + error.javaClass.simpleName)
        }
        if (evaluate("window.kotlinLiveGuide?.suspend($token)") != "true") return false
        if (profile != owner) playback.exit()
        val previous = guide?.takeIf { profile == owner }?.snapshot()
        if (previous != null && previous != firstSelection) catalog.restore(previous)
        firstSelection = catalog.snapshot().takeIf { previous == null || previous == firstSelection }
        owner = profile
        xtreamConfig = profileSnapshot.xtream
        i18nCatalog = loadedI18n
        nativeRevision = null
        revision = token.content
        accent = Color(runCatching { android.graphics.Color.parseColor(data["accent"]?.jsonPrimitive?.content) }
            .getOrDefault(0xff46d369.toInt()))
        guide = catalog
        if (view == null) attach()
        return true
    }

    /** Builds personal M3U and Xtream [LiveSource] definitions from encrypted profile settings. */
    private fun buildPersonalSources(
        playlists: List<com.kenjigames.ivids.data.Source>,
        legacyM3uUrl: String,
        xtream: XtreamConfig?
    ): List<LiveSource> {
        val sources = mutableListOf<LiveSource>()
        val urls = playlists.map { it.url.trim() }.filter { it.isNotBlank() }.ifEmpty {
            listOfNotNull(legacyM3uUrl.trim().takeIf { it.isNotBlank() })
        }
        urls.forEachIndexed { index, url ->
            val optimized = LiveStreamOptimizer.optimizePlaylistUrl(url)
            sources.add(LiveSource("custom_$index", optimized, 1, "Custom", ""))
        }
        if (xtream != null) {
            val host = xtream.server.trim().trimEnd('/')
            if ((host.startsWith("https://", true) || host.startsWith("http://", true)) &&
                '?' !in host && '#' !in host && xtream.username.isNotBlank() && xtream.password.isNotBlank()
            ) {
                sources.add(
                    LiveSource(
                        "xtream_custom",
                        host,
                        5,
                        "Xtream",
                        "",
                        xtream = XtreamClient(host, xtream.username, xtream.password)
                    )
                )
            }
        }
        return sources
    }

    /** Loads the active [I18nCatalog] from Android assets with English fallback. */
    private fun loadI18nCatalog(languageCode: String): I18nCatalog {
        val fallback = runCatching {
            activity.assets.open("main/gui/lang/en.json").bufferedReader().use { it.readText() }
        }.getOrDefault("")
        val primary = if (languageCode.equals("en", ignoreCase = true)) fallback else {
            runCatching {
                activity.assets.open("main/gui/lang/$languageCode.json").bufferedReader().use { it.readText() }
            }.getOrDefault(fallback)
        }
        return I18nCatalog(primary, fallback)
    }

    private var restoringLiveState by mutableStateOf(false)

    /** Persists the current category, search query, and selected channel ID to [AndroidLibrary]. */
    private fun persistLiveState(activeGuide: LiveGuide? = guide) {
        val current = activeGuide ?: return
        if (restoringLiveState || current.channels.isEmpty()) return
        storage.saveLiveState(
            owner,
            PersistedLiveState(current.categoryKey, current.searchQuery, current.selected?.id.orEmpty())
        )
    }

    /** Hosts one Compose tree for the current route and rebinds it when the catalog changes. */
    private fun attach() {
        epg = NativeEpg()
        val ui = activity.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK
        val layout = if (ui == Configuration.UI_MODE_TYPE_TELEVISION) HomeLayout.Television else HomeLayout.Phone
        val host = ComposeView(activity)
        host.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
        host.setContent {
            val catalog = guide ?: return@setContent
            val activeI18n = i18nCatalog
            val uiState = key(catalog) { rememberLiveGuideUiState(catalog) }
            val selected = playback.channel
            if (selected != null) {
                Box(Modifier.fillMaxSize().systemBarsPadding()) {
                    playback.Content(foreground, accent) { Watch(it, layout, activeI18n) }
                }
                return@setContent
            }
            key(catalog) {
                val screen = remember(catalog, activeI18n) {
                    LiveScreen(catalog, layout, this@AndroidLiveGuide, accent, activeI18n)
                }
                LaunchedEffect(catalog.categoryKey, catalog.searchQuery, catalog.selected?.id) {
                    persistLiveState(catalog)
                    if (nativeRevision == null && (catalog.searchQuery.isNotBlank() || catalog.categoryKey.startsWith("genre:"))) {
                        evaluate("window.kotlinLiveGuide?.expand(${JsonPrimitive(revision)})")
                    }
                }
                Box(Modifier.fillMaxSize().systemBarsPadding()) {
                    screen.Content(uiState) { channel -> if (foreground) Preview(catalog, channel, activeI18n) }
                }
            }
        }
        view = host
        browser.visibility = View.INVISIBLE
        activity.addContentView(host, ViewGroup.LayoutParams(-1, -1))
    }

    /** Plays a channel on Media3 and keeps the selected guide row available for Back. */
    @Composable
    private fun Watch(channel: LiveChannel, layout: HomeLayout, i18n: I18nCatalog?) {
        val ownerScope = rememberCoroutineScope()
        val request = playback.generation
        val session = remember { playback.session(channel, ownerScope, i18n) }
        val engine = remember { AndroidVideoEngine(activity, session::ready, session::failed) }
        val player = remember(channel, accent, i18n) {
            LivePlayerScreen(
                session,
                engine,
                channel,
                playback.hud,
                layout == HomeLayout.Phone,
                accent,
                webFallback = { openChannelInWebPlayer(channel) },
                i18n = i18n
            )
        }
        DisposableEffect(session) {
            if (playback.bind(channel, request, session)) {
                video = engine
                session.start(engine)
            } else engine.close()
            onDispose {
                if (video === engine) video = null
                session.close()
            }
        }
        LaunchedEffect(channel, foreground) {
            if (foreground) playback.watchPrograms(channel) { selected ->
                val catalog = guide ?: return@watchPrograms EpgLookupResult.Unavailable
                val row = catalog.channels.firstOrNull { it.id == selected.id && it.url == selected.url }
                if (row != null) guidePrograms(catalog, row) else EpgLookupResult.Unavailable
            }
        }
        player.Content {
            AndroidView(factory = { context -> PlayerView(context).also {
                engine.attach(it)
                it.isFocusable = false
            } }, onRelease = { it.player = null }, modifier = Modifier.fillMaxSize())
        }
    }

    /** Starts muted playback and requests EPG data only for the current selection. */
    @Composable
    private fun Preview(catalog: LiveGuide, channel: LiveChannel, i18n: I18nCatalog?) {
        val preview = remember { LivePreview() }
        val engine = remember { AndroidVideoEngine(activity, preview::ready, { preview.failed() }).apply { mute() } }
        DisposableEffect(engine) { onDispose { preview.detach(); engine.close() } }
        // Catalog refreshes can replace the channel object without changing its playback sources.
        LaunchedEffect(channel.url, channel.headers, channel.fallbackUrls) { preview.show(channel, engine) }
        LaunchedEffect(channel) {
            delay(300)
            val result = guidePrograms(catalog, channel)
            if (guide === catalog && result is EpgLookupResult.Resolved) catalog.updatePrograms(channel, result.programs)
        }
        LivePreviewPanel(
            preview.state,
            keepAttachedDuringLoading = true,
            fallback = { openChannelInWebPlayer(channel) },
            i18n = i18n
        ) {
            AndroidView(factory = { context ->
                PlayerView(context).also {
                    engine.attach(it)
                    it.setShutterBackgroundColor(android.graphics.Color.BLACK)
                    it.setKeepContentOnPlayerReset(false)
                    it.isFocusable = false
                    it.isClickable = false
                }
            }, onRelease = { it.player = null }, modifier = Modifier.fillMaxSize())
        }
    }

    /** One native/cache-first EPG lookup for preview and fullscreen, scoped to the current route. */
    private suspend fun guidePrograms(catalog: LiveGuide, channel: LiveChannel): EpgLookupResult {
        val requestOwner = owner
        val requestRevision = revision
        fun current() = owner == requestOwner && revision == requestRevision && guide === catalog
        val native = withTimeoutOrNull(7_500L) { epg?.programs(channel, xtreamConfig) } ?: EpgLookupResult.Unavailable
        currentCoroutineContext().ensureActive()
        if (!current()) return EpgLookupResult.Unavailable
        if (native is EpgLookupResult.Resolved && native.programs.isNotEmpty()) return native
        if (nativeRevision == "native") return native
        val token = JsonPrimitive(requestRevision)
        val row = catalog.rowKey(channel)
        val query = if (nativeRevision == null) "requestPrograms($token,$row)" else
            "requestNativePrograms($token,$row,${JsonPrimitive(channel.name)},${JsonPrimitive(channel.group)},${JsonPrimitive(channel.tvgId)})"
        try {
            evaluate("void window.kotlinLiveGuide?.$query")
            repeat(40) {
                delay(250)
                if (!current()) return EpgLookupResult.Unavailable
                val response = evaluate("window.kotlinLiveGuide?.programResult?.($token,$row)") ?: return@repeat
                if (!current()) return EpgLookupResult.Unavailable
                val json = Json.parseToJsonElement(response).jsonPrimitive.content
                val result = Json.parseToJsonElement(json).jsonObject
                return if (result["resolved"]?.jsonPrimitive?.booleanOrNull == true)
                    EpgLookupResult.Resolved(LiveGuide.readPrograms(result.getValue("programs").jsonArray)) else native
            }
        } catch (cancelled: CancellationException) {
            browser.evaluateJavascript("void window.kotlinLiveGuide?.cancelPrograms?.($token,$row)", null)
            throw cancelled
        }
        return if (current()) native else EpgLookupResult.Unavailable
    }

    /** Releases the preview while the app is in the background. */
    fun pause() {
        foreground = false
        resumeVideo = playback.streaming != null && video?.isPlaying == true
        if (playback.streaming != null) video?.pause()
    }

    /** Restarts the preview of the visible selection. */
    fun resume() {
        foreground = true
        if (resumeVideo && playback.streaming != null) video?.resume()
        resumeVideo = false
    }

    /** Cancels pending transfers and releases the overlay on route departure. */
    fun leave() = releaseOverlay(restoreBrowser = true)

    /** Releases the native Live TV overlay, optionally keeping [browser] hidden when transitioning to native Settings. */
    private fun releaseOverlay(restoreBrowser: Boolean) {
        persistLiveState()
        loading?.cancel()
        loading = null
        refreshPending = false
        firstSelection = null
        playback.exit()
        epg?.close()
        epg = null
        xtreamConfig = null
        revision = ""
        nativeRevision = null
        if (view == null) return
        view?.let { (it.parent as? ViewGroup)?.removeView(it) }
        view = null
        guide = null
        if (restoreBrowser) {
            browser.visibility = View.VISIBLE
            browser.requestFocus()
        }
    }

    /** Returns to the web guide for the rest of the current route. */
    fun hide() {
        val index = guide?.let { it.selected?.let(it::rowKey) } ?: -1
        releaseOverlay(restoreBrowser = true)
        browser.evaluateJavascript("window.kotlinLiveGuide?.resume($index)", null)
    }

    /** Releases the guide and cancels outstanding WebView requests. */
    fun close() {
        scope.cancel()
        leave()
    }

    /** Clears the active filter first and delegates route history to SpatialNav. */
    override fun back() {
        if (playback.channel != null) return playback.back()
        val current = guide
        if (current != null && current.searchQuery.isNotEmpty()) {
            current.search("")
            persistLiveState(current)
        } else {
            leave()
            browser.evaluateJavascript("window.SpatialNav?.back()", null)
        }
    }

    /** Persists guide state, releases the native overlay, and opens [channel] in the WebView `tv-player`. */
    private fun openChannelInWebPlayer(channel: LiveChannel) {
        persistLiveState()
        val headersJson = buildJsonObject {
            channel.headers.forEach { (key, value) -> put(key, value) }
        }
        val payload = buildJsonObject {
            put("url", channel.url)
            put("title", channel.name)
            put("logo", channel.logo)
            put("group", channel.group)
            put("tvgId", channel.tvgId)
            put("headers", headersJson)
        }
        val channelEntry = buildJsonObject {
            put("id", channel.id)
            put("name", channel.name)
            put("url", channel.url)
            put("logo", channel.logo)
            put("group", channel.group)
            put("tvgId", channel.tvgId)
            put("headers", headersJson)
        }
        val channelArg = JsonPrimitive(channelEntry.toString())
        val payloadArg = JsonPrimitive(payload.toString())
        leave()
        browser.evaluateJavascript(
            "(function(){const ch=JSON.parse($channelArg);window.liveTvState={channels:[ch],currentIndex:0,guideState:null};window.Router?.loadPage('tv-player',JSON.parse($payloadArg));})();",
            null
        )
    }

    /** Opens the native Kotlin settings callback without flashing the hidden WebView, or falls back to WebView settings. */
    override fun settings() {
        persistLiveState()
        if (onOpenSettings != null) {
            onOpenSettings.invoke()
            releaseOverlay(restoreBrowser = false)
        } else {
            releaseOverlay(restoreBrowser = true)
            browser.evaluateJavascript("window.Router.loadPage('settings')", null)
        }
    }

    /** Mirrors a favorite to the old guide while the two clients coexist. */
    override fun favorite(channel: LiveChannel, enabled: Boolean) {
        val active = guide ?: return
        storage.favorite(owner, channel.id, enabled) {
            if (guide === active && (channel.id in active.favorites) == enabled) {
                active.toggleFavorite(channel)
                mirrorFavorite(channel.id, !enabled)
            }
        }
        mirrorFavorite(channel.id, enabled)
    }

    /** Keeps the legacy owner in sync in either source mode without dropping the native revision. */
    private fun mirrorFavorite(id: String, enabled: Boolean) {
        val row = JsonPrimitive(id)
        val native = nativeRevision
        val call = if (native == null) "favorite($row,$enabled)" else "nativeFavorite(${JsonPrimitive(native)},$row,$enabled)"
        browser.evaluateJavascript("window.kotlinLiveGuide?.$call", null)
    }

    /** Uses the active guide's filtered order for fullscreen playback and zapping. */
    override fun play(channel: LiveChannel, channels: List<LiveChannel>) {
        persistLiveState()
        playback.play(channel, channels)
    }
}
