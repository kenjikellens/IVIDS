package com.kenjigames.ivids.livetv

import android.app.Activity
import android.content.res.Configuration
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.ui.PlayerView
import com.kenjigames.ivids.home.HomeLayout
import com.kenjigames.ivids.data.AndroidLibrary
import com.kenjigames.ivids.data.Profile
import com.kenjigames.ivids.player.AndroidVideoEngine
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import kotlin.coroutines.resume

class AndroidLiveGuide(private val activity: Activity, private val browser: WebView,
                       private val storage: AndroidLibrary) : LiveNavigation {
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
                    refresh()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    android.util.Log.w("IVIDS", "Live guide unavailable: " + error.javaClass.simpleName)
                    if (guide == null) hide()
                }
            } while (refreshPending)
        }
    }

    /** Loads the curated native path only while its trusted route and original profile are current. */
    private suspend fun tryNativeFeed(): Boolean {
        val response = evaluate("window.kotlinLiveGuide?.nativeSeed()") ?: return false
        val seed = Json.parseToJsonElement(Json.parseToJsonElement(response).jsonPrimitive.content).jsonObject
        val token = seed.getValue("revision").jsonPrimitive
        val profile = seed.getValue("profileId").jsonPrimitive.content
        val feed = AndroidPublicLiveFeed(activity)
        var accepted = false
        try {
            if (!feed.supportsDevice()) return false
            while (currentCoroutineContext().isActive) {
                try {
                    withTimeoutOrNull(85_000L) {
                        feed.load { channels ->
                            val current = guide?.takeIf { profile == owner }?.snapshot()
                                ?: LiveGuideState(seed.getValue("categoryKey").jsonPrimitive.content,
                                    seed.getValue("searchQuery").jsonPrimitive.content, null, 0)
                            val favorites = (seed["favorites"] as? JsonArray).orEmpty().take(1000)
                                .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet()
                            val next = withContext(Dispatchers.Default) { LiveGuide(channels, favorites) }
                            storage.bind(profile, next)
                            next.restore(current)
                            if (evaluate("window.kotlinLiveGuide?.acceptNative($token)") != "true") {
                                throw CancellationException("Inactive native Live TV route")
                            }
                            if (profile != owner) playback.exit()
                            owner = profile
                            nativeRevision = token.content
                            revision = token.content
                            accent = Color(runCatching { android.graphics.Color.parseColor(seed["accent"]?.jsonPrimitive?.content) }
                                .getOrDefault(0xff46d369.toInt()))
                            guide = next
                            if (view == null) attach()
                            accepted = true
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    android.util.Log.w("IVIDS", "Curated guide unavailable: " + failure.javaClass.simpleName)
                }
                if (!accepted) return false
                delay(30 * 60 * 1000L)
            }
        } finally {
            feed.close()
            if (!accepted && currentCoroutineContext().isActive) evaluate("window.kotlinLiveGuide?.fallbackNative($token)")
        }
        return accepted
    }

    /** Reads bounded row pages for a single revision and restores the last selected variant. */
    private suspend fun refresh() {
        val result = evaluate("window.kotlinLiveGuide?.snapshot()") ?: return
        val data = Json.parseToJsonElement(Json.parseToJsonElement(result).jsonPrimitive.content).jsonObject
        val token = data.getValue("revision").jsonPrimitive
        val profile = data.getValue("profileId").jsonPrimitive.content
        val count = data.getValue("size").jsonPrimitive.int
        val rows = ArrayList<LiveChannel>()
        for (start in 0 until count step 512) {
            val page = evaluate("window.kotlinLiveGuide?.rows($token,$start,512)") ?: return
            withContext(Dispatchers.Default) {
                val json = Json.parseToJsonElement(page).jsonPrimitive.content
                val items = Json.parseToJsonElement(json).jsonArray
                require(items.size == minOf(count - start, 512))
                items.forEach { rows.add(requireNotNull(ChannelReader.read(it.jsonObject))) }
            }
        }
        val catalog = withContext(Dispatchers.Default) {
            val initial = LiveGuide.fromData(data)
            LiveGuide(rows, initial.favorites).apply {
                val selected = data["selected"] as? JsonObject
                restore(LiveGuideState(data.getValue("categoryKey").jsonPrimitive.content,
                    data.getValue("searchQuery").jsonPrimitive.content,
                    selected?.get("id")?.jsonPrimitive?.contentOrNull, data.getValue("selectedIndex").jsonPrimitive.int,
                    selected?.get("url")?.jsonPrimitive?.contentOrNull))
            }
        }
        try {
            storage.bind(profile, catalog)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            android.util.Log.w("IVIDS", "Using saved WebView favorites: " + error.javaClass.simpleName)
        }
        if (evaluate("window.kotlinLiveGuide?.suspend($token)") != "true") return
        if (profile != owner) playback.exit()
        val previous = guide?.takeIf { profile == owner }?.snapshot()
        if (previous != null && previous != firstSelection) catalog.restore(previous)
        firstSelection = catalog.snapshot().takeIf { previous == null || previous == firstSelection }
        owner = profile
        nativeRevision = null
        revision = token.content
        accent = Color(runCatching { android.graphics.Color.parseColor(data["accent"]?.jsonPrimitive?.content) }
            .getOrDefault(0xff46d369.toInt()))
        guide = catalog
        if (view == null) attach()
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
            val uiState = key(catalog) { rememberLiveGuideUiState(catalog) }
            val selected = playback.channel
            if (selected != null) {
                Box(Modifier.fillMaxSize().systemBarsPadding()) {
                    playback.Content(foreground, accent) { Watch(it, layout) }
                }
                return@setContent
            }
            key(catalog) {
                val screen = remember { LiveScreen(catalog, layout, this@AndroidLiveGuide, accent) }
                LaunchedEffect(catalog.searchQuery, catalog.categoryKey) {
                    if (nativeRevision == null && (catalog.searchQuery.isNotBlank() || catalog.categoryKey.startsWith("genre:"))) {
                        evaluate("window.kotlinLiveGuide?.expand(${JsonPrimitive(revision)})")
                    }
                }
                Box(Modifier.fillMaxSize().systemBarsPadding()) {
                    screen.Content(uiState) { channel -> if (foreground) Preview(catalog, channel) }
                }
            }
        }
        view = host
        browser.visibility = View.INVISIBLE
        activity.addContentView(host, ViewGroup.LayoutParams(-1, -1))
    }

    /** Plays a channel on Media3 and keeps the selected guide row available for Back. */
    @Composable
    private fun Watch(channel: LiveChannel, layout: HomeLayout) {
        val owner = rememberCoroutineScope()
        val request = playback.generation
        val session = remember { playback.session(channel, owner) }
        val engine = remember { AndroidVideoEngine(activity, session::ready, session::failed) }
        val player = remember(channel, accent) { LivePlayerScreen(session, engine, channel, playback.hud, layout == HomeLayout.Phone, accent) }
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
    private fun Preview(catalog: LiveGuide, channel: LiveChannel) {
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
        LivePreviewPanel(preview.state, keepAttachedDuringLoading = true) {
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
        val native = withTimeoutOrNull(7_500L) { epg?.programs(channel.tvgId) } ?: EpgLookupResult.Unavailable
        currentCoroutineContext().ensureActive()
        if (!current()) return EpgLookupResult.Unavailable
        if (native is EpgLookupResult.Resolved && native.programs.isNotEmpty()) return native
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
    fun leave() {
        loading?.cancel()
        loading = null
        refreshPending = false
        firstSelection = null
        playback.exit()
        epg?.close()
        epg = null
        revision = ""
        nativeRevision = null
        if (view == null) return
        view?.let { (it.parent as? ViewGroup)?.removeView(it) }
        view = null
        guide = null
        browser.visibility = View.VISIBLE
        browser.requestFocus()
    }

    /** Returns to the web guide for the rest of the current route. */
    fun hide() {
        val index = guide?.let { it.selected?.let(it::rowKey) } ?: -1
        leave()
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
        if (current != null && current.searchQuery.isNotEmpty()) current.search("")
        else {
            leave()
            browser.evaluateJavascript("window.SpatialNav?.back()", null)
        }
    }

    /** Opens the existing settings page through the normal router. */
    override fun settings() {
        leave()
        browser.evaluateJavascript("window.Router.loadPage('settings')", null)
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
        playback.play(channel, channels)
    }
}
