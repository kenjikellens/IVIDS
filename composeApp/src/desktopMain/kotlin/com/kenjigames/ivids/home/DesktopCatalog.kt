package com.kenjigames.ivids.home

import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.input.key.*
import androidx.compose.ui.window.*
import com.kenjigames.ivids.livetv.GuideHost
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

class DesktopCatalog internal constructor(private val searchProof: NativeCatalogSearchProof? = null) : CatalogNavigation {
    private val host = GuideHost()
    private val parityCapture = DesktopParityCapture.forFixture()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private var screen by mutableStateOf<CatalogScreen?>(null)
    private var service: CatalogService? = null
    private var exit: (() -> Unit)? = null

    /** Reads the language and display preferences supplied by the active renderer. */
    private fun load(): CatalogScreen {
        val settings = Json.parseToJsonElement(System.getenv("IVIDS_CATALOG") ?: "{}").jsonObject
        val profile = CatalogProfileBridge.decode(settings)
        val preferences = profile.preferences
        val language = preferences.language
        val labels = resource("lang/$language.json") ?: resource("lang/en.json").orEmpty()
        val client = if (searchProof != null) CatalogService(searchProof.source, "", false, labels, preferences.accent)
        else CatalogService(checkNotNull(resource("api.js")), language,
            preferences.includeAdult,
            checkNotNull(resource("constants.js")), labels, preferences.accent,
            settings["rows"] as? JsonObject)
        service = client
        val library = CatalogLibrary(System::currentTimeMillis) { operation ->
            scope.async {
                val store = host.library.open()
                try { operation(store) } finally { store.close() }
            }.await()
        }
        return CatalogScreen(client, HomeLayout.Desktop, this, labels, library, profile, settings["resume"] as? JsonObject)
    }

    /** Reads a packaged resource from the application's own classpath. */
    private fun resource(path: String) = javaClass.getResourceAsStream("/$path")?.bufferedReader()?.use { it.readText() }

    /** Keeps searches in the same profile database as the live guide. */
    override fun search(query: String) {
        scope.launch {
            val store = host.library.open()
            try { store.recordSearch(query) } finally { store.close() }
        }
    }

    /** Hands the four validated preferences to the active Electron profile. */
    override fun saveSettings(values: ProfilePreferences) {
        host.result(buildJsonObject {
            put("route", "saveSettings")
            put("values", CatalogProfileBridge.encode(values))
        }.toString())
        exit?.invoke()
    }

    /** Uses the same supported settings target when a compact or native section needs the legacy editor. */
    override fun openSettings(target: CatalogSettingsTarget) {
        host.result(buildJsonObject {
            put("route", "settings")
            put("catalogTarget", target.id)
            screen?.returnState()?.let { put("resume", it) }
        }.toString())
        exit?.invoke()
    }

    /** Requests sign-out without transferring credentials or changing profiles directly. */
    override fun signOut() {
        host.result(buildJsonObject {
            put("route", "signout")
            screen?.returnState()?.let { put("resume", it) }
        }.toString())
        exit?.invoke()
    }

    /** Returns only an allowed route and catalog identifiers to the parent. */
    override fun leave(route: String, title: HomeTitle?, season: Int?, episode: Int?, trailer: String?) {
        host.result(buildJsonObject {
            put("route", route)
            if (route in setOf("player", "trailer", "login", "register", "account")) screen?.returnState()?.let { put("resume", it) }
            if (trailer != null) put("trailer", trailer)
            if (title != null) {
                put("id", title.id)
                put("type", title.type)
                put("season", season)
                put("episode", episode)
            }
        }.toString())
        exit?.invoke()
    }

    /** Owns the client and the catalog window for one native session. */
    @Composable
    fun open(app: ApplicationScope) {
        val bounds = host.bounds
        exit = app::exitApplication
        Window(onCloseRequest = app::exitApplication, title = "IVIDS",
            state = rememberWindowState(width = (bounds?.get(2) ?: 1280).dp, height = (bounds?.get(3) ?: 720).dp,
                position = if (bounds == null) WindowPosition.PlatformDefault else WindowPosition(bounds[0].dp, bounds[1].dp)),
            onPreviewKeyEvent = { event ->
                if (event.type == androidx.compose.ui.input.key.KeyEventType.KeyDown &&
                    event.key == androidx.compose.ui.input.key.Key.Escape) {
                    screen?.back()
                    true
                } else false
            }) {
            DisposableEffect(Unit) {
                onDispose {
                    service?.close()
                    (scope.coroutineContext.job as CompletableJob).complete()
                }
            }
            LaunchedEffect(Unit) {
                screen = withContext(Dispatchers.IO) { load() }
                host.ready()
            }
            screen?.let { catalogue ->
                val capture = parityCapture
                if (searchProof != null) searchProof.Content(window,catalogue,app::exitApplication) { catalogue.Content() }
                else if (capture == null) catalogue.Content()
                else capture.Content(catalogue.playlistEvidenceScreen()) { catalogue.Content() }
            }
        }
    }
}
