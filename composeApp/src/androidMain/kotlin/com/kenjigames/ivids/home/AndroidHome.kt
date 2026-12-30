package com.kenjigames.ivids.home

import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import com.kenjigames.ivids.data.AndroidLibrary
import com.kenjigames.ivids.data.AndroidSecurePreferenceStore
import com.kenjigames.ivids.data.HistoryEntry
import com.kenjigames.ivids.data.I18nCatalog
import com.kenjigames.ivids.data.Media
import com.kenjigames.ivids.data.Profile
import com.kenjigames.ivids.data.SettingsRepository
import com.kenjigames.ivids.home.settings.AppRelease
import com.kenjigames.ivids.home.settings.ReleaseAsset
import com.kenjigames.ivids.home.settings.SettingsController
import com.kenjigames.ivids.player.AndroidCatalogVodAuthority
import com.kenjigames.ivids.player.AndroidCatalogVodHandoff
import com.kenjigames.ivids.player.AndroidCatalogVodRequest
import com.kenjigames.ivids.player.AndroidPlayer
import com.kenjigames.ivids.player.Episode
import com.kenjigames.ivids.player.vod.VodMediaIdentity
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

/** Opens the shared catalog with native Settings, VOD playback, and YouTube trailer orchestration. */
class AndroidHome(
    private val activity: Activity,
    private val browser: WebView,
    private val library: AndroidLibrary,
    private val androidPlayer: AndroidPlayer? = null
) : CatalogNavigation {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val secureStore = AndroidSecurePreferenceStore(activity)
    private val settingsRepository = SettingsRepository(library.installationPort(), secureStore)
    private var screen: CatalogScreen? = null
    private var client: CatalogService? = null
    private var view: ComposeView? = null
    private var loading: Job? = null
    private var resume: JsonObject? = null
    private var settingsRevision: Long? = null
    private var activeOwnerId: String = Profile.GUEST_ID
    private var activeI18n: I18nCatalog? = null
    private var routeGeneration = 0L
    private var routeDispatch: Job? = null
    private val vodAuthority: AndroidCatalogVodAuthority = AndroidCatalogVodHandoff(browser)

    private fun invalidateRoute() {
        routeGeneration++
        routeDispatch?.cancel()
        routeDispatch = null
    }

    val isVisible get() = view != null

    /** Loads the bundled service configuration, encrypted profile settings, and native CatalogScreen. */
    fun show() {
        if (isVisible || loading?.isActive == true || activity.isFinishing || activity.isDestroyed) return
        invalidateRoute()
        val generation = routeGeneration
        browser.evaluateJavascript("window.Router?.catalogSettings()") { result ->
            if (generation != routeGeneration) return@evaluateJavascript
            if (result == null || result == "null" || isVisible || activity.isDestroyed || activity.isFinishing) return@evaluateJavascript
            loading = scope.launch {
                try {
                    val settings = Json.parseToJsonElement(result).jsonObject
                    settingsRevision = (settings["settingsRevision"] as? JsonPrimitive)?.longOrNull
                    val profile = CatalogProfileBridge.decode(settings)
                    val preferences = profile.preferences
                    val ownerId = withContext(Dispatchers.IO) {
                        runCatching { library.withStore { it.activeId() } }.getOrDefault(Profile.GUEST_ID)
                    }
                    activeOwnerId = ownerId
                    val globalSettings = withContext(Dispatchers.IO) { settingsRepository.loadGlobal() }
                    val language = globalSettings.language.ifBlank { preferences.language }
                    val (service, labels, fallbackLabels) = withContext(Dispatchers.IO) {
                        val fallback = asset("gui/lang/en.json")
                        val text = runCatching { asset("gui/lang/$language.json") }.getOrElse { fallback }
                        val svc = CatalogService(
                            asset("logic/api.js"), language,
                            preferences.includeAdult,
                            asset("logic/constants.js"), text, preferences.accent,
                            settings["rows"] as? JsonObject, includePlaybackExternalId = true
                        )
                        Triple(svc, text, fallback)
                    }
                    if (generation != routeGeneration) { service.close(); return@launch }
                    client = service
                    val ui = activity.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK
                    val isTv = ui == Configuration.UI_MODE_TYPE_TELEVISION
                    val layout = if (isTv) HomeLayout.Television else HomeLayout.Phone
                    val i18n = I18nCatalog(labels, fallbackLabels)
                    activeI18n = i18n
                    val installedVersion = runCatching {
                        activity.packageManager.getPackageInfo(activity.packageName, 0).versionName.orEmpty()
                    }.getOrDefault("v0.6.18")
                    val settingsController = SettingsController(
                        repository = settingsRepository,
                        initialCatalog = i18n,
                        platformLabel = if (isTv) "Android TV" else "Android",
                        installedVersion = installedVersion,
                        owner = ownerId,
                        catalogLoader = { code ->
                            val targetJson = runCatching { asset("gui/lang/$code.json") }.getOrElse { fallbackLabels }
                            I18nCatalog(targetJson, fallbackLabels).also { activeI18n = it }
                        }
                    )
                    val catalog = CatalogScreen(
                        service = service,
                        layout = layout,
                        navigation = this@AndroidHome,
                        labels = labels,
                        library = CatalogLibrary(System::currentTimeMillis, library::catalog),
                        profileInput = profile,
                        resume = resume,
                        settingsController = settingsController,
                        onOpenDownloadUrl = ::openUpdateDownload,
                        onPlayVod = ::playNativeVod,
                        onPlayTrailer = ::playNativeTrailer
                    )
                    resume = null
                    screen = catalog
                    val host = ComposeView(activity)
                    host.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
                    host.setContent {
                        Box(Modifier.fillMaxSize().systemBarsPadding()) { catalog.Content() }
                    }
                    view = host
                    browser.visibility = View.INVISIBLE
                    activity.addContentView(host, ViewGroup.LayoutParams(-1, -1))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    hide()
                }
            }
        }
    }

    /** Launches native in-process Kotlin VOD playback directly from [details] without bouncing to HTML. */
    private fun playNativeVod(details: CatalogDetails, season: Int?, episode: Int?) {
        val player = androidPlayer ?: run {
            dispatch("player", details.title, season, episode, null, details.imdbId)
            return
        }
        val mediaType = details.title.type
        if (mediaType !in listOf("movie", "tv")) return
        val s = if (mediaType == "tv") (season ?: 1) else 1
        val e = if (mediaType == "tv") (episode ?: 1) else 1
        val media = VodMediaIdentity(details.title.id, mediaType, details.imdbId.orEmpty(), s, e)
        val displayTitle = if (mediaType == "tv") "${details.title.title} - S$s E$e" else details.title.title

        scope.launch {
            val (snapshot, apiKey) = withContext(Dispatchers.IO) {
                settingsRepository.loadProfile(activeOwnerId) to settingsRepository.loadDebridApiKey(activeOwnerId)
            }
            val nextEp = if (mediaType == "tv") lookupNextEpisode(details, s, e) else null
            val entry = HistoryEntry(
                media = Media(
                    id = details.title.id,
                    mediaType = mediaType,
                    title = details.title.title,
                    name = details.title.title,
                    posterPath = details.poster.takeIf { it.isNotBlank() },
                    backdropPath = details.backdrop.takeIf { it.isNotBlank() },
                    overview = details.description.takeIf { it.isNotBlank() }
                ),
                timestamp = System.currentTimeMillis(),
                season = if (mediaType == "tv") s else null,
                episode = if (mediaType == "tv") e else null
            )
            player.openVod(
                media = media,
                title = displayTitle,
                settings = snapshot.settings,
                apiKey = apiKey,
                imdbId = details.imdbId.orEmpty(),
                next = nextEp,
                onWatchRecorded = { library.recordWatch(activeOwnerId, entry) },
                ownerId = activeOwnerId,
                i18n = activeI18n,
                nextEpisodeLookup = { if (mediaType == "tv") lookupNextEpisode(details, s, e) else null },
                onExit = { screen?.refreshLibrary() },
                onNextEpisode = { nextTarget -> playNativeVod(details, nextTarget.season, nextTarget.episode) }
            )
        }
    }

    /** Launches a YouTube trailer natively inside [AndroidPlayer] without delegating to `player.html`. */
    private fun playNativeTrailer(title: HomeTitle, ytKey: String) {
        val player = androidPlayer ?: run {
            leave("trailer", title, trailer = ytKey)
            return
        }
        val accentHex = runCatching { settingsRepository.loadProfile(activeOwnerId).settings.accentColor }
            .getOrDefault("#46d369")
        player.openTrailer(ytKey, title.title, accentHex, activeI18n)
    }

    /** Resolves the next episode or first episode of the next season using [CatalogService]. */
    private suspend fun lookupNextEpisode(details: CatalogDetails, season: Int, episode: Int): Episode? {
        val svc = client ?: return null
        return runCatching {
            val eps = svc.episodes(details.title, season)
            if (eps.any { it.number == episode + 1 }) return Episode(season, episode + 1)
            if (details.seasons.any { it == season + 1 }) return Episode(season + 1, 1)
            null
        }.getOrNull()
    }

    /** Opens a validated HTTPS GitHub release or APK download URL via Android's intent handler. */
    private fun openUpdateDownload(release: AppRelease, asset: ReleaseAsset?) {
        val url = asset?.downloadUrl ?: release.htmlUrl
        if (!url.startsWith("https://", ignoreCase = true)) return
        runCatching {
            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }
    }

    /** Reads one bundled file from the APK. */
    private fun asset(path: String) = activity.assets.open("main/$path").bufferedReader().use { it.readText() }

    /** Restores the underlying renderer and releases catalog requests. */
    fun hide() {
        invalidateRoute()
        loading?.cancel()
        view?.let { (it.parent as? ViewGroup)?.removeView(it) }
        view = null
        settingsRevision = null
        screen = null
        client?.close()
        client = null
        browser.visibility = View.VISIBLE
        browser.requestFocus()
    }

    /** Returns to the previous level of the current catalog. */
    fun back() = screen?.back()

    /** Commits the display preferences through the current secure settings owner. */
    override fun saveSettings(values: ProfilePreferences) {
        val revision = settingsRevision ?: return
        hide()
        browser.evaluateJavascript("window.Router.saveCatalogSettings(${CatalogProfileBridge.encode(values)},$revision)", null)
    }

    /** Opens the selected settings category directly inside Kotlin [SettingsScreen]. */
    override fun openSettings(target: CatalogSettingsTarget) {
        screen?.openSettingsTarget(target)
    }

    /** Forwards an explicit sign-out action to the same original-profile boundary as settings. */
    override fun signOut() {
        val revision = settingsRevision ?: return
        resume = screen?.returnState()
        hide()
        browser.evaluateJavascript("window.Router.signOutCatalog($revision)", null)
    }

    override fun play(details: CatalogDetails, season: Int?, episode: Int?) {
        if (androidPlayer != null) {
            playNativeVod(details, season, episode)
        } else {
            dispatch("player", details.title, season, episode, null, details.imdbId)
        }
    }

    /** Routes the chosen title or destination through Kotlin or the owning app shell. */
    override fun leave(route: String, title: HomeTitle?, season: Int?, episode: Int?, trailer: String?) {
        if (route == "trailer" && title != null && !trailer.isNullOrBlank() && androidPlayer != null) {
            playNativeTrailer(title, trailer)
            return
        }
        if (route == "settings" && screen != null) {
            screen?.openSettingsTarget(null)
            return
        }
        dispatch(route, title, season, episode, trailer, null)
    }

    private fun dispatch(route: String, title: HomeTitle?, season: Int?, episode: Int?, trailer: String?, imdbId: String?) {
        val revision = settingsRevision
        val vod = if (route == "player")
            AndroidCatalogVodRequest.create(revision, title, season, episode, imdbId) ?: return
        else null
        resume = if (route in setOf("player", "trailer", "login", "register", "account")) screen?.returnState() else null
        hide()
        val generation = routeGeneration
        val args = buildJsonObject {
            if (title != null) {
                put("id", title.id.toLong())
                put("type", if (trailer == null) title.type else "trailer")
                if (trailer != null) {
                    put("mediaType", title.type)
                    put("ytKey", trailer)
                }
                if (season != null) put("season", season)
                if (episode != null) put("episode", episode)
            }
        }
        routeDispatch = scope.launch {
            val changes = try { library.changes() }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { null }
            if (generation != routeGeneration || activity.isDestroyed || activity.isFinishing) return@launch
            if (vod != null) {
                vodAuthority.openCompatibility(vod, changes)
                return@launch
            }
            val apply = changes?.let { "window.ividsApplyLibrary?.(${JsonPrimitive(it)})" }.orEmpty()
            val destination = if (route == "trailer") "player" else if (route == "register") "login" else route
            if (route == "register") {
                browser.evaluateJavascript("$apply;window.Router.loadPage('login',{mode:'register'})", null)
                return@launch
            }
            val navigate = if (route == "back") "" else "window.Router.loadPage(${JsonPrimitive(destination)},$args)"
            browser.evaluateJavascript("$apply;$navigate", null)
        }
    }

    /** Persists a completed catalog search on the library worker. */
    override fun search(query: String) = library.recordSearch(query)

    /** Releases activity-owned resources. */
    fun close() {
        scope.cancel()
        hide()
    }
}
