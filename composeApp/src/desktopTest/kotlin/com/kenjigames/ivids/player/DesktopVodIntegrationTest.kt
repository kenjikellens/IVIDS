package com.kenjigames.ivids.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.LayoutDirection
import com.kenjigames.ivids.data.DebridConfig
import com.kenjigames.ivids.data.I18nCatalog
import com.kenjigames.ivids.data.ProfileSettings
import com.kenjigames.ivids.data.Source
import com.kenjigames.ivids.player.vod.NetworkVodProvider
import com.kenjigames.ivids.player.vod.StreamProbe
import com.kenjigames.ivids.player.vod.VodCandidate
import com.kenjigames.ivids.player.vod.VodConfiguration
import com.kenjigames.ivids.player.vod.VodCooldownPolicy
import com.kenjigames.ivids.player.vod.VodHttpDateParser
import com.kenjigames.ivids.player.vod.VodMediaIdentity
import com.kenjigames.ivids.player.vod.VodRawCandidate
import com.kenjigames.ivids.player.vod.VodResolver
import com.kenjigames.ivids.player.vod.VodTier
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopVodIntegrationTest {
    @Test
    fun networkVodProviderQueriesRealDebridCachesUserAndResolvesMagnet() = runBlocking {
        val userCalls = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        val base = "http://127.0.0.1:$port"

        server.createContext("/rest/1.0/user") { exchange ->
            userCalls.incrementAndGet()
            val body = """{"type":"premium","premium":3600}""".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/rest/1.0/torrents/addMagnet") { exchange ->
            val body = """{"id":"TOR1"}""".toByteArray()
            exchange.sendResponseHeaders(201, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        val infoCalls = AtomicInteger(0)
        server.createContext("/rest/1.0/torrents/info/TOR1") { exchange ->
            val body = if (infoCalls.incrementAndGet() == 1) {
                """{"files":[{"id":10,"path":"/sample.mkv","bytes":100},{"id":20,"path":"/feature.mp4","bytes":5000}]}"""
            } else {
                """{"links":["https://real-debrid.com/d/LINK1"]}"""
            }.toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/rest/1.0/torrents/selectFiles/TOR1") { exchange ->
            exchange.sendResponseHeaders(204, -1)
            exchange.close()
        }
        server.createContext("/rest/1.0/unrestrict/link") { exchange ->
            val body = """{"download":"$base/cdn/feature.mp4"}""".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/stream/movie/tt0137523.json") { exchange ->
            val body = """{"streams":[{"url":"$base/direct.mp4","name":"Free","title":"1080p"}]}""".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()

        try {
            val settings = ProfileSettings(
                playerProviders = listOf(Source("vidlink", "VidLink", "https://vidlink.pro", false)),
                debridConfig = DebridConfig(base, base)
            )
            val config = VodConfiguration("user1", settings, true)
            val provider = NetworkVodProvider({ "rd-secret-token" }, realDebridBaseUrl = "$base/rest/1.0")

            assertTrue(provider.hasDebridCredentials(config))
            assertTrue(provider.hasDebridPremium(config))
            assertTrue(provider.hasDebridPremium(config))
            assertEquals(1, userCalls.get())

            val directRows = provider.lookup(VodTier.DirectHttp, VodMediaIdentity("550", "movie", "tt0137523"), config)
            assertEquals(1, directRows.size)
            assertEquals("$base/direct.mp4", directRows.first().url)

            val magnetCandidate = VodCandidate(
                VodTier.Debrid,
                0,
                "Torrentio",
                100,
                VodRawCandidate(providerReference = "0123456789abcdef0123456789abcdef01234567")
            )
            val resolved = provider.resolveDebrid(magnetCandidate, config)
            assertNotNull(resolved)
            assertEquals("$base/cdn/feature.mp4", resolved.source.url)
            provider.close()
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun streamProbeAndOpenSubtitlesHandleRealHttpResponsesAndLimits() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        val base = "http://127.0.0.1:$port"

        server.createContext("/limited") { exchange ->
            exchange.responseHeaders.add("Retry-After", "42")
            exchange.sendResponseHeaders(429, -1)
            exchange.close()
        }
        server.createContext("/hls") { exchange ->
            val body = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1280000\nseg.m3u8\n".toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/octet-stream")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/html") { exchange ->
            val body = "<html><body>Not a stream</body></html>".toByteArray()
            exchange.responseHeaders.add("Content-Type", "text/html")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/subtitles/movie/tt0137523.json") { exchange ->
            val body = """{"subtitles":[{"id":"s1","lang":"nld","url":"$base/sub.srt"}]}""".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/sub.srt") { exchange ->
            val body = "1\n00:00:01,000 --> 00:00:02,000\nHallo\n".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/huge.srt") { exchange ->
            val oversized = ByteArray(OpenSubtitlesClient.MAX_SUBTITLE_BYTES + 128) { 'A'.code.toByte() }
            exchange.sendResponseHeaders(200, oversized.size.toLong())
            exchange.responseBody.use { it.write(oversized) }
        }
        server.start()

        try {
            val probe = StreamProbe()
            val limited = probe.probe("$base/limited")
            assertFalse(limited.ok)
            assertEquals(429, limited.status)
            assertEquals("42", limited.retryAfter)

            val hls = probe.probe("$base/hls")
            assertTrue(hls.ok)
            assertTrue(hls.isHls)

            val html = probe.probe("$base/html")
            assertFalse(html.ok)
            probe.close()

            val subs = OpenSubtitlesClient(baseUrl = base)
            val list = subs.fetch(VodMediaIdentity("550", "movie", "tt0137523"))
            assertEquals(1, list.size)
            val text = subs.download(list.first())
            assertNotNull(text)
            assertEquals(1, SubtitleCueParser.parse(text).size)
            assertNull(subs.download(ExternalSubtitle("big", "en", "$base/huge.srt", "EN")))
            subs.close()
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun desktopEmbedBridgeValidatesUrlsAndDelegatesSafely() {
        val opened = mutableListOf<String>()
        val bridge = DesktopEmbedBridge(
            onHostEmbed = { url, _ -> opened.add("embed:$url") },
            onHostTrailer = { url, _ -> opened.add("trailer:$url") }
        )
        bridge.openEmbed("http://127.0.0.1/evil", "Evil", emptyList(), "vidlink")
        assertTrue(opened.isEmpty())
        assertNull(bridge.activeEmbedUrl)

        bridge.openEmbed("https://vidlink.pro/movie/550", "Fight Club", emptyList(), "vidlink")
        assertEquals(listOf("embed:https://vidlink.pro/movie/550"), opened)
        assertEquals("https://vidlink.pro/movie/550", bridge.activeEmbedUrl)

        bridge.openTrailer("dQw4w9WgXcQ", "Trailer")
        assertEquals(
            "https://www.youtube.com/embed/dQw4w9WgXcQ?autoplay=1&enablejsapi=1",
            bridge.activeEmbedUrl
        )
        bridge.close()
        assertNull(bridge.activeEmbedUrl)
    }

    @Test
    fun streamProbeAndDesktopVideoEngineRecord429CooldownOnMp4AndM3u8() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        val base = "http://127.0.0.1:$port"

        server.createContext("/stream/movie/tt0137523.json") { exchange ->
            val body = """
                {
                  "streams": [
                    {"url": "$base/movie.mp4", "name": "Direct", "title": "1080p"},
                    {"url": "$base/playlist.m3u8", "name": "HLS", "title": "720p"}
                  ]
                }
            """.trimIndent().toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/movie.mp4") { exchange ->
            exchange.responseHeaders.add("Retry-After", "35")
            exchange.sendResponseHeaders(429, -1)
            exchange.close()
        }
        server.createContext("/playlist.m3u8") { exchange ->
            exchange.responseHeaders.add("Retry-After", "20")
            exchange.sendResponseHeaders(429, -1)
            exchange.close()
        }
        server.start()

        try {
            val probe = StreamProbe()
            val mp4Probe = probe.probe("$base/movie.mp4")
            assertFalse(mp4Probe.ok)
            assertEquals(429, mp4Probe.status)
            assertEquals("35", mp4Probe.retryAfter)

            val m3u8Probe = probe.probe("$base/playlist.m3u8")
            assertFalse(m3u8Probe.ok)
            assertEquals(429, m3u8Probe.status)
            assertEquals("20", m3u8Probe.retryAfter)

            // StreamProxy also captures upstream 429 + Retry-After for header-authenticated streams
            val proxy = StreamProxy(StreamSource("$base/movie.mp4", mapOf("X-Test" to "1")))
            val proxyConnection = java.net.URI(proxy.url).toURL().openConnection() as java.net.HttpURLConnection
            assertEquals(429, proxyConnection.responseCode)
            assertEquals(429, proxy.lastFailureStatus)
            assertEquals("35", proxy.lastRetryAfter)
            proxyConnection.disconnect()

            // DesktopVideoEngine.dispatchFailure extracts 429 + Retry-After from StreamProxy and StreamProbe
            val failureFromProxy = CompletableDeferred<Triple<String, Int?, String?>>()
            val engineWithProxy = DesktopVideoEngine(
                onReady = {},
                onError = {},
                onHttpFailure = { reason, status, retryAfter ->
                    failureFromProxy.complete(Triple(reason, status, retryAfter))
                },
                streamProbe = probe
            )
            engineWithProxy.dispatchFailure(0L, proxy, StreamSource("$base/movie.mp4"), "MediaError")
            val proxyReported = withTimeout(4_000L) { failureFromProxy.await() }
            assertEquals(429, proxyReported.second)
            assertEquals("35", proxyReported.third)
            engineWithProxy.close()
            proxy.close()

            val failureFromProbe = CompletableDeferred<Triple<String, Int?, String?>>()
            val engineWithProbe = DesktopVideoEngine(
                onReady = {},
                onError = {},
                onHttpFailure = { reason, status, retryAfter ->
                    failureFromProbe.complete(Triple(reason, status, retryAfter))
                },
                streamProbe = probe
            )
            engineWithProbe.dispatchFailure(0L, null, StreamSource("$base/playlist.m3u8"), "PlayerError")
            val probeReported = withTimeout(4_000L) { failureFromProbe.await() }
            assertEquals(429, probeReported.second)
            assertEquals("20", probeReported.third)
            engineWithProbe.close()

            // Full PlayerSession with VodResolver + StreamProbe records cooldown on 429 for .mp4/.m3u8
            val cooldown = VodCooldownPolicy(System::currentTimeMillis, VodHttpDateParser::parse)
            val settings = ProfileSettings(
                playerProviders = listOf(Source("vidlink", "VidLink", "https://vidlink.pro", false)),
                debridConfig = DebridConfig("", base)
            )
            val provider = NetworkVodProvider({ "" })
            val resolver = VodResolver(
                VodConfiguration("user1", settings, false),
                VodMediaIdentity("550", "movie", "tt0137523"),
                provider,
                cooldown
            ) { true }
            val openedEmbed = CompletableDeferred<Unit>()
            val embedPort = object : EmbedPlayerPort {
                override fun openEmbed(url: String, title: String, servers: List<WebServer>, activeServerId: String) {
                    openedEmbed.complete(Unit)
                }
                override fun openTrailer(ytKey: String, title: String) = Unit
                override fun close() = Unit
            }
            val session = PlayerSession(
                title = "Fight Club",
                vodResolver = resolver,
                next = null,
                navigation = object : PlayerNavigation {
                    override fun openWebPlayer(server: WebServer) = Unit
                    override fun nextEpisode(episode: Episode) = Unit
                    override fun exit() = Unit
                },
                scope = CoroutineScope(Dispatchers.Default),
                embedPort = embedPort,
                streamProbe = probe,
                cooldownPolicy = cooldown
            )
            val dummyEngine = object : VideoEngine {
                override fun play(source: StreamSource) = Unit
                override fun pause() = Unit
                override fun resume() = Unit
                override fun seekTo(positionMs: Long) = Unit
                override fun positionMs() = 0L
                override fun durationMs() = 0L
                override val isPlaying = false
                override fun stop() = Unit
                override fun close() = Unit
            }
            session.start(dummyEngine)
            withTimeout(5_000L) { openedEmbed.await() }
            assertEquals(PlaybackMode.Embed, session.mode)
            assertTrue(cooldown.remaining("127.0.0.1:$port") in 1L..35L)

            session.selectVodCandidate(VodTier.DirectHttp, 0)
            withTimeout(5_000L) {
                while (session.menu != PlayerSession.Menu.Servers) {
                    kotlinx.coroutines.delay(10)
                }
            }
            assertEquals(PlayerSession.Menu.Servers, session.menu)
            assertNotNull(session.rateLimitSeconds)
            assertTrue(session.error.orEmpty().contains("429"))

            session.close()
            provider.close()
            probe.close()
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun desktopVideoEngineTracksAndAspectRatioSelectionUpdateState() {
        val i18n = I18nCatalog(
            """
            {
              "livetv": {
                "off": "Off",
                "aspectContain": "Contain",
                "aspectCover": "Cover",
                "aspectFill": "Fill"
              }
            }
            """.trimIndent()
        )
        val engine = DesktopVideoEngine(
            onReady = {},
            onError = {},
            i18n = i18n
        )

        val initialAspect = engine.tracks().first { it.kind == TrackKind.AspectRatio }
        assertTrue(initialAspect.options.first { it.id == "contain" }.active)

        engine.choose(AspectRatioMode.Cover.toTrackOption(false, i18n))
        assertTrue(
            engine.tracks().first { it.kind == TrackKind.AspectRatio }.options.first { it.id == "cover" }.active
        )
        engine.choose(AspectRatioMode.Fill.toTrackOption(false, i18n))
        assertTrue(
            engine.tracks().first { it.kind == TrackKind.AspectRatio }.options.first { it.id == "fill" }.active
        )

        engine.inspectTrackList(
            listOf(
                DesktopTrackDescriptor(TrackKind.Quality, "fx-video-1", "1080p", height = 1080),
                DesktopTrackDescriptor(TrackKind.Quality, "fx-video-2", "720p", height = 720),
                DesktopTrackDescriptor(TrackKind.Audio, "a1", "ENG"),
                DesktopTrackDescriptor(TrackKind.Audio, "a2", "NLD"),
                DesktopTrackDescriptor(TrackKind.Subtitles, "fx-sub-1", "English")
            ),
            fallbackHeight = 1080
        )

        val qualityGroup = engine.tracks().first { it.kind == TrackKind.Quality }
        assertEquals(2, qualityGroup.options.size)
        assertTrue(qualityGroup.options.first { it.id == "fx-video-1" }.active)

        val audioGroup = engine.tracks().first { it.kind == TrackKind.Audio }
        assertEquals(2, audioGroup.options.size)
        assertTrue(audioGroup.options.first { it.id == "a1" }.active)
        engine.choose(audioGroup.options.first { it.id == "a2" })
        assertTrue(
            engine.tracks().first { it.kind == TrackKind.Audio }.options.first { it.id == "a2" }.active
        )

        val subGroup = engine.tracks().first { it.kind == TrackKind.Subtitles }
        assertEquals(2, subGroup.options.size)
        assertTrue(subGroup.options.first { it.id == "off" }.active)
        engine.choose(subGroup.options.first { it.id == "fx-sub-1" })
        assertTrue(
            engine.tracks().first { it.kind == TrackKind.Subtitles }.options.first { it.id == "fx-sub-1" }.active
        )

        engine.close()
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun desktopVodScreenKeepsHttpClientsAliveAcrossNextEpisode() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        val base = "http://127.0.0.1:$port"

        val ep1StreamHits = AtomicInteger(0)
        val ep2StreamHits = AtomicInteger(0)
        val ep1SubHits = AtomicInteger(0)
        val ep2SubHits = AtomicInteger(0)
        val ep1ProbeHits = AtomicInteger(0)
        val ep2ProbeHits = AtomicInteger(0)

        server.createContext("/stream/series/") { exchange ->
            val path = exchange.requestURI.path
            val body = when {
                path.endsWith(":1:1.json") -> {
                    ep1StreamHits.incrementAndGet()
                    """{"streams":[{"url":"$base/ep1.mp4","name":"Direct","title":"1080p"}]}"""
                }
                path.endsWith(":1:2.json") -> {
                    ep2StreamHits.incrementAndGet()
                    """{"streams":[{"url":"$base/ep2.mp4","name":"Direct","title":"1080p"}]}"""
                }
                else -> """{"streams":[]}"""
            }.toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/subtitles/series/") { exchange ->
            val path = exchange.requestURI.path
            val body = when {
                path.endsWith(":1:1.json") -> {
                    ep1SubHits.incrementAndGet()
                    """{"subtitles":[{"id":"s1","lang":"eng","url":"$base/s1.srt"}]}"""
                }
                path.endsWith(":1:2.json") -> {
                    ep2SubHits.incrementAndGet()
                    """{"subtitles":[{"id":"s2","lang":"eng","url":"$base/s2.srt"}]}"""
                }
                else -> """{"subtitles":[]}"""
            }.toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/ep1.mp4") { exchange ->
            ep1ProbeHits.incrementAndGet()
            exchange.responseHeaders.add("Content-Type", "video/mp4")
            exchange.sendResponseHeaders(200, -1)
            exchange.close()
        }
        server.createContext("/ep2.mp4") { exchange ->
            ep2ProbeHits.incrementAndGet()
            exchange.responseHeaders.add("Content-Type", "video/mp4")
            exchange.sendResponseHeaders(200, -1)
            exchange.close()
        }
        server.start()

        try {
            val settings = ProfileSettings(
                playerProviders = listOf(Source("vidlink", "VidLink", "https://vidlink.pro", false)),
                debridConfig = DebridConfig("", base)
            )
            var currentMedia by mutableStateOf(VodMediaIdentity("1399", "tv", "tt0944947", season = 1, episode = 1))
            var visible by mutableStateOf(true)
            val createdProviders = AtomicInteger(0)
            val createdSubClients = AtomicInteger(0)
            val createdProbes = AtomicInteger(0)

            val scene = ImageComposeScene(1280, 720, layoutDirection = LayoutDirection.Ltr) {
                if (visible) {
                    DesktopVodScreen(
                        media = currentMedia,
                        title = "Episode ${currentMedia.episode}",
                        settings = settings,
                        apiKey = "",
                        next = Episode(1, currentMedia.episode + 1),
                        providerFactory = { key ->
                            createdProviders.incrementAndGet()
                            NetworkVodProvider(tokenProvider = { key })
                        },
                        subtitlesFactory = {
                            createdSubClients.incrementAndGet()
                            OpenSubtitlesClient(baseUrl = base)
                        },
                        probeFactory = {
                            createdProbes.incrementAndGet()
                            StreamProbe()
                        },
                        initializeEngine = { true }
                    ).Content()
                }
            }

            var frame = 0L
            fun render() {
                Snapshot.sendApplyNotifications()
                repeat(4) { frame += 16_666_667L; scene.render(frame).close() }
            }

            withTimeout(5_000L) {
                while (ep1StreamHits.get() == 0 || ep1SubHits.get() == 0 || ep1ProbeHits.get() == 0) {
                    render()
                    delay(25)
                }
            }

            // Advance to Next Episode at the same Compose call site
            currentMedia = VodMediaIdentity("1399", "tv", "tt0944947", season = 1, episode = 2)
            withTimeout(5_000L) {
                while (ep2StreamHits.get() == 0 || ep2SubHits.get() == 0 || ep2ProbeHits.get() == 0) {
                    render()
                    delay(25)
                }
            }

            // Shared HttpClients survived Next Episode without recreating or prematurely closing
            assertEquals(1, createdProviders.get())
            assertEquals(1, createdSubClients.get())
            assertEquals(1, createdProbes.get())
            assertTrue(ep2StreamHits.get() >= 1)
            assertTrue(ep2SubHits.get() >= 1)
            assertTrue(ep2ProbeHits.get() >= 1)

            visible = false
            render()
            scene.close()
        } finally {
            server.stop(0)
        }
    }

    /** Verifies real JavaFX [DesktopVideoEngine] and [DesktopEmbedWebView] initialization, track updates, and safety guards. */
    @Test
    fun desktopVideoEngineAndEmbedWebViewInitializeAndEnforceGuards() = runBlocking {
        val engine = DesktopVideoEngine(onReady = {}, onError = {})
        try {
            val initialized = withTimeout(10_000L) { engine.initialize() }
            if (initialized) {
                assertNotNull(engine.panel)
                val coverTrack = TrackOption(TrackKind.AspectRatio, AspectRatioMode.Cover.id, "Cover", false)
                engine.choose(coverTrack)
                val selectedAspect = engine.tracks()
                    .first { it.kind == TrackKind.AspectRatio }
                    .options
                    .first { it.active }
                assertEquals(AspectRatioMode.Cover.id, selectedAspect.id)
            }
        } finally {
            engine.close()
        }

        val embedWebView = DesktopEmbedWebView()
        try {
            embedWebView.load("http://127.0.0.1/blocked")
            assertFalse(EmbedUrlBuilder.isSafeEmbedUrl("http://127.0.0.1/blocked"))
            assertFalse(DesktopEmbedWebView.openInExternalBrowser("http://169.254.169.254/latest/meta-data"))
            val trailerUrl = EmbedUrlBuilder.buildTrailerUrl("dQw4w9WgXcQ")
            assertNotNull(trailerUrl)
            // Keep FX WebView unloaded from live YouTube autoplay audio during automated test execution.
            val webInitialized = withTimeout(10_000L) { embedWebView.initialize() }
            if (webInitialized) {
                assertNotNull(embedWebView.panel)
            }
        } finally {
            embedWebView.close()
            DesktopFxRuntime.shutdown()
        }
    }

    /** Verifies [NetworkVodProvider.resolveDebrid] polls uncached magnets until Real-Debrid returns links. */
    @Test
    fun networkVodProviderPollsUncachedMagnetLinks() = runBlocking {
        val afterSelectCalls = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        val base = "http://127.0.0.1:$port"

        server.createContext("/rest/1.0/torrents/addMagnet") { exchange ->
            val body = """{"id":"TOR_POLL"}""".toByteArray()
            exchange.sendResponseHeaders(201, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        var selectDone = false
        server.createContext("/rest/1.0/torrents/info/TOR_POLL") { exchange ->
            val body = when {
                !selectDone -> """{"files":[{"id":1,"path":"/movie.mp4","bytes":5000}]}"""
                afterSelectCalls.incrementAndGet() == 1 -> """{"links":[]}"""
                else -> """{"links":["https://real-debrid.com/d/POLLED"]}"""
            }.toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/rest/1.0/torrents/selectFiles/TOR_POLL") { exchange ->
            selectDone = true
            exchange.sendResponseHeaders(204, -1)
            exchange.close()
        }
        server.createContext("/rest/1.0/unrestrict/link") { exchange ->
            val body = """{"download":"$base/cdn/polled.mp4"}""".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val settings = ProfileSettings(emptyList(), DebridConfig(base, base))
            val config = VodConfiguration("user1", settings, true)
            val provider = NetworkVodProvider({ "rd-token" }, realDebridBaseUrl = "$base/rest/1.0")
            val resolved = provider.resolveDebrid(
                VodCandidate(VodTier.Debrid, 0, "RD+ 1080p", 100, VodRawCandidate("", "RD+", "1080p", providerReference = "abcdef123456")),
                config
            )
            assertNotNull(resolved)
            assertEquals("$base/cdn/polled.mp4", resolved.source.url)
            assertEquals(2, afterSelectCalls.get())
            provider.close()
        } finally {
            server.stop(0)
        }
    }
}
