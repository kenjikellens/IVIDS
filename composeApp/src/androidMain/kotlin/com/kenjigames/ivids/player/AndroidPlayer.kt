package com.kenjigames.ivids.player

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Color
import androidx.media3.ui.PlayerView
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import kotlin.coroutines.resume

/** Hosts native video during the migration. Embedded providers use the existing in-app browser. */
class AndroidPlayer(private val activity: Activity, private val browser: WebView) : PlayerNavigation {
    private var view: ComposeView? = null
    private var session: PlayerSession? = null
    private var player: PlayerScreen? = null
    private var engine: AndroidVideoEngine? = null
    private var scope: CoroutineScope? = null
    private var resumePlayback = false
    private var refreshAttempt = 0L
    val isVisible get() = view != null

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
            val owner = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
            scope = owner
            val playback = PlayerSession(data.getValue("title").jsonPrimitive.content, sources, ordered, next,
                this, owner, ::refresh)
            val video = AndroidVideoEngine(activity, playback::ready, playback::failed)
            val ui = activity.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK
            val accent = runCatching { Color.parseColor(data.getValue("accent").jsonPrimitive.content) }
                .getOrDefault(0xff46d369.toInt())
            val screen = PlayerScreen(playback, video, ui != Configuration.UI_MODE_TYPE_TELEVISION,
                androidx.compose.ui.graphics.Color(accent))
            session = playback
            engine = video
            player = screen
            if (web == null) startNativePlayback()
            val content = ComposeView(activity)
            content.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            content.setContent {
                screen.Content {
                    AndroidView(
                        factory = { context -> PlayerView(context).also(video::attach) },
                        onRelease = { it.player = null },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
            view = content
            activity.addContentView(content, ViewGroup.LayoutParams(-1, -1))
            playback.start(video, data.getValue("index").jsonPrimitive.int, web,
                manual = data["manual"]?.jsonPrimitive?.booleanOrNull == true)
        }
    }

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

    fun back() {
        player?.back()
    }

    fun pause() {
        resumePlayback = engine?.isPlaying == true
        engine?.pause()
    }

    fun resume() {
        if (resumePlayback) engine?.resume()
        resumePlayback = false
    }

    fun close() {
        val content = view ?: return
        engine = null
        scope?.cancel()
        scope = null
        session?.close()
        session = null
        player = null
        view = null
        (content.parent as? ViewGroup)?.removeView(content)
        browser.visibility = View.VISIBLE
        browser.requestFocus()
    }

    override fun openWebPlayer(server: WebServer) {
        close()
        browser.evaluateJavascript("window.kotlinPlayer?.openServer(${JsonPrimitive(server.id)})", null)
    }

    override fun returnToWebPlayer() = close()

    override fun startNativePlayback() {
        browser.evaluateJavascript("window.kotlinPlayer?.suspend()", null)
        browser.visibility = View.INVISIBLE
    }

    override fun nextEpisode(episode: Episode) {
        close()
        browser.evaluateJavascript("window.kotlinPlayer?.next()", null)
    }

    override fun exit() {
        close()
        browser.evaluateJavascript("document.querySelector('#player-back')?.click()", null)
    }
}
