package com.kenjigames.ivids.home.settings

import app.cash.sqldelight.Transacter
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import com.kenjigames.ivids.data.GlobalSettings
import com.kenjigames.ivids.data.I18nCatalog
import com.kenjigames.ivids.data.LibraryStore
import com.kenjigames.ivids.data.Profile
import com.kenjigames.ivids.data.SecurePreferenceStore
import com.kenjigames.ivids.data.SettingsRepository
import com.kenjigames.ivids.data.Source
import com.kenjigames.ivids.home.CatalogSettingsTarget
import com.kenjigames.ivids.home.HomeLayout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Verifies [SettingsController] validation/persistence and [AppUpdateClient] version comparison and GitHub parsing. */
class SettingsControllerTest {
    private val enCatalog = I18nCatalog("""{"settings":{"title":"Settings","urlRequired":"URL required"}}""")

    /** Verifies language updates, catalog reloader invocation, UI scale clamping, and accent color validation. */
    @Test
    fun appearanceSettingsValidateClampAndNotify() {
        val secure = FakeSecureStore()
        val driver = FakeSettingsSqlDriver()
        val repo = SettingsRepository({ LibraryStore(driver) }, secure)
        var appearanceChanges = 0
        val controller = SettingsController(
            repository = repo,
            initialCatalog = enCatalog,
            platformLabel = "Windows",
            installedVersion = "v0.6.18",
            catalogLoader = { code -> I18nCatalog("""{"settings":{"title":"Title-$code"}}""") },
            onAppearanceChanged = { appearanceChanges++ }
        )

        assertIs<SettingsUpdateResult.Invalid>(controller.updateLanguage("xx"))
        assertIs<SettingsUpdateResult.Saved>(controller.updateLanguage("nl"))
        assertEquals("nl", controller.globalSettings.language)
        assertEquals("Title-nl", controller.text("settings.title"))

        assertEquals("1.1", controller.adjustUiScale(0.1))
        assertEquals("110%", controller.uiScalePercentLabel())
        assertEquals("2.0", controller.adjustUiScale(5.0))
        assertEquals("0.5", controller.updateUiScale("0.1"))

        assertIs<SettingsUpdateResult.Invalid>(controller.updateAccentColor("green"))
        assertIs<SettingsUpdateResult.Invalid>(controller.updateAccentColor("#12345"))
        assertIs<SettingsUpdateResult.Saved>(controller.updateAccentColor("#e50914"))
        assertEquals("#e50914", controller.accentColorHex)
        assertEquals(5, appearanceChanges)
    }

    /** Verifies URL validation, custom source saving, Debrid `.env` readiness, and Xtream updates. */
    @Test
    fun sourceDebridAndXtreamValidationAndPersistence() {
        val secure = FakeSecureStore(envToken = "dev-token")
        val driver = FakeSettingsSqlDriver()
        val repo = SettingsRepository({ LibraryStore(driver) }, secure)
        val controller = SettingsController(repo, enCatalog, "Android", "v0.6.18", Profile.GUEST_ID)

        assertTrue(SettingsController.isValidHttpUrl("https://vidlink.pro/embed/123"))
        assertTrue(SettingsController.isValidHttpUrl("http://192.168.1.10:8080/live"))
        assertFalse(SettingsController.isValidHttpUrl(""))
        assertFalse(SettingsController.isValidHttpUrl("ftp://example.com"))
        assertFalse(SettingsController.isValidHttpUrl("https://invalid host.com"))

        // Reject empty or invalid provider URLs without mutating saved state.
        assertIs<SettingsUpdateResult.Invalid>(controller.savePlayerProviders(emptyList()))
        assertIs<SettingsUpdateResult.Invalid>(
            controller.savePlayerProviders(listOf(Source("s1", "Bad", "not-a-url", true)))
        )
        assertIs<SettingsUpdateResult.Saved>(
            controller.savePlayerProviders(listOf(Source("s1", "Primary", "https://vid.example.com", true)))
        )
        assertEquals("https://vid.example.com", controller.profileSnapshot.settings.playerBaseUrl)

        // Adult content and data saver toggles persist cleanly.
        assertIs<SettingsUpdateResult.Saved>(controller.updateAdultContent(true))
        assertTrue(controller.profileSnapshot.settings.includeAdult)
        assertIs<SettingsUpdateResult.Saved>(controller.updateDataSaver(true))
        assertTrue(controller.profileSnapshot.settings.dataSaver)

        // Source order normalizes duplicates and preserves all three canonical tiers.
        controller.updateSourceOrder(listOf("embed_servers", "embed_servers"))
        assertEquals(
            listOf("embed_servers", "direct_http", "debrid_primary"),
            controller.profileSnapshot.settings.playbackSourceOrder
        )
        assertTrue(controller.profileSnapshot.settings.hasCustomSourceOrder)

        // Debrid URL validation and API key storage.
        assertIs<SettingsUpdateResult.Invalid>(
            controller.saveDebridConfig("key", "bad-url", "https://addon.example.com")
        )
        assertIs<SettingsUpdateResult.Saved>(
            controller.saveDebridConfig("my-rd-key", "https://torrentio.example.com", "https://http.example.com")
        )
        assertTrue(controller.profileSnapshot.apiKeyConfigured)
        assertEquals("my-rd-key", controller.loadDebridApiKey())

        // M3U allows empty list, rejects invalid URLs, and saves valid ones.
        assertIs<SettingsUpdateResult.Invalid>(
            controller.saveM3uPlaylists(listOf(Source("m1", "Broken", "invalid", true)))
        )
        assertIs<SettingsUpdateResult.Saved>(
            controller.saveM3uPlaylists(listOf(Source("m1", "IPTV", "https://iptv.example.com/list.m3u", true)))
        )
        assertEquals(1, controller.profileSnapshot.settings.m3uPlaylists.size)
        assertIs<SettingsUpdateResult.Saved>(controller.saveM3uPlaylists(emptyList()))
        assertTrue(controller.profileSnapshot.settings.m3uPlaylists.isEmpty())

        // Xtream rejects invalid schemes or partial credentials, saves valid credentials, and clears when blank.
        assertIs<SettingsUpdateResult.Invalid>(controller.saveXtreamConfig("ftp://x.test", "user", "pass"))
        assertIs<SettingsUpdateResult.Invalid>(controller.saveXtreamConfig("https://x.test", "user", ""))
        assertIs<SettingsUpdateResult.Saved>(controller.saveXtreamConfig("https://x.test:8080", "user", "pass"))
        assertNotNull(controller.profileSnapshot.xtream)
        assertIs<SettingsUpdateResult.Saved>(controller.saveXtreamConfig("", "", ""))
        assertNull(controller.profileSnapshot.xtream)

        // Update mode & response delay validation.
        assertIs<SettingsUpdateResult.Invalid>(controller.updateUpdateMode("nightly"))
        assertIs<SettingsUpdateResult.Saved>(controller.updateUpdateMode("advanced"))
        assertIs<SettingsUpdateResult.Invalid>(controller.updateDelayAction(-1))
        assertIs<SettingsUpdateResult.Invalid>(controller.updateDelayAction(2001))
        assertIs<SettingsUpdateResult.Saved>(controller.updateDelayAction(250))
        assertEquals(250, controller.globalSettings.delayAction)
    }

    /** Verifies [SettingsScreen.handleBack] pops open modals first, then Phone sub-screens, before returning false. */
    @Test
    fun settingsScreenHandleBackPopsModalThenSubscreen() {
        val secure = FakeSecureStore()
        val driver = FakeSettingsSqlDriver()
        val repo = SettingsRepository({ LibraryStore(driver) }, secure)
        val controller = SettingsController(repo, enCatalog, "Android", "v0.6.18", Profile.GUEST_ID)

        val phoneSubscreenScreen = SettingsScreen(
            controller = controller,
            layout = HomeLayout.Phone,
            initialTarget = CatalogSettingsTarget.Appearance
        )
        assertTrue(phoneSubscreenScreen.handleBack())
        assertFalse(phoneSubscreenScreen.handleBack())

        val modalScreen = SettingsScreen(
            controller = controller,
            layout = HomeLayout.Desktop,
            initialTarget = CatalogSettingsTarget.Language,
            showHeader = false
        )
        assertTrue(modalScreen.handleBack())
        assertFalse(modalScreen.handleBack())

        val uiState = SettingsUiState()
        uiState.openSubscreen(PhoneCategorySubscreen.Updates)
        uiState.openModal(SettingsModalRoute.UpdateMode)
        val stackedScreen = SettingsScreen(
            controller = controller,
            layout = HomeLayout.Phone,
            uiState = uiState
        )
        assertTrue(stackedScreen.handleBack())
        assertFalse(uiState.hasActiveModal)
        assertTrue(uiState.hasPhoneSubscreen)
        assertTrue(stackedScreen.handleBack())
        assertFalse(uiState.hasPhoneSubscreen)
        assertFalse(stackedScreen.handleBack())
    }

    /** Verifies semantic version comparison, platform asset selection, and GitHub API payload parsing. */
    @Test
    fun appUpdateClientVersionComparisonAndReleaseCheck() {
        assertTrue(AppUpdateClient.isNewerVersion("v0.6.18", "v0.6.19"))
        assertTrue(AppUpdateClient.isNewerVersion("0.6.18", "v0.7.0"))
        assertTrue(AppUpdateClient.isNewerVersion("v0.6.18-beta.1", "v0.6.18"))
        assertFalse(AppUpdateClient.isNewerVersion("v0.6.18", "v0.6.18"))
        assertFalse(AppUpdateClient.isNewerVersion("v0.6.19", "v0.6.18"))
        assertEquals(0, AppUpdateClient.compareVersions("v1.2", "1.2.0"))

        val releaseJson = """
            {
              "tag_name": "v0.6.19",
              "name": "IVIDS v0.6.19",
              "body": "- Native KMP Settings",
              "html_url": "https://github.com/kenjikellens/IVIDS/releases/tag/v0.6.19",
              "published_at": "2026-12-30T12:00:00Z",
              "prerelease": false,
              "assets": [
                {"name": "IVIDS-mobile.apk", "browser_download_url": "https://example.test/mobile.apk", "size": 100},
                {"name": "IVIDS-tv.apk", "browser_download_url": "https://example.test/tv.apk", "size": 110},
                {"name": "IVIDS-Setup.exe", "browser_download_url": "https://example.test/IVIDS.exe", "size": 200}
              ]
            }
        """.trimIndent()
        val parsed = AppUpdateClient.parseRelease(Json.parseToJsonElement(releaseJson).jsonObject)
        assertNotNull(parsed)
        assertEquals("IVIDS-Setup.exe", AppUpdateClient.selectPlatformAsset(parsed, "Windows")?.name)
        assertEquals("IVIDS-mobile.apk", AppUpdateClient.selectPlatformAsset(parsed, "Android", isTv = false)?.name)
        assertEquals("IVIDS-tv.apk", AppUpdateClient.selectPlatformAsset(parsed, "Android", isTv = true)?.name)

        val client = AppUpdateClient { url ->
            if (url.endsWith("/latest")) releaseJson else "[$releaseJson]"
        }
        try {
            val available = runImmediate { client.checkForUpdates("v0.6.18", "manual", "Windows") }
            assertIs<UpdateCheckResult.UpdateAvailable>(available)
            assertEquals("v0.6.19", available.release.tagName)
            assertEquals("IVIDS-Setup.exe", available.asset?.name)

            val upToDate = runImmediate { client.checkForUpdates("v0.6.19", "manual", "Windows") }
            assertIs<UpdateCheckResult.UpToDate>(upToDate)

            val devList = runImmediate { client.checkForUpdates("v0.6.18", "advanced", "Android") }
            assertIs<UpdateCheckResult.DeveloperList>(devList)
            assertEquals(1, devList.releases.size)
        } finally {
            client.close()
        }
    }

    /** Executes an immediate-completing suspend block synchronously inside multiplatform `commonTest`. */
    private fun <T> runImmediate(block: suspend () -> T): T {
        var outcome: Result<T>? = null
        block.startCoroutine(Continuation(EmptyCoroutineContext) { outcome = it })
        return outcome!!.getOrThrow()
    }

    private class FakeSecureStore(private val envToken: String? = null) : SecurePreferenceStore {
        private val map = mutableMapOf<String, String>()

        override fun getString(key: String): String? = map[key]

        override fun setString(key: String, value: String): Boolean {
            map[key] = value
            return true
        }

        override fun hasEnvDebridBackup(): Boolean = !envToken.isNullOrBlank()

        override fun resolveEnvDebridToken(): String? = envToken
    }

    /** Minimal in-memory [SqlDriver] supporting [LibraryStore.globalSettings] and [LibraryStore.updateGlobalSettings]. */
    private class FakeSettingsSqlDriver : SqlDriver {
        private var activeId: String = Profile.GUEST_ID
        private var language: String = GlobalSettings().language
        private var updateMode: String = GlobalSettings().updateMode
        private var uiScale: String = GlobalSettings().uiScale
        private var delayAction: Long = GlobalSettings().delayAction.toLong()
        private var initialized = false
        private var currentTransaction: Transacter.Transaction? = null

        override fun close() = Unit

        override fun currentTransaction(): Transacter.Transaction? = currentTransaction

        override fun newTransaction(): QueryResult<Transacter.Transaction> {
            val tx = object : Transacter.Transaction() {
                override val enclosingTransaction: Transacter.Transaction? = null
                override fun endTransaction(successful: Boolean): QueryResult<Unit> {
                    currentTransaction = null
                    return QueryResult.Unit
                }
            }
            currentTransaction = tx
            return QueryResult.Value(tx)
        }

        override fun addListener(vararg queryKeys: String, listener: app.cash.sqldelight.Query.Listener) = Unit

        override fun removeListener(vararg queryKeys: String, listener: app.cash.sqldelight.Query.Listener) = Unit

        override fun notifyListeners(vararg queryKeys: String) = Unit

        override fun execute(
            identifier: Int?,
            sql: String,
            parameters: Int,
            binders: (SqlPreparedStatement.() -> Unit)?
        ): QueryResult<Long> {
            val bound = mutableMapOf<Int, Any?>()
            if (binders != null) {
                val recorder = object : SqlPreparedStatement {
                    override fun bindBoolean(index: Int, boolean: Boolean?) { bound[index] = boolean }
                    override fun bindBytes(index: Int, bytes: ByteArray?) { bound[index] = bytes }
                    override fun bindDouble(index: Int, double: Double?) { bound[index] = double }
                    override fun bindLong(index: Int, long: Long?) { bound[index] = long }
                    override fun bindString(index: Int, string: String?) { bound[index] = string }
                }
                recorder.binders()
            }
            when {
                sql.startsWith("INSERT OR IGNORE INTO installation") && !initialized -> {
                    activeId = (bound[0] as? String) ?: activeId
                    language = (bound[1] as? String) ?: language
                    updateMode = (bound[2] as? String) ?: updateMode
                    uiScale = (bound[3] as? String) ?: uiScale
                    delayAction = (bound[4] as? Long) ?: delayAction
                    initialized = true
                }
                sql.startsWith("UPDATE installation SET") -> {
                    activeId = (bound[0] as? String) ?: activeId
                    (bound[1] as? String)?.let { language = it }
                    (bound[2] as? String)?.let { updateMode = it }
                    (bound[3] as? String)?.let { uiScale = it }
                    (bound[4] as? Long)?.let { delayAction = it }
                    initialized = true
                }
            }
            return QueryResult.Value(1L)
        }

        override fun <R> executeQuery(
            identifier: Int?,
            sql: String,
            mapper: (SqlCursor) -> QueryResult<R>,
            parameters: Int,
            binders: (SqlPreparedStatement.() -> Unit)?
        ): QueryResult<R> {
            var consumed = false
            val cursor = object : SqlCursor {
                override fun next(): QueryResult<Boolean> {
                    val hasRow = initialized && !consumed && sql.contains("FROM installation")
                    consumed = true
                    return QueryResult.Value(hasRow)
                }

                override fun getString(index: Int): String? = when (index) {
                    1 -> activeId
                    2 -> language
                    3 -> updateMode
                    4 -> uiScale
                    else -> null
                }

                override fun getLong(index: Int): Long? = when (index) {
                    0 -> 1L
                    5 -> delayAction
                    else -> null
                }

                override fun getBytes(index: Int): ByteArray? = null
                override fun getDouble(index: Int): Double? = null
                override fun getBoolean(index: Int): Boolean? = null
            }
            return mapper(cursor)
        }
    }
}
