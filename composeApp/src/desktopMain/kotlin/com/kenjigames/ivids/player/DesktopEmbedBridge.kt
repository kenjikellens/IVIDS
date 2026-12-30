package com.kenjigames.ivids.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.awt.Desktop
import java.net.URI

/**
 * Desktop [EmbedPlayerPort] implementation that validates embed/trailer URLs and hands them off
 * to the host Chromium shell or opens them safely in the system browser.
 */
class DesktopEmbedBridge(
    private val onHostEmbed: ((url: String, serverId: String) -> Unit)? = null,
    private val onHostTrailer: ((url: String, ytKey: String) -> Unit)? = null,
    private val onHostClose: (() -> Unit)? = null,
    private val launchSystemBrowser: (URI) -> Boolean = ::openInDesktopBrowser
) : EmbedPlayerPort {
    var activeEmbedUrl by mutableStateOf<String?>(null)
        private set
    var activeServerId by mutableStateOf<String?>(null)
        private set
    var browserLaunched by mutableStateOf(false)
        private set

    /** Validates [url] and delegates embed playback to the Electron host or system browser. */
    override fun openEmbed(url: String, title: String, servers: List<WebServer>, activeServerId: String) {
        if (!EmbedUrlBuilder.isSafeEmbedUrl(url)) return
        activeEmbedUrl = url
        this.activeServerId = activeServerId
        val host = onHostEmbed
        if (host != null) {
            host(url, activeServerId)
            return
        }
        browserLaunched = runCatching { launchSystemBrowser(URI(url)) }.getOrDefault(false)
    }

    /** Validates [ytKey] and opens the YouTube trailer embed URL via host handoff or system browser. */
    override fun openTrailer(ytKey: String, title: String) {
        val url = EmbedUrlBuilder.buildTrailerUrl(ytKey) ?: return
        activeEmbedUrl = url
        activeServerId = null
        val host = onHostTrailer
        if (host != null) {
            host(url, ytKey)
            return
        }
        browserLaunched = runCatching { launchSystemBrowser(URI(url)) }.getOrDefault(false)
    }

    /** Clears active embed state and notifies any host listener. */
    override fun close() {
        activeEmbedUrl = null
        activeServerId = null
        browserLaunched = false
        onHostClose?.invoke()
    }

    companion object {
        /** Opens [uri] in the desktop environment's default Chromium/web browser when supported. */
        private fun openInDesktopBrowser(uri: URI): Boolean {
            if (!Desktop.isDesktopSupported()) return false
            val desktop = Desktop.getDesktop()
            if (!desktop.isSupported(Desktop.Action.BROWSE)) return false
            desktop.browse(uri)
            return true
        }
    }
}
