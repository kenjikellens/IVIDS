package com.kenjigames.ivids.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.*
import com.kenjigames.ivids.data.CloudAccountSession
import com.kenjigames.ivids.data.CloudAuthService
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
import com.kenjigames.ivids.player.DesktopEmbedWebView
import com.kenjigames.ivids.player.DesktopVodScreen
import com.kenjigames.ivids.player.EmbedUrlBuilder
import com.kenjigames.ivids.player.Episode
import com.kenjigames.ivids.player.vod.VodMediaIdentity
import java.awt.Desktop
import java.net.URI
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

/** Holds the active in-process Desktop VOD playback request launched from [DesktopCatalog]. */
private data class ActiveDesktopVod(
    val details: CatalogDetails,
    val media: VodMediaIdentity,
    val title: String,
    val settings: ProfileSettings,
    val apiKey: String,
    val next: Episode?,
    val ownerId: String
)

/** Holds the active in-window Desktop YouTube trailer request launched from [DesktopCatalog]. */
private data class ActiveDesktopTrailer(
    val title: String,
    val url: String
)

/** Hosts the native Desktop catalog, full Settings, and in-process VOD playback inside one window. */
class DesktopCatalog internal constructor(private val searchProof: NativeCatalogSearchProof? = null) : CatalogNavigation {
    private val host = GuideHost()
    private val parityCapture = DesktopParityCapture.forFixture()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val secureStore = DesktopSecurePreferenceStore(host.library.storageDirectory)
    private val settingsRepository = SettingsRepository({ host.library.open() }, secureStore)
    private val authService: CloudAuthService? = if (searchProof == null) {
        CloudAuthService(secureStore, languageProvider = { settingsRepository.loadGlobal().language })
    } else null
    private var screen by mutableStateOf<CatalogScreen?>(null)
    private var activeVod by mutableStateOf<ActiveDesktopVod?>(null)
    private var activeTrailer by mutableStateOf<ActiveDesktopTrailer?>(null)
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
        val profileSnapshot = settingsRepository.loadProfile(ownerId)
        val apiModule = checkNotNull(resource("api.js"))
        val constantsModule = checkNotNull(resource("constants.js"))
        val rowsConfig = settings["rows"] as? JsonObject

        val client = if (searchProof != null) CatalogService(searchProof.source, "", false, labels, preferences.accent)
        else CatalogService(
            apiModule = apiModule,
            language = language,
            includeAdult = profileSnapshot.settings.includeAdult || preferences.includeAdult,
            constantsModule = constantsModule,
            labels = labels,
            accent = profileSnapshot.settings.accentColor,
            pages = rowsConfig,
            includePlaybackExternalId = true,
            dataSaver = profileSnapshot.settings.dataSaver || preferences.dataSaver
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
            initialService = client,
            layout = HomeLayout.Desktop,
            navigation = this,
            labels = labels,
            library = library,
            profileInput = profile,
            resume = settings["resume"] as? JsonObject,
            settingsController = settingsController,
            onOpenDownloadUrl = ::openExternalDownload,
            onPlayVod = ::startNativeVod,
            onPlayTrailer = ::startNativeTrailer,
            serviceFactory = { lang, adult, saver ->
                val text = resource("lang/$lang.json") ?: fallbackLabels
                CatalogService(
                    apiModule = apiModule,
                    language = lang,
                    includeAdult = adult,
                    constantsModule = constantsModule,
                    labels = text,
                    accent = settingsController.accentColorHex,
                    pages = rowsConfig,
                    includePlaybackExternalId = true,
                    dataSaver = saver
                ).also { service = it }
            },
            cloudAuthService = authService,
            onCloudSessionChanged = ::handleCloudSessionChanged
        )
    }

    /** Switches the active library profile when a cloud session signs in or signs out. */
    private fun handleCloudSessionChanged(session: com.kenjigames.ivids.data.CloudAccountSession?) {
        val nextOwner = session?.pushId?.ifBlank { Profile.GUEST_ID } ?: Profile.GUEST_ID
        activeOwnerId = nextOwner
        scope.launch {
            runCatching {
                val store = host.library.open()
                try {
                    store.switchActiveProfile(nextOwner, session?.username ?: "Guest", session?.accentColor)
                } finally {
                    store.close()
                }
            }
            screen?.refreshLibrary()
        }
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

    /** Opens a validated YouTube trailer in-window via [DesktopEmbedWebView]. */
    private fun startNativeTrailer(title: HomeTitle, ytKey: String) {
        val url = EmbedUrlBuilder.buildTrailerUrl(ytKey) ?: return
        activeTrailer = ActiveDesktopTrailer(title.title, url)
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

    /** Signs out of the native cloud session or notifies the parent host when detached. */
    override fun signOut() {
        if (authService != null) {
            authService.signOut()
            handleCloudSessionChanged(null)
            return
        }
        host.result(buildJsonObject {
            put("route", "signout")
            screen?.returnState()?.let { put("resume", it) }
        }.toString())
        exit?.invoke()
    }

    /** Starts in-process native VOD playback for [details] when running outside the search proof fixture. */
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
        if (route == "login" && authService != null && screen != null) {
            screen?.openLogin(com.kenjigames.ivids.home.auth.LoginScreen.Mode.SignIn)
            return
        }
        if (route == "register" && authService != null && screen != null) {
            screen?.openLogin(com.kenjigames.ivids.home.auth.LoginScreen.Mode.Register)
            return
        }
        if (route == "account" && authService != null && screen != null) {
            screen?.open(HomeDestination.Account)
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
            title = activeVod?.title ?: activeTrailer?.title ?: "IVIDS",
            state = rememberWindowState(
                width = (bounds?.get(2) ?: 1280).dp,
                height = (bounds?.get(3) ?: 720).dp,
                position = if (bounds == null) WindowPosition.PlatformDefault else WindowPosition(bounds[0].dp, bounds[1].dp)
            ),
            onPreviewKeyEvent = { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                    when {
                        activeTrailer != null -> {
                            activeTrailer = null
                            true
                        }
                        activeVod == null -> {
                            screen?.back()
                            true
                        }
                        else -> false
                    }
                } else false
            }
        ) {
            DisposableEffect(Unit) {
                onDispose {
                    service?.close()
                    authService?.close()
                    (scope.coroutineContext.job as CompletableJob).complete()
                }
            }
            LaunchedEffect(Unit) {
                authService?.let { svc -> withContext(Dispatchers.IO) { svc.restoreSession() } }
                screen = withContext(Dispatchers.IO) { load() }
                host.ready()
            }
            val currentTrailer = activeTrailer
            val currentVod = activeVod
            when {
                currentTrailer != null -> {
                    val webView = remember(currentTrailer) { DesktopEmbedWebView() }
                    Column(Modifier.fillMaxSize().background(Color.Black)) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            IconButton(onClick = { activeTrailer = null }) {
                                Icon(
                                    Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = i18nCatalog?.text("details.back", "Back") ?: "Back",
                                    tint = Color.White
                                )
                            }
                            Text(
                                currentTrailer.title,
                                color = Color.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            webView.Content(
                                serverName = currentTrailer.title,
                                activeUrl = currentTrailer.url,
                                i18n = i18nCatalog
                            )
                        }
                    }
                }
                currentVod != null -> {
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
                }
                else -> {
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
}
