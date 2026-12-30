package com.kenjigames.ivids.home

import androidx.compose.runtime.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import com.kenjigames.ivids.data.DesktopSecurePreferenceStore
import com.kenjigames.ivids.data.HistoryEntry
import com.kenjigames.ivids.data.I18nCatalog
import com.kenjigames.ivids.data.Media
import com.kenjigames.ivids.data.Profile
import com.kenjigames.ivids.data.ProfileSettings
import com.kenjigames.ivids.data.SettingsRepository
import com.kenjigames.ivids.home.settings.AppRelease
import com.kenjigames.ivids.home.settings.ReleaseAsset
import com.kenjigames.ivids.home.settings.SettingsController
import com.kenjigames.ivids.livetv.GuideHost
import com.kenjigames.ivids.player.DesktopEmbedBridge
import com.kenjigames.ivids.player.DesktopVodScreen
import com.kenjigames.ivids.player.Episode
import com.kenjigames.ivids.player.vod.VodMediaIdentity
import java.awt.Desktop
import java.net.URI
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

private data class ActiveDesktopVod(
    val details: CatalogDetails,
    val media: VodMediaIdentity,
    val title: String,
    val settings: ProfileSettings,
    val apiKey: String,
    val next: Episode?,
    val ownerId: String
)

/** Hosts the native Desktop catalog, full Settings, and in-process VOD playback inside one window. */
class DesktopCatalog internal constructor(private val searchProof: NativeCatalogSearchProof? = null) : CatalogNavigation {
    private val host = GuideHost()
    private val parityCapture = DesktopParityCapture.forFixture()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val secureStore = DesktopSecurePreferenceStore(host.library.storageDirectory)
    private val settingsRepository = SettingsRepository({ host.library.open() }, secureStore)
    private var screen by mutableStateOf<CatalogScreen?>(null)
    private var activeVod by mutableStateOf<ActiveDesktopVod?>(null)
    private var service: CatalogService? = null
    private var i18nCatalog by mutableStateOf<I18nCatalog?>(null)
    private var activeOwnerId by mutableStateOf(Profile.GUEST_ID)
    private var exit: (() -> Unit)? = null

    /** Reads the language, display preferences, and encrypted profile configuration for this session. */
    private fun load(): CatalogScreen {
        val settings = Json.parseToJsonElement(System.getenv("IVIDS_CATALOG") ?: "{}").jsonObject
        val profile = CatalogProfileBridge.decode(settings)
        val preferences = profile.preferences
        val global = settingsRepository.loadGlobal()
        val language = global.language.ifBlank { preferences.language }
        val fallbackLabels = resource("lang/en.json").orEmpty()
        val labels = resource("lang/$language.json") ?: fallbackLabels
        val catalogI18n = I18nCatalog(labels, fallbackLabels)
        i18nCatalog = catalogI18n

        val ownerId = runCatching {
            val store = host.library.open()
            try { store.activeId() } finally { store.close() }
        }.getOrDefault(Profile.GUEST_ID)
        activeOwnerId = ownerId

        val client = if (searchProof != null) CatalogService(searchProof.source, "", false, labels, preferences.accent)
        else CatalogService(
            apiModule = checkNotNull(resource("api.js")),
            language = language,
            includeAdult = preferences.includeAdult,
            constantsModule = checkNotNull(resource("constants.js")),
            labels = labels,
            accent = preferences.accent,
            pages = settings["rows"] as? JsonObject,
            includePlaybackExternalId = true
        )
        service = client
        val library = CatalogLibrary(System::currentTimeMillis) { operation ->
            scope.async {
                val store = host.library.open()
                try { operation(store) } finally { store.close() }
            }.await()
        }
        val version = javaClass.`package`?.implementationVersion?.takeIf { it.isNotBlank() } ?: "v0.6.18"
        val settingsController = SettingsController(
            repository = settingsRepository,
            initialCatalog = catalogI18n,
            platformLabel = "Windows",
            installedVersion = version,
            owner = ownerId,
            catalogLoader = { code ->
                val text = resource("lang/$code.json") ?: fallbackLabels
                I18nCatalog(text, fallbackLabels).also { i18nCatalog = it }
            }
        )
        return CatalogScreen(
            service = client,
            layout = HomeLayout.Desktop,
            navigation = this,
            labels = labels,
            library = library,
            profileInput = profile,
            resume = settings["resume"] as? JsonObject,
            settingsController = settingsController,
            onOpenDownloadUrl = ::openExternalDownload,
            onPlayVod = ::startNativeVod,
            onPlayTrailer = ::startNativeTrailer
        )
    }

    /** Reads a packaged resource from the application's own classpath. */
    private fun resource(path: String) = javaClass.getResourceAsStream("/$path")?.bufferedReader()?.use { it.readText() }

    /** Launches native in-process Kotlin VOD playback inside the active catalog window. */
    private fun startNativeVod(details: CatalogDetails, season: Int?, episode: Int?) {
        val mediaType = details.title.type
        if (mediaType !in listOf("movie", "tv")) return
        val s = if (mediaType == "tv") (season ?: 1) else 1
        val e = if (mediaType == "tv") (episode ?: 1) else 1
        val media = VodMediaIdentity(details.title.id, mediaType, details.imdbId.orEmpty(), s, e)
        val displayTitle = if (mediaType == "tv") "${details.title.title} - S$s E$e" else details.title.title
        scope.launch {
            val snapshot = settingsRepository.loadProfile(activeOwnerId)
            val apiKey = settingsRepository.loadDebridApiKey(activeOwnerId)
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
            runCatching {
                val store = host.library.open()
                try { store.recordWatch(activeOwnerId, entry) } finally { store.close() }
            }
            withContext(Dispatchers.Main) {
                activeVod = ActiveDesktopVod(
                    details = details,
                    media = media,
                    title = displayTitle,
                    settings = snapshot.settings,
                    apiKey = apiKey,
                    next = nextEp,
                    ownerId = activeOwnerId
                )
            }
        }
    }

    /** Opens a validated YouTube trailer via [DesktopEmbedBridge]. */
    private fun startNativeTrailer(title: HomeTitle, ytKey: String) {
        DesktopEmbedBridge().openTrailer(ytKey, title.title)
    }

    /** Resolves the next episode or first episode of the next season using [CatalogService]. */
    private suspend fun lookupNextEpisode(details: CatalogDetails, season: Int, episode: Int): Episode? {
        val svc = service ?: return null
        return runCatching {
            val eps = svc.episodes(details.title, season)
            if (eps.any { it.number == episode + 1 }) return Episode(season, episode + 1)
            if (details.seasons.any { it == season + 1 }) return Episode(season + 1, 1)
            null
        }.getOrNull()
    }

    /** Opens a validated HTTPS release or binary download URL in the user's desktop browser. */
    private fun openExternalDownload(release: AppRelease, asset: ReleaseAsset?) {
        val url = asset?.downloadUrl ?: release.htmlUrl
        if (!url.startsWith("https://", ignoreCase = true)) return
        runCatching {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI(url))
            }
        }
    }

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

    /** Opens the requested settings category directly inside Kotlin [SettingsScreen]. */
    override fun openSettings(target: CatalogSettingsTarget) {
        screen?.openSettingsTarget(target)
    }

    /** Requests sign-out without transferring credentials or changing profiles directly. */
    override fun signOut() {
        host.result(buildJsonObject {
            put("route", "signout")
            screen?.returnState()?.let { put("resume", it) }
        }.toString())
        exit?.invoke()
    }

    override fun play(details: CatalogDetails, season: Int?, episode: Int?) {
        if (searchProof == null) {
            startNativeVod(details, season, episode)
        } else {
            leave("player", details.title, season, episode)
        }
    }

    /** Returns only an allowed route and catalog identifiers to the parent. */
    override fun leave(route: String, title: HomeTitle?, season: Int?, episode: Int?, trailer: String?) {
        if (route == "trailer" && title != null && !trailer.isNullOrBlank() && searchProof == null) {
            startNativeTrailer(title, trailer)
            return
        }
        if (route == "settings" && screen != null) {
            screen?.openSettingsTarget(null)
            return
        }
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

    /** Owns the client, catalog, settings, and in-process VOD window for one native session. */
    @Composable
    fun open(app: ApplicationScope) {
        val bounds = host.bounds
        exit = app::exitApplication
        Window(
            onCloseRequest = app::exitApplication,
            title = activeVod?.title ?: "IVIDS",
            state = rememberWindowState(
                width = (bounds?.get(2) ?: 1280).dp,
                height = (bounds?.get(3) ?: 720).dp,
                position = if (bounds == null) WindowPosition.PlatformDefault else WindowPosition(bounds[0].dp, bounds[1].dp)
            ),
            onPreviewKeyEvent = { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                    if (activeVod != null) {
                        activeVod = null
                        screen?.refreshLibrary()
                        true
                    } else {
                        screen?.back()
                        true
                    }
                } else false
            }
        ) {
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
            val currentVod = activeVod
            if (currentVod != null) {
                DesktopVodScreen(
                    media = currentVod.media,
                    title = currentVod.title,
                    settings = currentVod.settings,
                    apiKey = currentVod.apiKey,
                    next = currentVod.next,
                    ownerId = currentVod.ownerId,
                    i18n = i18nCatalog,
                    nextEpisodeLookup = { lookupNextEpisode(currentVod.details, currentVod.media.season, currentVod.media.episode) },
                    onNextEpisode = { nextEp -> startNativeVod(currentVod.details, nextEp.season, nextEp.episode) },
                    onExit = {
                        activeVod = null
                        screen?.refreshLibrary()
                    }
                ).Content()
            } else {
                screen?.let { catalogue ->
                    val capture = parityCapture
                    if (searchProof != null) searchProof.Content(window, catalogue, app::exitApplication) { catalogue.Content() }
                    else if (capture == null) catalogue.Content()
                    else capture.Content(catalogue.playlistEvidenceScreen()) { catalogue.Content() }
                }
            }
        }
    }
}
