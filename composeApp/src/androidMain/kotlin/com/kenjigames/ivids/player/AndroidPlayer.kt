package com.kenjigames.ivids.player

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.ui.PlayerView
import com.kenjigames.ivids.data.I18nCatalog
import com.kenjigames.ivids.data.Profile
import com.kenjigames.ivids.data.ProfileSettings
import com.kenjigames.ivids.player.vod.NetworkVodProvider
import com.kenjigames.ivids.player.vod.StreamProbe
import com.kenjigames.ivids.player.vod.VodConfiguration
import com.kenjigames.ivids.player.vod.VodCooldownPolicy
import com.kenjigames.ivids.player.vod.VodHttpDateParser
import com.kenjigames.ivids.player.vod.VodMediaIdentity
import com.kenjigames.ivids.player.vod.VodResolver
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import kotlin.coroutines.resume

/** Hosts native VOD, embedded web playback, and YouTube trailers inside an activity overlay. */
class AndroidPlayer(private val activity: Activity, private val browser: WebView) : PlayerNavigation {
    private var view: ComposeView? = null
    private var session: PlayerSession? = null
    private var player: PlayerScreen? = null
    private var engine: AndroidVideoEngine? = null
    private var scope: CoroutineScope? = null
    private var vodProvider: NetworkVodProvider? = null
    private var subtitlesClient: OpenSubtitlesClient? = null
    private var streamProbe: StreamProbe? = null
    private var resumePlayback = false
    private var refreshAttempt = 0L
    private var standaloneMode = false
    private var onStandaloneExit: (() -> Unit)? = null
    private var onStandaloneNextEpisode: ((Episode) -> Unit)? = null
    private var embedUrlState by mutableStateOf<String?>(null)
    val isVisible get() = view != null

    /** Opens the compatibility native overlay from the legacy `window.kotlinPlayer.snapshot()` bridge. */
    fun show() {
        if (isVisible || activity.isFinishing || activity.isDestroyed) return
        browser.evaluateJavascript("window.kotlinPlayer?.snapshot()") { result ->
            if (isVisible || activity.isFinishing || activity.isDestroyed || result == null || result == "null") {
                return@evaluateJavascript
            }
            val json = Json.parseToJsonElement(result).jsonPrimitive.content
            val data = Json.parseToJsonElement(json).jsonObject
            val sources = readLinks(data.getValue("sources").jsonArray)
            val servers = data.getValue("servers").jsonArray.map {
                val server = it.jsonObject
                WebServer(server.getValue("id").jsonPrimitive.content, server.getValue("name").jsonPrimitive.content)
            }
            val current = data["current"]?.jsonPrimitive?.contentOrNull
            val ordered = servers.sortedBy { it.id != (current ?: "vidlink") }
            val web = ordered.firstOrNull { it.id == current }
            if (web == null && data.getValue("index").jsonPrimitive.int !in sources.indices) return@evaluateJavascript
            val next = (data["next"] as? JsonObject)?.let {
                Episode(it.getValue("season").jsonPrimitive.int, it.getValue("episode").jsonPrimitive.int)
            }
            standaloneMode = false
            onStandaloneExit = null
            onStandaloneNextEpisode = null
            val owner = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
            scope = owner
            val playback = PlayerSession(
                data.getValue("title").jsonPrimitive.content,
                sources,
                ordered,
                next,
                this,
                owner,
                ::refresh
            )
            val video = AndroidVideoEngine(
                context = activity,
                onReady = playback::ready,
                onError = playback::failed,
                onHttpFailure = playback::failed
            )
            val isTv = isTelevision()
            val accent = runCatching { Color.parseColor(data.getValue("accent").jsonPrimitive.content) }
                .getOrDefault(0xff46d369.toInt())
            val screen = PlayerScreen(
                playback,
                video,
                mobile = !isTv,
                accent = androidx.compose.ui.graphics.Color(accent)
            )
            session = playback
            engine = video
            player = screen
            if (web == null) startNativePlayback()
            mountComposeOverlay(screen, video, isTv)
            playback.start(
                video,
                data.getValue("index").jsonPrimitive.int,
                web,
                manual = data["manual"]?.jsonPrimitive?.booleanOrNull == true
            )
        }
    }

    /**
     * Launches full in-process Kotlin VOD playback (Direct HTTP, Real-Debrid, OpenSubtitles v3,
     * and embedded WebView servers) without delegating to `player.html`.
     */
    internal fun openVod(
        media: VodMediaIdentity,
        title: String,
        settings: ProfileSettings,
        apiKey: String,
        imdbId: String,
        next: Episode?,
        onWatchRecorded: () -> Unit,
        ownerId: String = Profile.GUEST_ID,
        i18n: I18nCatalog? = null,
        nextEpisodeLookup: (suspend () -> Episode?)? = null,
        onExit: () -> Unit = {},
        onNextEpisode: (Episode) -> Unit = {}
    ) {
        if (isVisible || activity.isFinishing || activity.isDestroyed) return
        standaloneMode = true
        onStandaloneExit = onExit
        onStandaloneNextEpisode = onNextEpisode

        val resolvedMedia = if (media.imdbId.isNotBlank() || imdbId.isBlank()) media
        else media.copy(imdbId = imdbId)
        val ownerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = ownerScope
        val provider = NetworkVodProvider(tokenProvider = { apiKey })
        val subs = OpenSubtitlesClient()
        val probe = StreamProbe()
        vodProvider = provider
        subtitlesClient = subs
        streamProbe = probe

        val cooldown = VodCooldownPolicy(System::currentTimeMillis, VodHttpDateParser::parse)
        val configuration = VodConfiguration(ownerId.ifBlank { Profile.GUEST_ID }, settings, apiKey.isNotBlank())
        val resolver = VodResolver(configuration, resolvedMedia, provider, cooldown) {
            scope != null && !activity.isFinishing && !activity.isDestroyed
        }
        val embedPort = createEmbedPort()
        lateinit var playback: PlayerSession
        val video = AndroidVideoEngine(
            context = activity,
            onReady = { playback.ready() },
            onError = { reason -> playback.failed(reason) },
            onHttpFailure = { reason, status, retryAfter -> playback.failed(reason, status, retryAfter) },
            i18n = i18n
        )
        playback = PlayerSession(
            title = title,
            vodResolver = resolver,
            next = next,
            navigation = this,
            scope = ownerScope,
            subtitlesClient = subs,
            embedPort = embedPort,
            streamProbe = probe,
            cooldownPolicy = cooldown,
            onWatchRecorded = onWatchRecorded,
            nextEpisodeLookup = nextEpisodeLookup,
            i18n = i18n
        )
        val isTv = isTelevision()
        val accent = parseAccentColor(settings.accentColor)
        val screen = PlayerScreen(playback, video, mobile = !isTv, accent = accent, i18n = i18n)
        session = playback
        engine = video
        player = screen
        startNativePlayback()
        mountComposeOverlay(screen, video, isTv)
        playback.start(video)
    }

    /** Launches an in-process YouTube trailer overlay inside [AndroidEmbedWebView]. */
    fun openTrailer(
        ytKey: String,
        title: String,
        accentColor: String = "#46d369",
        i18n: I18nCatalog? = null,
        onExit: () -> Unit = {}
    ) {
        if (isVisible || activity.isFinishing || activity.isDestroyed) return
        standaloneMode = true
        onStandaloneExit = onExit
        onStandaloneNextEpisode = null
        val ownerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = ownerScope
        val embedPort = createEmbedPort()
        val playback = PlayerSession(
            title = title,
            sources = emptyList(),
            servers = emptyList(),
            next = null,
            navigation = this,
            scope = ownerScope,
            i18n = i18n,
            initialMode = PlaybackMode.Trailer
        )
        val video = AndroidVideoEngine(
            context = activity,
            onReady = playback::ready,
            onError = playback::failed,
            i18n = i18n
        )
        val isTv = isTelevision()
        val screen = PlayerScreen(playback, video, mobile = !isTv, accent = parseAccentColor(accentColor), i18n = i18n)
        session = playback
        engine = video
        player = screen
        startNativePlayback()
        mountComposeOverlay(screen, video, isTv)
        embedPort.openTrailer(ytKey, title)
        playback.startTrailer(video, ytKey)
    }

    /** Attaches the Compose overlay hosting native [PlayerView] and hardened [AndroidEmbedWebView]. */
    private fun mountComposeOverlay(screen: PlayerScreen, video: AndroidVideoEngine, isTv: Boolean) {
        val content = ComposeView(activity)
        content.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
        content.setContent {
            val activeSession = session
            screen.Content {
                val embedUrl = embedUrlState
                if (activeSession != null &&
                    (activeSession.mode == PlaybackMode.Embed || activeSession.mode == PlaybackMode.Trailer) &&
                    embedUrl != null
                ) {
                    AndroidEmbedWebView(
                        url = embedUrl,
                        isTv = isTv,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    AndroidView(
                        factory = { context -> PlayerView(context).also(video::attach) },
                        onRelease = video::detach,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
        view = content
        activity.addContentView(content, ViewGroup.LayoutParams(-1, -1))
    }

    /** Filters and wraps raw HTTP(S) URLs from the JS snapshot array into [StreamSource] items. */
    private fun readLinks(links: JsonArray): List<StreamSource> =
        links.map { it.jsonPrimitive.content }.filter { it.startsWith("https://") || it.startsWith("http://") }
            .map { StreamSource(it) }

    /** Polls only the active attempt's resolver reply; a cancelled read cannot satisfy a later attempt. */
    private suspend fun refresh(): List<StreamSource> {
        val attempt = ++refreshAttempt
        browser.evaluateJavascript("window.kotlinPlayer?.refresh($attempt)", null)
        repeat(40) {
            delay(250)
            val result = suspendCancellableCoroutine<String?> { continuation ->
                browser.evaluateJavascript("window.kotlinPlayer?.refreshed($attempt)") {
                    if (continuation.isActive) continuation.resume(it)
                }
            }
            if (result != null && result != "null") {
                val json = Json.parseToJsonElement(result).jsonPrimitive.content
                return readLinks(Json.parseToJsonElement(json).jsonArray)
            }
        }
        return emptyList()
    }

    /** Routes Back navigation through [PlayerScreen]. */
    fun back() {
        player?.back()
    }

    /** Pauses active playback when the host activity enters the background. */
    fun pause() {
        resumePlayback = engine?.isPlaying == true
        engine?.pause()
    }

    /** Resumes playback if it was running before [pause]. */
    fun resume() {
        if (resumePlayback) engine?.resume()
        resumePlayback = false
    }

    /** Closes the player overlay, releases decoders and HTTP clients, and restores the host WebView. */
    fun close() {
        val content = view ?: return
        embedUrlState = null
        engine = null
        scope?.cancel()
        scope = null
        session?.close()
        session = null
        player = null
        vodProvider?.close()
        vodProvider = null
        subtitlesClient?.close()
        subtitlesClient = null
        streamProbe?.close()
        streamProbe = null
        view = null
        (content.parent as? ViewGroup)?.removeView(content)
        browser.visibility = View.VISIBLE
        browser.requestFocus()
    }

    /** Creates an [EmbedPlayerPort] driving the Compose [embedUrlState] for embeds and trailers. */
    private fun createEmbedPort(): EmbedPlayerPort = object : EmbedPlayerPort {
        /** Updates Compose embed URL state to mount [AndroidEmbedWebView] for [url]. */
        override fun openEmbed(url: String, title: String, servers: List<WebServer>, activeServerId: String) {
            embedUrlState = url
        }

        /** Updates Compose embed URL state to display the YouTube trailer for [ytKey]. */
        override fun openTrailer(ytKey: String, title: String) {
            embedUrlState = EmbedUrlBuilder.buildTrailerUrl(ytKey)
        }

        /** Clears the active embed URL state when returning to native playback. */
        override fun close() {
            embedUrlState = null
        }
    }

    /** Hands off playback to the legacy WebView embed server when running in bridge mode. */
    override fun openWebPlayer(server: WebServer) {
        if (standaloneMode) return
        close()
        browser.evaluateJavascript("window.kotlinPlayer?.openServer(${JsonPrimitive(server.id)})", null)
    }

    /** Dismisses the native overlay and returns focus to the active WebView player. */
    override fun returnToWebPlayer() = close()

    /** Suspends legacy WebView playback and hides the browser while native video renders. */
    override fun startNativePlayback() {
        if (!standaloneMode) {
            browser.evaluateJavascript("window.kotlinPlayer?.suspend()", null)
        }
        browser.visibility = View.INVISIBLE
    }

    /** Closes the current episode overlay and delegates next-episode navigation to the host. */
    override fun nextEpisode(episode: Episode) {
        val nextHandler = onStandaloneNextEpisode
        val wasStandalone = standaloneMode
        close()
        if (wasStandalone) {
            nextHandler?.invoke(episode)
        } else {
            browser.evaluateJavascript("window.kotlinPlayer?.next()", null)
        }
    }

    /** Closes the player overlay and exits back to the originating catalog or WebView page. */
    override fun exit() {
        val exitHandler = onStandaloneExit
        val wasStandalone = standaloneMode
        close()
        if (wasStandalone) {
            exitHandler?.invoke()
        } else {
            browser.evaluateJavascript("document.querySelector('#player-back')?.click()", null)
        }
    }

    /** Returns true when the current device configuration is Android TV. */
    private fun isTelevision(): Boolean {
        val ui = activity.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK
        return ui == Configuration.UI_MODE_TYPE_TELEVISION
    }

    /** Parses a hex profile accent color string with a safe green fallback. */
    private fun parseAccentColor(hex: String): androidx.compose.ui.graphics.Color {
        val parsed = runCatching { Color.parseColor(hex) }.getOrDefault(0xff46d369.toInt())
        return androidx.compose.ui.graphics.Color(parsed)
    }
}
