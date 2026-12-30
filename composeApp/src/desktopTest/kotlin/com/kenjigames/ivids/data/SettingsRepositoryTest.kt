package com.kenjigames.ivids.data

import com.sun.jna.platform.win32.Crypt32Util
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Verifies [I18nCatalog] localization fallback and [SettingsRepository] encrypted persistence round-trips. */
class SettingsRepositoryTest {
    private val folder = createTempDirectory("ivids-settings-repo").toFile()
    private val factory = DesktopLibrary(folder)

    /** Removes the temporary test SQLite directory after each test. */
    @AfterTest
    fun clean() {
        folder.deleteRecursively()
    }

    /** Verifies 37 supported languages, RTL detection, English fallback, and placeholder substitution. */
    @Test
    fun i18nCatalogResolvesFallbacksFormattingAndRtl() {
        assertEquals(37, I18nCatalog.AVAILABLE_LANGUAGES.size)
        val fallback = """{"settings":{"title":"Settings","serversCount":"{count} Servers","empty":"   "}}"""
        val primary = """{"settings":{"title":"Instellingen"}}"""
        val catalog = I18nCatalog(primary, fallback)

        assertEquals("Instellingen", catalog.text("settings.title", "Fallback"))
        assertEquals("{count} Servers", catalog.text("settings.serversCount", "Fallback"))
        assertEquals("Custom Default", catalog.text("settings.empty", "Custom Default"))
        assertEquals("Missing Key", catalog.text("settings.unknown", "Missing Key"))
        assertEquals("7 Servers", catalog.format("settings.serversCount", "0", "count" to "7"))
        assertTrue(catalog.isRtl("ar"))
        assertTrue(catalog.isRtl("FA"))
        assertTrue(catalog.isRtl("he"))
        assertFalse(catalog.isRtl("en"))
    }

    /** Verifies GlobalSettings round-trips through SecurePreferenceStore and SQLite with clamping. */
    @Test
    fun globalSettingsRoundTripAndClamping() {
        val secure = InMemorySecurePreferenceStore()
        val repo = SettingsRepository({ factory.open() }, secure)

        val initial = repo.loadGlobal()
        assertEquals("en", initial.language)
        assertEquals("1.0", initial.uiScale)
        assertEquals(100, initial.delayAction)

        repo.saveGlobal(GlobalSettings(language = "nl", updateMode = "advanced", uiScale = "3.4", delayAction = 5000))
        val reloaded = repo.loadGlobal()
        assertEquals("nl", reloaded.language)
        assertEquals("advanced", reloaded.updateMode)
        assertEquals("2.0", reloaded.uiScale)
        assertEquals(2000, reloaded.delayAction)

        // Ensure SQLite row also received the normalized values when secure store is absent.
        val dbOnlyRepo = SettingsRepository({ factory.open() }, InMemorySecurePreferenceStore())
        val fromDb = dbOnlyRepo.loadGlobal()
        assertEquals("nl", fromDb.language)
        assertEquals("2.0", fromDb.uiScale)
        assertEquals(2000, fromDb.delayAction)
    }

    /** Verifies profile settings, Real-Debrid key isolation, `.env` backup fallback, and Xtream lifecycle. */
    @Test
    fun profileSettingsRoundTripSecretsAndXtream() {
        val secure = InMemorySecurePreferenceStore(envBackupToken = "env-backup-token")
        val repo = SettingsRepository({ factory.open() }, secure)

        val initial = repo.loadProfile(Profile.GUEST_ID)
        assertFalse(initial.apiKeyConfigured)
        assertTrue(initial.envBackupAvailable)
        assertEquals("env-backup-token", repo.loadDebridApiKey(Profile.GUEST_ID))
        assertEquals(AppConstants.defaultPlayerProviders().size, initial.settings.playerProviders.size)

        val customProviders = listOf(Source("custom_1", "My Server", "https://stream.example.org/embed", true))
        val playlists = listOf(Source("m3u_1", "Main TV", "https://tv.example.org/list.m3u", true))
        val nextSettings = ProfileSettings(
            playerProviders = customProviders,
            debridConfig = DebridConfig("https://torrentio.example.org", "https://http.example.org"),
            uiScale = "0.2",
            accentColor = "#00d4ff",
            m3uPlaylists = playlists,
            includeAdult = true,
            dataSaver = true
        )
        repo.saveProfile(
            owner = "alice",
            settings = nextSettings,
            apiKeyUpdate = "rd-secret-key",
            xtreamUpdate = XtreamConfig("https://xtream.example.org:8080", "aliceUser", "alicePass")
        )

        val loaded = repo.loadProfile("alice")
        assertTrue(loaded.apiKeyConfigured)
        assertEquals("rd-secret-key", repo.loadDebridApiKey("alice"))
        assertEquals("#00d4ff", loaded.settings.accentColor)
        assertEquals("0.5", loaded.settings.uiScale)
        assertTrue(loaded.settings.includeAdult)
        assertTrue(loaded.settings.dataSaver)
        assertEquals(listOf("direct_http", "debrid_primary", "embed_servers"), loaded.settings.playbackSourceOrder)
        assertEquals("https://stream.example.org/embed", loaded.settings.playerBaseUrl)
        assertEquals("https://tv.example.org/list.m3u", loaded.settings.m3uUrl)
        assertNotNull(loaded.xtream)
        assertEquals("aliceUser", loaded.xtream?.username)

        // Updating non-secret settings without apiKeyUpdate preserves existing secret and Xtream credentials.
        repo.saveProfile("alice", loaded.settings)
        assertEquals("rd-secret-key", repo.loadDebridApiKey("alice"))
        assertNotNull(repo.loadProfile("alice").xtream)

        // Clearing Xtream removes only Xtream fields while preserving API key and preferences.
        repo.saveProfile("alice", loaded.settings, clearXtream = true)
        val afterClear = repo.loadProfile("alice")
        assertNull(afterClear.xtream)
        assertTrue(afterClear.apiKeyConfigured)

        // Snapshot, Source, and XtreamConfig toString representations must never leak credentials or URLs.
        val snapshotText = loaded.toString()
        assertFalse(snapshotText.contains("rd-secret-key"))
        assertFalse(snapshotText.contains("alicePass"))
        assertFalse(snapshotText.contains("https://tv.example.org/list.m3u"))
        assertEquals("XtreamConfig", loaded.xtream.toString())

        // Explicitly clearing the Real-Debrid API key removes the stored secret while falling back to env backup.
        repo.saveProfile("alice", afterClear.settings, apiKeyUpdate = "")
        val afterKeyCleared = repo.loadProfile("alice")
        assertFalse(afterKeyCleared.apiKeyConfigured)
        assertEquals("env-backup-token", repo.loadDebridApiKey("alice"))
    }

    /** Verifies legacy single `m3uUrl` payloads migrate automatically into `m3uPlaylists`. */
    @Test
    fun legacyM3uUrlMigratesIntoPlaylists() {
        val secure = InMemorySecurePreferenceStore()
        secure.setString("ivids-anon-settings", """{"m3uUrl":"https://legacy.example.org/iptv.m3u"}""")
        val repo = SettingsRepository({ factory.open() }, secure)

        val loaded = repo.loadProfile(Profile.GUEST_ID)
        assertEquals(1, loaded.settings.m3uPlaylists.size)
        assertEquals("https://legacy.example.org/iptv.m3u", loaded.settings.m3uPlaylists.single().url)
    }

    /** Verifies real Windows DPAPI encryption (`settings-v1.dpapi`) and Electron `live-v1.dpapi` bootstrapping. */
    @Test
    fun desktopSecurePreferenceStoreDpapiAndLegacyLiveFallbackRoundTrip() {
        if (!System.getProperty("os.name").orEmpty().contains("win", ignoreCase = true)) return

        val dpapiDir = createTempDirectory("ivids-dpapi-test").toFile()
        try {
            val transferId = "transfer-99"
            val libraryFile = java.io.File(dpapiDir, "library-v1.json")
            libraryFile.writeText(
                buildJsonObject {
                    put("version", 1)
                    put("activeId", "alice")
                    put("liveTransferId", transferId)
                    putJsonArray("searches") {}
                    putJsonArray("profiles") {
                        addJsonObject {
                            put("id", Profile.GUEST_ID)
                            put("name", "Guest")
                            put("color", "#46d369")
                            putJsonArray("playlists") {}
                            putJsonArray("history") {}
                            putJsonArray("favorites") {}
                        }
                        addJsonObject {
                            put("id", "alice")
                            put("name", "Alice")
                            put("color", "#00d4ff")
                            putJsonArray("playlists") {}
                            putJsonArray("history") {}
                            putJsonArray("favorites") {}
                        }
                    }
                    putJsonObject("global") {
                        put("language", "nl")
                        put("updateMode", "manual")
                        put("uiScale", "1.2")
                        put("delayAction", 250)
                    }
                }.toString()
            )
            val livePayload = buildJsonObject {
                put("owner", "alice")
                put("transferId", transferId)
                putJsonArray("urls") { add("https://tv.example.org/main.m3u") }
                putJsonObject("xtream") {
                    put("server", "https://xtream.example.org:8080")
                    put("user", "aliceUser")
                    put("password", "aliceSecret")
                }
            }.toString().toByteArray(Charsets.UTF_8)
            java.io.File(dpapiDir, "live-v1.dpapi").writeBytes(Crypt32Util.cryptProtectData(livePayload))

            val store = DesktopSecurePreferenceStore(dpapiDir)
            val repo = SettingsRepository({ DesktopLibrary(dpapiDir).open() }, store)

            val global = repo.loadGlobal()
            assertEquals("nl", global.language)
            assertEquals("1.2", global.uiScale)
            assertEquals(250, global.delayAction)

            val bootstrapped = repo.loadProfile("alice")
            assertEquals(1, bootstrapped.settings.m3uPlaylists.size)
            assertEquals("https://tv.example.org/main.m3u", bootstrapped.settings.m3uPlaylists.single().url)
            assertEquals("aliceUser", bootstrapped.xtream?.username)

            repo.saveProfile("alice", bootstrapped.settings, apiKeyUpdate = "dpapi-rd-key")
            val encryptedFile = java.io.File(dpapiDir, "settings-v1.dpapi")
            assertTrue(encryptedFile.isFile)
            assertFalse(encryptedFile.readText(Charsets.ISO_8859_1).contains("dpapi-rd-key"))
            assertEquals("dpapi-rd-key", repo.loadDebridApiKey("alice"))
        } finally {
            dpapiDir.deleteRecursively()
        }
    }

    private class InMemorySecurePreferenceStore(
        private val envBackupToken: String? = null
    ) : SecurePreferenceStore {
        private val entries = mutableMapOf<String, String>()

        override fun getString(key: String): String? = entries[key]

        override fun setString(key: String, value: String): Boolean {
            entries[key] = value
            return true
        }

        override fun hasEnvDebridBackup(): Boolean = !envBackupToken.isNullOrBlank()

        override fun resolveEnvDebridToken(): String? = envBackupToken
    }
}
