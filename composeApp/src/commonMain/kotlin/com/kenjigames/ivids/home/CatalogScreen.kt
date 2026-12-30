package com.kenjigames.ivids.home

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import coil3.compose.AsyncImage
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import com.kenjigames.ivids.data.*
import com.kenjigames.ivids.home.auth.AccountScreen
import com.kenjigames.ivids.home.auth.LoginScreen
import com.kenjigames.ivids.home.settings.AppRelease
import com.kenjigames.ivids.home.settings.ReleaseAsset
import com.kenjigames.ivids.home.settings.SettingsController
import com.kenjigames.ivids.home.settings.SettingsScreen
import com.kenjigames.ivids.home.settings.SettingsUiState
import com.kenjigames.ivids.resources.Res
import com.kenjigames.ivids.resources.outfit
import org.jetbrains.compose.resources.Font

interface CatalogNavigation : ProfileSettingsPort {
    fun leave(route: String, title: HomeTitle? = null, season: Int? = null, episode: Int? = null,
              trailer: String? = null)
    /** Retains metadata already read for this route; legacy platforms keep their existing navigation. */
    fun play(details: CatalogDetails, season: Int? = null, episode: Int? = null) =
        leave("player", details.title, season, episode)
    fun search(query: String)

    /** Opens a known settings section in its current secure owner. */
    fun openSettings(target: CatalogSettingsTarget)

    /** Requests sign-out through the current account's existing secure owner. */
    fun signOut()
}

/** Holds the navigation stack and the scroll positions of one active catalog. */
class CatalogScreen(
    initialService: CatalogService,
    private val layout: HomeLayout,
    private val navigation: CatalogNavigation,
    labels: String,
    library: CatalogLibrary,
    profileInput: CatalogProfileInput,
    resume: JsonObject? = null,
    private val settingsController: SettingsController? = null,
    private val onOpenDownloadUrl: ((AppRelease, ReleaseAsset?) -> Unit)? = null,
    private val onPlayVod: ((CatalogDetails, Int?, Int?) -> Unit)? = null,
    private val onPlayTrailer: ((HomeTitle, String) -> Unit)? = null,
    private val serviceFactory: ((language: String, includeAdult: Boolean, dataSaver: Boolean) -> CatalogService)? = null,
    initialSection: HomeDestination? = null,
    private val cloudAuthService: CloudAuthService? = null,
    private val onCloudSessionChanged: ((CloudAccountSession?) -> Unit)? = null
) : HomeNavigation {
    private var service by mutableStateOf(initialService)
    private var activeScope: CoroutineScope? = null
    private val actionGate = ActionDelayGate()
    private val settingsUiState = SettingsUiState()
    private var loginMode by mutableStateOf<LoginScreen.Mode?>(null)
    private val profileScreen = ProfileScreen(
        editor = ProfileSettingsEditor(profileInput, navigation),
        navigation = navigation,
        label = ::label,
        onOpenLogin = cloudAuthService?.let {
            { register -> openLogin(if (register) LoginScreen.Mode.Register else LoginScreen.Mode.SignIn) }
        },
        onOpenAccount = cloudAuthService?.let { { open(HomeDestination.Account) } },
        cloudAccountName = cloudAuthService?.let { { it.currentSession()?.username } },
        onSignOutAccount = cloudAuthService?.let { svc ->
            {
                svc.signOut()
                onCloudSessionChanged?.invoke(null)
                refreshLibrary()
            }
        }
    )
    private val mobileSettings = MobileSettingsDirectory(::label) { target ->
        if (settingsController != null) openSettingsTarget(target) else navigation.openSettings(target)
    }
    private val playlists = CatalogPlaylistCoordinator(library)
    private val playlistView = CatalogPlaylistView(playlists, layout, { item -> service.playlistCover(item) },
        { item -> service.savedTitle(item).image }, ::label, { profileScreen.YouSummary(::open) },
        { open(HomeDestination.Home) }, { details(service.savedTitle(it)) }, ::playHistoryEntry)
    private val playlistDialogs = CatalogPlaylistDialogs(playlists, ::label)
    private val baseAccent = profileInput.preferences.accent.removePrefix("#").toIntOrNull(16)
        ?.let { Color(it or 0xff000000.toInt()) } ?: Color(0xff46d369)
    private val accent: Color
        get() = settingsController?.accentColorHex?.removePrefix("#")?.toIntOrNull(16)
            ?.let { Color(it or 0xff000000.toInt()) } ?: baseAccent
    private val background = if (layout == HomeLayout.Phone) Color(0xff090909) else Color(0xff101010)
    private val navigationView get() = CatalogNavigationView(layout, this, accent, ::label)
    private var pendingSettingsTarget by mutableStateOf<CatalogSettingsTarget?>(null)
    private var libraryRefreshTick by mutableIntStateOf(0)
    private var catalogConfigSignature by mutableStateOf(
        settingsController?.let {
            Triple(
                it.globalSettings.language,
                it.profileSnapshot.settings.includeAdult,
                it.profileSnapshot.settings.dataSaver
            )
        }
    )
    private val profile get() = playlists.profile
    private val listId get() = playlists.selectedListId
    private var detailsScroll = LazyListState()
    private var episodeScroll = LazyListState()
    private var lastBrowse: Pair<HomeDestination, String>? = null
    private val strings = runCatching { Json.parseToJsonElement(labels).jsonObject }.getOrNull()
    private val catalogs = mutableStateMapOf<HomeDestination, Home>()
    private val cache = mutableMapOf<String, HomeRow>()
    private val screens = mutableMapOf<HomeDestination, LazyListState>()
    private var section by mutableStateOf(HomeDestination.Home)
    private var selected by mutableStateOf<HomeTitle?>(null)
    private var season by mutableStateOf<Int?>(null)
    private var query by mutableStateOf("")
    private var filters by mutableStateOf(SearchFilters())
    private var filtering by mutableStateOf(false)
    private var retry by mutableIntStateOf(0)
    private var failed by mutableStateOf(false)
    private var results by mutableStateOf(emptyList<HomeTitle>())
    private var page by mutableIntStateOf(1)
    private var more by mutableStateOf(false)
    private var loading by mutableStateOf(false)
    private var grid = LazyGridState()
    private val railScroll = mutableMapOf<String, LazyListState>()
    private var restore by mutableStateOf<HomeTitle?>(null)
    private var details by mutableStateOf<CatalogDetails?>(null)
    private var episodes by mutableStateOf(emptyList<CatalogEpisode>())

    init {
        val saved = CatalogResumeState.decode(resume)
        section = initialSection ?: saved.section
        query = saved.query
        playlists.select(saved.listId)
        if (initialSection == null) {
            saved.title?.let {
                details(it)
                season = saved.season
            }
        }
    }

    /** Captures only navigation state when playback temporarily replaces the catalog. */
    fun returnState(): JsonObject = CatalogResumeState(section, query, listId, selected, season).encode()

    /** Resolves the installed translation for a navigation label. */
    private fun label(path: String, fallback: String): String =
        settingsController?.text(path, fallback)
            ?: path.split('.').fold(strings as JsonElement?) { node, key -> (node as? JsonObject)?.get(key) }
                ?.let { (it as? JsonPrimitive)?.contentOrNull } ?: fallback

    /** Navigates directly to the Settings section, optionally pre-opening a mobile category. */
    fun openSettingsTarget(target: CatalogSettingsTarget? = null) {
        pendingSettingsTarget = target
        open(HomeDestination.Settings)
    }

    /** Reloads profile playlists and watch history after returning from playback. */
    fun refreshLibrary() {
        libraryRefreshTick++
    }

    /** Opens the native Kotlin login or registration view when [cloudAuthService] is attached. */
    fun openLogin(mode: LoginScreen.Mode = LoginScreen.Mode.SignIn) {
        if (cloudAuthService != null) {
            loginMode = mode
        } else {
            navigation.leave(if (mode == LoginScreen.Mode.Register) "register" else "login")
        }
    }

    /** Opens the catalog section or hands an existing route to its owning application. */
    override fun open(destination: HomeDestination) {
        if (!actionGate.tryAcquire(settingsController?.globalSettings?.delayAction ?: 0)) return
        when (destination) {
            HomeDestination.Home, HomeDestination.Movies, HomeDestination.Series, HomeDestination.Search,
            HomeDestination.Playlists, HomeDestination.Account, HomeDestination.Settings -> {
                loginMode = null
                if (destination == section && selected == null) return
                if (destination != HomeDestination.Home) restore = null
                if (destination != HomeDestination.Settings) pendingSettingsTarget = null
                playlists.select(null)
                lastBrowse = null
                section = destination
                selected = null
                query = ""
                page = 1
                results = emptyList()
                failed = false
            }
            else -> navigation.leave(destination.name.lowercase())
        }
    }

    /** Retains the exact title while a detail or season is active. */
    override fun details(title: HomeTitle) {
        if (!actionGate.tryAcquire(settingsController?.globalSettings?.delayAction ?: 0)) return
        detailsScroll = LazyListState()
        episodeScroll = LazyListState()
        selected = title
        restore = title
        details = null
        season = null
        episodes = emptyList()
        failed = false
    }

    /** Returns one level, restoring the previous card and scroll position. */
    fun back() {
        failed = false
        when {
            loginMode != null -> loginMode = null
            section == HomeDestination.Settings && settingsUiState.handleBack() -> Unit
            playlistView.dismissOptions() -> Unit
            playlists.dismiss() -> Unit
            filtering -> filtering = false
            selected != null -> {
                selected = null
                season = null
            }
            listId != null -> playlists.select(null)
            section != HomeDestination.Home -> open(HomeDestination.Home)
            else -> navigation.leave("back")
        }
    }

    /** Exposes no catalogue data to the isolated Windows screenshot fixture. */
    internal fun playlistEvidenceScreen(): String? = when {
        section != HomeDestination.Playlists || profile == null || selected != null -> null
        listId == null -> "playlists"
        else -> "playlist-detail"
    }

    /** Immutable diagnostic snapshot; the ordinary catalog never calls this fixture read boundary. */
    internal fun searchEvidence(): CatalogSearchEvidence = CatalogSearchEvidence(
        section == HomeDestination.Search, query, page, loading, failed, more,
        results.map { "${it.type}:${it.id}" }, selected?.let { "${it.type}:${it.id}" },
        details != null, grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset)

    /** Launches native VOD playback when available, enriching playlist history entries with full details first. */
    private fun playHistoryEntry(entry: PlaylistItem) {
        val saved = service.savedTitle(entry.media)
        val vodCallback = onPlayVod
        val scope = activeScope
        if (vodCallback == null || scope == null) {
            navigation.leave("player", saved, entry.season ?: 1, entry.episode ?: 1)
            return
        }
        scope.launch {
            val loadedDetails = runCatching { service.details(saved) }.getOrElse {
                CatalogDetails(
                    title = saved,
                    description = entry.media.overview.orEmpty(),
                    metadata = "",
                    seasons = emptyList(),
                    poster = saved.image,
                    backdrop = entry.media.backdropPath.orEmpty(),
                    cast = emptyList(),
                    recommendations = emptyList(),
                    trailer = null,
                    imdbId = null
                )
            }
            val s = if (saved.type == "tv") (entry.season ?: 1) else null
            val e = if (saved.type == "tv") (entry.episode ?: 1) else null
            vodCallback(loadedDetails, s, e)
        }
    }

    /** Cancels obsolete network work on query, title, season or screen changes. */
    @Composable
    fun Content() {
        val scope = rememberCoroutineScope()
        activeScope = scope
        val item = selected
        val currentSeason = season
        val currentSection = section
        val term = query.trim()
        val requestedPage = page
        LaunchedEffect(libraryRefreshTick) {
            if (libraryRefreshTick > 0) playlists.refresh()
        }
        val activeConfigSignature = settingsController?.let {
            Triple(
                it.globalSettings.language,
                it.profileSnapshot.settings.includeAdult,
                it.profileSnapshot.settings.dataSaver
            )
        }
        LaunchedEffect(activeConfigSignature) {
            val next = activeConfigSignature ?: return@LaunchedEffect
            if (catalogConfigSignature != next) {
                catalogConfigSignature = next
                catalogs.clear()
                cache.clear()
                lastBrowse = null
                results = emptyList()
                details = null
                episodes = emptyList()
                serviceFactory?.let { factory ->
                    val old = service
                    service = factory(next.first, next.second, next.third)
                    old.close()
                }
            }
        }
        LaunchedEffect(currentSection, item, currentSeason, term, requestedPage, retry, filters, activeConfigSignature) {
            loading = true
            failed = false
            try {
                when {
                    item != null && currentSeason != null -> {
                        if (profile == null) playlists.refreshForDialog()
                        if (details == null) details = service.details(item)
                        episodes = service.episodes(item, currentSeason)
                    }
                    item != null -> if (details == null) {
                        if (profile == null) playlists.refreshForDialog()
                        details = service.details(item)
                    }
                    currentSection == HomeDestination.Playlists -> playlists.refresh()
                    currentSection == HomeDestination.Account || currentSection == HomeDestination.Settings -> Unit
                    currentSection == HomeDestination.Home || currentSection == HomeDestination.Movies ||
                        currentSection == HomeDestination.Series -> {
                        if (currentSection == HomeDestination.Home && profile == null) {
                            playlists.refreshForDialog()
                        }
                        if (catalogs[currentSection] == null) {
                            catalogs[currentSection] = if (service.recipes(currentSection).isEmpty()) service.home()
                                else service.featured(currentSection)
                        }
                    }
                    else -> {
                        if (lastBrowse == (currentSection to term) && results.isNotEmpty()) return@LaunchedEffect
                        if (requestedPage == 1) {
                            results = emptyList()
                            more = false
                            grid = LazyGridState()
                        }
                        if (term.length == 1) return@LaunchedEffect
                        if (term.isNotBlank()) delay(350)
                        val response = service.search(term, requestedPage, filters).also {
                            if (requestedPage == 1 && term.isNotBlank()) navigation.search(term)
                        }
                        results = (results + response.items).distinctBy { it.type to it.id }
                        more = response.hasMore
                        lastBrowse = currentSection to term
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            } finally {
                loading = false
            }
        }
        val outfit = FontFamily(Font(Res.font.outfit))
        val type = Typography()
        val baseDensity = LocalDensity.current
        val uiScale = settingsController?.effectiveUiScale()?.toFloat()?.coerceIn(0.5f, 2.0f) ?: 1f
        val scaledDensity = remember(baseDensity, uiScale) {
            Density(baseDensity.density * uiScale, baseDensity.fontScale * uiScale)
        }
        MaterialTheme(colorScheme = darkColorScheme(primary = accent, background = background),
            typography = type.copy(bodyLarge = type.bodyLarge.copy(fontFamily = outfit),
                bodyMedium = type.bodyMedium.copy(fontFamily = outfit),
                bodySmall = type.bodySmall.copy(fontFamily = outfit),
                titleMedium = type.titleMedium.copy(fontFamily = outfit),
                titleLarge = type.titleLarge.copy(fontFamily = outfit),
                headlineSmall = type.headlineSmall.copy(fontFamily = outfit),
                labelLarge = type.labelLarge.copy(fontFamily = outfit))) {
            val screenFocus = remember { FocusRequester() }
            CompositionLocalProvider(LocalContentColor provides Color.White, LocalDensity provides scaledDensity) {
            Box(Modifier.fillMaxSize().background(background).focusRequester(screenFocus).focusable().onPreviewKeyEvent {
                if (it.type == KeyEventType.KeyDown && (it.key == Key.Escape || it.key == Key.Back)) {
                    back()
                    true
                } else false
            }) {
                LaunchedEffect(item, currentSeason, currentSection) {
                    if (item != null) screenFocus.requestFocus()
                }
                val catalog = catalogs[currentSection]
                val activeLoginMode = loginMode
                val auth = cloudAuthService
                val activeAccentHex = settingsController?.accentColorHex ?: "#46d369"
                if (activeLoginMode != null && auth != null) {
                    val rememberedLogin = remember(auth, layout, activeAccentHex, activeLoginMode) {
                        LoginScreen(
                            authService = auth,
                            layout = layout,
                            label = ::label,
                            accentColorHex = activeAccentHex,
                            initialMode = activeLoginMode,
                            onAuthenticated = { result ->
                                loginMode = null
                                onCloudSessionChanged?.invoke(result.session)
                                refreshLibrary()
                            },
                            onBack = { loginMode = null }
                        )
                    }
                    rememberedLogin.Content()
                } else if (!failed && item == null && catalog != null && currentSection in BrowseSections) {
                    CatalogueRows(catalog, currentSection)
                } else navigationView.Shell(currentSection, screenFocus, detail = item != null || listId != null) { viewport ->
                    Box(Modifier.fillMaxSize()) {
                        when {
                            failed -> Button(onClick = { retry++ }, modifier = Modifier.align(Alignment.Center)) {
                                Text(label("error.retry", "Retry"))
                            }
                            item != null -> details?.let { Details(it) } ?: Header(item.title)
                            currentSection == HomeDestination.Playlists -> profile?.let { playlistView.Content(it, viewport, scope) }
                            currentSection == HomeDestination.Search -> Browse()
                            currentSection == HomeDestination.Account -> {
                                if (auth != null) {
                                    val rememberedAccount = remember(auth, layout, activeAccentHex) {
                                        AccountScreen(
                                            authService = auth,
                                            layout = layout,
                                            label = ::label,
                                            accentColorHex = activeAccentHex,
                                            onSignIn = { openLogin(LoginScreen.Mode.SignIn) },
                                            onCreateAccount = { openLogin(LoginScreen.Mode.Register) },
                                            onSignedOut = {
                                                onCloudSessionChanged?.invoke(null)
                                                refreshLibrary()
                                            }
                                        )
                                    }
                                    rememberedAccount.Content()
                                } else {
                                    Column(Modifier.fillMaxSize().padding(16.dp)) {
                                        Header(label("account.title", "Account"))
                                        profileScreen.Account(::open)
                                    }
                                }
                            }
                            currentSection == HomeDestination.Settings -> {
                                val controller = settingsController
                                if (controller != null) {
                                    val rememberedSettings = remember(controller, layout, pendingSettingsTarget, onOpenDownloadUrl, settingsUiState) {
                                        SettingsScreen(
                                            controller = controller,
                                            layout = layout,
                                            initialTarget = pendingSettingsTarget,
                                            onOpenDownloadUrl = onOpenDownloadUrl,
                                            onBack = { pendingSettingsTarget = null; back() },
                                            showHeader = layout == HomeLayout.Phone,
                                            uiState = settingsUiState
                                        )
                                    }
                                    if (layout == HomeLayout.Phone) {
                                        rememberedSettings.Content()
                                    } else {
                                        Column(Modifier.fillMaxSize().padding(16.dp)) {
                                            Header(label("settings.title", "Settings"))
                                            rememberedSettings.Content()
                                        }
                                    }
                                } else {
                                    Column(Modifier.fillMaxSize().padding(16.dp)) {
                                        Header(label("settings.title", "Settings"))
                                        if (layout == HomeLayout.Phone) mobileSettings.Content() else profileScreen.Settings()
                                    }
                                }
                            }
                            else -> Unit
                        }
                    }
                }
                playlistDialogs.Content(scope)
                if (loading) CircularProgressIndicator(Modifier.align(Alignment.Center))
                if (playlists.writeError) AlertDialog(onDismissRequest = playlists::clearError,
                    text = { Text(label("error.message", "Could not save changes")) },
                    confirmButton = { TextButton(onClick = playlists::clearError) { Text("OK") } })
            }
            }
        }
    }

    /** Shares the catalogue shell while keeping installation-local history on Home only. */
    @Composable
    private fun CatalogueRows(catalog: Home, currentSection: HomeDestination) {
        val history = if (currentSection == HomeDestination.Home) profile?.history.orEmpty() else emptyList()
        val rows = if (history.isEmpty()) catalog.rows else listOf(HomeRow(
            label("nav.recently_watched", "Recently watched"), history.map { service.savedTitle(it.media) }
        )) + catalog.rows
        key(currentSection) {
            HomeScreen(catalog.copy(rows = rows), layout, this@CatalogScreen,
                screens.getOrPut(currentSection) { LazyListState() }, railScroll, restore,
                currentSection, service.recipes(currentSection),
                { recipe -> service.category(recipe, currentSection) }, cache, ::label).Content()
        }
    }

    private companion object {
        val BrowseSections = setOf(HomeDestination.Home, HomeDestination.Movies, HomeDestination.Series)
    }

    /** Gives the title and back action a shared vertical center on all layouts. */
    @Composable
    private fun Header(title: String) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = ::back) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, label("common.back", "Back"))
            }
            Text(title, style = MaterialTheme.typography.headlineSmall)
        }
    }

    /** Displays live catalog results with the styled search toolbar, filters modal, and poster grid. */
    @Composable
    private fun Browse() {
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Header(label("search.title", section.name))
            if (section == HomeDestination.Search) {
                val focus = remember { FocusRequester() }
                val scope = rememberCoroutineScope()
                val toolbar = remember(layout, accent) { SearchToolbarView(layout, accent, ::label) }
                toolbar.Content(
                    query = query,
                    activeFilterCount = filters.activeCount(),
                    recentSearches = profile?.recentSearches.orEmpty(),
                    onQueryChange = { query = it; page = 1; restore = null },
                    onSearch = { page = 1; lastBrowse = null; retry++ },
                    onOpenFilters = { filtering = true },
                    onSelectRecent = { term -> query = term; page = 1 },
                    onClearRecents = { scope.launch { playlists.clearRecents() } },
                    searchFocusRequester = focus
                )
                if (filtering) {
                    val dialog = remember(service, layout, accent) { SearchDialog(service, ::label, layout, accent) }
                    dialog.Content(filters, {
                        filters = it
                        lastBrowse = null
                        page = 1
                        filtering = false
                    }, { filtering = false })
                }
                LaunchedEffect(Unit) { if (restore == null) focus.requestFocus() }
            }
            CatalogSearchResults.Content(results, more, loading, query.trim().length != 1,
                layout, grid, restore, section != HomeDestination.Search, ::label, ::details,
                { lastBrowse = null; page++ }, Modifier.weight(1f))
        }
    }

    /** Renders full title details, tabs, trailers, cast, recommendations, and episodes natively. */
    @Composable
    private fun Details(info: CatalogDetails) {
        val watched = profile?.history?.firstOrNull {
            it.media.id == info.title.id && it.media.mediaType == info.title.type
        }
        val detailsView = remember(layout, accent, service) {
            MediaDetailsView(layout = layout, accent = accent, label = ::label, imageUrl = service::image)
        }
        detailsView.Content(
            details = info,
            episodes = episodes,
            selectedSeason = season,
            episodesLoading = loading,
            watchedSeason = watched?.season,
            watchedEpisode = watched?.episode,
            playlistEnabled = profile != null && !playlists.busy,
            scrollState = detailsScroll,
            onBack = { back() },
            onPlay = { s, e -> onPlayVod?.invoke(info, s, e) ?: navigation.play(info, s, e) },
            onPlayTrailer = { ytKey ->
                onPlayTrailer?.invoke(info.title, ytKey) ?: navigation.leave("trailer", info.title, trailer = ytKey)
            },
            onAddToPlaylist = { playlists.choose(info) },
            onSelectSeason = { chosen ->
                if (season != chosen) {
                    episodes = emptyList()
                    episodeScroll = LazyListState()
                    season = chosen
                }
            },
            onSelectTitle = ::details,
            onGenreClick = { genre ->
                filters = SearchFilters(types = setOf(info.title.type), genres = setOf(genre.id))
                section = HomeDestination.Search
                selected = null
                season = null
                lastBrowse = null
                page = 1
                results = emptyList()
            }
        )
    }
}
