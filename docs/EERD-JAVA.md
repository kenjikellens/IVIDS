# IVIDS: generated Android Java host inventory

Parsed with the JDK AST by `:composeApp:generateSourceEerd`. Lists declared types, fields, methods and declared supertypes. Does not infer Java/Kotlin or runtime relationships, and never prints initializers.

[Kotlin inventory](EERD-GENERATED.md) · [JavaScript inventory](EERD-JAVASCRIPT.md) · [Logical EERD](EERD.md)

## `com.kenjigames.ivids.AdHostFilter`

[CLASS](../app/src/main/java/com/kenjigames/ivids/AdHostFilter.java)

- field `AD_HOSTS` · `Set<String>`
- operation `AdHostFilter()` · `constructor`
- operation `isAdHost(host: String)` · `boolean`

## `com.kenjigames.ivids.AndroidStreamProxy`

[CLASS](../app/src/main/java/com/kenjigames/ivids/AndroidStreamProxy.java)

- field `CHROME_UA` · `String`
- field `VLC_UA` · `String`
- field `DEAD_HOST_TTL_MS` · `long`
- field `MAX_HOST_CACHE_ENTRIES` · `int`
- field `MAX_MANIFEST_BYTES` · `int`
- field `DEAD_HOST_CACHE` · `ConcurrentHashMap<String, Long>`
- field `sessionCapability` · `String`
- field `ALLOWED_LAN_HOSTS` · `Set<String>`
- field `ACTIVE_SESSIONS` · `Map<String, Set<Call>>`
- field `CANCELLED_SESSIONS` · `LinkedHashMap<String, Boolean>`
- field `HTTP_CLIENT` · `OkHttpClient`
- operation `AndroidStreamProxy()` · `constructor`
- operation `setSessionCapability(capability: String)` · `void`
- operation `cancelStreamSession(streamSession: String)` · `void`
- operation `trackCall(streamSession: String, call: Call)` · `void`
- operation `untrackCall(streamSession: String, call: Call)` · `void`
- operation `openUpstream(request: Request, streamSession: String, remaining: int)` · `UpstreamResponse`
- operation `setLanProviderHosts(hosts: org.json.JSONArray)` · `void`
- operation `isProxyRequest(url: Uri)` · `boolean`
- operation `createCorsHeaders()` · `Map<String, String>`
- operation `isLocalAppProxyCaller(request: WebResourceRequest, mainFrameUrl: String)` · `boolean`
- operation `isSafeProxyUrl(rawUrl: String)` · `boolean`
- operation `resolveVettedAddresses(hostname: String)` · `List<InetAddress>`
- operation `isSafeIpAddress(addr: InetAddress)` · `boolean`
- operation `isSafeIpv4Bytes(b0: int, b1: int)` · `boolean`
- operation `isDeadHost(hostLower: String)` · `boolean`
- operation `markDeadHost(hostLower: String)` · `void`
- operation `extractHostLower(rawUrl: String)` · `String`
- operation `handleRequest(request: WebResourceRequest)` · `WebResourceResponse`
- operation `buildProxyWebResponse(conn: UpstreamResponse, targetUrl: String, lowerUrl: String, statusCode: int, winningUa: String, winningRef: String, winningOrig: String, rawMode: boolean, corsHeaders: Map<String, String>)` · `WebResourceResponse`
- operation `rewriteM3u8Manifest(conn: UpstreamResponse, rawStream: InputStream, targetUrl: String, winningRef: String, winningOrig: String, winningUa: String)` · `byte[]`
- operation `extractIncomingHeader(request: WebResourceRequest, headerName: String)` · `String`
- operation `extractOrigin(rawUrl: String)` · `String`

## `com.kenjigames.ivids.AndroidStreamProxy.UpstreamResponse`

[CLASS](../app/src/main/java/com/kenjigames/ivids/AndroidStreamProxy.java)

- field `call` · `Call`
- field `response` · `Response`
- field `streamSession` · `String`
- operation `UpstreamResponse(call: Call, response: Response, streamSession: String)` · `constructor`
- operation `getResponseCode()` · `int`
- operation `getHeaderField(name: String)` · `String`
- operation `getContentType()` · `String`
- operation `getContentEncoding()` · `String`
- operation `getInputStream()` · `InputStream`
- operation `disconnect()` · `void`

## `com.kenjigames.ivids.LocalAssetHandler`

[CLASS](../app/src/main/java/com/kenjigames/ivids/LocalAssetHandler.java)

- field `APP_ASSET_HOST` · `String`
- field `APP_ASSET_BASE_URL` · `String`
- field `mAppContext` · `Context`
- operation `LocalAssetHandler(context: Context)` · `constructor`
- operation `isAppAssetUrl(url: String)` · `boolean`
- operation `isAssetRequest(uri: Uri)` · `boolean`
- operation `handleAssetRequest(assetUri: Uri)` · `WebResourceResponse`
- operation `buildErrorResponse(statusCode: int, reasonPhrase: String, headers: Map<String, String>)` · `WebResourceResponse`
- operation `getAssetMimeType(assetPath: String)` · `String`
- operation `isTextMimeType(mimeType: String)` · `boolean`

## `com.kenjigames.ivids.MainActivity`

[CLASS](../app/src/main/java/com/kenjigames/ivids/MainActivity.java)

- extends `AppCompatActivity`
- field `TAG` · `String`
- field `mWebView` · `WebView`
- field `kotlinHome` · `com.kenjigames.ivids.home.AndroidHome`
- field `kotlinPlayer` · `com.kenjigames.ivids.player.AndroidPlayer`
- field `kotlinLive` · `com.kenjigames.ivids.livetv.AndroidLiveGuide`
- field `library` · `com.kenjigames.ivids.data.AndroidLibrary`
- field `mUpdateManager` · `UpdateManager`
- operation `simulateClick(x: float, y: float)` · `void`
- operation `dispatchKeyEvent(event: android.view.KeyEvent)` · `boolean`
- operation `triggerWebViewBack()` · `void`
- operation `onCreate(savedInstanceState: Bundle)` · `void`
- operation `onConfigurationChanged(newConfig: android.content.res.Configuration)` · `void`
- operation `onPause()` · `void`
- operation `onResume()` · `void`
- operation `importLibrary()` · `void`
- operation `onDestroy()` · `void`

## `com.kenjigames.ivids.MainActivity.AdBlockingWebViewClient`

[CLASS](../app/src/main/java/com/kenjigames/ivids/MainActivity.java)

- extends `WebViewClient`
- field `mAssetHandler` · `LocalAssetHandler`
- field `mCurrentMainFrameUrl` · `String`
- operation `AdBlockingWebViewClient(context: Context)` · `constructor`
- operation `shouldOverrideUrlLoading(view: WebView, url: String)` · `boolean`
- operation `shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest)` · `boolean`
- operation `shouldInterceptRequest(view: WebView, request: WebResourceRequest)` · `WebResourceResponse`
- operation `onPageStarted(view: WebView, url: String, favicon: Bitmap)` · `void`
- operation `onPageFinished(view: WebView, url: String)` · `void`
- operation `onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError)` · `void`
- operation `onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse)` · `void`

## `com.kenjigames.ivids.SettingsBridge`

[CLASS](../app/src/main/java/com/kenjigames/ivids/SettingsBridge.java)

- field `TAG` · `String`
- field `PREFS_NAME` · `String`
- field `KEY_ALIAS` · `String`
- field `ENCRYPTED_PREFIX` · `String`
- field `mContext` · `Context`
- field `mPrefs` · `SharedPreferences`
- field `cachedKey` · `SecretKey`
- operation `SettingsBridge(context: Context)` · `constructor`
- operation `getString(key: String)` · `String`
- operation `setString(key: String, value: String)` · `boolean`
- operation `storageKey()` · `SecretKey`
- operation `encodePreference(value: String)` · `String`
- operation `decodePreference(stored: String)` · `String`
- operation `isSyncJournalKey(key: String)` · `boolean`
- operation `readProtectedSyncJournal(owner: String)` · `String`
- operation `writeProtectedSyncJournal(owner: String, value: String)` · `boolean`
- operation `remove(key: String)` · `void`
- operation `getAll()` · `String`
- operation `isTV()` · `boolean`

## `com.kenjigames.ivids.TrustedNativeBridge`

[CLASS](../app/src/main/java/com/kenjigames/ivids/TrustedNativeBridge.java)

- field `capability` · `String`
- field `settings` · `SettingsBridge`
- field `updates` · `UpdateManager`
- field `openGuide` · `Runnable`
- field `closeGuide` · `Runnable`
- field `libraryReady` · `Runnable`
- field `openCatalog` · `Runnable`
- field `openPlayer` · `Runnable`
- operation `TrustedNativeBridge(capability: String, settings: SettingsBridge, updates: UpdateManager, openGuide: Runnable, closeGuide: Runnable, openCatalog: Runnable, openPlayer: Runnable, libraryReady: Runnable)` · `constructor`
- operation `invoke(suppliedCapability: String, operation: String, arguments: String)` · `String`

## `com.kenjigames.ivids.UpdateManager`

[CLASS](../app/src/main/java/com/kenjigames/ivids/UpdateManager.java)

- field `TAG` · `String`
- field `GITHUB_API_URL` · `String`
- field `REPO_APK_URL` · `String`
- field `VERSION_MARKER_FILE` · `String`
- field `mActivity` · `Activity`
- field `mWebView` · `WebView`
- field `mExecutor` · `ExecutorService`
- field `mDownloadUrl` · `String`
- field `mLatestVersion` · `String`
- operation `UpdateManager(activity: Activity, webView: WebView)` · `constructor`
- operation `checkForUpdates()` · `void`
- operation `isNewerVersion(current: String, latest: String)` · `boolean`
- operation `getCurrentVersion()` · `String`
- operation `getUpdateDirectory()` · `File`
- operation `installExistingApk()` · `boolean`
- operation `clearCachedApk()` · `boolean`
- operation `saveVersionMarker(version: String)` · `void`
- operation `getVersionMarker()` · `String`
- operation `installExistingApkForVersion(targetVersion: String)` · `boolean`
- operation `downloadFromRepo()` · `void`
- operation `isAllowedUpdateUrl(rawUrl: String)` · `boolean`
- operation `sanitizeVersionString(version: String)` · `String`
- operation `escapeJsString(value: String)` · `String`
- operation `downloadAndInstallForUrl(url: String)` · `void`
- operation `downloadAndInstallForUrlAndVersion(url: String, version: String)` · `void`
- operation `downloadAndInstall()` · `void`
- operation `verifyApkSigningCertificate(apkFile: File)` · `boolean`
- operation `extractSignatures(packageInfo: PackageInfo)` · `Signature[]`
- operation `installApk(apkFile: File)` · `void`
- operation `isNetworkAvailable()` · `boolean`
- operation `exitApp()` · `void`
- operation `shutdown()` · `void`
- operation `runJsOnUiThread(script: String)` · `void`
- operation `notifyWebFoundUpdate(version: String, release: JSONObject, downloadUrl: String)` · `void`
- operation `notifyWebNoUpdateFound()` · `void`
- operation `notifyWebUpdateStatus(statusKey: String)` · `void`
- operation `notifyWebUpdateError()` · `void`
- operation `notifyWebUpdateError(reason: String)` · `void`

