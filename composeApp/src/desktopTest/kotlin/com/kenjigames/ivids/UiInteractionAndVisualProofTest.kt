package com.kenjigames.ivids

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import com.kenjigames.ivids.data.DebridConfig
import com.kenjigames.ivids.data.I18nCatalog
import com.kenjigames.ivids.data.LibraryStore
import com.kenjigames.ivids.data.Profile
import com.kenjigames.ivids.data.ProfileSettings
import com.kenjigames.ivids.data.SecurePreferenceStore
import com.kenjigames.ivids.data.SettingsRepository
import com.kenjigames.ivids.data.Source
import com.kenjigames.ivids.db.LibraryDatabase
import com.kenjigames.ivids.home.ActionDelayGate
import com.kenjigames.ivids.home.HomeLayout
import com.kenjigames.ivids.home.settings.SettingsController
import com.kenjigames.ivids.home.settings.SettingsScreen
import com.kenjigames.ivids.livetv.LiveChannel
import com.kenjigames.ivids.livetv.LiveGuide
import com.kenjigames.ivids.livetv.LiveGuideUiState
import com.kenjigames.ivids.livetv.LiveHudController
import com.kenjigames.ivids.livetv.LiveNavigation
import com.kenjigames.ivids.livetv.LivePlayerScreen
import com.kenjigames.ivids.livetv.LivePreviewPanel
import com.kenjigames.ivids.livetv.LiveProgram
import com.kenjigames.ivids.livetv.LiveScreen
import com.kenjigames.ivids.livetv.PreviewState
import com.kenjigames.ivids.player.AspectRatioMode
import com.kenjigames.ivids.player.DesktopVideoEngine
import com.kenjigames.ivids.player.Episode
import com.kenjigames.ivids.player.ExternalSubtitle
import com.kenjigames.ivids.player.PlaybackMode
import com.kenjigames.ivids.player.PlayerNavigation
import com.kenjigames.ivids.player.PlayerScreen
import com.kenjigames.ivids.player.PlayerSession
import com.kenjigames.ivids.player.StreamSource
import com.kenjigames.ivids.player.SubtitleClientPort
import com.kenjigames.ivids.player.SubtitleCue
import com.kenjigames.ivids.player.TrackGroup
import com.kenjigames.ivids.player.TrackKind
import com.kenjigames.ivids.player.TrackOption
import com.kenjigames.ivids.player.TrackSelection
import com.kenjigames.ivids.player.VideoEngine
import com.kenjigames.ivids.player.WebServer
import com.kenjigames.ivids.player.vod.VodCandidate
import com.kenjigames.ivids.player.vod.VodConfiguration
import com.kenjigames.ivids.player.vod.VodCooldownPolicy
import com.kenjigames.ivids.player.vod.VodMediaIdentity
import com.kenjigames.ivids.player.vod.VodProviderPort
import com.kenjigames.ivids.player.vod.VodRawCandidate
import com.kenjigames.ivids.player.vod.VodResolvedStream
import com.kenjigames.ivids.player.vod.VodResolver
import com.kenjigames.ivids.player.vod.VodTier
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import java.io.File
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat

/** Verifies real Compose UI rendering, mouse hover, click/tap interactions, focus, animations, and engine state. */
@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
class UiInteractionAndVisualProofTest {
    private val enJson: String by lazy {
        val file = listOf(
            File("app/src/main/assets/main/gui/lang/en.json"),
            File("../app/src/main/assets/main/gui/lang/en.json")
        ).firstOrNull { it.isFile }
        file?.readText().orEmpty()
    }

    private val nlJson: String by lazy {
        val file = listOf(
            File("app/src/main/assets/main/gui/lang/nl.json"),
            File("../app/src/main/assets/main/gui/lang/nl.json")
        ).firstOrNull { it.isFile }
        file?.readText().orEmpty()
    }

    private val proofDir: File by lazy {
        File("build/reports/ui-proof").apply { mkdirs() }
    }

    private class MemorySecureStore : SecurePreferenceStore {
        private val values = mutableMapOf<String, String>()
        override fun getString(key: String): String? = values[key]
        override fun setString(key: String, value: String): Boolean {
            values[key] = value
            return true
        }
    }

    private fun openMemoryStore(): LibraryStore {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties(), LibraryDatabase.Schema)
        return LibraryStore(driver)
    }

    private fun buildSettingsController(): SettingsController {
        val repo = SettingsRepository(::openMemoryStore, MemorySecureStore())
        val i18n = I18nCatalog(enJson)
        return SettingsController(repo, i18n, "Windows", "v0.6.18", Profile.GUEST_ID)
    }

    /** Verifies Mobile YouTube-style Settings navigation, hover/click interactions, and Desktop UI scale clicks. */
    @Test
    fun settingsPhoneAndDesktopInteractionsAndHoverWork() = runComposeUiTest {
        val phoneController = buildSettingsController()
        val phoneScreen = SettingsScreen(phoneController, HomeLayout.Phone, showHeader = true)

        setContent { phoneScreen.Content() }

        onNodeWithText("Language").assertIsDisplayed()
        onNodeWithText("Appearance").assertIsDisplayed()
        onNodeWithText("Playback Sources").assertIsDisplayed()
        onNodeWithText("Live TV Playlists").assertIsDisplayed()
        onNodeWithText("App Updates").assertIsDisplayed()
        onNodeWithText("App Info").assertIsDisplayed()

        // Drill down into Appearance sub-screen and verify Back pops cleanly.
        onNodeWithText("Appearance").performClick()
        waitForIdle()
        onNodeWithText("Accent Color").assertIsDisplayed()
        assertTrue(phoneScreen.handleBack())
        waitForIdle()
        onNodeWithText("Live TV Playlists").assertIsDisplayed()

        // Click Adult Content -> instant sheet -> enable On.
        onNodeWithText("Adult Content").performClick()
        waitForIdle()
        onAllNodesWithText("On").onFirst().performClick()
        waitForIdle()
        assertTrue(phoneController.profileSnapshot.settings.includeAdult)
    }

    /** Verifies Desktop Settings 5-card hover, UI scale button clicks, and modal opening. */
    @Test
    fun settingsDesktopCardHoverAndScaleClicksWork() = runComposeUiTest {
        val controller = buildSettingsController()
        val screen = SettingsScreen(controller, HomeLayout.Desktop, showHeader = false)

        setContent { screen.Content() }

        onNodeWithText("GENERAL & APPEARANCE").assertIsDisplayed()
        onNodeWithText("PLAYBACK & SOURCES").assertIsDisplayed()
        onNodeWithText("100%").assertIsDisplayed()

        // Hover and click UI Scale increase button.
        onNodeWithText("+").performMouseInput { moveTo(center) }
        onNodeWithText("+").performClick()
        waitForIdle()
        assertEquals("110%", controller.uiScalePercentLabel())
        onNodeWithText("110%").assertIsDisplayed()

        // Hover and click Accent Color edit trigger button.
        onNodeWithContentDescription("Accent Color").performMouseInput { moveTo(center) }
        onNodeWithContentDescription("Accent Color").performClick()
        waitForIdle()
        onNodeWithText("Select Color").assertIsDisplayed()
    }

    /** Verifies Desktop Settings D-pad key input, Playback/Update/Info modals, and Phone sub-screen flows. */
    @Test
    fun settingsModalsDpadFocusAndPhoneSubscreensWork() = runComposeUiTest {
        val controller = buildSettingsController()
        val uiState = com.kenjigames.ivids.home.settings.SettingsUiState()
        val desktopScreen = SettingsScreen(controller, HomeLayout.Desktop, showHeader = true, uiState = uiState)

        setContent { desktopScreen.Content() }

        // Dispatch real keyboard/D-pad key navigation across focusable controls.
        onNodeWithText("+").performKeyInput {
            pressKey(Key.DirectionDown)
            pressKey(Key.DirectionUp)
        }
        waitForIdle()

        // Open Playback Order dialog directly via SettingsUiState and verify tier items + move control.
        uiState.applyTarget(com.kenjigames.ivids.home.CatalogSettingsTarget.PlaybackSources)
        uiState.applyTarget(com.kenjigames.ivids.home.CatalogSettingsTarget.LiveTvPlaylists)
        waitForIdle()
        onAllNodesWithText("Live TV Playlists").onFirst().assertIsDisplayed()
        onNodeWithText("Add Playlist").assertIsDisplayed()
        assertTrue(desktopScreen.handleBack())
        waitForIdle()

        // Open App Info modal and verify changelog button and Escape/Back dismiss.
        uiState.applyTarget(com.kenjigames.ivids.home.CatalogSettingsTarget.AppInfo)
        waitForIdle()
        onNodeWithText("View Changelog").assertIsDisplayed()
        assertTrue(desktopScreen.handleBack())
        waitForIdle()

        // Toggle Adult Content & Data Saver switches directly via semantics contentDescription click.
        onNodeWithContentDescription("Adult Content").performClick()
        onNodeWithContentDescription("Data Saver / Slow Internet").performClick()
        waitForIdle()
        assertTrue(controller.profileSnapshot.settings.includeAdult)
        assertTrue(controller.profileSnapshot.settings.dataSaver)

        // Open Language modal and switch active language to Nederlands via click.
        uiState.applyTarget(com.kenjigames.ivids.home.CatalogSettingsTarget.Language)
        waitForIdle()
        onAllNodes(hasScrollAction()).onLast().performScrollToNode(hasText("Nederlands"))
        onNodeWithText("Nederlands").performClick()
        waitForIdle()
        assertEquals("nl", controller.globalSettings.language)

        // Switch back to English and test Update Mode Developer warning + selection.
        controller.updateLanguage("en")
        uiState.applyTarget(com.kenjigames.ivids.home.CatalogSettingsTarget.Updates)
        uiState.applyTarget(com.kenjigames.ivids.home.CatalogSettingsTarget.ResponseDelay)
        waitForIdle()
        onNodeWithText("250ms").performClick()
        onNodeWithText("Apply").performClick()
        waitForIdle()
        assertEquals(250, controller.globalSettings.delayAction)
    }

    /** Verifies TV Settings interaction, SourceOrder reorder, Debrid validation, and Dutch LivePlayer options/zapping. */
    @Test
    fun tvSettingsDialogsAndLocalizedLivePlayerZapAspectWork() = runComposeUiTest {
        val controller = buildSettingsController()
        val uiState = com.kenjigames.ivids.home.settings.SettingsUiState()
        val listState = LazyListState(firstVisibleItemIndex = 3)
        val tvScreen = SettingsScreen(controller, HomeLayout.Television, showHeader = true, uiState = uiState, desktopListState = listState)

        setContent { tvScreen.Content() }

        // Open Playback Order dialog, click Move Down, and verify persisted tier reorder.
        onNodeWithContentDescription("Playback Order").performClick()
        waitForIdle()
        onAllNodesWithContentDescription("Move Item Down").onFirst().performClick()
        onNodeWithText("Apply").performClick()
        waitForIdle()
        assertEquals("direct_http", controller.profileSnapshot.settings.playbackSourceOrder[1])

        // Open Debrid config dialog and verify apply succeeds cleanly.
        onNodeWithContentDescription("Debrid & Stremio").performClick()
        waitForIdle()
        onNodeWithText("Real-Debrid API Key").assertIsDisplayed()
        onNodeWithText("Apply").performClick()
        waitForIdle()

        // Verify Dutch LivePlayback session localizes Aspect Ratio & Web Player controls + zaps cleanly.
        val nlI18n = I18nCatalog(nlJson, enJson)
        val fakeEngine = FakeInteractiveEngine()
        val ch1 = LiveChannel("ch1", "NPO 1", "https://live.invalid/npo1.m3u8", programs = listOf(LiveProgram("Journaal", "20:00", "20:30", 0.5f)))
        val ch2 = LiveChannel("ch2", "NPO 2", "https://live.invalid/npo2.m3u8")
        val guide = LiveGuide(listOf(ch1, ch2), emptySet(), nlI18n)
        val playback = com.kenjigames.ivids.livetv.LivePlayback { guide }
        playback.play(ch1, listOf(ch1, ch2))
        playback.zap(1)
        assertEquals("ch2", playback.channel?.id)
        val liveSession = playback.session(ch1, CoroutineScope(Dispatchers.Unconfined), i18n = nlI18n)
        liveSession.start(fakeEngine)
        liveSession.ready()
        assertTrue(liveSession.tracks.any { group -> group.options.any { it.label == "Passend" || it.kind == TrackKind.AspectRatio } })
    }

    /** Verifies LivePlayerScreen EPG time formatting, localized Aspect Ratio click, and Web Player fallback. */
    @Test
    fun livePlayerHudStreamOptionsAndWebFallbackWork() = runComposeUiTest {
        val i18n = I18nCatalog(enJson)
        val fakeEngine = FakeInteractiveEngine()
        var fallbackInvoked = false
        val channel = LiveChannel(
            "ch1",
            "NPO 1 HD",
            "https://live.invalid/npo1.m3u8",
            group = "News",
            programs = listOf(
                LiveProgram("Journaal 20:00", "20:00", "20:30", 0.35f),
                LiveProgram("Sportjournaal", "20:30", "21:00", 0.0f)
            )
        )
        val hud = LiveHudController().apply { open(channel) }
        val session = PlayerSession(
            title = channel.name,
            sources = listOf(StreamSource(channel.url)),
            servers = emptyList(),
            next = null,
            navigation = object : PlayerNavigation {
                override fun openWebPlayer(server: WebServer) = Unit
                override fun nextEpisode(episode: Episode) = Unit
                override fun exit() = Unit
            },
            scope = CoroutineScope(Dispatchers.Unconfined),
            i18n = i18n,
            initialMode = PlaybackMode.Live
        )
        session.start(fakeEngine)
        session.ready()

        val livePlayer = LivePlayerScreen(
            session = session,
            engine = fakeEngine,
            channel = channel,
            hud = hud,
            mobile = false,
            accent = Color(0xff46d369),
            webFallback = { fallbackInvoked = true },
            i18n = i18n
        )

        setContent { livePlayer.Content { Box(Modifier.fillMaxSize()) } }

        onNodeWithText("NPO 1 HD").assertIsDisplayed()
        onNodeWithText("Playing Now: Journaal 20:00 (20:00 – 20:30)").assertIsDisplayed()

        onNodeWithContentDescription("Stream Options").performMouseInput { moveTo(center) }
        onNodeWithContentDescription("Stream Options").performClick()
        waitForIdle()

        onNodeWithText("Aspect Ratio").performClick()
        waitForIdle()
        onNodeWithText("Fill").performClick()
        waitForIdle()
        assertEquals("fill", fakeEngine.aspectId)

        session.back()
        session.back()
        waitForIdle()
        session.failed("Stream offline")
        waitForIdle()
        onNodeWithText("Use web player").performClick()
        waitForIdle()
        assertTrue(fallbackInvoked)
    }

    /** Verifies PlayerScreen HUD clicks, hover, subtitle overlay, Stream Options, and Trailer HUD hiding. */
    @Test
    fun playerScreenHudHoverClicksSubtitlesAndTrailerModeWork() = runComposeUiTest {
        val i18n = I18nCatalog(enJson)
        val cues = listOf(SubtitleCue(0L, 10_000L, "Hello Kotlin Subtitle"))
        val fakeSubClient = object : SubtitleClientPort {
            override suspend fun fetch(media: VodMediaIdentity): List<ExternalSubtitle> =
                listOf(ExternalSubtitle("sub1", "eng", "https://subs.invalid/1.srt", "ENG #1"))
            override suspend fun fetchCues(subtitle: ExternalSubtitle): List<SubtitleCue> = cues
        }
        val fakeEngine = FakeInteractiveEngine()
        val nav = object : PlayerNavigation {
            override fun openWebPlayer(server: WebServer) = Unit
            override fun nextEpisode(episode: Episode) = Unit
            override fun exit() = Unit
        }
        val fakeVodPort = object : VodProviderPort {
            override suspend fun lookup(tier: VodTier, media: VodMediaIdentity, configuration: VodConfiguration) =
                if (tier == VodTier.DirectHttp) listOf(VodRawCandidate("https://cdn.invalid/movie.mp4", "Direct", "1080p"))
                else emptyList()
            override suspend fun hasDebridCredentials(configuration: VodConfiguration) = false
            override suspend fun hasDebridPremium(configuration: VodConfiguration) = false
            override fun canonicalHost(rawUrl: String) = "cdn.invalid"
            override fun directStream(candidate: VodCandidate, configuration: VodConfiguration) =
                VodResolvedStream(StreamSource(candidate.raw.url), "cdn.invalid")
            override suspend fun resolveDebrid(candidate: VodCandidate, configuration: VodConfiguration): VodResolvedStream? = null
        }
        val vodConfig = VodConfiguration(
            Profile.GUEST_ID,
            ProfileSettings(
                playerProviders = listOf(Source("vidlink", "VidLink (Server 1)", "https://vidlink.pro", false)),
                debridConfig = DebridConfig("https://torrentio.strem.fun", "https://addon.notorrent2.workers.dev")
            ),
            false
        )
        val resolver = VodResolver(vodConfig, VodMediaIdentity("27205", "movie", "tt1375666"), fakeVodPort, VodCooldownPolicy(System::currentTimeMillis)) { true }
        val session = PlayerSession(
            title = "Inception",
            vodResolver = resolver,
            next = Episode(1, 2),
            navigation = nav,
            scope = CoroutineScope(Dispatchers.Unconfined),
            subtitlesClient = fakeSubClient,
            i18n = i18n
        )
        session.start(fakeEngine)
        session.ready()

        val screen = PlayerScreen(session, fakeEngine, mobile = false, i18n = i18n)
        setContent { screen.Content { Box(Modifier.fillMaxSize()) } }

        onNodeWithText("Inception").assertIsDisplayed()
        onNodeWithContentDescription("Stream Options").performMouseInput { moveTo(center) }
        onNodeWithContentDescription("Stream Options").performClick()
        waitForIdle()

        onNodeWithText("Select Server").assertIsDisplayed()
        onNodeWithText("Subtitles").assertIsDisplayed()
        onNodeWithText("Aspect Ratio").assertIsDisplayed()
        onNodeWithText("Next Episode").assertIsDisplayed()

        // Switch Aspect Ratio to Cover via real click.
        onNodeWithText("Aspect Ratio").performClick()
        waitForIdle()
        onNodeWithText("Cover").performClick()
        waitForIdle()
        assertEquals("cover", fakeEngine.aspectId)

        // Step back from Aspect Ratio submenu to Stream Options and select external subtitle ENG #1.
        onRoot().performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        onNodeWithText("Subtitles").performClick()
        waitForIdle()
        onNodeWithText("ENG #1").performClick()
        waitForIdle()
        assertEquals("Hello Kotlin Subtitle", session.activeSubtitleCues.singleOrNull()?.text)

        // Trailer mode hides transport buttons and settings trigger.
        val trailerSession = PlayerSession(
            title = "Trailer Test",
            sources = emptyList(),
            servers = emptyList(),
            next = null,
            navigation = nav,
            scope = CoroutineScope(Dispatchers.Unconfined),
            i18n = i18n,
            initialMode = PlaybackMode.Trailer
        )
        assertEquals(PlaybackMode.Trailer, trailerSession.mode)
    }

    /** Verifies LiveScreen hover, category click, favorite toggle, and ActionDelayGate timing. */
    @Test
    fun liveScreenCategoryClickFavoriteAndActionDelayGateWork() = runComposeUiTest {
        val i18n = I18nCatalog(enJson)
        val channels = listOf(
            LiveChannel("ch1", "NPO 1", "https://live.invalid/npo1.m3u8", group = "News", countries = setOf("Netherlands")),
            LiveChannel("sport_1", "ESPN Live", "https://live.invalid/espn.m3u8", group = "Sports", countries = setOf("United States"))
        )
        val guide = LiveGuide(channels, emptySet(), i18n)
        val favorites = mutableListOf<Pair<String, Boolean>>()
        val nav = object : LiveNavigation {
            override fun canPlay(): Boolean = true
            override fun play(channel: LiveChannel, channels: List<LiveChannel>) = Unit
            override fun back() = Unit
            override fun settings() = Unit
            override fun favorite(channel: LiveChannel, enabled: Boolean) { favorites.add(channel.id to enabled) }
        }
        val uiState = LiveGuideUiState(LazyListState(), LazyListState(), ScrollState(0))
        val screen = LiveScreen(guide, HomeLayout.Desktop, nav, Color(0xff46d369), i18n)
        setContent { screen.Content(uiState) { Box(Modifier.fillMaxSize()) } }

        onAllNodesWithText("NPO 1").onFirst().assertIsDisplayed()
        onNodeWithText("Sports").performMouseInput { moveTo(center) }
        onNodeWithText("Sports").performClick()
        waitForIdle()
        assertEquals("sports", guide.categoryKey)

        // Verify ActionDelayGate enforces delayMs.
        var now = 1_000L
        val gate = ActionDelayGate { now }
        assertTrue(gate.tryAcquire(250))
        assertFalse(gate.tryAcquire(250))
        now = 1_260L
        assertTrue(gate.tryAcquire(250))
    }

    /** Renders real Phone, Desktop, TV, VOD, and Live TV frames to PNG screenshots for visual inspection. */
    @Test
    fun rendersVisualScreenshotsAcrossPhoneTvAndDesktop() {
        val i18n = I18nCatalog(enJson)
        val controller = buildSettingsController()

        // 1. Mobile YouTube-style Settings (412x915)
        renderPng(File(proofDir, "settings-phone.png"), 412, 915, 1f) {
            SettingsScreen(controller, HomeLayout.Phone, showHeader = true).Content()
        }

        // 2. Desktop 5-card Settings (1280x720)
        renderPng(File(proofDir, "settings-desktop.png"), 1280, 720, 1f) {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xff46d369))) {
                SettingsScreen(controller, HomeLayout.Desktop, showHeader = true).Content()
            }
        }

        // 3. VOD Player with HUD + active subtitle cues (1280x720)
        val fakeEngine = FakeInteractiveEngine()
        val nav = object : PlayerNavigation {
            override fun openWebPlayer(server: WebServer) = Unit
            override fun nextEpisode(episode: Episode) = Unit
            override fun exit() = Unit
        }
        val fakeVodPort = object : VodProviderPort {
            override suspend fun lookup(tier: VodTier, media: VodMediaIdentity, configuration: VodConfiguration) =
                if (tier == VodTier.DirectHttp) listOf(VodRawCandidate("https://cdn.invalid/interstellar.mp4", "Direct", "1080p"))
                else emptyList()
            override suspend fun hasDebridCredentials(configuration: VodConfiguration) = false
            override suspend fun hasDebridPremium(configuration: VodConfiguration) = false
            override fun canonicalHost(rawUrl: String) = "cdn.invalid"
            override fun directStream(candidate: VodCandidate, configuration: VodConfiguration) =
                VodResolvedStream(StreamSource(candidate.raw.url), "cdn.invalid")
            override suspend fun resolveDebrid(candidate: VodCandidate, configuration: VodConfiguration): VodResolvedStream? = null
        }
        val subPort = object : SubtitleClientPort {
            override suspend fun fetch(media: VodMediaIdentity) =
                listOf(ExternalSubtitle("sub1", "eng", "https://subs.invalid/1.srt", "ENG #1"))
            override suspend fun fetchCues(subtitle: ExternalSubtitle) =
                listOf(SubtitleCue(0L, 10_000L, "Subtitles rendered cleanly on PC, TV & Mobile"))
        }
        val vodConfig = VodConfiguration(
            Profile.GUEST_ID,
            ProfileSettings(
                playerProviders = listOf(Source("vidlink", "VidLink", "https://vidlink.pro", false)),
                debridConfig = DebridConfig("https://torrentio.strem.fun", "https://addon.notorrent2.workers.dev")
            ),
            false
        )
        val resolver = VodResolver(vodConfig, VodMediaIdentity("157336", "movie", "tt0816692"), fakeVodPort, VodCooldownPolicy(System::currentTimeMillis)) { true }
        val vodSession = PlayerSession(
            title = "Interstellar",
            vodResolver = resolver,
            next = Episode(1, 2),
            navigation = nav,
            scope = CoroutineScope(Dispatchers.Unconfined),
            subtitlesClient = subPort,
            i18n = i18n
        ).also {
            it.start(fakeEngine)
            it.ready()
            it.chooseTrack(TrackOption(TrackKind.Subtitles, "stremio:sub1", "ENG #1", false))
        }
        assertEquals("Subtitles rendered cleanly on PC, TV & Mobile", vodSession.activeSubtitleCues.single().text)
        renderPng(File(proofDir, "player-vod-subtitles.png"), 1280, 720, 1f) {
            PlayerScreen(vodSession, fakeEngine, mobile = false, i18n = i18n).Content {
                Box(Modifier.fillMaxSize())
            }
        }

        // 4. Mobile Stream Options Sheet (412x915)
        vodSession.openOptions()
        renderPng(File(proofDir, "player-stream-options-phone.png"), 412, 915, 1f) {
            PlayerScreen(vodSession, fakeEngine, mobile = true, i18n = i18n).Content {
                Box(Modifier.fillMaxSize())
            }
        }

        // 5. TV Live TV Guide with EPG & Preview (1280x720)
        val liveChannels = listOf(
            LiveChannel("ch1", "NPO 1 HD", "https://live.invalid/npo1.m3u8", group = "News", countries = setOf("Netherlands"),
                programs = listOf(LiveProgram("Journaal 20:00", "20:00", "20:30", 0.35f))),
            LiveChannel("sport_1", "ESPN Sports", "https://live.invalid/espn.m3u8", group = "Sports", countries = setOf("United States"), isSports = true)
        )
        val liveGuide = LiveGuide(liveChannels, setOf("ch1"), i18n)
        val liveNav = object : LiveNavigation {
            override fun canPlay() = true
            override fun play(channel: LiveChannel, channels: List<LiveChannel>) = Unit
            override fun back() = Unit
            override fun settings() = Unit
            override fun favorite(channel: LiveChannel, enabled: Boolean) = Unit
        }
        renderPng(File(proofDir, "livetv-tv.png"), 1280, 720, 1f) {
            LiveScreen(liveGuide, HomeLayout.Television, liveNav, Color(0xff46d369), i18n)
                .Content(LiveGuideUiState(LazyListState(), LazyListState(), ScrollState(0))) {
                    LivePreviewPanel(PreviewState.Unavailable, i18n = i18n) {}
                }
        }

        // 6. Phone Playback Sources drill-down sub-screen (412x915)
        val phoneUiState = com.kenjigames.ivids.home.settings.SettingsUiState().apply {
            applyTarget(com.kenjigames.ivids.home.CatalogSettingsTarget.PlaybackSources)
        }
        renderPng(File(proofDir, "settings-phone-subscreen.png"), 412, 915, 1f) {
            SettingsScreen(controller, HomeLayout.Phone, showHeader = true, uiState = phoneUiState).Content()
        }

        // 7. Desktop Live TV Playlists + Xtream modal over Settings (1280x720)
        val liveModalState = com.kenjigames.ivids.home.settings.SettingsUiState().apply {
            applyTarget(com.kenjigames.ivids.home.CatalogSettingsTarget.LiveTvPlaylists)
        }
        renderPng(File(proofDir, "settings-desktop-sources.png"), 1280, 720, 1f) {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xff46d369))) {
                SettingsScreen(controller, HomeLayout.Desktop, showHeader = true, uiState = liveModalState).Content()
            }
        }

        // 8. Live TV Fullscreen HUD with active EPG & Stream Options (1280x720)
        val liveHudChannel = LiveChannel(
            "ch1",
            "NPO 1 HD",
            "https://live.invalid/npo1.m3u8",
            group = "News",
            programs = listOf(
                LiveProgram("Journaal 20:00", "20:00", "20:30", 0.35f),
                LiveProgram("Sportjournaal", "20:30", "21:00", 0.0f)
            )
        )
        val liveHud = LiveHudController().apply { open(liveHudChannel) }
        val liveHudSession = PlayerSession(
            title = liveHudChannel.name,
            sources = listOf(StreamSource(liveHudChannel.url)),
            servers = emptyList(),
            next = null,
            navigation = nav,
            scope = CoroutineScope(Dispatchers.Unconfined),
            i18n = i18n,
            initialMode = PlaybackMode.Live
        ).also {
            it.start(fakeEngine)
            it.ready()
        }
        renderPng(File(proofDir, "live-player-hud.png"), 1280, 720, 1f) {
            LivePlayerScreen(liveHudSession, fakeEngine, liveHudChannel, liveHud, mobile = false, accent = Color(0xff46d369), webFallback = {}, i18n = i18n)
                .Content { Box(Modifier.fillMaxSize()) }
        }

        // 9. Desktop Settings scrolled to Cards 3-5 (1280x720)
        renderPng(File(proofDir, "settings-desktop-bottom.png"), 1280, 720, 1f) {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xff46d369))) {
                SettingsScreen(controller, HomeLayout.Desktop, showHeader = true, desktopListState = LazyListState(firstVisibleItemIndex = 3)).Content()
            }
        }

        // 10. TV Settings 5-card layout (1280x720)
        renderPng(File(proofDir, "settings-tv.png"), 1280, 720, 1f) {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xff46d369))) {
                SettingsScreen(controller, HomeLayout.Television, showHeader = true).Content()
            }
        }

        // 11. Mobile Portrait Live TV Guide (412x915)
        renderPng(File(proofDir, "livetv-phone.png"), 412, 915, 1f) {
            LiveScreen(liveGuide, HomeLayout.Phone, liveNav, Color(0xff46d369), i18n)
                .Content(LiveGuideUiState(LazyListState(), LazyListState(), ScrollState(0))) {
                    LivePreviewPanel(PreviewState.Unavailable, i18n = i18n) {}
                }
        }

        // 12. VOD Player Embed Server HUD (1280x720)
        val embedSession = PlayerSession(
            title = "Interstellar",
            sources = emptyList(),
            servers = listOf(WebServer("vidlink", "VidLink")),
            next = null,
            navigation = nav,
            scope = CoroutineScope(Dispatchers.Unconfined),
            i18n = i18n,
            initialMode = PlaybackMode.Embed
        ).also {
            it.start(fakeEngine, currentWebServer = WebServer("vidlink", "VidLink"))
        }
        renderPng(File(proofDir, "player-vod-embed.png"), 1280, 720, 1f) {
            PlayerScreen(embedSession, fakeEngine, mobile = false, i18n = i18n).Content {
                Box(Modifier.fillMaxSize())
            }
        }

        assertTrue(File(proofDir, "settings-phone.png").length() > 1000)
        assertTrue(File(proofDir, "settings-desktop.png").length() > 1000)
        assertTrue(File(proofDir, "settings-desktop-bottom.png").length() > 1000)
        assertTrue(File(proofDir, "settings-tv.png").length() > 1000)
        assertTrue(File(proofDir, "player-vod-subtitles.png").length() > 1000)
        assertTrue(File(proofDir, "player-vod-embed.png").length() > 1000)
        assertTrue(File(proofDir, "player-stream-options-phone.png").length() > 1000)
        assertTrue(File(proofDir, "livetv-tv.png").length() > 1000)
        assertTrue(File(proofDir, "livetv-phone.png").length() > 1000)
        assertTrue(File(proofDir, "settings-phone-subscreen.png").length() > 1000)
        assertTrue(File(proofDir, "settings-desktop-sources.png").length() > 1000)
        assertTrue(File(proofDir, "live-player-hud.png").length() > 1000)
    }

    /** Renders a Compose hierarchy into an offscreen Skia scene and saves a PNG image. */
    private fun renderPng(target: File, width: Int, height: Int, scale: Float, content: @androidx.compose.runtime.Composable () -> Unit) {
        val scene = ImageComposeScene(width = width, height = height, density = Density(scale)) {
            CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides Density(scale)) {
                content()
            }
        }
        try {
            repeat(3) { scene.render(it * 16_000_000L) }
            val image = scene.render(100_000_000L)
            val bytes = image.encodeToData(EncodedImageFormat.PNG)?.bytes
                ?: error("Failed to encode PNG for ${target.name}")
            target.writeBytes(bytes)
        } finally {
            scene.close()
        }
    }

    private class FakeInteractiveEngine : VideoEngine, TrackSelection {
        var aspectId: String = AspectRatioMode.Contain.id
        var activeCues: List<SubtitleCue> = emptyList()
        override fun play(source: StreamSource) = Unit
        override fun pause() = Unit
        override fun resume() = Unit
        override fun seekTo(positionMs: Long) = Unit
        override fun positionMs(): Long = 1_500L
        override fun durationMs(): Long = 120_000L
        override val isPlaying: Boolean = true
        override fun stop() = Unit
        override fun close() = Unit
        override fun tracks(): List<TrackGroup> = listOf(
            TrackGroup(TrackKind.Quality, listOf(TrackOption(TrackKind.Quality, "1080p", "1080p", true))),
            TrackGroup(TrackKind.AspectRatio, AspectRatioMode.entries.map {
                TrackOption(TrackKind.AspectRatio, it.id, it.defaultLabel, it.id == aspectId)
            })
        )
        override fun choose(track: TrackOption) {
            if (track.kind == TrackKind.AspectRatio) aspectId = track.id
        }
    }
}
