package com.kenjigames.ivids.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kenjigames.ivids.data.I18nCatalog
import io.ktor.http.Url
import javafx.application.Platform
import javafx.concurrent.Worker
import javafx.embed.swing.JFXPanel
import javafx.scene.Scene
import javafx.scene.layout.StackPane
import javafx.scene.paint.Color as FxColor
import javafx.scene.web.WebView
import kotlinx.coroutines.withTimeoutOrNull
import java.awt.Desktop
import java.net.URI
import javax.swing.SwingUtilities

/**
 * In-window Desktop JavaFX [WebView] host for third-party VOD embeds and YouTube trailers,
 * enforcing [EmbedUrlBuilder] safety checks and [AdHostFilter] navigation guards.
 */
internal class DesktopEmbedWebView {
    private val initialization = DesktopEngineInitialization<JFXPanel>()
    private var webView: WebView? = null
    private var allowedOriginHost: String? = null
    private var pendingUrl: String? = null

    var panel by mutableStateOf<JFXPanel?>(null)
        private set
    var loadFailed by mutableStateOf(false)
        private set
    var engineUnavailable by mutableStateOf(false)
        private set

    /** Initializes [DesktopFxRuntime], allocates a [JFXPanel] on Swing, and mounts the FX [WebView]. */
    suspend fun initialize(): Boolean {
        if (initialization.isReady()) return true
        if (initialization.begin()) {
            DesktopFxRuntime.start().whenComplete { ready, error ->
                if (error != null || ready != true) {
                    engineUnavailable = true
                    initialization.fail()
                } else {
                    SwingUtilities.invokeLater { allocateSurface() }
                }
            }
        }
        while (!initialization.result.isCompleted) {
            val remaining = initialization.remainingMs()
            if (remaining <= 0L) break
            withTimeoutOrNull(remaining) { initialization.result.await() }
        }
        if (initialization.expireBudget()) {
            engineUnavailable = true
        }
        return initialization.isReady()
    }

    /** Allocates the Swing [JFXPanel] and constructs the embedded JavaFX [WebView] on the FX thread. */
    private fun allocateSurface() {
        check(SwingUtilities.isEventDispatchThread())
        if (!initialization.claimAllocation()) return
        val allocated = try {
            JFXPanel()
        } catch (_: Exception) {
            engineUnavailable = true
            null
        } catch (_: LinkageError) {
            engineUnavailable = true
            null
        }
        if (!initialization.allocated(allocated) || allocated == null) return
        try {
            allocated.background = java.awt.Color.BLACK
            allocated.isOpaque = true
            Platform.runLater {
                if (!initialization.canConfigure()) return@runLater
                try {
                    val created = WebView().apply {
                        isContextMenuEnabled = false
                    }
                    configureEngine(created)
                    webView = created
                    val root = StackPane(created).apply { style = "-fx-background-color: black;" }
                    allocated.scene = Scene(root, FxColor.BLACK)
                    pendingUrl?.let { initial ->
                        pendingUrl = null
                        created.engine.load(initial)
                    }
                    SwingUtilities.invokeLater {
                        if (!initialization.publishReady { panel = allocated }) {
                            runCatching { if (panel === allocated) panel = null }
                            engineUnavailable = true
                        }
                    }
                } catch (_: Exception) {
                    engineUnavailable = true
                    initialization.fail()
                } catch (_: LinkageError) {
                    engineUnavailable = true
                    initialization.fail()
                }
            }
        } catch (_: Exception) {
            engineUnavailable = true
            initialization.fail()
        } catch (_: LinkageError) {
            engineUnavailable = true
            initialization.fail()
        }
    }

    /** Attaches popup-blocking, ad-host redirect cancellation, and worker error monitoring to [view]. */
    private fun configureEngine(view: WebView) {
        val engine = view.engine
        engine.setCreatePopupHandler { null }
        engine.loadWorker.stateProperty().addListener { _, _, nextState ->
            if (nextState == Worker.State.FAILED) {
                loadFailed = true
            }
        }
        engine.locationProperty().addListener { _, oldUrl, nextUrl ->
            if (nextUrl.isNullOrBlank() || nextUrl == "about:blank") return@addListener
            val host = runCatching { Url(nextUrl).host }.getOrNull()
            if (!EmbedUrlBuilder.isSafeEmbedUrl(nextUrl) || AdHostFilter.isAdHost(host, allowedOriginHost)) {
                val safeFallback = oldUrl?.takeIf { EmbedUrlBuilder.isSafeEmbedUrl(it) } ?: "about:blank"
                Platform.runLater { engine.load(safeFallback) }
            }
        }
    }

    /** Loads a validated [url] into the in-window [WebView], queueing until FX initialization finishes. */
    fun load(url: String) {
        if (!EmbedUrlBuilder.isSafeEmbedUrl(url)) return
        allowedOriginHost = runCatching { Url(url).host }.getOrNull()
        loadFailed = false
        if (!initialization.isReady() || webView == null) {
            pendingUrl = url
            return
        }
        pendingUrl = null
        Platform.runLater {
            val view = webView ?: return@runLater
            if (view.engine.location != url) {
                view.engine.load(url)
            }
        }
    }

    /** Unloads the active page cleanly inside JavaFX so embedded audio stops immediately on exit. */
    fun close() {
        pendingUrl = null
        if (!initialization.isReady()) return
        Platform.runLater {
            runCatching { webView?.engine?.load("about:blank") }
        }
    }

    /** Composes the in-window JavaFX [WebView] panel or a fallback external-browser card when unavailable. */
    @Composable
    fun Content(
        serverName: String,
        activeUrl: String?,
        i18n: I18nCatalog?,
        modifier: Modifier = Modifier
    ) {
        LaunchedEffect(this) {
            initialize()
        }
        LaunchedEffect(activeUrl) {
            if (!activeUrl.isNullOrBlank()) load(activeUrl)
        }
        DisposableEffect(this) {
            onDispose { close() }
        }

        val mountedPanel = panel
        when {
            mountedPanel != null && !engineUnavailable && !loadFailed -> {
                SwingPanel(
                    factory = { mountedPanel },
                    modifier = modifier.fillMaxSize()
                )
            }
            engineUnavailable || loadFailed -> {
                DesktopEmbedFallback(
                    serverName = serverName,
                    activeUrl = activeUrl,
                    i18n = i18n,
                    modifier = modifier
                )
            }
            else -> {
                Box(modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Color.White)
                }
            }
        }
    }

    /** Renders an explicit fallback card when JavaFX WebView is unavailable, allowing safe external launch. */
    @Composable
    private fun DesktopEmbedFallback(
        serverName: String,
        activeUrl: String?,
        i18n: I18nCatalog?,
        modifier: Modifier = Modifier
    ) {
        Box(
            modifier.fillMaxSize().background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(24.dp)
            ) {
                Text(
                    serverName.ifBlank { i18n?.text("player.selectServer", "Select Server") ?: "Select Server" },
                    color = Color.White,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Text(
                    i18n?.text("error.contentLoadFailed", "Failed to load content.") ?: "Failed to load content.",
                    color = Color(0xffbcbcbc),
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center
                )
                if (!activeUrl.isNullOrBlank() && EmbedUrlBuilder.isSafeEmbedUrl(activeUrl)) {
                    Button(onClick = { openInExternalBrowser(activeUrl) }) {
                        Text(i18n?.text("player.useWebPlayer", "Use web player") ?: "Use web player")
                    }
                }
            }
        }
    }

    companion object {
        /** Opens a validated [url] in the system browser only as an explicit user fallback. */
        fun openInExternalBrowser(url: String): Boolean {
            if (!EmbedUrlBuilder.isSafeEmbedUrl(url)) return false
            return runCatching {
                if (!Desktop.isDesktopSupported()) return false
                val desktop = Desktop.getDesktop()
                if (!desktop.isSupported(Desktop.Action.BROWSE)) return false
                desktop.browse(URI(url))
                true
            }.getOrDefault(false)
        }
    }
}
