package com.kenjigames.ivids.player

import android.annotation.SuppressLint
import android.graphics.Color
import android.net.Uri
import android.os.Message
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import java.io.ByteArrayInputStream

/**
 * Renders an embedded VOD or trailer [url] inside a hardened Android [WebView].
 *
 * Enforces [EmbedUrlBuilder.isSafeEmbedUrl], blocks third-party ad hosts via [AdHostFilter] while
 * exempting the chosen embed server's origin host, suppresses popups, omits referrers, and simulates
 * center-screen clicks on Android TV after page load.
 */
class AndroidEmbedWebView(
    private val url: String,
    private val isTv: Boolean,
    private val onLoaded: () -> Unit = {},
    private val onBlockedOrError: () -> Unit = {}
) {
    /** Composes the hardened Android [WebView] surface and emits [onBlockedOrError] safely via [LaunchedEffect]. */
    @SuppressLint("SetJavaScriptEnabled")
    @Composable
    fun Content(modifier: Modifier = Modifier) {
        val safeUrl = remember(url) { url.takeIf(EmbedUrlBuilder::isSafeEmbedUrl) }
        LaunchedEffect(safeUrl) {
            if (safeUrl == null) onBlockedOrError()
        }
        if (safeUrl == null) return

        val originHost = remember(safeUrl) { Uri.parse(safeUrl).host?.lowercase() }
        val loadedTag = remember { arrayOf<String?>(null) }

        AndroidView(
            modifier = modifier.fillMaxSize(),
            factory = { context ->
                WebView(context).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    setBackgroundColor(Color.BLACK)
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        @Suppress("DEPRECATION")
                        databaseEnabled = true
                        allowFileAccess = false
                        allowContentAccess = false
                        @Suppress("DEPRECATION")
                        allowFileAccessFromFileURLs = false
                        @Suppress("DEPRECATION")
                        allowUniversalAccessFromFileURLs = false
                        mediaPlaybackRequiresUserGesture = false
                        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        javaScriptCanOpenWindowsAutomatically = false
                        setSupportMultipleWindows(true)
                        userAgentString = userAgentString
                            ?.replace("; wv", "")
                            ?.replace("Version/4.0 ", "")
                    }

                    webChromeClient = object : WebChromeClient() {
                        /** Suppresses popup windows opened by third-party embed pages. */
                        override fun onCreateWindow(
                            view: WebView?,
                            isDialog: Boolean,
                            isUserGesture: Boolean,
                            resultMsg: Message?
                        ): Boolean = false
                    }

                    webViewClient = object : WebViewClient() {
                        /** Blocks unsafe URL schemes and ad-network navigation redirects. */
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): Boolean {
                            val target = request?.url?.toString().orEmpty()
                            if (!EmbedUrlBuilder.isSafeEmbedUrl(target)) return true
                            val targetHost = request?.url?.host?.lowercase()
                            return AdHostFilter.isAdHost(targetHost, originHost)
                        }

                        /** Drops subresource requests targeting known ad hosts. */
                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): WebResourceResponse? {
                            val reqUri = request?.url ?: return null
                            val host = reqUri.host?.lowercase()
                            if (AdHostFilter.isAdHost(host, originHost)) {
                                return WebResourceResponse(
                                    "text/plain",
                                    "UTF-8",
                                    ByteArrayInputStream(ByteArray(0))
                                )
                            }
                            return super.shouldInterceptRequest(view, request)
                        }

                        /** Signals readiness and simulates center activation on Android TV. */
                        override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                            super.onPageFinished(view, finishedUrl)
                            onLoaded()
                            if (isTv && view != null) {
                                view.postDelayed({
                                    if (view.isAttachedToWindow && view.width > 0 && view.height > 0) {
                                        simulateCenterClick(view)
                                    }
                                }, 2500L)
                            }
                        }
                    }

                    if (isTv) {
                        setOnKeyListener { v, keyCode, event ->
                            if (event.action == KeyEvent.ACTION_UP &&
                                (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)
                            ) {
                                simulateCenterClick(v as WebView)
                                true
                            } else {
                                false
                            }
                        }
                    }

                    loadedTag[0] = safeUrl
                    loadUrl(safeUrl, NO_REFERRER_HEADERS)
                }
            },
            update = { webView ->
                if (loadedTag[0] != safeUrl) {
                    loadedTag[0] = safeUrl
                    webView.loadUrl(safeUrl, NO_REFERRER_HEADERS)
                }
            },
            onRelease = { webView ->
                webView.stopLoading()
                webView.loadUrl("about:blank")
                webView.destroy()
            }
        )
    }

    /** Dispatches a synthetic tap at the center of [webView] for D-pad TV embed playback. */
    private fun simulateCenterClick(webView: WebView) {
        val x = webView.width / 2f
        val y = webView.height / 2f
        val downTime = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0)
        val up = MotionEvent.obtain(downTime, downTime + 40L, MotionEvent.ACTION_UP, x, y, 0)
        webView.dispatchTouchEvent(down)
        webView.dispatchTouchEvent(up)
        down.recycle()
        up.recycle()
    }

    private companion object {
        val NO_REFERRER_HEADERS = mapOf("Referrer-Policy" to "no-referrer")
    }
}
