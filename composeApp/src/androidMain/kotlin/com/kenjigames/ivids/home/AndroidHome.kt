package com.kenjigames.ivids.home

import android.app.Activity
import android.content.res.Configuration
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import com.kenjigames.ivids.data.AndroidLibrary
import com.kenjigames.ivids.player.AndroidCatalogVodAuthority
import com.kenjigames.ivids.player.AndroidCatalogVodHandoff
import com.kenjigames.ivids.player.AndroidCatalogVodRequest
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

/** Opens the shared catalog with the current profile's display preferences. */
class AndroidHome(private val activity: Activity, private val browser: WebView,
                  private val library: AndroidLibrary) : CatalogNavigation {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var screen: CatalogScreen? = null
    private var client: CatalogService? = null
    private var view: ComposeView? = null
    private var loading: Job? = null
    private var resume: JsonObject? = null
    private var settingsRevision: Long? = null
    private var routeGeneration = 0L
    private var routeDispatch: Job? = null
    private val vodAuthority: AndroidCatalogVodAuthority = AndroidCatalogVodHandoff(browser)

    private fun invalidateRoute() {
        routeGeneration++
        routeDispatch?.cancel()
        routeDispatch = null
    }
    val isVisible get() = view != null

    /** Loads the bundled service configuration only when the trusted route is active. */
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
                    val language = preferences.language
                    val (service, labels) = withContext(Dispatchers.IO) {
                        val text = runCatching { asset("gui/lang/$language.json") }.getOrElse { asset("gui/lang/en.json") }
                        CatalogService(asset("logic/api.js"), language,
                            preferences.includeAdult,
                            asset("logic/constants.js"), text, preferences.accent,
                            settings["rows"] as? JsonObject, includePlaybackExternalId = true) to text
                    }
                    if (generation != routeGeneration) { service.close(); return@launch }
                    client = service
                    val ui = activity.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK
                    val layout = if (ui == Configuration.UI_MODE_TYPE_TELEVISION) HomeLayout.Television else HomeLayout.Phone
                    val catalog = CatalogScreen(service, layout, this@AndroidHome, labels,
                        CatalogLibrary(System::currentTimeMillis, library::catalog), profile, resume)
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

    /** Returns to the full existing settings screen at its selected section. */
    override fun openSettings(target: CatalogSettingsTarget) {
        resume = screen?.returnState()
        hide()
        browser.evaluateJavascript("window.Router.loadPage('settings',{catalogTarget:${JsonPrimitive(target.id)}})", null)
    }

    /** Forwards an explicit sign-out action to the same original-profile boundary as settings. */
    override fun signOut() {
        val revision = settingsRevision ?: return
        resume = screen?.returnState()
        hide()
        browser.evaluateJavascript("window.Router.signOutCatalog($revision)", null)
    }

    override fun play(details: CatalogDetails, season: Int?, episode: Int?) =
        dispatch("player", details.title, season, episode, null, details.imdbId)

    /** Routes the chosen title or destination through the existing app. */
    override fun leave(route: String, title: HomeTitle?, season: Int?, episode: Int?, trailer: String?) =
        dispatch(route, title, season, episode, trailer, null)

    private fun dispatch(route: String, title: HomeTitle?, season: Int?, episode: Int?, trailer: String?, imdbId: String?) {
        val revision = settingsRevision
        // Native discovery may only start from an owner-bound provider grant. None is presently issued
        // by the protected app authority; a configured URL/key alone is not authorization.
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
