package com.kenjigames.ivids;

import android.content.Context;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.webkit.ConsoleMessage;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.WindowCompat;
import java.io.ByteArrayInputStream;
import java.util.UUID;

/**
 * MainActivity is the primary entry point for the IVIDS Android application.
 * Initializes the full-screen WebView, forwards hardware remote/Back events, and delegates
 * asset serving, ad filtering, and stream proxying to dedicated helper classes.
 */
@RequiresApi(Build.VERSION_CODES.LOLLIPOP)
public class MainActivity extends AppCompatActivity {

    private static final String TAG = "MainActivity";
    private WebView mWebView;
    private com.kenjigames.ivids.home.AndroidHome kotlinHome;
    private com.kenjigames.ivids.player.AndroidPlayer kotlinPlayer;
    private com.kenjigames.ivids.livetv.AndroidLiveGuide kotlinLive;
    private com.kenjigames.ivids.data.AndroidLibrary library;
    private UpdateManager mUpdateManager;

    /**
     * Simulates a physical touch click on the screen at the specified coordinates.
     * Primarily used to bypass browser autoplay restrictions on third-party embed iframes.
     *
     * @param x The X coordinate of the screen to click on.
     * @param y The Y coordinate of the screen to click on.
     */
    private void simulateClick(float x, float y) {
        try {
            long duration = android.os.SystemClock.uptimeMillis();
            android.view.MotionEvent downEvent = android.view.MotionEvent.obtain(duration, duration,
                    android.view.MotionEvent.ACTION_DOWN, x, y, 0);
            android.view.MotionEvent upEvent = android.view.MotionEvent.obtain(duration, duration + 100,
                    android.view.MotionEvent.ACTION_UP, x, y, 0);
            mWebView.dispatchTouchEvent(downEvent);
            mWebView.dispatchTouchEvent(upEvent);
            downEvent.recycle();
            upEvent.recycle();
        } catch (Exception e) {
            Log.e(TAG, "Failed to simulate click", e);
        }
    }

    /**
     * Intercepts hardware remote and keyboard events before WebView processing.
     * Forwards KEYCODE_BACK and KEYCODE_ESCAPE directly to SpatialNav.back() so TV remotes and iframes cannot swallow Back.
     *
     * @param event The KeyEvent dispatched to the Activity.
     * @return true if handled, otherwise delegates to superclass.
     */
    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        int keyCode = event.getKeyCode();
        if (BuildConfig.DEBUG && keyCode == android.view.KeyEvent.KEYCODE_F8) {
            if (event.getAction() == android.view.KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                if (kotlinHome.isVisible()) kotlinHome.hide();
                else if (kotlinLive.isVisible()) kotlinLive.hide();
                else if (kotlinPlayer.isVisible()) kotlinPlayer.exit();
                else mWebView.evaluateJavascript("window.Router?.currentPage", page -> {
                    if ("\"player\"".equals(page)) kotlinPlayer.show();
                    else if ("\"livetv\"".equals(page)) kotlinLive.show();
                    else if ("\"home\"".equals(page)) kotlinHome.show();
                });
            }
            return true;
        }
        if (keyCode == android.view.KeyEvent.KEYCODE_BACK || keyCode == android.view.KeyEvent.KEYCODE_ESCAPE) {
            if (event.getAction() == android.view.KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                triggerWebViewBack();
            }
            return true;
        }
        if (event.getAction() == android.view.KeyEvent.ACTION_DOWN) {
            if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER
                    || keyCode == android.view.KeyEvent.KEYCODE_ENTER) {
                String url = mWebView.getUrl();
                if (url != null && !LocalAssetHandler.isAppAssetUrl(url)) {
                    simulateClick(mWebView.getWidth() / 2f, mWebView.getHeight() / 2f);
                    return true;
                }
            }
        }
        return super.dispatchKeyEvent(event);
    }

    /**
     * Forwards hardware Back, Escape, and Android gesture back events directly to the WebView SpatialNav.back() handler.
     * Ensures TV remotes and embedded player iframes cannot swallow back navigation before JavaScript handles it.
     */
    private void triggerWebViewBack() {
        if (kotlinLive != null && kotlinLive.isVisible()) {
            kotlinLive.back();
            return;
        }
        if (kotlinPlayer != null && kotlinPlayer.isVisible()) {
            kotlinPlayer.back();
            return;
        }
        if (kotlinHome != null && kotlinHome.isVisible()) {
            kotlinHome.back();
            return;
        }
        if (mWebView != null) {
            mWebView.evaluateJavascript(
                    "if (window.SpatialNav && typeof window.SpatialNav.back === 'function') { window.SpatialNav.back(); }",
                    null
            );
        }
    }

    /**
     * Custom WebViewClient coordinating bundled asset delivery, /proxy stream requests, and known ad host blocking.
     */
    private static class AdBlockingWebViewClient extends WebViewClient {
        private final LocalAssetHandler mAssetHandler;
        private volatile String mCurrentMainFrameUrl = LocalAssetHandler.APP_ASSET_BASE_URL + "main/gui/index.html";

        /**
         * Initializes the WebViewClient with a LocalAssetHandler bound to application context.
         *
         * @param context Activity or application context.
         */
        AdBlockingWebViewClient(Context context) {
            this.mAssetHandler = new LocalAssetHandler(context);
        }

        /**
         * Intercepts bundled asset requests over appassets/file URLs, /proxy stream requests, and known ad hosts.
         *
         * @param view The WebView requesting the resource.
         * @param request The WebResourceRequest containing URL, method, and headers.
         * @return A WebResourceResponse when handled/blocked, or null to let WebView proceed normally.
         */
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, String url) {
            if (!LocalAssetHandler.isAppAssetUrl(url)) {
                Log.w(TAG, "Blocked untrusted top-level WebView navigation");
                return true;
            }
            return false;
        }

        @RequiresApi(Build.VERSION_CODES.N)
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            Uri url = request != null ? request.getUrl() : null;
            String urlStr = url != null ? url.toString() : "";
            if (request != null && request.isForMainFrame() && !LocalAssetHandler.isAppAssetUrl(urlStr)) {
                Log.w(TAG, "Blocked untrusted main-frame navigation");
                return true;
            }
            if (request != null && !request.isForMainFrame() && LocalAssetHandler.isAppAssetUrl(urlStr)) return true;
            return false;
        }

        /** Routes authorized guide responses through the shared parser on the WebView worker. */
        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            Uri url = request.getUrl();
            if (LocalAssetHandler.isAssetRequest(url)) {
                return mAssetHandler.handleAssetRequest(url);
            }
            if (AndroidStreamProxy.isProxyRequest(url)) {
                if (!AndroidStreamProxy.isLocalAppProxyCaller(request, mCurrentMainFrameUrl)) {
                    return LocalAssetHandler.buildErrorResponse(403, "Forbidden", AndroidStreamProxy.createCorsHeaders());
                }
                if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
                    return new WebResourceResponse("text/plain", "UTF-8", 200, "OK",
                            AndroidStreamProxy.createCorsHeaders(), new ByteArrayInputStream(new byte[0]));
                }
                WebResourceResponse response = AndroidStreamProxy.handleRequest(request);
                if ("1".equals(url.getQueryParameter("guide")) && "1".equals(url.getQueryParameter("raw"))
                        && response != null && response.getStatusCode() == 200) {
                    try {
                        byte[] rows = new com.kenjigames.ivids.livetv.AndroidPlaylist().parse(response.getData());
                        java.util.Map<String, String> headers = AndroidStreamProxy.createCorsHeaders();
                        headers.put("Content-Length", Integer.toString(rows.length));
                        headers.put("Cache-Control", "no-store");
                        return new WebResourceResponse("application/json", "UTF-8", 200, "OK",
                                headers, new ByteArrayInputStream(rows));
                    } catch (Exception failure) {
                        return LocalAssetHandler.buildErrorResponse(502, "Invalid Playlist", AndroidStreamProxy.createCorsHeaders());
                    }
                }
                return response;
            }
            if (url != null && AdHostFilter.isAdHost(url.getHost())) {
                Log.d(TAG, "Blocking ad request: " + url);
                return new WebResourceResponse("text/plain", "UTF-8", new ByteArrayInputStream(new byte[0]));
            }
            return super.shouldInterceptRequest(view, request);
        }

        @Override
        public void onPageStarted(WebView view, String url, Bitmap favicon) {
            super.onPageStarted(view, url, favicon);
            mCurrentMainFrameUrl = url != null ? url : "";
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            super.onPageFinished(view, url);
            mCurrentMainFrameUrl = url != null ? url : "";
            if (url != null && (url.contains("vidsrc") || url.contains("vidlink") || url.contains("videasy") || url.contains("embed"))) {
                view.postDelayed(() -> {
                    if (view.getContext() instanceof MainActivity) {
                        MainActivity activity = (MainActivity) view.getContext();
                        if (!activity.isFinishing() && !activity.isDestroyed()) {
                            activity.simulateClick(view.getWidth() / 2f, view.getHeight() / 2f);
                        }
                    }
                }, 2500);
            }
        }

        @RequiresApi(Build.VERSION_CODES.M)
        @Override
        public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
            super.onReceivedError(view, request, error);
            if (request.isForMainFrame()) {
                Log.e(TAG, "Error loading page: " + error.getDescription());
            }
        }

        @Override
        public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse errorResponse) {
            super.onReceivedHttpError(view, request, errorResponse);
            if (request.isForMainFrame()) {
                Log.e(TAG, "HTTP error " + errorResponse.getStatusCode() + " while loading application");
            }
        }
    }

    /**
     * Initializes the WebView, edge-to-edge window insets, JS bridges, Back dispatcher, and local SPA entry URL.
     *
     * @param savedInstanceState Previously frozen activity state, if any.
     */
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        mWebView = new WebView(this);
        kotlinPlayer = new com.kenjigames.ivids.player.AndroidPlayer(this, mWebView);
        library = new com.kenjigames.ivids.data.AndroidLibrary(getApplicationContext());
        kotlinHome = new com.kenjigames.ivids.home.AndroidHome(this, mWebView, library, kotlinPlayer);
        kotlinLive = new com.kenjigames.ivids.livetv.AndroidLiveGuide(this, mWebView, library, () -> {
            runOnUiThread(kotlinHome::openSettingsFromLive);
            return kotlin.Unit.INSTANCE;
        });
        setContentView(mWebView);

        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);

        WebSettings webSettings = mWebView.getSettings();
        webSettings.setJavaScriptEnabled(true);
        webSettings.setDomStorageEnabled(true);
        webSettings.setAllowFileAccess(false);
        webSettings.setAllowContentAccess(false);
        webSettings.setAllowFileAccessFromFileURLs(false);
        webSettings.setAllowUniversalAccessFromFileURLs(false);
        webSettings.setDatabaseEnabled(true);
        webSettings.setCacheMode(WebSettings.LOAD_DEFAULT);
        webSettings.setMediaPlaybackRequiresUserGesture(false);
        webSettings.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        String defaultUa = webSettings.getUserAgentString();
        if (defaultUa != null) {
            webSettings.setUserAgentString(defaultUa.replace("; wv", "").replace("Version/4.0 ", ""));
        }

        webSettings.setJavaScriptCanOpenWindowsAutomatically(false);
        webSettings.setSupportMultipleWindows(false);

        mWebView.setWebViewClient(new AdBlockingWebViewClient(this));

        mUpdateManager = new UpdateManager(this, mWebView);
        String bridgeCapability = UUID.randomUUID().toString() + UUID.randomUUID().toString();
        String proxyCapability = UUID.randomUUID().toString() + UUID.randomUUID().toString();
        AndroidStreamProxy.setSessionCapability(proxyCapability);
        mWebView.addJavascriptInterface(new TrustedNativeBridge(bridgeCapability, new SettingsBridge(this), mUpdateManager,
                () -> runOnUiThread(kotlinLive::show),
                () -> runOnUiThread(kotlinLive::leave),
                () -> runOnUiThread(kotlinHome::show),
                () -> runOnUiThread(kotlinPlayer::show),
                () -> runOnUiThread(this::importLibrary)), "IVIDSNativeBridge");

        mWebView.setWebChromeClient(new android.webkit.WebChromeClient() {
            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture,
                    android.os.Message resultMsg) {
                return false;
            }

            @Override
            public boolean onConsoleMessage(ConsoleMessage consoleMessage) {
                if (BuildConfig.DEBUG) {
                    Log.d("WebView", consoleMessage.message() + " -- From line "
                            + consoleMessage.lineNumber() + " of "
                            + consoleMessage.sourceId());
                }
                return true;
            }
        });

        getOnBackPressedDispatcher().addCallback(this, new androidx.activity.OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                triggerWebViewBack();
            }
        });

        mWebView.loadUrl(LocalAssetHandler.APP_ASSET_BASE_URL + "main/gui/index.html?nativeBridge=" + bridgeCapability + "&nativeProxy=" + proxyCapability);
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        Log.d("MainActivity", "Configuration changed (orientation/size update)");
    }

    /**
     * Pauses the WebView rendering and timers when the activity enters the background to save CPU and battery.
     */
    @Override
    protected void onPause() {
        if (kotlinLive != null) kotlinLive.pause();
        if (kotlinPlayer != null) kotlinPlayer.pause();
        if (mWebView != null) {
            mWebView.onPause();
        }
        super.onPause();
    }

    /**
     * Resumes WebView rendering and notifies the web application lifecycle hook when returning to foreground.
     */
    @Override
    protected void onResume() {
        super.onResume();
        if (kotlinPlayer != null) kotlinPlayer.resume();
        if (kotlinLive != null) kotlinLive.resume();
        if (mWebView != null) {
            mWebView.onResume();
            mWebView.evaluateJavascript(
                    "if(typeof window.onAppResume === 'function') window.onAppResume();",
                    null
            );
        }
    }

    /** Reads the library only from the bundled top-level application after restoring the session. */
    private void importLibrary() {
        if (isFinishing() || isDestroyed() || !LocalAssetHandler.isAppAssetUrl(mWebView.getUrl())) return;
        mWebView.evaluateJavascript("window.ividsLibrarySnapshot?.()", library::importSnapshot);
    }

    /** Releases database, update and browser resources owned by this activity. */
    @Override
    protected void onDestroy() {
        if (kotlinLive != null) kotlinLive.close();
        if (kotlinHome != null) kotlinHome.close();
        if (library != null) library.close();
        if (kotlinPlayer != null) kotlinPlayer.close();
        if (mUpdateManager != null) {
            mUpdateManager.shutdown();
        }
        if (mWebView != null) {
            if (mWebView.getParent() instanceof android.view.ViewGroup) {
                ((android.view.ViewGroup) mWebView.getParent()).removeView(mWebView);
            }
            mWebView.stopLoading();
            mWebView.setWebChromeClient(null);
            mWebView.setWebViewClient(new WebViewClient());
            mWebView.removeAllViews();
            mWebView.destroy();
            mWebView = null;
        }
        super.onDestroy();
    }
}
